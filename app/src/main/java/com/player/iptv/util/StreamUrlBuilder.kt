package com.player.iptv.util

import java.net.URLEncoder
import java.util.Locale

object StreamUrlBuilder {
    private fun encodePathSegment(segment: String): String =
        URLEncoder
            .encode(segment, "UTF-8")
            .replace("+", "%20")

    fun buildStreamUrl(
        baseUrl: String,
        streamKind: String,
        username: String,
        password: String,
        streamId: Int,
        extension: String,
    ): String {
        val trimmedBase = baseUrl.trim()
        val base = if (trimmedBase.endsWith("/")) trimmedBase else "$trimmedBase/"
        val kind = streamKind.trim().trim('/')
        val user = encodePathSegment(username.trim())
        val pass = encodePathSegment(password.trim())
        val ext = extension.trim().trimStart('.')
        return "${base}$kind/$user/$pass/$streamId.$ext"
    }

    fun buildLiveUrl(
        baseUrl: String,
        username: String,
        password: String,
        streamId: Int,
        extension: String = "ts",
    ): String = buildStreamUrl(baseUrl, "live", username, password, streamId, extension)

    fun buildVodUrl(
        baseUrl: String,
        username: String,
        password: String,
        streamId: Int,
        extension: String = "mp4",
    ): String = buildStreamUrl(baseUrl, "movie", username, password, streamId, extension)

    fun buildSeriesUrl(
        baseUrl: String,
        username: String,
        password: String,
        streamId: Int,
        extension: String = "mp4",
    ): String = buildStreamUrl(baseUrl, "series", username, password, streamId, extension)

    fun resolvePreferredLiveExtension(allowedFormats: List<String>?): String {
        if (allowedFormats.isNullOrEmpty()) return "ts"
        val normalized = allowedFormats.map { it.trim().lowercase(Locale.US) }
        return when {
            "ts" in normalized -> "ts"
            "m3u8" in normalized -> "m3u8"
            else -> "ts"
        }
    }
}
