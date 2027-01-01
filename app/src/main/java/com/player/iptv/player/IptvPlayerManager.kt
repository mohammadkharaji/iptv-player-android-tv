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
import com.player.iptv.core.logging.AppLogger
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
        private var stallWatchdogJob: Job? = null
        private var pendingStartPositionMs: Long = 0L
        private var lastVideoAspectRatio: Float = 0f
        private var boundPlayerView: WeakReference<PlayerView>? = null
        private var knownContentLength: Long = -1L
        private var warnedNoRangeSupport: Boolean = false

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

            // 1. Renderers factory preferring hardware decoders, with extension fallback for AC3/EAC3/DTS
            val renderersFactory =
                DefaultRenderersFactory(context).apply {
                    setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                    setEnableDecoderFallback(true)
                }

            // 2. Custom OkHttp DataSource with IPTV-friendly User-Agent and redirects (preserving http:// cleartext)
            val appContainer = (context.applicationContext as? IptvApplication)?.container
            val baseOkHttpClient =
                okHttpClientOverride ?: if (isLiveStream) {
                    appContainer?.liveStreamOkHttpClient ?: ApiClient.getLiveStreamClient()
                } else {
                    appContainer?.vodStreamOkHttpClient ?: ApiClient.getClient()
                }
            val okHttpClient =
                if (!isLiveStream) {
                    baseOkHttpClient
                        .newBuilder()
                        .addNetworkInterceptor { chain ->
                            val originalReq = chain.request()
                            val rawRange = originalReq.header("Range").orEmpty()
                            val rewrittenReq =
                                if (knownContentLength > 0L && openRangeRegex.matches(rawRange)) {
                                    val startStr = rawRange.removePrefix("bytes=").removeSuffix("-")
                                    val end = knownContentLength - 1L
                                    originalReq
                                        .newBuilder()
                                        .header("Range", "bytes=$startStr-$end")
                                        .build()
                                } else {
                                    originalReq
                                }
                            val sentRange = rewrittenReq.header("Range").orEmpty()
                            val isMidStreamRange = sentRange.startsWith("bytes=") && !sentRange.startsWith("bytes=0-")
                            var res = chain.proceed(rewrittenReq)
                            var contentLen = res.header("Content-Length")?.toLongOrNull() ?: -1L
                            if (contentLen > 0L && knownContentLength <= 0L) {
                                knownContentLength = contentLen
                            }
                            var contentRange = res.header("Content-Range").orEmpty()
                            // Some Xtream/nginx backends intermittently return 200 (byte 0) for Range behind 302.
                            // Retry the exact Range request briefly after closing the bad 200 body.
                            var rangeAttempt = 0
                            while (rangeAttempt < MAX_RANGE_RETRY_ATTEMPTS &&
                                isIgnoredRangeResponse(res.code, sentRange, contentRange)
                            ) {
                                rangeAttempt++
                                AppLogger.w(
                                    "Http",
                                    "Retry Range ($rangeAttempt/$MAX_RANGE_RETRY_ATTEMPTS) " +
                                        "host=${rewrittenReq.url.host} reqRange=$sentRange got=200",
                                )
                                res.close()
                                Thread.sleep(RANGE_RETRY_DELAY_MS)
                                res = chain.proceed(rewrittenReq)
                                contentRange = res.header("Content-Range").orEmpty()
                            }
                            contentLen = res.header("Content-Length")?.toLongOrNull() ?: -1L
                            if (contentLen > 0L && knownContentLength <= 0L) {
                                knownContentLength = contentLen
                            }
                            val acceptRanges = res.header("Accept-Ranges").orEmpty()
                            AppLogger.i(
                                "Http",
                                "code=${res.code} host=${rewrittenReq.url.host} reqRange=$sentRange " +
                                    "acceptRanges=$acceptRanges " +
                                    "contentRange=$contentRange " +
                                    "len=${res.header("Content-Length").orEmpty()}",
                            )
                            if (isMidStreamRange &&
                                !warnedNoRangeSupport &&
                                isIgnoredRangeResponse(res.code, sentRange, contentRange)
                            ) {
                                warnedNoRangeSupport = true
                                AppLogger.w(
                                    "Http",
                                    "Server ignored Range header ($sentRange) after $rangeAttempt retries",
                                )
                                scope.launch {
                                    listener?.onError(
                                        context.getString(R.string.player_server_no_seek_support),
                                        true,
                                    )
                                }
                            }
                            res
                        }.build()
                } else {
                    baseOkHttpClient
                }
            val httpDataSourceFactory =
                OkHttpDataSource
                    .Factory(okHttpClient)
                    .setUserAgent(AppConstants.PLAYER_USER_AGENT)
                    .setDefaultRequestProperties(mapOf("Accept-Encoding" to "identity"))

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
            cancelStallWatchdog()
            if (currentUrl != url) {
                retryCount = 0
                lastVideoAspectRatio = 0f
                knownContentLength = -1L
                warnedNoRangeSupport = false
            }
            currentUrl = url
            currentTitle = title
            pendingStartPositionMs = startPositionMs.coerceAtLeast(0L)
            AppLogger.i(
                "Player",
                "playStream live=$isLiveStream startMs=$pendingStartPositionMs title=${title.orEmpty()} url=$url",
            )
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
            cancelStallWatchdog()
            player?.pause()
        }

        fun stop() {
            retryJob?.cancel()
            retryJob = null
            cancelStallWatchdog()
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
            cancelStallWatchdog()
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
                        cancelStallWatchdog()
                    } else if (playbackState == Player.STATE_BUFFERING && player?.playWhenReady == true) {
                        startStallWatchdog()
                    } else if (playbackState == Player.STATE_ENDED) {
                        cancelStallWatchdog()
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
                    if (isPlaying) {
                        cancelStallWatchdog()
                    }
                    listener?.onPlaybackStateChanged(effectiveIsPlaying(state, isPlaying), isBuffering)
                }

                override fun onPlayWhenReadyChanged(
                    playWhenReady: Boolean,
                    reason: Int,
                ) {
                    val state = player?.playbackState ?: Player.STATE_IDLE
                    val isBuffering = state == Player.STATE_BUFFERING
                    if (playWhenReady && isBuffering) {
                        startStallWatchdog()
                    } else {
                        cancelStallWatchdog()
                    }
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
                    if (w > 0 && h > 0) {
                        AppLogger.i("Player", "videoSize=${w}x$h badge=$badge live=$isLiveStream")
                    }
                    listener?.onVideoSizeChanged(w, h, badge)
                }

                override fun onPlayerError(error: PlaybackException) {
                    val httpCode = extractHttpResponseCode(error)
                    AppLogger.e(
                        "Player",
                        "onPlayerError live=$isLiveStream http=$httpCode retry=$retryCount/$maxRetries " +
                            "code=${error.errorCodeName}",
                        error,
                    )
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

        private fun startStallWatchdog() {
            if (stallWatchdogJob?.isActive == true || currentUrl == null || warnedNoRangeSupport) return
            val initialBufferedMs = player?.bufferedPosition ?: 0L
            val initialPosMs = player?.currentPosition ?: 0L
            val timeoutMs = if (isLiveStream) LIVE_BUFFER_STALL_TIMEOUT_MS else VOD_BUFFER_STALL_TIMEOUT_MS
            stallWatchdogJob =
                scope.launch {
                    delay(timeoutMs)
                    val exo = player ?: return@launch
                    if (warnedNoRangeSupport) return@launch
                    if (exo.playbackState != Player.STATE_BUFFERING || !exo.playWhenReady) return@launch
                    // Do not abort an active seek/download that is making forward progress.
                    if (exo.bufferedPosition > initialBufferedMs + 500L || exo.currentPosition > initialPosMs + 500L) {
                        stallWatchdogJob = null
                        startStallWatchdog()
                        return@launch
                    }
                    val resumePos =
                        if (!isLiveStream) {
                            exo.currentPosition.coerceAtLeast(0L).let { if (it > 0L) it else pendingStartPositionMs }
                        } else {
                            0L
                        }
                    if (!shouldRetryOnError(retryCount, maxRetries, currentUrl != null, null)) {
                        AppLogger.w("Player", "Buffering stall persisted after max retries pos=$resumePos")
                        return@launch
                    }
                    retryCount++
                    AppLogger.w(
                        "Player",
                        "Buffering stall >${timeoutMs}ms; reconnecting " +
                            "live=$isLiveStream pos=$resumePos buffered=${exo.bufferedPosition} " +
                            "attempt=$retryCount/$maxRetries",
                    )
                    if (!isLiveStream) {
                        pendingStartPositionMs = resumePos
                    }
                    currentUrl?.let { startStreamInternal(it, resumePos) }
                }
        }

        private fun cancelStallWatchdog() {
            stallWatchdogJob?.cancel()
            stallWatchdogJob = null
        }

        internal enum class ToggleAction {
            PLAY,
            PAUSE,
            REPLAY_FROM_START,
        }

        companion object {
            const val LIVE_BUFFER_STALL_TIMEOUT_MS = 20_000L
            const val VOD_BUFFER_STALL_TIMEOUT_MS = 60_000L
            private const val MAX_RANGE_RETRY_ATTEMPTS = 2
            private const val RANGE_RETRY_DELAY_MS = 250L
            private val openRangeRegex = Regex("""^bytes=\d+-$""")

            internal fun isIgnoredRangeResponse(
                httpCode: Int,
                sentRange: String,
                contentRange: String,
            ): Boolean =
                httpCode == 200 &&
                    sentRange.startsWith("bytes=") &&
                    !sentRange.startsWith("bytes=0-") &&
                    contentRange.startsWith("bytes 0-")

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
