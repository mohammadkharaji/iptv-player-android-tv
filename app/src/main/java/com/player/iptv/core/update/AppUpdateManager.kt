package com.player.iptv.core.update

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import com.player.iptv.BuildConfig
import com.player.iptv.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
    val sha256Url: String? = null,
)

sealed class UpdateCheckResult {
    data class Available(
        val info: UpdateInfo,
    ) : UpdateCheckResult()

    object UpToDate : UpdateCheckResult()

    data class Error(
        val message: String,
    ) : UpdateCheckResult()
}

class AppUpdateManager
    @JvmOverloads
    constructor(
        context: Context,
        apiClient: OkHttpClient? = null,
        downloadClient: OkHttpClient? = null,
        private val selfUpdateEnabled: Boolean = BuildConfig.ENABLE_SELF_UPDATE,
        private val urlValidator: (String) -> Boolean = ::isTrustedGitHubUrl,
        private val releaseApiUrl: String = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest",
    ) {
        private val appContext = context.applicationContext
        private val downloadMutex = Mutex()
        private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        private val safeApiClient: OkHttpClient =
            (
                apiClient ?: OkHttpClient
                    .Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .build()
            ).newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

        private val safeDownloadClient: OkHttpClient =
            (
                downloadClient ?: OkHttpClient
                    .Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .build()
            ).newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

        suspend fun checkForUpdate(force: Boolean = false): UpdateCheckResult =
            withContext(Dispatchers.IO) {
                if (!selfUpdateEnabled) {
                    return@withContext UpdateCheckResult.UpToDate
                }
                try {
                    val now = System.currentTimeMillis()
                    if (!force) {
                        val lastCheck = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
                        if (lastCheck > 0L && now - lastCheck < THROTTLE_INTERVAL_MS) {
                            return@withContext UpdateCheckResult.UpToDate
                        }
                    }

                    executeValidatedGet(
                        client = safeApiClient,
                        initialUrl = releaseApiUrl,
                        acceptHeader = "application/vnd.github+json",
                    ).use { response ->
                        if (response.code == 404) {
                            prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()
                            return@withContext UpdateCheckResult.UpToDate
                        }
                        if (!response.isSuccessful) {
                            return@withContext UpdateCheckResult.Error(
                                appContext.getString(R.string.update_error_check_http, response.code),
                            )
                        }

                        val bodyStr = response.body?.string()
                        if (bodyStr.isNullOrBlank()) {
                            return@withContext UpdateCheckResult.Error(
                                appContext.getString(R.string.update_error_empty_response),
                            )
                        }

                        val root = JsonParser.parseString(bodyStr).asJsonObject
                        val tagName =
                            root
                                .get("tag_name")
                                ?.takeIf { !it.isJsonNull }
                                ?.asString
                                ?.trim()
                                .orEmpty()
                        if (tagName.isEmpty()) {
                            return@withContext UpdateCheckResult.UpToDate
                        }

                        val normalizedRemote = VersionComparator.normalize(tagName)
                        if (!VersionComparator.isRemoteVersionNewer(normalizedRemote, currentVersionName())) {
                            prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()
                            return@withContext UpdateCheckResult.UpToDate
                        }

                        if (!force) {
                            val skipped = prefs.getString(KEY_SKIPPED_VERSION, null)
                            if (!skipped.isNullOrBlank() && VersionComparator.normalize(skipped) == normalizedRemote) {
                                prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()
                                return@withContext UpdateCheckResult.UpToDate
                            }
                        }

                        val assets = root.getAsJsonArray("assets") ?: return@withContext UpdateCheckResult.UpToDate

                        data class ParsedAsset(
                            val name: String,
                            val url: String,
                            val size: Long,
                        )
                        val allAssets = mutableListOf<ParsedAsset>()
                        for (element in assets) {
                            if (!element.isJsonObject) continue
                            val assetObj = element.asJsonObject
                            val assetName =
                                assetObj
                                    .get("name")
                                    ?.takeIf { !it.isJsonNull }
                                    ?.asString
                                    ?.trim()
                                    .orEmpty()
                            val assetUrl =
                                assetObj
                                    .get("browser_download_url")
                                    ?.takeIf { !it.isJsonNull }
                                    ?.asString
                                    ?.trim()
                                    .orEmpty()
                            val assetSize =
                                assetObj
                                    .get("size")
                                    ?.takeIf { !it.isJsonNull }
                                    ?.asLong ?: 0L
                            if (assetName.isNotEmpty() && assetUrl.isNotEmpty()) {
                                allAssets.add(ParsedAsset(assetName, assetUrl, assetSize))
                            }
                        }

                        val apkAssets = allAssets.filter { it.name.endsWith(".apk", ignoreCase = true) }
                        if (apkAssets.isEmpty()) {
                            return@withContext UpdateCheckResult.UpToDate
                        }

                        val trustedApkAssets = apkAssets.filter { urlValidator(it.url) }
                        if (trustedApkAssets.isEmpty()) {
                            return@withContext UpdateCheckResult.Error(
                                appContext.getString(R.string.update_error_invalid_apk_url),
                            )
                        }

                        val selectedApk =
                            trustedApkAssets.firstOrNull {
                                it.name.contains("github", ignoreCase = true)
                            } ?: trustedApkAssets.first()

                        val matchingShaAsset =
                            allAssets.firstOrNull {
                                it.name.equals("${selectedApk.name}.sha256", ignoreCase = true)
                            } ?: allAssets.firstOrNull {
                                it.name.endsWith(".sha256", ignoreCase = true) ||
                                    it.name.equals("SHA256SUMS", ignoreCase = true) ||
                                    it.name.equals("sha256sums.txt", ignoreCase = true)
                            }

                        val sha256Url =
                            matchingShaAsset?.let { candidate ->
                                if (!urlValidator(candidate.url)) {
                                    return@withContext UpdateCheckResult.Error(
                                        appContext.getString(R.string.update_error_invalid_sha_url),
                                    )
                                }
                                candidate.url
                            }

                        val title =
                            root
                                .get("name")
                                ?.takeIf { !it.isJsonNull }
                                ?.asString
                                ?.trim()
                                ?.takeIf { it.isNotEmpty() } ?: tagName
                        val releaseNotes =
                            root
                                .get("body")
                                ?.takeIf { !it.isJsonNull }
                                ?.asString
                                ?.trim()
                                .orEmpty()
                        val htmlUrl =
                            root
                                .get("html_url")
                                ?.takeIf { !it.isJsonNull }
                                ?.asString
                                ?.trim()
                                .orEmpty()

                        prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()
                        UpdateCheckResult.Available(
                            UpdateInfo(
                                versionName = tagName,
                                title = title,
                                releaseNotes = releaseNotes,
                                apkUrl = selectedApk.url,
                                apkSizeBytes = selectedApk.size,
                                htmlUrl = htmlUrl,
                                sha256Url = sha256Url,
                            ),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    UpdateCheckResult.Error(
                        e.localizedMessage ?: appContext.getString(R.string.update_error_check_generic),
                    )
                }
            }

        suspend fun downloadApk(
            info: UpdateInfo,
            onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit,
        ): Result<File> =
            withContext(Dispatchers.IO) {
                if (!selfUpdateEnabled) {
                    return@withContext Result.failure(
                        SecurityException(appContext.getString(R.string.update_error_disabled)),
                    )
                }
                if (!urlValidator(info.apkUrl)) {
                    return@withContext Result.failure(
                        SecurityException(appContext.getString(R.string.update_error_invalid_apk_url)),
                    )
                }
                if (info.sha256Url != null && !urlValidator(info.sha256Url)) {
                    return@withContext Result.failure(
                        SecurityException(appContext.getString(R.string.update_error_invalid_sha_url)),
                    )
                }

                if (!downloadMutex.tryLock()) {
                    return@withContext Result.failure(
                        IllegalStateException(appContext.getString(R.string.update_status_starting)),
                    )
                }
                try {
                    val updatesDir = File(appContext.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
                    updatesDir.listFiles()?.forEach { it.delete() }

                    val sanitizedVersion = info.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val partFile = File(updatesDir, "update-$sanitizedVersion.apk.part")
                    val finalFile = File(updatesDir, "update-$sanitizedVersion.apk")

                    try {
                        executeValidatedGet(safeDownloadClient, info.apkUrl).use { response ->
                            if (!response.isSuccessful) {
                                partFile.delete()
                                return@withContext Result.failure(
                                    IllegalStateException(
                                        appContext.getString(R.string.update_error_download_http, response.code),
                                    ),
                                )
                            }

                            val body =
                                response.body
                                    ?: return@withContext Result.failure(
                                        IllegalStateException(
                                            appContext.getString(R.string.update_error_empty_download_body),
                                        ),
                                    )

                            val contentLength = body.contentLength()
                            val totalBytes = if (contentLength > 0L) contentLength else info.apkSizeBytes

                            var downloadedBytes = 0L
                            var bytesSinceLastReport = 0L
                            val buffer = ByteArray(16 * 1024)

                            body.byteStream().use { input ->
                                FileOutputStream(partFile).use { output ->
                                    while (true) {
                                        coroutineContext.ensureActive()
                                        val read = input.read(buffer)
                                        if (read == -1) break
                                        output.write(buffer, 0, read)
                                        downloadedBytes += read
                                        bytesSinceLastReport += read

                                        if (bytesSinceLastReport >= PROGRESS_CHUNK_BYTES) {
                                            bytesSinceLastReport = 0L
                                            val percent = computePercent(downloadedBytes, totalBytes)
                                            onProgress(downloadedBytes, totalBytes, percent)
                                        }
                                    }
                                    output.flush()
                                }
                            }

                            coroutineContext.ensureActive()

                            if (contentLength > 0L && downloadedBytes != contentLength) {
                                partFile.delete()
                                return@withContext Result.failure(
                                    IOException(
                                        appContext.getString(
                                            R.string.update_error_size_mismatch_content_length,
                                            downloadedBytes,
                                            contentLength,
                                        ),
                                    ),
                                )
                            }
                            if (info.apkSizeBytes > 0L && downloadedBytes != info.apkSizeBytes) {
                                partFile.delete()
                                return@withContext Result.failure(
                                    IOException(
                                        appContext.getString(
                                            R.string.update_error_size_mismatch_expected,
                                            downloadedBytes,
                                            info.apkSizeBytes,
                                        ),
                                    ),
                                )
                            }

                            if (!info.sha256Url.isNullOrBlank()) {
                                verifySha256FromUrl(partFile, info.sha256Url, info.apkUrl)
                            }

                            verifyApkSigningCertificates(appContext, partFile).getOrThrow()

                            onProgress(downloadedBytes, totalBytes.coerceAtLeast(downloadedBytes), 100)

                            if (finalFile.exists()) {
                                finalFile.delete()
                            }
                            if (!partFile.renameTo(finalFile)) {
                                partFile.copyTo(finalFile, overwrite = true)
                                partFile.delete()
                            }

                            Result.success(finalFile)
                        }
                    } catch (e: CancellationException) {
                        partFile.delete()
                        finalFile.delete()
                        throw e
                    } catch (e: Exception) {
                        partFile.delete()
                        finalFile.delete()
                        Result.failure(e)
                    }
                } finally {
                    downloadMutex.unlock()
                }
            }

        private fun verifySha256FromUrl(
            partFile: File,
            sha256Url: String,
            apkUrl: String,
        ) {
            val shaContent =
                executeValidatedGet(safeApiClient, sha256Url).use { response ->
                    if (!response.isSuccessful) {
                        throw SecurityException(
                            appContext.getString(R.string.update_error_sha_http, response.code),
                        )
                    }
                    response.body?.string().orEmpty()
                }
            val targetFileName =
                apkUrl
                    .toHttpUrlOrNull()
                    ?.pathSegments
                    ?.lastOrNull()
                    ?.takeIf { it.isNotBlank() }
            val expectedHex =
                parseExpectedSha256(shaContent, targetFileName)
                    ?: throw SecurityException(appContext.getString(R.string.update_error_sha_missing))

            val actualBytes = computeFileSha256Bytes(partFile)
            val expectedBytes = hexToBytes(expectedHex)
            if (!MessageDigest.isEqual(actualBytes, expectedBytes)) {
                throw SecurityException(appContext.getString(R.string.update_error_sha_mismatch))
            }
        }

        private fun executeValidatedGet(
            client: OkHttpClient,
            initialUrl: String,
            acceptHeader: String? = null,
        ): Response {
            var currentUrl = initialUrl
            repeat(MAX_REDIRECTS + 1) {
                if (!urlValidator(currentUrl)) {
                    throw SecurityException(
                        appContext.getString(R.string.update_error_blocked_url, currentUrl),
                    )
                }
                val requestBuilder =
                    Request
                        .Builder()
                        .url(currentUrl)
                        .header("User-Agent", USER_AGENT)
                        .get()
                if (acceptHeader != null) {
                    requestBuilder.header("Accept", acceptHeader)
                }
                val response = client.newCall(requestBuilder.build()).execute()
                if (response.code in REDIRECT_CODES) {
                    val location = response.header("Location")
                    val resolved =
                        location?.let {
                            response.request.url
                                .resolve(it)
                                ?.toString()
                        }
                    response.close()
                    if (resolved.isNullOrBlank()) {
                        throw SecurityException(
                            appContext.getString(R.string.update_error_invalid_redirect),
                        )
                    }
                    if (!urlValidator(resolved)) {
                        throw SecurityException(
                            appContext.getString(R.string.update_error_blocked_redirect, resolved),
                        )
                    }
                    currentUrl = resolved
                } else {
                    return response
                }
            }
            throw SecurityException(appContext.getString(R.string.update_error_too_many_redirects))
        }

        fun canInstallPackages(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.packageManager.canRequestPackageInstalls()
            } else {
                true
            }

        fun buildUnknownSourcesIntent(): Intent =
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun buildInstallIntent(apkFile: File): Intent {
            val uri =
                FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    apkFile,
                )
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun markVersionSkipped(versionName: String) {
            prefs.edit().putString(KEY_SKIPPED_VERSION, VersionComparator.normalize(versionName)).apply()
        }

        fun currentVersionName(): String = BuildConfig.VERSION_NAME

        private fun computePercent(
            downloaded: Long,
            total: Long,
        ): Int {
            if (total <= 0L) return 0
            return ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
        }

        companion object {
            private const val PREFS_NAME = "iptv_update_prefs"
            private const val KEY_LAST_CHECK_TIME = "last_check_time"
            private const val KEY_SKIPPED_VERSION = "skipped_version"
            private const val UPDATES_DIR_NAME = "updates"
            private const val USER_AGENT = "E&M-IPTV-Player-Pro"
            private const val THROTTLE_INTERVAL_MS = 6L * 60L * 60L * 1000L
            private const val PROGRESS_CHUNK_BYTES = 64L * 1024L
            private const val MAX_REDIRECTS = 5
            private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
            private val SHA256_LINE_REGEX = Regex("^([0-9a-fA-F]{64})(?:\\s+\\*?(.+))?$")

            fun isTrustedGitHubUrl(rawUrl: String): Boolean {
                val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
                if (!parsed.scheme.equals("https", ignoreCase = true)) return false
                val host = parsed.host.lowercase(Locale.US)
                return host == "github.com" ||
                    host.endsWith(".github.com") ||
                    host == "githubusercontent.com" ||
                    host.endsWith(".githubusercontent.com")
            }

            fun parseExpectedSha256(
                content: String,
                targetFileName: String? = null,
            ): String? {
                val entries =
                    content
                        .lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .mapNotNull { line ->
                            val match = SHA256_LINE_REGEX.matchEntire(line) ?: return@mapNotNull null
                            val hex = match.groupValues[1].lowercase(Locale.ROOT)
                            val fileName =
                                match.groupValues
                                    .getOrNull(2)
                                    ?.trim()
                                    ?.removePrefix("./")
                                    ?.substringAfterLast('/')
                                    ?.takeIf { it.isNotEmpty() }
                            hex to fileName
                        }.toList()

                if (entries.isEmpty()) return null
                if (!targetFileName.isNullOrBlank()) {
                    val normalizedTarget = targetFileName.trim().removePrefix("./").substringAfterLast('/')
                    val exactMatch =
                        entries.firstOrNull { (_, file) ->
                            file != null && file.equals(normalizedTarget, ignoreCase = true)
                        }
                    if (exactMatch != null) return exactMatch.first
                    if (entries.size == 1 && entries.first().second == null) {
                        return entries.first().first
                    }
                    if (entries.size == 1 && entries.first().second != null) {
                        // Single-entry .sha256 file matching asset check (allow if no multi-file ambiguity)
                        return null
                    }
                    return null
                }
                return entries.first().first
            }

            internal fun isDebuggableBuild(context: Context): Boolean =
                BuildConfig.DEBUG ||
                    (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

            internal fun verifyApkSigningCertificates(
                context: Context,
                apkFile: File,
                isDebugBuild: Boolean = isDebuggableBuild(context),
            ): Result<Unit> {
                if (isDebugBuild) {
                    return Result.success(Unit)
                }
                if (!apkFile.exists() || !apkFile.isFile) {
                    return Result.failure(
                        SecurityException(context.getString(R.string.update_error_apk_not_found)),
                    )
                }

                val pm = context.packageManager
                val installedDigests = getInstalledSigningDigests(pm, context.packageName)
                if (installedDigests.isEmpty()) {
                    return Result.failure(
                        SecurityException(
                            context.getString(R.string.update_error_installed_cert_unreadable),
                        ),
                    )
                }

                val archiveInfo =
                    getArchivePackageInfo(pm, apkFile.absolutePath)
                        ?: return Result.failure(
                            SecurityException(
                                context.getString(R.string.update_error_archive_cert_unreadable),
                            ),
                        )

                if (archiveInfo.packageName != context.packageName) {
                    return Result.failure(
                        SecurityException(
                            context.getString(
                                R.string.update_error_package_mismatch,
                                archiveInfo.packageName.orEmpty(),
                            ),
                        ),
                    )
                }

                val archiveDigests = extractSigningDigests(archiveInfo)
                if (archiveDigests.isEmpty() || archiveDigests != installedDigests) {
                    return Result.failure(
                        SecurityException(
                            context.getString(R.string.update_error_signature_mismatch),
                        ),
                    )
                }

                return Result.success(Unit)
            }

            @Suppress("DEPRECATION")
            private fun getInstalledSigningDigests(
                pm: PackageManager,
                packageName: String,
            ): Set<String> {
                val info =
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                        } else {
                            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                        }
                    } catch (_: Exception) {
                        null
                    } ?: return emptySet()
                return extractSigningDigests(info)
            }

            @Suppress("DEPRECATION")
            private fun getArchivePackageInfo(
                pm: PackageManager,
                apkPath: String,
            ): PackageInfo? =
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
                    } else {
                        pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
                    }
                } catch (_: Exception) {
                    null
                }

            @Suppress("DEPRECATION")
            internal fun extractSigningDigests(packageInfo: PackageInfo): Set<String> {
                val signatures: Array<Signature>? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val signingInfo = packageInfo.signingInfo
                        if (signingInfo != null) {
                            signingInfo.apkContentsSigners ?: signingInfo.signingCertificateHistory
                        } else {
                            packageInfo.signatures
                        }
                    } else {
                        packageInfo.signatures
                    }
                if (signatures.isNullOrEmpty()) return emptySet()
                val md = MessageDigest.getInstance("SHA-256")
                return signatures
                    .map { sig ->
                        md.reset()
                        md.digest(sig.toByteArray()).joinToString("") { b -> "%02x".format(b) }
                    }.toSet()
            }

            private fun computeFileSha256Bytes(file: File): ByteArray {
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16 * 1024)
                FileInputStream(file).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        digest.update(buffer, 0, read)
                    }
                }
                return digest.digest()
            }

            private fun hexToBytes(hex: String): ByteArray {
                val out = ByteArray(hex.length / 2)
                for (i in out.indices) {
                    val idx = i * 2
                    out[i] = hex.substring(idx, idx + 2).toInt(16).toByte()
                }
                return out
            }
        }
    }
