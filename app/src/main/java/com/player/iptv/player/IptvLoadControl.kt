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
     * Builds a LoadControl for VOD (Movies & Series) tuned for 1-2 GB RAM Android TV devices:
     * caps buffer at 24 MB to curb GC pressure and resumes playback after 2.5s on rebuffer.
     */
    fun createVodLoadControl(): LoadControl =
        DefaultLoadControl
            .Builder()
            .setAllocator(DefaultAllocator(true, 64 * 1024))
            .setTargetBufferBytes(VOD_TARGET_BUFFER_BYTES)
            .setBufferDurationsMs(
                // minBufferMs =
                20_000,
                // maxBufferMs =
                45_000,
                // bufferForPlaybackMs =
                1_500,
                // bufferForPlaybackAfterRebufferMs =
                2_500,
            ).setBackBuffer(10_000, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

    const val VOD_TARGET_BUFFER_BYTES = 24 * 1024 * 1024
}
