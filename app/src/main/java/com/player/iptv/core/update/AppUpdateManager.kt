package com.player.iptv.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import com.player.iptv.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val htmlUrl: String
)

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    object UpToDate : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

class AppUpdateManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val apiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun checkForUpdate(force: Boolean = false): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val now = System.currentTimeMillis()
            if (!force) {
                val lastCheck = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
                if (lastCheck > 0L && now - lastCheck < THROTTLE_INTERVAL_MS) {
                    return@withContext UpdateCheckResult.UpToDate
                }
            }

            val url = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            apiClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()
                    return@withContext UpdateCheckResult.UpToDate
                }
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error(
                        "خطا در بررسی نسخه جدید (کد ${response.code})"
                    )
                }

                val bodyStr = response.body?.string()
                if (bodyStr.isNullOrBlank()) {
                    return@withContext UpdateCheckResult.Error("پاسخ خالی از سرور دریافت شد")
                }

                val root = JsonParser.parseString(bodyStr).asJsonObject
                val tagName = root.get("tag_name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (tagName.isEmpty()) {
                    return@withContext UpdateCheckResult.UpToDate
                }

                prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()

                val normalizedRemote = normalizeVersion(tagName)
                if (!isRemoteVersionNewer(normalizedRemote, currentVersionName())) {
                    return@withContext UpdateCheckResult.UpToDate
                }

                if (!force) {
                    val skipped = prefs.getString(KEY_SKIPPED_VERSION, null)
                    if (!skipped.isNullOrBlank() && normalizeVersion(skipped) == normalizedRemote) {
                        return@withContext UpdateCheckResult.UpToDate
                    }
                }

                val assets = root.getAsJsonArray("assets") ?: return@withContext UpdateCheckResult.UpToDate
                var apkUrl = ""
                var apkSize = 0L
                for (element in assets) {
                    if (!element.isJsonObject) continue
                    val assetObj = element.asJsonObject
                    val assetName = assetObj.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    if (assetName.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = assetObj.get("browser_download_url")
                            ?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        apkSize = assetObj.get("size")
                            ?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                        if (apkUrl.isNotEmpty()) break
                    }
                }

                if (apkUrl.isEmpty()) {
                    return@withContext UpdateCheckResult.UpToDate
                }

                val title = root.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: tagName
                val releaseNotes = root.get("body")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val htmlUrl = root.get("html_url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

                UpdateCheckResult.Available(
                    UpdateInfo(
                        versionName = tagName,
                        title = title,
                        releaseNotes = releaseNotes,
                        apkUrl = apkUrl,
                        apkSizeBytes = apkSize,
                        htmlUrl = htmlUrl
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.localizedMessage ?: "خطا در بررسی به‌روزرسانی")
        }
    }

    suspend fun downloadApk(
        info: UpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(appContext.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        updatesDir.listFiles()?.forEach { it.delete() }

        val sanitizedVersion = info.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val partFile = File(updatesDir, "update-$sanitizedVersion.apk.part")
        val finalFile = File(updatesDir, "update-$sanitizedVersion.apk")

        try {
            val request = Request.Builder()
                .url(info.apkUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    partFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException("خطا در دانلود فایل به‌روزرسانی (کد ${response.code})")
                    )
                }

                val body = response.body
                    ?: return@withContext Result.failure(IllegalStateException("بدنه پاسخ دانلود خالی است"))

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
            throw e
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(e)
        }
    }

    fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildUnknownSourcesIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun markVersionSkipped(versionName: String) {
        prefs.edit().putString(KEY_SKIPPED_VERSION, normalizeVersion(versionName)).apply()
    }

    fun currentVersionName(): String = BuildConfig.VERSION_NAME

    private fun computePercent(downloaded: Long, total: Long): Int {
        if (total <= 0L) return 0
        return ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
    }

    private fun normalizeVersion(version: String): String {
        return version.trim().removePrefix("v").removePrefix("V")
    }

    private fun isRemoteVersionNewer(remote: String, current: String): Boolean {
        val remoteParts = parseVersionSegments(remote)
        val currentParts = parseVersionSegments(current)
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun parseVersionSegments(version: String): List<Int> {
        val clean = normalizeVersion(version)
            .substringBefore('-')
            .substringBefore('+')
        return clean.split('.').map { it.toIntOrNull() ?: 0 }
    }

    companion object {
        private const val PREFS_NAME = "iptv_update_prefs"
        private const val KEY_LAST_CHECK_TIME = "last_check_time"
        private const val KEY_SKIPPED_VERSION = "skipped_version"
        private const val UPDATES_DIR_NAME = "updates"
        private const val USER_AGENT = "E&M-IPTV-Player-Pro"
        private const val THROTTLE_INTERVAL_MS = 6L * 60L * 60L * 1000L
        private const val PROGRESS_CHUNK_BYTES = 64L * 1024L
    }
}
