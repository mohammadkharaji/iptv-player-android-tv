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

    private fun extractPreRelease(version: String): String? {
        val withoutBuild = normalize(version).substringBefore('+')
        val dashIdx = withoutBuild.indexOf('-')
        return if (dashIdx >= 0 && dashIdx < withoutBuild.lastIndex) {
            withoutBuild.substring(dashIdx + 1).trim().takeIf { it.isNotEmpty() }
        } else {
            null
        }
    }

    private fun comparePreRelease(
        remotePre: String?,
        currentPre: String?,
    ): Int {
        if (remotePre == currentPre) return 0
        // Per SemVer: a normal release is greater than a pre-release with same core version
        if (remotePre == null) return 1
        if (currentPre == null) return -1

        val rIds = remotePre.split('.')
        val cIds = currentPre.split('.')
        val maxLen = maxOf(rIds.size, cIds.size)
        for (i in 0 until maxLen) {
            val r = rIds.getOrNull(i) ?: return -1
            val c = cIds.getOrNull(i) ?: return 1
            if (r == c) continue
            val rNum = r.toIntOrNull()
            val cNum = c.toIntOrNull()
            return when {
                rNum != null && cNum != null -> rNum.compareTo(cNum)
                rNum != null -> -1
                cNum != null -> 1
                else -> r.compareTo(c)
            }
        }
        return 0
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
        return comparePreRelease(extractPreRelease(remote), extractPreRelease(current)) > 0
    }
}
