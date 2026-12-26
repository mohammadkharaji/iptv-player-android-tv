package com.player.iptv.util

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamUrlBuilderTest {
    @Test
    fun buildLiveUrl_preservesHttpWithPortAndSubpath_withAndWithoutTrailingSlash() {
        assertEquals(
            "http://iptv.provider.local:8080/portal/live/alice/secret123/42.ts",
            StreamUrlBuilder.buildLiveUrl(
                baseUrl = "http://iptv.provider.local:8080/portal",
                username = "alice",
                password = "secret123",
                streamId = 42,
            ),
        )
        assertEquals(
            "http://iptv.provider.local:8080/portal/live/alice/secret123/42.m3u8",
            StreamUrlBuilder.buildLiveUrl(
                baseUrl = "http://iptv.provider.local:8080/portal/",
                username = "alice",
                password = "secret123",
                streamId = 42,
                extension = "m3u8",
            ),
        )
    }

    @Test
    fun buildVodAndSeriesUrls_preserveHttpsAndHttpVerbatim() {
        assertEquals(
            "https://cdn.example.com/movie/user1/pass1/999.mkv",
            StreamUrlBuilder.buildVodUrl(
                baseUrl = "https://cdn.example.com",
                username = "user1",
                password = "pass1",
                streamId = 999,
                extension = "mkv",
            ),
        )
        assertEquals(
            "http://192.168.1.50:25461/series/user1/pass1/777.mp4",
            StreamUrlBuilder.buildSeriesUrl(
                baseUrl = "http://192.168.1.50:25461/",
                username = "user1",
                password = "pass1",
                streamId = 777,
            ),
        )
    }

    @Test
    fun buildStreamUrl_trimsInputsAndLeadingSlashOrDot() {
        assertEquals(
            "http://host.local/live/u/p/15.ts",
            StreamUrlBuilder.buildStreamUrl(
                baseUrl = " http://host.local ",
                streamKind = "/live/",
                username = " u ",
                password = " p ",
                streamId = 15,
                extension = ".ts",
            ),
        )
    }

    @Test
    fun resolvePreferredLiveExtension_handlesAllowedOutputFormatsEdgeCases() {
        assertEquals("ts", StreamUrlBuilder.resolvePreferredLiveExtension(null))
        assertEquals("ts", StreamUrlBuilder.resolvePreferredLiveExtension(emptyList()))
        assertEquals("m3u8", StreamUrlBuilder.resolvePreferredLiveExtension(listOf("m3u8")))
        assertEquals("ts", StreamUrlBuilder.resolvePreferredLiveExtension(listOf("m3u8", "ts")))
        assertEquals("m3u8", StreamUrlBuilder.resolvePreferredLiveExtension(listOf(" M3U8 ")))
        assertEquals("ts", StreamUrlBuilder.resolvePreferredLiveExtension(listOf("rtmp")))
    }

    @Test
    fun buildStreamUrl_encodesSpecialCharactersInCredentials() {
        assertEquals(
            "http://iptv.local:8080/live/user%20name/p%40ss%23word%3F1%2F2/99.ts",
            StreamUrlBuilder.buildLiveUrl(
                baseUrl = "http://iptv.local:8080",
                username = "user name",
                password = "p@ss#word?1/2",
                streamId = 99,
            ),
        )
    }
}
