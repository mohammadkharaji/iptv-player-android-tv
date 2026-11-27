package com.player.iptv.data.parser

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

data class M3uItem(
    val name: String,
    val streamUrl: String,
    val categoryName: String = "General",
    val logoUrl: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val groupTitle: String? = null,
    val isLive: Boolean = true
)

object M3UParser {

    private val TVG_ID_REGEX = """tvg-id="([^"]*)"""".toRegex(RegexOption.IGNORE_CASE)
    private val TVG_NAME_REGEX = """tvg-name="([^"]*)"""".toRegex(RegexOption.IGNORE_CASE)
    private val TVG_LOGO_REGEX = """tvg-logo="([^"]*)"""".toRegex(RegexOption.IGNORE_CASE)
    private val GROUP_TITLE_REGEX = """group-title="([^"]*)"""".toRegex(RegexOption.IGNORE_CASE)

    /**
     * Parse M3U playlist from an InputStream (supports large playlists without OutOfMemoryError).
     */
    fun parse(inputStream: InputStream): List<M3uItem> {
        val items = ArrayList<M3uItem>(1000)
        val reader = BufferedReader(InputStreamReader(inputStream))
        var line: String? = reader.readLine()

        var currentTvgId: String? = null
        var currentTvgName: String? = null
        var currentLogo: String? = null
        var currentGroup: String? = null
        var currentName: String? = null

        while (line != null) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXTINF:", ignoreCase = true)) {
                // Parse attributes
                currentTvgId = TVG_ID_REGEX.find(trimmed)?.groupValues?.get(1)
                currentTvgName = TVG_NAME_REGEX.find(trimmed)?.groupValues?.get(1)
                currentLogo = TVG_LOGO_REGEX.find(trimmed)?.groupValues?.get(1)
                currentGroup = GROUP_TITLE_REGEX.find(trimmed)?.groupValues?.get(1)

                // The channel display name is usually after the last comma
                val commaIndex = trimmed.lastIndexOf(',')
                currentName = if (commaIndex != -1 && commaIndex < trimmed.length - 1) {
                    trimmed.substring(commaIndex + 1).trim()
                } else {
                    currentTvgName ?: "Unknown Channel"
                }
            } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                // This is the stream URL
                val streamUrl = trimmed
                val name = currentName ?: (currentTvgName ?: "Stream ${items.size + 1}")
                val group = currentGroup ?: "General"

                val isLive = !streamUrl.contains("/movie/", ignoreCase = true) &&
                             !streamUrl.contains("/series/", ignoreCase = true)

                items.add(
                    M3uItem(
                        name = name,
                        streamUrl = streamUrl,
                        categoryName = group,
                        logoUrl = currentLogo,
                        tvgId = currentTvgId,
                        tvgName = currentTvgName,
                        groupTitle = group,
                        isLive = isLive
                    )
                )

                // Reset per-stream state
                currentTvgId = null
                currentTvgName = null
                currentLogo = null
                currentGroup = null
                currentName = null
            }
            line = reader.readLine()
        }
        return items
    }
}
