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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Read-only ContentProvider that serves cached JPEG posters from filesDir/tv_posters
 * for Android TV Home Screen Channels & Watch Next when IPTV providers serve HTTP poster URLs.
 */
class PosterProxyProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? {
        val fileName = uri.lastPathSegment ?: return null
        return if (isSafeFileName(fileName)) "image/jpeg" else null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("PosterProxyProvider is read-only")
        }
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val fileName = uri.lastPathSegment
            ?: throw FileNotFoundException("Missing poster filename")

        if (!isSafeFileName(fileName)) {
            throw SecurityException("Invalid poster filename")
        }

        val postersDir = File(ctx.filesDir, POSTERS_DIR)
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
        private const val POSTERS_DIR = "tv_posters"
        private const val TARGET_WIDTH = 300
        private const val TARGET_HEIGHT = 450
        private const val JPEG_QUALITY = 82
        private const val MAX_DOWNLOAD_BYTES = 8 * 1024 * 1024 // 8 MB safety cap

        private val SAFE_FILENAME_REGEX = Regex("^[a-zA-Z0-9._-]+$")

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        internal fun isSafeFileName(fileName: String): Boolean {
            return fileName.isNotEmpty() &&
                !fileName.contains("..") &&
                SAFE_FILENAME_REGEX.matches(fileName)
        }

        fun buildContentUri(context: Context, fileName: String): Uri {
            return Uri.parse("content://${context.packageName}.tvposters/$fileName")
        }

        /**
         * Returns an HTTPS URI directly, or downloads and downscales an HTTP poster into
         * filesDir/tv_posters/{streamId}.jpg and returns its content:// URI.
         */
        fun cachePosterIfHttp(context: Context, streamId: Int, url: String?): Uri? {
            val trimmed = url?.trim().orEmpty()
            if (trimmed.isEmpty() || streamId <= 0) return null

            if (trimmed.startsWith("https://", ignoreCase = true)) {
                return Uri.parse(trimmed)
            }
            if (!trimmed.startsWith("http://", ignoreCase = true)) {
                return null
            }

            val fileName = "${streamId}.jpg"
            val dir = File(context.filesDir, POSTERS_DIR)
            if (!dir.exists() && !dir.mkdirs()) {
                return null
            }

            val targetFile = File(dir, fileName)
            if (targetFile.exists() && targetFile.length() > 0L) {
                return buildContentUri(context, fileName)
            }

            return downloadAndCache(context, trimmed, dir, targetFile, fileName)
        }

        private fun downloadAndCache(
            context: Context,
            url: String,
            dir: File,
            targetFile: File,
            fileName: String
        ): Uri? {
            var decoded: Bitmap? = null
            var scaled: Bitmap? = null
            val tempFile = File(dir, "$fileName.tmp")
            try {
                val request = Request.Builder().url(url).get().build()
                val bytes = httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return null
                    val body = response.body ?: return null
                    val contentLength = body.contentLength()
                    if (contentLength > MAX_DOWNLOAD_BYTES) return null
                    body.bytes()
                }
                if (bytes.isEmpty() || bytes.size > MAX_DOWNLOAD_BYTES) return null

                val boundsOptions = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOptions)
                if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) return null

                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(
                        boundsOptions.outWidth,
                        boundsOptions.outHeight,
                        TARGET_WIDTH,
                        TARGET_HEIGHT
                    )
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
                    ?: return null

                val finalBitmap = if (decoded.width > TARGET_WIDTH || decoded.height > TARGET_HEIGHT) {
                    val scale = min(
                        TARGET_WIDTH.toFloat() / decoded.width.toFloat(),
                        TARGET_HEIGHT.toFloat() / decoded.height.toFloat()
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
                    tempFile.delete()
                }

                return buildContentUri(context, fileName)
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Failed to cache poster for $fileName: ${e.message}")
                }
                tempFile.delete()
                return null
            } finally {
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
            reqHeight: Int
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

        fun clearCache(context: Context) {
            try {
                val dir = File(context.filesDir, POSTERS_DIR)
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles()?.forEach { it.delete() }
                }
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Failed to clear poster cache: ${e.message}")
                }
            }
        }
    }
}
