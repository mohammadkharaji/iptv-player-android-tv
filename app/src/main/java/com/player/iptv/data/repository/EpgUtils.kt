package com.player.iptv.data.repository

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object EpgUtils {
    private val BASE64_REGEX = Regex("^[A-Za-z0-9+/]+={0,2}$")
    private val BASE64_LOOKUP =
        IntArray(128) { -1 }.apply {
            for (i in 'A'..'Z') this[i.code] = i - 'A'
            for (i in 'a'..'z') this[i.code] = i - 'a' + 26
            for (i in '0'..'9') this[i.code] = i - '0' + 52
            this['+'.code] = 62
            this['/'.code] = 63
        }

    fun decodeBase64IfValid(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        val compact = trimmed.replace("\r", "").replace("\n", "")
        if (compact.length < 4 || compact.length % 4 != 0 || !BASE64_REGEX.matches(compact)) {
            return trimmed
        }

        val decodedBytes = decodeBase64Bytes(compact) ?: return trimmed
        val decoded =
            try {
                Charsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(decodedBytes))
                    .toString()
            } catch (_: CharacterCodingException) {
                return trimmed
            }

        if (decoded.isEmpty()) return trimmed
        val hasControlChar = decoded.any { it.code < 0x20 && it != '\n' && it != '\r' && it != '\t' }
        if (hasControlChar) return trimmed

        val looksEncoded =
            compact.contains('=') ||
                decoded.any { it.isWhitespace() || it.code > 127 || !it.isLetterOrDigit() }
        return if (looksEncoded) decoded else trimmed
    }

    private fun decodeBase64Bytes(compact: String): ByteArray? {
        val len = compact.length
        var padding = 0
        if (compact[len - 1] == '=') padding++
        if (compact[len - 2] == '=') padding++
        val outLen = (len / 4) * 3 - padding
        if (outLen <= 0) return null

        val out = ByteArray(outLen)
        var outIdx = 0
        var i = 0
        while (i < len) {
            val c0 = compact[i].code
            val c1 = compact[i + 1].code
            val c2 = compact[i + 2].code
            val c3 = compact[i + 3].code

            val v0 = if (c0 < 128) BASE64_LOOKUP[c0] else -1
            val v1 = if (c1 < 128) BASE64_LOOKUP[c1] else -1
            if (v0 < 0 || v1 < 0) return null

            val v2 =
                if (c2 == '='.code) {
                    0
                } else if (c2 < 128) {
                    BASE64_LOOKUP[c2]
                } else {
                    -1
                }
            val v3 =
                if (c3 == '='.code) {
                    0
                } else if (c3 < 128) {
                    BASE64_LOOKUP[c3]
                } else {
                    -1
                }
            if (v2 < 0 || v3 < 0) return null

            val triple = (v0 shl 18) or (v1 shl 12) or (v2 shl 6) or v3
            out[outIdx++] = ((triple shr 16) and 0xFF).toByte()
            if (c2 != '='.code && outIdx < outLen) {
                out[outIdx++] = ((triple shr 8) and 0xFF).toByte()
            }
            if (c3 != '='.code && outIdx < outLen) {
                out[outIdx++] = (triple and 0xFF).toByte()
            }
            i += 4
        }
        return out
    }

    fun normalizeEpochSeconds(
        timestamp: Long,
        dateTimeStr: String?,
    ): Long {
        if (timestamp > 10_000_000_000L) return timestamp / 1000L
        if (timestamp > 0L) return timestamp
        val raw = dateTimeStr?.trim().orEmpty()
        if (raw.isEmpty()) return 0L
        return try {
            val parser =
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
            (parser.parse(raw)?.time ?: 0L) / 1000L
        } catch (_: Exception) {
            0L
        }
    }

    fun formatLocalTime(
        epochSeconds: Long,
        fallback: String? = null,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String? {
        if (epochSeconds <= 0L) return fallback
        val formatter =
            SimpleDateFormat("HH:mm", Locale.US).apply {
                this.timeZone = timeZone
            }
        return formatter.format(Date(epochSeconds * 1000L))
    }
}
