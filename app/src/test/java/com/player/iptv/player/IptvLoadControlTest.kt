package com.player.iptv.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(UnstableApi::class)
class IptvLoadControlTest {
    @Test
    fun vodLoadControl_configuresTwentySecondBackBuffer() {
        val vodLoadControl = IptvLoadControl.createVodLoadControl()
        assertEquals(20_000_000L, vodLoadControl.getBackBufferDurationUs(PlayerId.UNSET))
    }

    @Test
    fun liveLoadControl_disablesBackBufferForLowLatencyZapping() {
        val liveLoadControl = IptvLoadControl.createLiveLoadControl()
        assertEquals(0L, liveLoadControl.getBackBufferDurationUs(PlayerId.UNSET))
    }
}
