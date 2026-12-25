package com.player.iptv.tv

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.player.iptv.BuildConfig
import com.player.iptv.IptvApplication
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.api.ApiClient
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Read-only ContentProvider that serves cached JPEG posters from cacheDir/tv_posters
 * for Android TV Home Screen Channels & Watch Next when IPTV providers serve HTTP poster URLs.
 */
class PosterProxyProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? {
        val fileName = uri.lastPathSegment ?: return null
        return if (isSafeFileName(fileName)) "image/jpeg" else null
    }

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("PosterProxyProvider is read-only")
        }
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val fileName =
            uri.lastPathSegment
                ?: throw FileNotFoundException("Missing poster filename")

        if (!isSafeFileName(fileName)) {
            throw SecurityException("Invalid poster filename")
        }

        val postersDir = File(ctx.cacheDir, POSTERS_DIR)
        val targetFile = File(postersDir, fileName)

        val canonicalDir = postersDir.canonicalPath
        val canonicalTarget = targetFile.canonicalPath
        if (!canonicalTarget.startsWith(canonicalDir + File.separator)) {
            throw SecurityException("Path traversal blocked")
        }

        if (!targetFile.exists() || !targetFile.isFile) {
            throw FileNotFoundException("Poster not found: $fileName")
        }

        return ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    companion object {
        private const val TAG = "PosterProxyProvider"
        internal const val POSTERS_DIR = "tv_posters"
        private const val TARGET_WIDTH = 300
        private const val TARGET_HEIGHT = 450
        private const val JPEG_QUALITY = 82
        internal const val MAX_DOWNLOAD_BYTES = 8 * 1024 * 1024 // 8 MB safety cap
        private const val DEFAULT_MAX_CACHE_BYTES = 32L * 1024L * 1024L
        private const val DEFAULT_MAX_CACHE_FILES = 120
        private const val STREAM_BUFFER_BYTES = 8 * 1024

        private val SAFE_FILENAME_REGEX = Regex("^[a-zA-Z0-9._-]+$")

        private fun resolveHttpClient(context: Context): OkHttpClient =
            (context.applicationContext as? IptvApplication)?.container?.posterHttpClient
                ?: ApiClient
                    .getClient()
                    .newBuilder()
                    .connectTimeout(AppConstants.POSTER_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
                    .readTimeout(AppConstants.POSTER_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()

        internal fun isSafeFileName(fileName: String): Boolean =
            fileName.isNotEmpty() &&
                !fileName.contains("..") &&
                SAFE_FILENAME_REGEX.matches(fileName)

        fun buildContentUri(
            context: Context,
            fileName: String,
        ): Uri = Uri.parse("content://${context.packageName}.tvposters/$fileName")

        internal fun extractCachedFileName(
            context: Context,
            uri: Uri?,
        ): String? {
            if (uri == null || uri.scheme != "content") return null
            if (uri.authority != "${context.packageName}.tvposters") return null
            return uri.lastPathSegment?.takeIf { isSafeFileName(it) }
        }

        internal fun buildPosterFileName(
            streamType: String,
            streamId: Int,
            url: String,
        ): String {
            val safeType =
                streamType
                    .trim()
                    .lowercase(Locale.US)
                    .replace(Regex("[^a-z0-9_-]"), "")
                    .ifEmpty { "stream" }
            val digest =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(url.trim().toByteArray(Charsets.UTF_8))
            val urlHash = digest.take(6).joinToString("") { "%02x".format(it) }
            return "${safeType}_${streamId}_$urlHash.jpg"
        }

        internal fun cleanupLegacyFilesDir(context: Context) {
            try {
                val legacyDir = File(context.filesDir, POSTERS_DIR)
                if (legacyDir.exists()) {
                    legacyDir.deleteRecursively()
                }
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Failed to clean legacy filesDir posters: ${e.message}")
                }
            }
        }

        /**
         * Returns an HTTPS URI directly, or downloads and downscales an HTTP poster into
         * cacheDir/tv_posters/{streamType}_{streamId}_{urlHash}.jpg and returns its content:// URI.
         */
        fun cachePosterIfHttp(
            context: Context,
            streamType: String,
            streamId: Int,
            url: String?,
        ): Uri? {
            val trimmed = url?.trim().orEmpty()
            if (trimmed.isEmpty() || streamId <= 0) return null

            if (trimmed.startsWith("https://", ignoreCase = true)) {
                return Uri.parse(trimmed)
            }
            if (!trimmed.startsWith("http://", ignoreCase = true)) {
                return null
            }

            cleanupLegacyFilesDir(context)

            val fileName = buildPosterFileName(streamType, streamId, trimmed)
            val dir = File(context.cacheDir, POSTERS_DIR)
            if (!dir.exists() && !dir.mkdirs()) {
                return null
            }

            val targetFile = File(dir, fileName)
            if (targetFile.exists() && targetFile.length() > 0L) {
                targetFile.setLastModified(System.currentTimeMillis())
                return buildContentUri(context, fileName)
            }

            return downloadAndCache(context, trimmed, dir, targetFile, fileName)
        }

        private fun downloadAndCache(
            context: Context,
            url: String,
            dir: File,
            targetFile: File,
            fileName: String,
        ): Uri? {
            var decoded: Bitmap? = null
            var scaled: Bitmap? = null
            val tempFile = File.createTempFile("poster_", ".tmp", dir)
            try {
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .get()
                        .build()
                val bytes =
                    resolveHttpClient(context).newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return null
                        val contentType =
                            response
                                .header("Content-Type")
                                ?.substringBefore(';')
                                ?.trim()
                                ?.lowercase(Locale.US)
                        if (
                            !contentType.isNullOrEmpty() &&
                            !contentType.startsWith("image/") &&
                            contentType != "application/octet-stream" &&
                            contentType != "binary/octet-stream"
                        ) {
                            return null
                        }
                        val body = response.body ?: return null
                        val contentLength = body.contentLength()
                        if (contentLength > MAX_DOWNLOAD_BYTES) return null

                        val buffer = ByteArray(STREAM_BUFFER_BYTES)
                        val baos = ByteArrayOutputStream()
                        var totalRead = 0L
                        body.byteStream().use { input ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                totalRead += read
                                if (totalRead > MAX_DOWNLOAD_BYTES) {
                                    return null
                                }
                                baos.write(buffer, 0, read)
                            }
                        }
                        baos.toByteArray()
                    }
                if (bytes.isEmpty() || bytes.size > MAX_DOWNLOAD_BYTES) return null

                val boundsOptions =
                    BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOptions)
                if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) return null

                val decodeOptions =
                    BitmapFactory.Options().apply {
                        inSampleSize =
                            calculateInSampleSize(
                                boundsOptions.outWidth,
                                boundsOptions.outHeight,
                                TARGET_WIDTH,
                                TARGET_HEIGHT,
                            )
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
                    ?: return null

                val finalBitmap =
                    if (decoded.width > TARGET_WIDTH || decoded.height > TARGET_HEIGHT) {
                        val scale =
                            min(
                                TARGET_WIDTH.toFloat() / decoded.width.toFloat(),
                                TARGET_HEIGHT.toFloat() / decoded.height.toFloat(),
                            )
                        val outW = (decoded.width * scale).toInt().coerceAtLeast(1)
                        val outH = (decoded.height * scale).toInt().coerceAtLeast(1)
                        scaled = Bitmap.createScaledBitmap(decoded, outW, outH, true)
                        scaled
                    } else {
                        decoded
                    }

                FileOutputStream(tempFile).use { fos ->
                    if (!finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)) {
                        return null
                    }
                    fos.flush()
                }

                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                }

                return buildContentUri(context, fileName)
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Failed to cache poster for $fileName: ${e.message}")
                }
                return null
            } finally {
                tempFile.delete()
                if (scaled != null && scaled !== decoded) {
                    scaled.recycle()
                }
                decoded?.recycle()
            }
        }

        private fun calculateInSampleSize(
            rawWidth: Int,
            rawHeight: Int,
            reqWidth: Int,
            reqHeight: Int,
        ): Int {
            var inSampleSize = 1
            if (rawHeight > reqHeight || rawWidth > reqWidth) {
                val halfHeight = rawHeight / 2
                val halfWidth = rawWidth / 2
                while ((halfHeight / inSampleSize) >= reqHeight &&
                    (halfWidth / inSampleSize) >= reqWidth
                ) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize
        }

        fun pruneCache(
            context: Context,
            activeFileNames: Set<String>? = null,
            maxBytes: Long = DEFAULT_MAX_CACHE_BYTES,
            maxFiles: Int = DEFAULT_MAX_CACHE_FILES,
        ) {
            try {
                cleanupLegacyFilesDir(context)
                val dir = File(context.cacheDir, POSTERS_DIR)
                if (!dir.exists() || !dir.isDirectory) return

                val allFiles = dir.listFiles()?.toList().orEmpty()
                val kept = mutableListOf<File>()
                for (file in allFiles) {
                    if (!file.isFile) continue
                    if (file.name.endsWith(".tmp")) {
                        file.delete()
                        continue
                    }
                    if (activeFileNames != null && file.name !in activeFileNames) {
                        file.delete()
                        continue
                    }
                    kept.add(file)
                }

                if (kept.size <= maxFiles && kept.sumOf { it.length() } <= maxBytes) {
                    return
                }

                var totalBytes = kept.sumOf { it.length() }
                var remainingCount = kept.size
                val sortedOldestFirst = kept.sortedBy { it.lastModified() }
                for (file in sortedOldestFirst) {
                    if (remainingCount <= maxFiles && totalBytes <= maxBytes) break
                    val len = file.length()
                    if (file.delete()) {
                        totalBytes -= len
                        remainingCount--
                    }
                }
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Failed to prune poster cache: ${e.message}")
                }
            }
        }

        fun clearCache(context: Context) {
            try {
                val cacheDir = File(context.cacheDir, POSTERS_DIR)
                if (cacheDir.exists()) {
                    cacheDir.deleteRecursively()
                }
                cleanupLegacyFilesDir(context)
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Failed to clear poster cache: ${e.message}")
                }
            }
        }
    }
}
