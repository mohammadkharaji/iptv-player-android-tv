package com.player.iptv.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.api.ApiClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.lang.ref.WeakReference

@UnstableApi
class IptvPlayerManager
    @JvmOverloads
    constructor(
        private val context: Context,
        private val isLiveStream: Boolean = true,
        private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
        private val okHttpClientOverride: OkHttpClient? = null,
        private val enableMediaSession: Boolean = false,
    ) {
        interface PlaybackListener {
            fun onPlaybackStateChanged(
                isPlaying: Boolean,
                isBuffering: Boolean,
            )

            fun onVideoSizeChanged(
                width: Int,
                height: Int,
                resolutionBadge: String,
            )

            fun onError(
                errorMessage: String,
                isRetrying: Boolean,
            )

            fun onTracksChanged(tracks: Tracks) {}

            fun onPlaybackEnded() {}
        }

        var listener: PlaybackListener? = null
        var player: ExoPlayer? = null
            private set
        var mediaSession: MediaSession? = null
            private set

        private var currentUrl: String? = null
        private var currentTitle: String? = null
        private var currentAspectRatioMode: AspectRatioMode = AspectRatioMode.FIT
        private var retryCount = 0
        private val maxRetries = 8
        private var scope = CoroutineScope(mainDispatcher + Job())
        private var retryJob: Job? = null
        private var pendingStartPositionMs: Long = 0L
        private var lastVideoAspectRatio: Float = 0f
        private var boundPlayerView: WeakReference<PlayerView>? = null

        fun initializePlayer(playerView: PlayerView) {
            boundPlayerView = WeakReference(playerView)
            player?.let { existing ->
                playerView.player = existing
                applyAspectRatio(playerView, currentAspectRatioMode)
                return
            }
            if (!scope.isActive) {
                scope = CoroutineScope(mainDispatcher + Job())
            }

            // 1. Renderers factory with software extension fallback for codecs (AC3, EAC3, DTS)
            val renderersFactory =
                DefaultRenderersFactory(context).apply {
                    setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    setEnableDecoderFallback(true)
                }

            // 2. Custom OkHttp DataSource with IPTV-friendly User-Agent and redirects (preserving http:// cleartext)
            val appContainer = (context.applicationContext as? IptvApplication)?.container
            val okHttpClient =
                okHttpClientOverride ?: if (isLiveStream) {
                    appContainer?.liveStreamOkHttpClient ?: ApiClient.getLiveStreamClient()
                } else {
                    appContainer?.vodStreamOkHttpClient ?: ApiClient.getClient()
                }
            val httpDataSourceFactory =
                OkHttpDataSource
                    .Factory(okHttpClient)
                    .setUserAgent(AppConstants.PLAYER_USER_AGENT)

            val extractorsFactory =
                DefaultExtractorsFactory().apply {
                    setTsExtractorFlags(
                        DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
                    )
                }

            val mediaSourceFactory =
                DefaultMediaSourceFactory(context, extractorsFactory)
                    .setDataSourceFactory(httpDataSourceFactory)

            // 3. Select load control
            val loadControl =
                if (isLiveStream) {
                    IptvLoadControl.createLiveLoadControl()
                } else {
                    IptvLoadControl.createVodLoadControl()
                }

            // 4. Audio attributes for TV speaker / HDMI pass-through
            val audioAttributes =
                AudioAttributes
                    .Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build()

            val exo =
                ExoPlayer
                    .Builder(context, renderersFactory)
                    .setMediaSourceFactory(mediaSourceFactory)
                    .setLoadControl(loadControl)
                    // handleAudioFocus = true
                    .setAudioAttributes(audioAttributes, true)
                    .setWakeMode(C.WAKE_MODE_NETWORK)
                    .setSeekBackIncrementMs(10_000)
                    .setSeekForwardIncrementMs(10_000)
                    .build()
                    .apply {
                        playWhenReady = true
                        addListener(playerEventListener)
                    }
            player = exo

            if (enableMediaSession) {
                mediaSession?.release()
                mediaSession =
                    MediaSession
                        .Builder(context, exo)
                        .setId("iptv_player_${System.identityHashCode(this)}")
                        .build()
            }

            playerView.player = exo
            applyAspectRatio(playerView, currentAspectRatioMode)
        }

        @JvmOverloads
        fun playStream(
            url: String,
            startPositionMs: Long = 0L,
            title: String? = null,
        ) {
            retryJob?.cancel()
            retryJob = null
            if (currentUrl != url) {
                retryCount = 0
                lastVideoAspectRatio = 0f
            }
            currentUrl = url
            currentTitle = title
            pendingStartPositionMs = startPositionMs.coerceAtLeast(0L)
            startStreamInternal(url, pendingStartPositionMs, title)
        }

        private fun startStreamInternal(
            url: String,
            startPositionMs: Long,
            title: String? = currentTitle,
        ) {
            val mediaItemBuilder =
                MediaItem
                    .Builder()
                    .setUri(Uri.parse(url))
            if (!title.isNullOrBlank()) {
                mediaItemBuilder.setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setTitle(title)
                        .build(),
                )
            }
            val mediaItem = mediaItemBuilder.build()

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

        fun play() {
            retryJob?.cancel()
            retryJob = null
            player?.let {
                if (it.playbackState == Player.STATE_ENDED) {
                    it.seekTo(0)
                }
                it.play()
            }
        }

        fun pause() {
            retryJob?.cancel()
            retryJob = null
            player?.pause()
        }

        fun stop() {
            retryJob?.cancel()
            retryJob = null
            player?.stop()
        }

        fun isPlaying(): Boolean = player?.isPlaying == true

        fun isPlayWhenReady(): Boolean = player?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED } == true

        fun togglePlayPause(): Boolean {
            val exo = player ?: return false
            return when (resolveToggleAction(exo.playbackState, exo.isPlaying, exo.playWhenReady)) {
                ToggleAction.REPLAY_FROM_START -> {
                    retryJob?.cancel()
                    retryJob = null
                    exo.seekTo(0)
                    exo.play()
                    true
                }
                ToggleAction.PAUSE -> {
                    pause()
                    false
                }
                ToggleAction.PLAY -> {
                    retryJob?.cancel()
                    retryJob = null
                    exo.play()
                    true
                }
            }
        }

        fun seekTo(positionMs: Long) {
            player?.seekTo(positionMs)
        }

        fun seekForward(deltaMs: Long = 10_000) {
            player?.let {
                it.seekTo(computeSeekForwardTarget(it.currentPosition, it.duration, deltaMs))
            }
        }

        fun seekBackward(deltaMs: Long = 10_000) {
            player?.let {
                it.seekTo(computeSeekBackwardTarget(it.currentPosition, deltaMs))
            }
        }

        fun toggleAspectRatio(playerView: PlayerView): AspectRatioMode {
            currentAspectRatioMode = currentAspectRatioMode.next()
            applyAspectRatio(playerView, currentAspectRatioMode)
            return currentAspectRatioMode
        }

        private fun applyAspectRatio(
            playerView: PlayerView,
            mode: AspectRatioMode,
        ) {
            playerView.resizeMode = mode.resizeMode
            val contentFrame =
                playerView.findViewById<AspectRatioFrameLayout>(
                    androidx.media3.ui.R.id.exo_content_frame,
                )
            val targetRatio = mode.forcedAspectRatio ?: lastVideoAspectRatio
            contentFrame?.setAspectRatio(targetRatio)
        }

        fun release() {
            retryJob?.cancel()
            retryJob = null
            boundPlayerView?.get()?.player = null
            boundPlayerView?.clear()
            boundPlayerView = null
            scope.cancel()
            mediaSession?.release()
            mediaSession = null
            player?.apply {
                removeListener(playerEventListener)
                stop()
                release()
            }
            player = null
        }

        internal val playerEventListenerForTest: Player.Listener
            get() = playerEventListener

        internal fun setStreamStateForTest(
            url: String?,
            startPositionMs: Long = 0L,
        ) {
            currentUrl = url
            pendingStartPositionMs = startPositionMs
            retryCount = 0
        }

        internal fun getPendingRetryJobForTest(): Job? = retryJob

        internal fun getPendingStartPositionMsForTest(): Long = pendingStartPositionMs

        private val playerEventListener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    val isBuffering = playbackState == Player.STATE_BUFFERING
                    val actualPlaying = effectiveIsPlaying(playbackState, player?.isPlaying == true)
                    listener?.onPlaybackStateChanged(actualPlaying, isBuffering)

                    if (playbackState == Player.STATE_READY) {
                        retryCount = 0
                        pendingStartPositionMs = 0L
                    } else if (playbackState == Player.STATE_ENDED) {
                        if (isLiveStream) {
                            // Live .ts streams can hit TCP EOF after ~20m; auto-reconnect seamlessly
                            if (shouldRetryOnError(retryCount, maxRetries, currentUrl != null, null)) {
                                retryCount++
                                retryJob?.cancel()
                                retryJob =
                                    scope.launch {
                                        delay(1000)
                                        currentUrl?.let { startStreamInternal(it, 0L) }
                                    }
                            } else {
                                retryJob?.cancel()
                                retryJob = null
                                listener?.onError(
                                    context.getString(R.string.player_error_live_ended),
                                    false,
                                )
                            }
                        } else {
                            listener?.onPlaybackEnded()
                        }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    val state = player?.playbackState ?: Player.STATE_IDLE
                    val isBuffering = state == Player.STATE_BUFFERING
                    listener?.onPlaybackStateChanged(effectiveIsPlaying(state, isPlaying), isBuffering)
                }

                override fun onPlayWhenReadyChanged(
                    playWhenReady: Boolean,
                    reason: Int,
                ) {
                    val state = player?.playbackState ?: Player.STATE_IDLE
                    val isBuffering = state == Player.STATE_BUFFERING
                    val actualPlaying = effectiveIsPlaying(state, player?.isPlaying == true)
                    listener?.onPlaybackStateChanged(actualPlaying, isBuffering)
                }

                override fun onTracksChanged(tracks: Tracks) {
                    listener?.onTracksChanged(tracks)
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    val w = videoSize.width
                    val h = videoSize.height
                    if (w > 0 && h > 0) {
                        lastVideoAspectRatio = (w.toFloat() * videoSize.pixelWidthHeightRatio) / h.toFloat()
                        if (currentAspectRatioMode.forcedAspectRatio != null) {
                            boundPlayerView?.get()?.let { pv ->
                                pv.post { applyAspectRatio(pv, currentAspectRatioMode) }
                            }
                        }
                    }
                    val badge = resolveResolutionBadge(w, h)
                    listener?.onVideoSizeChanged(w, h, badge)
                }

                override fun onPlayerError(error: PlaybackException) {
                    val httpCode = extractHttpResponseCode(error)
                    if (isNonRetryableHttpCode(httpCode)) {
                        retryJob?.cancel()
                        retryJob = null
                        val msg =
                            when (httpCode) {
                                401 -> context.getString(R.string.player_error_http_401)
                                403 -> context.getString(R.string.player_error_http_403)
                                404 -> context.getString(R.string.player_error_http_404)
                                else -> context.getString(R.string.player_error_http_other, httpCode ?: 0)
                            }
                        listener?.onError(msg, false)
                        return
                    }

                    val errorText = error.message ?: context.getString(R.string.player_error_generic)
                    if (shouldRetryOnError(retryCount, maxRetries, currentUrl != null, httpCode)) {
                        retryCount++
                        val delayMs = computeRetryDelayMs(isLiveStream, retryCount)
                        val resumePos =
                            if (!isLiveStream) {
                                val currentPos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
                                if (currentPos > 0L) currentPos else pendingStartPositionMs
                            } else {
                                0L
                            }
                        if (!isLiveStream) {
                            pendingStartPositionMs = resumePos
                        }
                        listener?.onError(
                            context.getString(R.string.player_reconnecting, retryCount, maxRetries),
                            true,
                        )
                        retryJob?.cancel()
                        retryJob =
                            scope.launch {
                                delay(delayMs)
                                currentUrl?.let { startStreamInternal(it, resumePos) }
                            }
                    } else {
                        retryJob?.cancel()
                        retryJob = null
                        listener?.onError(
                            context.getString(R.string.player_error_stopped, errorText),
                            false,
                        )
                    }
                }
            }

        internal enum class ToggleAction {
            PLAY,
            PAUSE,
            REPLAY_FROM_START,
        }

        companion object {
            internal fun resolveToggleAction(
                playbackState: Int,
                isPlaying: Boolean,
                playWhenReady: Boolean,
            ): ToggleAction =
                when {
                    playbackState == Player.STATE_ENDED -> ToggleAction.REPLAY_FROM_START
                    isPlaying || (playWhenReady && playbackState == Player.STATE_BUFFERING) -> ToggleAction.PAUSE
                    else -> ToggleAction.PLAY
                }

            internal fun effectiveIsPlaying(
                playbackState: Int,
                exoIsPlaying: Boolean,
            ): Boolean = exoIsPlaying && playbackState == Player.STATE_READY

            internal fun computeSeekForwardTarget(
                currentPositionMs: Long,
                durationMs: Long,
                deltaMs: Long,
            ): Long {
                val raw = (currentPositionMs + deltaMs).coerceAtLeast(0L)
                return if (durationMs != C.TIME_UNSET && durationMs > 0L) {
                    raw.coerceAtMost(durationMs)
                } else {
                    raw
                }
            }

            internal fun computeSeekBackwardTarget(
                currentPositionMs: Long,
                deltaMs: Long,
            ): Long = (currentPositionMs - deltaMs).coerceAtLeast(0L)

            internal fun extractHttpResponseCode(error: Throwable?): Int? =
                generateSequence(error) { it.cause }
                    .take(10)
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()
                    ?.responseCode

            internal fun isNonRetryableHttpCode(code: Int?): Boolean = code == 401 || code == 403 || code == 404

            internal fun computeRetryDelayMs(
                isLiveStream: Boolean,
                retryAttempt: Int,
            ): Long {
                val safeAttempt = retryAttempt.coerceAtLeast(1)
                return if (isLiveStream) {
                    (safeAttempt * 2500L).coerceAtMost(10_000L)
                } else {
                    2000L
                }
            }

            internal fun shouldRetryOnError(
                retryCount: Int,
                maxRetries: Int,
                hasUrl: Boolean,
                httpCode: Int?,
            ): Boolean = hasUrl && !isNonRetryableHttpCode(httpCode) && retryCount < maxRetries

            internal fun resolveResolutionBadge(
                width: Int,
                height: Int,
            ): String =
                when {
                    height >= 2160 || width >= 3840 -> "4K UHD"
                    height >= 1080 || width >= 1920 -> "FHD 1080p"
                    height >= 720 || width >= 1280 -> "HD 720p"
                    height > 0 -> "SD ${height}p"
                    else -> ""
                }
        }
    }

internal class SeekAccelerationTracker(
    private val streakWindowMs: Long = 1_200L,
) {
    private var lastDirection: Int = 0
    private var lastSeekTimeMs: Long = Long.MIN_VALUE
    private var streakCount: Int = 0

    fun nextDeltaMs(
        direction: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val withinWindow =
            lastSeekTimeMs != Long.MIN_VALUE &&
                (nowMs - lastSeekTimeMs) in 0L..streakWindowMs
        streakCount =
            if (direction != 0 && direction == lastDirection && withinWindow) {
                streakCount + 1
            } else {
                1
            }
        lastDirection = direction
        lastSeekTimeMs = nowMs
        return deltaForStreak(streakCount)
    }

    fun reset() {
        lastDirection = 0
        lastSeekTimeMs = Long.MIN_VALUE
        streakCount = 0
    }

    companion object {
        const val STEP_1_MS = 10_000L
        const val STEP_2_MS = 30_000L
        const val STEP_3_MS = 60_000L

        internal fun deltaForStreak(streakCount: Int): Long =
            when {
                streakCount <= 2 -> STEP_1_MS
                streakCount <= 5 -> STEP_2_MS
                else -> STEP_3_MS
            }
    }
}
