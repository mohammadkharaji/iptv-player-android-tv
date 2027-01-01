package com.player.iptv.core.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppLoggerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sanitize_redactsCredentialsFromUrlsAndQueries() {
        val raw =
            "GET http://example.com:8080/player_api.php?username=alice&password=secret123 " +
                "stream=http://example.com:8080/series/alice/secret123/42.mp4"
        val sanitized = AppLogger.sanitize(raw)

        assertFalse(sanitized.contains("alice"))
        assertFalse(sanitized.contains("secret123"))
        assertTrue(sanitized.contains("username=***"))
        assertTrue(sanitized.contains("password=***"))
        assertTrue(sanitized.contains("/series/***/***/42.mp4"))
    }

    @Test
    fun writeReadAndClear_workWithRollingDirectory() {
        val dir = tempFolder.newFolder("logs")
        AppLogger.initWithDirectory(dir)
        AppLogger.clear()

        AppLogger.i("Test", "first line")
        AppLogger.w("Test", "second line")
        AppLogger.e("Test", "third line", IllegalStateException("boom"))

        val recent = AppLogger.readRecentLines(2)
        assertTrue(recent.contains("boom"))

        val all = AppLogger.readRecentLines(50)
        assertTrue(all.contains("first line"))
        assertTrue(all.contains("second line"))
        assertTrue(all.contains("third line"))

        AppLogger.clear()
        assertEquals("", AppLogger.readRecentLines(50))
    }
}
