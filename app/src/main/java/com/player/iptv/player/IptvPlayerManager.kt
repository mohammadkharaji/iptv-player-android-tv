package com.player.iptv.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.PlayerView
import com.player.iptv.data.api.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@UnstableApi
class IptvPlayerManager(
    private val context: Context,
    private val isLiveStream: Boolean = true
) {

    interface PlaybackListener {
        fun onPlaybackStateChanged(isPlaying: Boolean, isBuffering: Boolean)
        fun onVideoSizeChanged(width: Int, height: Int, resolutionBadge: String)
        fun onError(errorMessage: String, isRetrying: Boolean)
        fun onPositionDiscontinuity(currentPositionMs: Long, durationMs: Long)
        fun onPlaybackEnded() {}
    }

    var listener: PlaybackListener? = null
    var player: ExoPlayer? = null
        private set

    private var currentUrl: String? = null
    private var currentAspectRatioMode: AspectRatioMode = AspectRatioMode.FIT
    private var retryCount = 0
    private val maxRetries = 8
    private var scope = CoroutineScope(Dispatchers.Main + Job())

    fun initializePlayer(playerView: PlayerView) {
        if (player != null) return
        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.Main + Job())
        }

        // 1. Renderers factory with software extension fallback for codecs (AC3, EAC3, DTS)
        val renderersFactory = DefaultRenderersFactory(context).apply {
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            setEnableDecoderFallback(true)
        }

        // 2. Custom OkHttp DataSource with IPTV-friendly User-Agent and redirects
        val httpDataSourceFactory = OkHttpDataSource.Factory(ApiClient.getClient())
            .setUserAgent("IPTVSmartersPlayer/3.0.0 (Linux; Android TV)")

        val extractorsFactory = DefaultExtractorsFactory().apply {
            setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
            )
        }

        val mediaSourceFactory = DefaultMediaSourceFactory(context, extractorsFactory)
            .setDataSourceFactory(httpDataSourceFactory)

        // 3. Select load control
        val loadControl = if (isLiveStream) {
            IptvLoadControl.createLiveLoadControl()
        } else {
            IptvLoadControl.createVodLoadControl()
        }

        // 4. Audio attributes for TV speaker / HDMI pass-through
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        player = ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().apply {
                playWhenReady = true
                addListener(playerEventListener)
            }

        playerView.player = player
        applyAspectRatio(playerView, currentAspectRatioMode)
    }

    fun playStream(url: String, startPositionMs: Long = 0L) {
        if (currentUrl != url) {
            retryCount = 0
        }
        currentUrl = url
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(url))
            .build()

        player?.apply {
            stop()
            if (startPositionMs > 0L) {
                setMediaItem(mediaItem, startPositionMs)
            } else {
                setMediaItem(mediaItem)
            }
            prepare()
            play()
        }
    }

    fun pause() {
        player?.pause()
    }

    fun stop() {
        player?.stop()
    }

    fun togglePlayPause() {
        player?.let {
            if (it.isPlaying) it.pause() else it.play()
        }
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs)
    }

    fun seekForward(deltaMs: Long = 10_000) {
        player?.let {
            val target = (it.currentPosition + deltaMs).coerceAtMost(it.duration)
            it.seekTo(target)
        }
    }

    fun seekBackward(deltaMs: Long = 10_000) {
        player?.let {
            val target = (it.currentPosition - deltaMs).coerceAtLeast(0)
            it.seekTo(target)
        }
    }

    fun toggleAspectRatio(playerView: PlayerView): AspectRatioMode {
        currentAspectRatioMode = currentAspectRatioMode.next()
        applyAspectRatio(playerView, currentAspectRatioMode)
        return currentAspectRatioMode
    }

    private fun applyAspectRatio(playerView: PlayerView, mode: AspectRatioMode) {
        playerView.resizeMode = mode.resizeMode
    }

    fun release() {
        scope.cancel()
        player?.apply {
            removeListener(playerEventListener)
            stop()
            release()
        }
        player = null
    }

    private val playerEventListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val isBuffering = playbackState == Player.STATE_BUFFERING
            val isPlaying = player?.isPlaying ?: false
            listener?.onPlaybackStateChanged(isPlaying, isBuffering)

            if (playbackState == Player.STATE_READY) {
                retryCount = 0
            } else if (playbackState == Player.STATE_ENDED) {
                if (isLiveStream) {
                    // Live .ts streams can hit TCP EOF after ~20m; auto-reconnect seamlessly
                    if (retryCount < maxRetries && currentUrl != null) {
                        retryCount++
                        scope.launch {
                            delay(1000)
                            currentUrl?.let { playStream(it) }
                        }
                    }
                } else {
                    listener?.onPlaybackEnded()
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val isBuffering = player?.playbackState == Player.STATE_BUFFERING
            listener?.onPlaybackStateChanged(isPlaying, isBuffering)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            val w = videoSize.width
            val h = videoSize.height
            val badge = when {
                h >= 2160 || w >= 3840 -> "4K UHD"
                h >= 1080 || w >= 1920 -> "FHD 1080p"
                h >= 720 || w >= 1280 -> "HD 720p"
                h > 0 -> "SD ${h}p"
                else -> ""
            }
            listener?.onVideoSizeChanged(w, h, badge)
        }

        override fun onPlayerError(error: PlaybackException) {
            val errorText = error.message ?: "خطا در پخش استریم"
            if (retryCount < maxRetries && currentUrl != null) {
                retryCount++
                val delayMs = if (isLiveStream) (retryCount * 2500L).coerceAtMost(10_000L) else 2000L
                listener?.onError("در حال اتصال مجدد ($retryCount از $maxRetries)...", true)
                scope.launch {
                    delay(delayMs)
                    currentUrl?.let { playStream(it) }
                }
            } else {
                listener?.onError("پخش شبکه متوقف شد: $errorText", false)
            }
        }
    }
}
