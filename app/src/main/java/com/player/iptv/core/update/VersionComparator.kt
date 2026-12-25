package com.player.iptv.core.update

object VersionComparator {
    fun normalize(version: String): String = version.trim().removePrefix("v").removePrefix("V")

    fun parseSegments(version: String): List<Int> {
        val clean =
            normalize(version)
                .substringBefore('-')
                .substringBefore('+')
        return clean.split('.').map { it.toIntOrNull() ?: 0 }
    }

    fun isRemoteVersionNewer(
        remote: String,
        current: String,
    ): Boolean {
        val remoteParts = parseSegments(remote)
        val currentParts = parseSegments(current)
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }
}
