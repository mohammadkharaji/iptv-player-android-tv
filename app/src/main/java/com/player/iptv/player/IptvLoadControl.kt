package com.player.iptv.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

@OptIn(UnstableApi::class)
object IptvLoadControl {
    /**
     * Builds a tuned LoadControl for low-latency channel zapping on Live TV.
     * Starts playback as soon as 800ms of audio/video is buffered.
     */
    fun createLiveLoadControl(): LoadControl =
        DefaultLoadControl
            .Builder()
            .setAllocator(DefaultAllocator(true, 64 * 1024))
            .setBufferDurationsMs(
                // minBufferMs =
                15_000,
                // maxBufferMs =
                30_000,
                // bufferForPlaybackMs =
                800,
                // bufferForPlaybackAfterRebufferMs =
                2_000,
            ).setBackBuffer(0, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

    /**
     * Builds a LoadControl for VOD (Movies & Series) with deeper buffer for smooth playback.
     */
    fun createVodLoadControl(): LoadControl =
        DefaultLoadControl
            .Builder()
            .setAllocator(DefaultAllocator(true, 64 * 1024))
            .setBufferDurationsMs(
                // minBufferMs =
                30_000,
                // maxBufferMs =
                60_000,
                // bufferForPlaybackMs =
                2_500,
                // bufferForPlaybackAfterRebufferMs =
                5_000,
            ).setBackBuffer(20_000, false)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
}
