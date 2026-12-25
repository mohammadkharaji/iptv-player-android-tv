package com.player.iptv.data.api

import com.player.iptv.ui.login.LoginViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiClientRedactionTest {
    @Test
    fun redactSensitiveUrl_masksQueryUsernameAndPassword() {
        val raw = "--> GET http://iptv.local:8080/player_api.php?username=alice&password=secret123&action=get_live_streams"
        val redacted = ApiClient.redactSensitiveUrl(raw)

        assertEquals(
            "--> GET http://iptv.local:8080/player_api.php?username=***&password=***&action=get_live_streams",
            redacted,
        )
        assertFalse(redacted.contains("alice"))
        assertFalse(redacted.contains("secret123"))
    }

    @Test
    fun redactSensitiveUrl_masksLiveMovieAndSeriesPathCredentials() {
        val live = ApiClient.redactSensitiveUrl("GET http://192.168.1.10:8080/live/alice/secret/42.m3u8 HTTP/1.1")
        assertEquals("GET http://192.168.1.10:8080/live/***/***/42.m3u8 HTTP/1.1", live)

        val movie = ApiClient.redactSensitiveUrl("GET http://provider.net/movie/bob/pw99/1001.mp4")
        assertEquals("GET http://provider.net/movie/***/***/1001.mp4", movie)

        val series = ApiClient.redactSensitiveUrl("GET https://cdn.provider.net/SERIES/carol/p@ss/555.mkv?token=1")
        assertEquals("GET https://cdn.provider.net/SERIES/***/***/555.mkv?token=1", series)
    }

    @Test
    fun redactSensitiveUrl_preservesNonCredentialUrlsAndPorts() {
        val safeUrl = "GET http://192.168.1.50:8080/get.php?type=m3u&output=ts"
        assertEquals(safeUrl, ApiClient.redactSensitiveUrl(safeUrl))
    }

    @Test
    fun loginViewModel_isCleartextHttpInput_identifiesHttpAndSchemelessInputs() {
        assertTrue(LoginViewModel.isCleartextHttpInput("http://iptv.local:8080"))
        assertTrue(LoginViewModel.isCleartextHttpInput("HTTP://192.168.1.10:8080"))
        assertTrue(LoginViewModel.isCleartextHttpInput("iptv.local:8080"))
        assertTrue(LoginViewModel.isCleartextHttpInput("192.168.1.10"))

        assertFalse(LoginViewModel.isCleartextHttpInput(""))
        assertFalse(LoginViewModel.isCleartextHttpInput("   "))
        assertFalse(LoginViewModel.isCleartextHttpInput("https://iptv.local"))
        assertFalse(LoginViewModel.isCleartextHttpInput("HTTPS://iptv.local:8443"))
        assertFalse(LoginViewModel.isCleartextHttpInput("ftp://bad.host"))
    }
}
