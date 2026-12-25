package com.player.iptv.ui.player

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class PlayerKeyHandlerTest {
    private class FakeHost : PlayerKeyHandler.Host {
        override var isLive: Boolean = false
        override var isOsdVisible: Boolean = false
        override var isSideDrawerOpen: Boolean = false
        override var isNextEpisodeOverlayVisible: Boolean = false

        var osdControlFocused: Boolean = false
        var seekBarFocused: Boolean = false
        var togglePlayPauseResult: Boolean = false

        var defaultFocusRequests = 0
        var showOsdCalls = mutableListOf<Boolean>()
        var resetTimerCalls = 0
        var cancelAutoHideCalls = 0
        var toggleSideDrawerCalls = 0
        var hideSideDrawerCalls = 0
        var cancelNextEpisodeCalls = 0
        var switchNextCalls = 0
        var switchPrevCalls = 0
        var playCalls = 0
        var pauseCalls = 0
        var pausedByUserHistory = mutableListOf<Boolean>()
        var playPauseIconHistory = mutableListOf<Boolean>()
        var seekBackwardDeltas = mutableListOf<Long>()
        var seekForwardDeltas = mutableListOf<Long>()
        var finishCalls = 0

        override fun isOsdControlFocused(): Boolean = osdControlFocused

        override fun isSeekBarFocused(): Boolean = seekBarFocused

        override fun requestDefaultOsdFocus() {
            defaultFocusRequests++
        }

        override fun showOsd(focusDefaultControl: Boolean) {
            showOsdCalls.add(focusDefaultControl)
        }

        override fun resetOsdTimer() {
            resetTimerCalls++
        }

        override fun cancelOsdAutoHide() {
            cancelAutoHideCalls++
        }

        override fun toggleSideDrawer() {
            toggleSideDrawerCalls++
        }

        override fun hideSideDrawer() {
            hideSideDrawerCalls++
        }

        override fun cancelNextEpisodeOverlay() {
            cancelNextEpisodeCalls++
        }

        override fun switchChannelNext() {
            switchNextCalls++
        }

        override fun switchChannelPrev() {
            switchPrevCalls++
        }

        override fun togglePlayPause(): Boolean = togglePlayPauseResult

        override fun play() {
            playCalls++
        }

        override fun pause() {
            pauseCalls++
        }

        override fun setPausedByUser(paused: Boolean) {
            pausedByUserHistory.add(paused)
        }

        override fun updatePlayPauseIcon(isPlaying: Boolean) {
            playPauseIconHistory.add(isPlaying)
        }

        override fun seekBackward(deltaMs: Long) {
            seekBackwardDeltas.add(deltaMs)
        }

        override fun seekForward(deltaMs: Long) {
            seekForwardDeltas.add(deltaMs)
        }

        override fun updateProgressUI() {}

        override fun finishPlayer() {
            finishCalls++
        }
    }

    private lateinit var host: FakeHost
    private var fakeClockMs: Long = 1_000L
    private lateinit var handler: PlayerKeyHandler

    @Before
    fun setUp() {
        host = FakeHost()
        fakeClockMs = 1_000L
        handler = PlayerKeyHandler(host) { fakeClockMs }
    }

    private fun down(keyCode: Int): KeyEvent = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)

    @Test
    fun nextEpisodeOverlay_trapsUpDownTabSpace_cancelsOnBack_andDelegatesLeftRightCenter() {
        host.isNextEpisodeOverlayVisible = true
        var superCalls = 0
        val dispatchSuper: (KeyEvent) -> Boolean = {
            superCalls++
            true
        }

        // Trapped keys return true without calling dispatchSuper
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_UP), dispatchSuper))
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_DOWN), dispatchSuper))
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_TAB), dispatchSuper))
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_SPACE), dispatchSuper))
        assertEquals(0, superCalls)
        assertEquals(0, host.switchNextCalls)
        assertEquals(0, host.switchPrevCalls)

        // Left/Right/Center delegate to super so user can navigate between Play Now & Cancel
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_LEFT), dispatchSuper))
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_CENTER), dispatchSuper))
        assertEquals(2, superCalls)

        // Back cancels overlay
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_BACK), dispatchSuper))
        assertEquals(1, host.cancelNextEpisodeCalls)
    }

    @Test
    fun dpadCenterOnSeekBar_inVodMode_togglesPlayPauseAndUpdatesTimer() {
        host.isLive = false
        host.isOsdVisible = true
        host.osdControlFocused = true
        host.seekBarFocused = true

        // Pause playback
        host.togglePlayPauseResult = false
        var superCalled = false
        assertTrue(
            handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_CENTER)) {
                superCalled = true
                true
            },
        )
        assertFalse(superCalled)
        assertEquals(listOf(true), host.pausedByUserHistory)
        assertEquals(listOf(false), host.playPauseIconHistory)
        assertEquals(1, host.cancelAutoHideCalls)

        // Resume playback
        host.togglePlayPauseResult = true
        assertTrue(
            handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_CENTER)) {
                superCalled = true
                true
            },
        )
        assertEquals(listOf(true, false), host.pausedByUserHistory)
        assertEquals(listOf(false, true), host.playPauseIconHistory)
        assertEquals(1, host.resetTimerCalls)
    }

    @Test
    fun vodDpadRightAndLeft_dispatchesSteppedSeekAcceleration10s30s60s() {
        host.isLive = false
        host.isOsdVisible = false

        // Streak 1..2 -> 10s, 3..5 -> 30s, 6+ -> 60s
        repeat(6) {
            fakeClockMs += 300L
            assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_RIGHT)) { false })
        }
        assertEquals(
            listOf(10_000L, 10_000L, 30_000L, 30_000L, 30_000L, 60_000L),
            host.seekForwardDeltas,
        )

        // Reversing direction resets back to 10s
        fakeClockMs += 200L
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_LEFT)) { false })
        assertEquals(listOf(10_000L), host.seekBackwardDeltas)
    }

    @Test
    fun liveMode_zapsChannelsOnUpDown_andOpensSideDrawerOnLeftWhenOsdHidden() {
        host.isLive = true
        host.isOsdVisible = false

        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_UP)) { false })
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_DOWN)) { false })
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_LEFT)) { false })
        assertEquals(1, host.switchNextCalls)
        assertEquals(1, host.switchPrevCalls)
        assertEquals(1, host.toggleSideDrawerCalls)

        // DPAD_CENTER in Live when OSD hidden shows OSD with default control focus
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_CENTER)) { false })
        assertEquals(listOf(true), host.showOsdCalls)
    }

    @Test
    fun backAndMediaKeys_respectOverlayDrawerAndPauseState() {
        host.isNextEpisodeOverlayVisible = true
        handler.handleBackAction()
        assertEquals(1, host.cancelNextEpisodeCalls)

        host.isNextEpisodeOverlayVisible = false
        host.isSideDrawerOpen = true
        handler.handleBackAction()
        assertEquals(1, host.hideSideDrawerCalls)

        host.isSideDrawerOpen = false
        handler.handleBackAction()
        assertEquals(1, host.finishCalls)

        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_MEDIA_PAUSE)) { false })
        assertEquals(1, host.pauseCalls)
        assertEquals(listOf(true), host.pausedByUserHistory)

        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_MEDIA_PLAY)) { false })
        assertEquals(1, host.playCalls)
        assertEquals(listOf(true, false), host.pausedByUserHistory)
    }

    @Test
    fun liveMode_whenSideDrawerOpenAndOsdHidden_delegatesDpadNavigationToSuperWithoutZapping() {
        host.isLive = true
        host.isOsdVisible = false
        host.isSideDrawerOpen = true

        var superCalls = 0
        val dispatchSuper: (KeyEvent) -> Boolean = {
            superCalls++
            true
        }

        val delegatedKeys =
            listOf(
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_SPACE,
            )
        for (keyCode in delegatedKeys) {
            assertTrue(handler.dispatchKeyEvent(down(keyCode), dispatchSuper))
        }

        assertEquals(6, superCalls)
        assertEquals(0, host.switchNextCalls)
        assertEquals(0, host.switchPrevCalls)
        assertEquals(0, host.toggleSideDrawerCalls)
        assertTrue(host.showOsdCalls.isEmpty())

        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_BACK), dispatchSuper))
        assertEquals(1, host.hideSideDrawerCalls)
    }

    @Test
    fun mediaSeekAndSpaceKeys_respectLiveVsVodMode() {
        // VOD mode: media rewind/fast-forward seek and SPACE toggles play/pause
        host.isLive = false
        host.isOsdVisible = false
        host.togglePlayPauseResult = true

        fakeClockMs += 200L
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_MEDIA_REWIND)) { false })
        fakeClockMs += 200L
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) { false })
        assertEquals(listOf(10_000L), host.seekBackwardDeltas)
        assertEquals(listOf(10_000L), host.seekForwardDeltas)

        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_SPACE)) { false })
        assertEquals(listOf(false), host.pausedByUserHistory)
        assertEquals(listOf(true), host.playPauseIconHistory)

        // Live mode: media rewind/fast-forward delegate to super; SPACE shows OSD when hidden
        host.isLive = true
        host.isOsdVisible = false
        host.isSideDrawerOpen = false
        host.showOsdCalls.clear()

        var superCalls = 0
        val dispatchSuper: (KeyEvent) -> Boolean = {
            superCalls++
            true
        }
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_MEDIA_REWIND), dispatchSuper))
        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD), dispatchSuper))
        assertEquals(2, superCalls)
        assertEquals(1, host.seekBackwardDeltas.size)
        assertEquals(1, host.seekForwardDeltas.size)

        assertTrue(handler.dispatchKeyEvent(down(KeyEvent.KEYCODE_SPACE), dispatchSuper))
        assertEquals(listOf(true), host.showOsdCalls)
        assertEquals(listOf(false), host.pausedByUserHistory)
    }
}
