package com.player.iptv.player

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.data.model.UserInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLooper
import java.io.IOException

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class IptvPlayerManagerLogicTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context
            .getSharedPreferences("iptv_session_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun computeSeekForwardTarget_handlesTimeUnsetAndZeroDurationWithoutNegativeClamp() {
        assertEquals(
            15_000L,
            IptvPlayerManager.computeSeekForwardTarget(5_000L, C.TIME_UNSET, 10_000L),
        )
        assertEquals(
            10_000L,
            IptvPlayerManager.computeSeekForwardTarget(0L, 0L, 10_000L),
        )
        assertEquals(
            25_000L,
            IptvPlayerManager.computeSeekForwardTarget(20_000L, 25_000L, 10_000L),
        )
    }

    @Test
    fun computeSeekBackwardTarget_clampsToZero() {
        assertEquals(0L, IptvPlayerManager.computeSeekBackwardTarget(3_000L, 10_000L))
        assertEquals(5_000L, IptvPlayerManager.computeSeekBackwardTarget(15_000L, 10_000L))
    }

    @Test
    fun resolveToggleAction_replaysOnStateEndedEvenWhenPlayWhenReadyIsTrue() {
        assertEquals(
            IptvPlayerManager.ToggleAction.REPLAY_FROM_START,
            IptvPlayerManager.resolveToggleAction(
                playbackState = Player.STATE_ENDED,
                isPlaying = false,
                playWhenReady = true,
            ),
        )
        assertEquals(
            IptvPlayerManager.ToggleAction.PAUSE,
            IptvPlayerManager.resolveToggleAction(
                playbackState = Player.STATE_BUFFERING,
                isPlaying = false,
                playWhenReady = true,
            ),
        )
        assertEquals(
            IptvPlayerManager.ToggleAction.PAUSE,
            IptvPlayerManager.resolveToggleAction(
                playbackState = Player.STATE_READY,
                isPlaying = true,
                playWhenReady = true,
            ),
        )
        assertEquals(
            IptvPlayerManager.ToggleAction.PLAY,
            IptvPlayerManager.resolveToggleAction(
                playbackState = Player.STATE_READY,
                isPlaying = false,
                playWhenReady = false,
            ),
        )
    }

    @Test
    fun effectiveIsPlaying_isFalseDuringBufferingAndEnded() {
        assertFalse(IptvPlayerManager.effectiveIsPlaying(Player.STATE_BUFFERING, true))
        assertFalse(IptvPlayerManager.effectiveIsPlaying(Player.STATE_ENDED, true))
        assertFalse(IptvPlayerManager.effectiveIsPlaying(Player.STATE_READY, false))
        assertTrue(IptvPlayerManager.effectiveIsPlaying(Player.STATE_READY, true))
    }

    @Test
    fun extractHttpResponseCode_identifiesFailFast401_403_404_andAllows500() {
        fun wrapHttpCode(code: Int): PlaybackException {
            val httpEx =
                HttpDataSource.InvalidResponseCodeException(
                    code,
                    "HTTP $code",
                    IOException("status $code"),
                    emptyMap(),
                    DataSpec(Uri.parse("http://iptv.example.com:8080/live/u/p/1.ts")),
                    ByteArray(0),
                )
            return PlaybackException("source error", httpEx, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        }

        assertEquals(401, IptvPlayerManager.extractHttpResponseCode(wrapHttpCode(401)))
        assertTrue(IptvPlayerManager.isNonRetryableHttpCode(401))
        assertTrue(IptvPlayerManager.isNonRetryableHttpCode(403))
        assertTrue(IptvPlayerManager.isNonRetryableHttpCode(404))
        assertFalse(IptvPlayerManager.isNonRetryableHttpCode(500))
        assertFalse(IptvPlayerManager.shouldRetryOnError(0, 8, true, 403))
        assertTrue(IptvPlayerManager.shouldRetryOnError(0, 8, true, 500))
    }

    @Test
    fun computeRetryDelayMs_andResolutionBadge_behaveAsExpected() {
        assertEquals(2500L, IptvPlayerManager.computeRetryDelayMs(true, 1))
        assertEquals(5000L, IptvPlayerManager.computeRetryDelayMs(true, 2))
        assertEquals(7500L, IptvPlayerManager.computeRetryDelayMs(true, 3))
        assertEquals(10_000L, IptvPlayerManager.computeRetryDelayMs(true, 5))
        assertEquals(2000L, IptvPlayerManager.computeRetryDelayMs(false, 3))

        assertEquals("4K UHD", IptvPlayerManager.resolveResolutionBadge(3840, 2160))
        assertEquals("FHD 1080p", IptvPlayerManager.resolveResolutionBadge(1920, 1080))
        assertEquals("HD 720p", IptvPlayerManager.resolveResolutionBadge(1280, 720))
        assertEquals("SD 480p", IptvPlayerManager.resolveResolutionBadge(854, 480))
        assertEquals("", IptvPlayerManager.resolveResolutionBadge(0, 0))
    }

    @Test
    fun sessionManager_persistsAllowedOutputFormats_andPreservesHttpUrls() {
        val sessionManager = SessionManager(context)
        val response =
            LoginResponse(
                userInfo =
                    UserInfo(
                        username = "demo",
                        password = "secret",
                        allowedOutputFormats = listOf("m3u8"),
                    ),
            )
        sessionManager.saveSession("http://provider.local:8080", "demo", "secret", response)

        assertEquals(listOf("m3u8"), sessionManager.getAllowedOutputFormats())
        assertEquals("m3u8", sessionManager.getPreferredLiveExtension())
        assertEquals(
            "http://provider.local:8080/live/demo/secret/42.m3u8",
            sessionManager.buildLiveStreamUrl(42),
        )

        assertEquals("ts", SessionManager.resolvePreferredLiveExtension(listOf("m3u8", "ts")))
        assertEquals("ts", SessionManager.resolvePreferredLiveExtension(null))
        assertEquals(15_000, ApiClient.getLiveStreamClient().readTimeoutMillis)
    }

    @Test
    fun liveRetryJob_isCancelledOnStop_andEmitsTerminalErrorAfterMaxRetriesInStateEnded() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val manager = IptvPlayerManager(context, isLiveStream = true, mainDispatcher = dispatcher)
            val errors = mutableListOf<Pair<String, Boolean>>()
            val playStates = mutableListOf<Pair<Boolean, Boolean>>()

            manager.listener =
                object : IptvPlayerManager.PlaybackListener {
                    override fun onPlaybackStateChanged(
                        isPlaying: Boolean,
                        isBuffering: Boolean,
                    ) {
                        playStates.add(isPlaying to isBuffering)
                    }

                    override fun onVideoSizeChanged(
                        width: Int,
                        height: Int,
                        resolutionBadge: String,
                    ) {}

                    override fun onError(
                        errorMessage: String,
                        isRetrying: Boolean,
                    ) {
                        errors.add(errorMessage to isRetrying)
                    }
                }

            // Buffering must never emit isPlaying = true
            manager.playerEventListenerForTest.onPlaybackStateChanged(Player.STATE_BUFFERING)
            manager.playerEventListenerForTest.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            assertTrue(playStates.isNotEmpty())
            assertTrue(playStates.all { !it.first })

            manager.setStreamStateForTest("http://127.0.0.1:8080/live/u/p/10.ts")
            // Trigger 1st live STATE_ENDED -> schedules retryJob
            manager.playerEventListenerForTest.onPlaybackStateChanged(Player.STATE_ENDED)
            assertNotNull(manager.getPendingRetryJobForTest())

            // stop() must cancel pending retryJob
            manager.stop()
            assertNull(manager.getPendingRetryJobForTest())

            // Exhaust all 8 retries on STATE_ENDED -> 9th must emit terminal non-retrying error
            manager.setStreamStateForTest("http://127.0.0.1:8080/live/u/p/10.ts")
            repeat(8) {
                manager.playerEventListenerForTest.onPlaybackStateChanged(Player.STATE_ENDED)
            }
            manager.playerEventListenerForTest.onPlaybackStateChanged(Player.STATE_ENDED)
            assertTrue(errors.any { !it.second })

            // Verify fail-fast HTTP 401 does not schedule retryJob
            errors.clear()
            manager.setStreamStateForTest("http://127.0.0.1:8080/live/u/p/10.ts")
            val unauthorized =
                PlaybackException(
                    "unauthorized",
                    HttpDataSource.InvalidResponseCodeException(
                        401,
                        "Unauthorized",
                        IOException("401"),
                        emptyMap(),
                        DataSpec(Uri.parse("http://127.0.0.1:8080/live/u/p/10.ts")),
                        ByteArray(0),
                    ),
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                )
            manager.playerEventListenerForTest.onPlayerError(unauthorized)
            runCurrent()
            assertNull(manager.getPendingRetryJobForTest())
            assertEquals(1, errors.size)
            assertFalse(errors.single().second)

            advanceTimeBy(1000)
            manager.release()
        }

    @Test
    fun seekAccelerationTracker_steps10s30s60s_andResetsOnDirectionWindowOrExplicitReset() {
        val tracker = SeekAccelerationTracker(streakWindowMs = 1_200L)

        // Streak 1..2 -> 10s, 3..5 -> 30s, 6+ -> 60s
        assertEquals(10_000L, tracker.nextDeltaMs(direction = 1, nowMs = 1_000L))
        assertEquals(10_000L, tracker.nextDeltaMs(direction = 1, nowMs = 1_500L))
        assertEquals(30_000L, tracker.nextDeltaMs(direction = 1, nowMs = 2_000L))
        assertEquals(30_000L, tracker.nextDeltaMs(direction = 1, nowMs = 2_500L))
        assertEquals(30_000L, tracker.nextDeltaMs(direction = 1, nowMs = 3_000L))
        assertEquals(60_000L, tracker.nextDeltaMs(direction = 1, nowMs = 3_500L))
        assertEquals(60_000L, tracker.nextDeltaMs(direction = 1, nowMs = 4_000L))

        // Direction reversal resets streak back to 10s
        assertEquals(10_000L, tracker.nextDeltaMs(direction = -1, nowMs = 4_200L))
        assertEquals(10_000L, tracker.nextDeltaMs(direction = -1, nowMs = 4_500L))
        assertEquals(30_000L, tracker.nextDeltaMs(direction = -1, nowMs = 4_800L))

        // Gap exceeding streakWindowMs resets streak back to 10s
        assertEquals(10_000L, tracker.nextDeltaMs(direction = -1, nowMs = 7_000L))
        assertEquals(10_000L, tracker.nextDeltaMs(direction = -1, nowMs = 7_400L))
        assertEquals(30_000L, tracker.nextDeltaMs(direction = -1, nowMs = 7_800L))

        // Explicit reset() restarts streak at 10s
        tracker.reset()
        assertEquals(10_000L, tracker.nextDeltaMs(direction = -1, nowMs = 8_000L))
    }

    @Test
    fun vodRetry_preservesResumePositionAcrossConsecutiveErrors() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val manager = IptvPlayerManager(context, isLiveStream = false, mainDispatcher = dispatcher)
            val errors = mutableListOf<Pair<String, Boolean>>()
            manager.listener =
                object : IptvPlayerManager.PlaybackListener {
                    override fun onPlaybackStateChanged(
                        isPlaying: Boolean,
                        isBuffering: Boolean,
                    ) {}

                    override fun onVideoSizeChanged(
                        width: Int,
                        height: Int,
                        resolutionBadge: String,
                    ) {}

                    override fun onError(
                        errorMessage: String,
                        isRetrying: Boolean,
                    ) {
                        errors.add(errorMessage to isRetrying)
                    }
                }

            val http500 =
                PlaybackException(
                    "server error",
                    HttpDataSource.InvalidResponseCodeException(
                        500,
                        "Internal Server Error",
                        IOException("500"),
                        emptyMap(),
                        DataSpec(Uri.parse("http://127.0.0.1:8080/movie/u/p/77.mp4")),
                        ByteArray(0),
                    ),
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                )

            manager.setStreamStateForTest("http://127.0.0.1:8080/movie/u/p/77.mp4", startPositionMs = 45_000L)
            assertEquals(45_000L, manager.getPendingStartPositionMsForTest())

            // 1st error schedules retry and retains 45_000L
            manager.playerEventListenerForTest.onPlayerError(http500)
            assertNotNull(manager.getPendingRetryJobForTest())
            assertEquals(45_000L, manager.getPendingStartPositionMsForTest())
            assertTrue(errors.last().second)

            // Advance past 2_000ms VOD retry delay -> retry executes; 2nd consecutive error before STATE_READY must still preserve 45_000L
            advanceTimeBy(2_000L)
            runCurrent()
            manager.playerEventListenerForTest.onPlayerError(http500)
            assertNotNull(manager.getPendingRetryJobForTest())
            assertEquals(45_000L, manager.getPendingStartPositionMsForTest())

            // Reaching STATE_READY clears pendingStartPositionMs
            manager.playerEventListenerForTest.onPlaybackStateChanged(Player.STATE_READY)
            assertEquals(0L, manager.getPendingStartPositionMsForTest())

            manager.release()
        }

    @Test
    fun replayFromStart_cancelsPendingRetryJob() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val manager = IptvPlayerManager(context, isLiveStream = true, mainDispatcher = dispatcher)
            val playerView = PlayerView(context)
            manager.initializePlayer(playerView)
            val exo = manager.player!!

            // Drive real ExoPlayer to STATE_ENDED using an empty media item list
            exo.clearMediaItems()
            exo.prepare()
            exo.play()
            repeat(20) {
                ShadowLooper.idleMainLooper()
                if (exo.playbackState == Player.STATE_ENDED) return@repeat
                Thread.sleep(10)
            }
            assertEquals(Player.STATE_ENDED, exo.playbackState)
            assertEquals(
                IptvPlayerManager.ToggleAction.REPLAY_FROM_START,
                IptvPlayerManager.resolveToggleAction(exo.playbackState, exo.isPlaying, exo.playWhenReady),
            )

            manager.setStreamStateForTest("http://127.0.0.1:8080/live/u/p/10.ts")
            manager.playerEventListenerForTest.onPlaybackStateChanged(Player.STATE_ENDED)
            val retryJob = manager.getPendingRetryJobForTest()
            assertNotNull(retryJob)
            assertTrue(retryJob!!.isActive)

            // togglePlayPause() hits REPLAY_FROM_START branch and must cancel retryJob
            assertTrue(manager.togglePlayPause())
            assertNull(manager.getPendingRetryJobForTest())
            assertTrue(retryJob.isCancelled)

            manager.release()
        }
}
