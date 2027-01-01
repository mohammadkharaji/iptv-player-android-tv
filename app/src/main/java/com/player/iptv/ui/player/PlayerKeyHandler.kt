package com.player.iptv.ui.player

import android.view.KeyEvent
import com.player.iptv.player.SeekAccelerationTracker

class PlayerKeyHandler(
    private val host: Host,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    interface Host {
        val isLive: Boolean
        val isOsdVisible: Boolean
        val isSideDrawerOpen: Boolean
        val isNextEpisodeOverlayVisible: Boolean

        fun isOsdControlFocused(): Boolean

        fun isSeekBarFocused(): Boolean

        fun requestDefaultOsdFocus()

        fun showOsd(focusDefaultControl: Boolean = false)

        fun resetOsdTimer()

        fun cancelOsdAutoHide()

        fun toggleSideDrawer()

        fun hideSideDrawer()

        fun cancelNextEpisodeOverlay()

        fun switchChannelNext()

        fun switchChannelPrev()

        fun togglePlayPause(): Boolean

        fun play()

        fun pause()

        fun setPausedByUser(paused: Boolean)

        fun updatePlayPauseIcon(isPlaying: Boolean)

        fun seekBackward(deltaMs: Long)

        fun seekForward(deltaMs: Long)

        fun updateProgressUI()

        fun finishPlayer()
    }

    private val seekAccelerationTracker = SeekAccelerationTracker()

    fun dispatchKeyEvent(
        event: KeyEvent,
        dispatchSuper: (KeyEvent) -> Boolean,
    ): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (host.isNextEpisodeOverlayVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                        host.cancelNextEpisodeOverlay()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_SPACE,
                    -> {
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    -> {
                        return dispatchSuper(event)
                    }
                }
            }

            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (host.isSideDrawerOpen) {
                        return dispatchSuper(event)
                    }
                    if (!host.isOsdVisible) {
                        if (!host.isLive) {
                            togglePlaybackAndRefreshOsd()
                        } else {
                            host.showOsd(focusDefaultControl = true)
                        }
                        return true
                    }
                    if (!host.isOsdControlFocused()) {
                        host.requestDefaultOsdFocus()
                        if (!host.isLive) {
                            togglePlaybackAndRefreshOsd()
                        } else {
                            host.resetOsdTimer()
                        }
                        return true
                    }
                    if (host.isSeekBarFocused() && !host.isLive) {
                        val nowPlaying = host.togglePlayPause()
                        host.setPausedByUser(!nowPlaying)
                        host.updatePlayPauseIcon(nowPlaying)
                        if (nowPlaying) {
                            host.resetOsdTimer()
                        } else {
                            host.cancelOsdAutoHide()
                        }
                        return true
                    }
                    host.resetOsdTimer()
                    return dispatchSuper(event)
                }
                KeyEvent.KEYCODE_SPACE -> {
                    if (host.isSideDrawerOpen) {
                        return dispatchSuper(event)
                    }
                    if (!host.isLive) {
                        togglePlaybackAndRefreshOsd()
                    } else if (!host.isOsdVisible) {
                        host.showOsd(focusDefaultControl = true)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (!host.isOsdVisible && !host.isSideDrawerOpen && host.isLive) {
                        host.switchChannelNext()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (!host.isOsdVisible && !host.isSideDrawerOpen && host.isLive) {
                        host.switchChannelPrev()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!host.isLive) {
                        if (!host.isOsdVisible || host.isSeekBarFocused()) {
                            performSteppedSeekBackward(showOsd = true)
                            return true
                        }
                    } else if (!host.isOsdVisible && !host.isSideDrawerOpen) {
                        host.toggleSideDrawer()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_REWIND,
                KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD,
                KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                -> {
                    if (!host.isLive) {
                        performSteppedSeekBackward(showOsd = true)
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!host.isLive) {
                        if (!host.isOsdVisible || host.isSeekBarFocused()) {
                            performSteppedSeekForward(showOsd = true)
                            return true
                        }
                    }
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                KeyEvent.KEYCODE_MEDIA_STEP_FORWARD,
                KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD,
                KeyEvent.KEYCODE_MEDIA_NEXT,
                -> {
                    if (!host.isLive) {
                        performSteppedSeekForward(showOsd = true)
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    togglePlaybackAndRefreshOsd()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    // MStar/Snowa TV remotes map the physical Play/Pause button to scanCode 207 (KEYCODE_MEDIA_PLAY).
                    if (event.scanCode == SCAN_CODE_MEDIA_PLAY_TOGGLE) {
                        togglePlaybackAndRefreshOsd()
                    } else {
                        host.setPausedByUser(false)
                        host.play()
                        host.updatePlayPauseIcon(true)
                        host.showOsd(focusDefaultControl = !host.isOsdControlFocused())
                        host.resetOsdTimer()
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE,
                KeyEvent.KEYCODE_MEDIA_STOP,
                -> {
                    host.setPausedByUser(true)
                    host.pause()
                    host.updatePlayPauseIcon(false)
                    host.showOsd(focusDefaultControl = !host.isOsdControlFocused())
                    host.cancelOsdAutoHide()
                    return true
                }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    handleBackAction()
                    return true
                }
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_MEDIA_PAUSE,
                KeyEvent.KEYCODE_MEDIA_STOP,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_REWIND,
                KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD,
                KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                KeyEvent.KEYCODE_MEDIA_STEP_FORWARD,
                KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD,
                KeyEvent.KEYCODE_MEDIA_NEXT,
                -> return true
            }
        }
        host.resetOsdTimer()
        return dispatchSuper(event)
    }

    fun handleBackAction() {
        when {
            host.isNextEpisodeOverlayVisible -> host.cancelNextEpisodeOverlay()
            host.isSideDrawerOpen -> host.hideSideDrawer()
            else -> host.finishPlayer()
        }
    }

    fun performSteppedSeekBackward(showOsd: Boolean) {
        val deltaMs = seekAccelerationTracker.nextDeltaMs(direction = -1, nowMs = clockMs())
        host.seekBackward(deltaMs)
        if (showOsd) {
            host.showOsd()
        } else {
            host.updateProgressUI()
            host.resetOsdTimer()
        }
    }

    fun performSteppedSeekForward(showOsd: Boolean) {
        val deltaMs = seekAccelerationTracker.nextDeltaMs(direction = 1, nowMs = clockMs())
        host.seekForward(deltaMs)
        if (showOsd) {
            host.showOsd()
        } else {
            host.updateProgressUI()
            host.resetOsdTimer()
        }
    }

    fun togglePlaybackAndRefreshOsd() {
        val nowPlaying = host.togglePlayPause()
        host.setPausedByUser(!nowPlaying)
        host.updatePlayPauseIcon(nowPlaying)
        host.showOsd(focusDefaultControl = !host.isOsdControlFocused())
        if (nowPlaying) {
            host.resetOsdTimer()
        } else {
            host.cancelOsdAutoHide()
        }
    }

    fun resetSeekAcceleration() {
        seekAccelerationTracker.reset()
    }

    companion object {
        const val SCAN_CODE_MEDIA_PLAY_TOGGLE = 207
    }
}
