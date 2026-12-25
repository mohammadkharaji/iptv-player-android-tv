package com.player.iptv.data.db

import java.util.Locale

object FtsQueryHelper {
    fun toFtsPrefixQuery(rawQuery: String): String? {
        if (rawQuery.isBlank()) return null

        val sanitized =
            buildString(rawQuery.length) {
                for (ch in rawQuery) {
                    if (Character.isLetterOrDigit(ch)) {
                        append(ch)
                    } else {
                        append(' ')
                    }
                }
            }

        val tokens =
            sanitized
                .lowercase(Locale.ROOT)
                .split(' ')
                .filter { it.isNotEmpty() }

        if (tokens.isEmpty()) return null
        return tokens.joinToString(" ") { "$it*" }
    }
}
