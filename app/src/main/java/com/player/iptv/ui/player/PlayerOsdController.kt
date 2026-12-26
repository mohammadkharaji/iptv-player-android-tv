package com.player.iptv.ui.player

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.SeekBar
import androidx.recyclerview.widget.LinearLayoutManager
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.databinding.ActivityPlayerBinding
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

class PlayerOsdController(
    private val binding: ActivityPlayerBinding,
    private val scope: CoroutineScope,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        val isLive: Boolean

        fun isPlayWhenReady(): Boolean

        fun isFinishingOrDestroyed(): Boolean

        fun currentFocus(): View?

        fun getActiveChannelIndex(): Int

        fun hasNextEpisode(): Boolean

        fun nextEpisodeTitle(): String?

        fun hasCancelledNextEpisode(): Boolean

        fun onSeekTo(positionMs: Long)

        fun onResetSeekAcceleration()

        fun onUpdateProgressRequested()

        fun onPlayNextEpisode()

        fun onCancelNextEpisode()
    }

    var isOsdVisible: Boolean = true
        private set

    var isTrackDialogOpen: Boolean = false
        private set

    var isSideDrawerOpen: Boolean = false
        private set

    var isNextEpisodeOverlayVisible: Boolean = false
        private set

    var isTrackingSeekBar: Boolean = false
        private set

    private val uiInterpolator = PathInterpolator(0.23f, 1f, 0.32f, 1f)
    private val osdHandler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { hideOsd() }
    private var nextEpisodeJob: Job? = null

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L
    private var lastHoverTimeMs = 0L

    fun bindControls(
        onPlayPauseClick: () -> Unit,
        onRewindClick: () -> Unit,
        onForwardClick: () -> Unit,
        onAspectRatioClick: () -> Unit,
        onAudioTracksClick: () -> Unit,
        onSubtitlesClick: () -> Unit,
        onQuickListClick: () -> Unit,
    ) {
        binding.btnPlayNextNow.setOnClickListener { callbacks.onPlayNextEpisode() }
        binding.btnCancelNextEp.setOnClickListener { cancelNextEpisodeOverlay() }

        binding.playerView.setOnClickListener {
            if (isOsdVisible) hideOsd() else showOsd()
        }
        binding.layoutOsd.setOnClickListener {
            hideOsd()
        }

        configureStreamMode(callbacks.isLive)

        binding.playerSeekBar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean,
                ) {
                    if (fromUser) {
                        binding.tvCurrentTime.text = formatTime(progress.toLong())
                        resetOsdTimer()
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    isTrackingSeekBar = true
                    cancelAutoHide()
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isTrackingSeekBar = false
                    callbacks.onResetSeekAcceleration()
                    seekBar?.let {
                        callbacks.onSeekTo(it.progress.toLong())
                        callbacks.onUpdateProgressRequested()
                    }
                    resetOsdTimer()
                }
            },
        )

        binding.btnPlayPause.setOnClickListener { onPlayPauseClick() }
        binding.btnRewind.setOnClickListener { onRewindClick() }
        binding.btnForward.setOnClickListener { onForwardClick() }
        binding.btnAspectRatio.setOnClickListener { onAspectRatioClick() }
        binding.btnAudioTracks.setOnClickListener { onAudioTracksClick() }
        binding.btnSubtitles.setOnClickListener { onSubtitlesClick() }
        binding.btnQuickList.setOnClickListener { onQuickListClick() }
    }

    fun configureStreamMode(isLive: Boolean) {
        binding.btnPlayPause.visibility = if (isLive) View.GONE else View.VISIBLE
        binding.layoutScrubber.visibility = if (isLive) View.GONE else View.VISIBLE
        binding.btnRewind.visibility = if (isLive) View.GONE else View.VISIBLE
        binding.btnForward.visibility = if (isLive) View.GONE else View.VISIBLE
        binding.btnQuickList.visibility = if (isLive) View.VISIBLE else View.GONE
        if (!isLive) {
            binding.tvEpgInfo.visibility = View.GONE
        }
    }

    fun defaultOsdFocusTarget(): View = if (callbacks.isLive) binding.btnQuickList else binding.btnPlayPause

    fun requestDefaultOsdFocusIfReady() {
        val target = defaultOsdFocusTarget()
        target.post {
            if (isOsdVisible && !isNextEpisodeOverlayVisible && !isSideDrawerOpen && !isTrackDialogOpen) {
                target.requestFocus()
            }
        }
    }

    fun isOsdControlFocused(): Boolean {
        var focused: View? = callbacks.currentFocus() ?: return false
        while (focused != null) {
            if (focused === binding.bottomControlsContainer) return true
            focused = focused.parent as? View
        }
        return false
    }

    fun isSeekBarFocused(): Boolean = binding.playerSeekBar.hasFocus()

    fun updatePlayPauseIcon(isPlaying: Boolean) {
        binding.btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
    }

    fun setTrackDialogOpen(open: Boolean) {
        isTrackDialogOpen = open
        if (open) {
            cancelAutoHide()
        } else {
            resetOsdTimer()
        }
    }

    fun showOsd(focusDefaultControl: Boolean = false) {
        val wasHidden = !isOsdVisible
        if (wasHidden) {
            isOsdVisible = true
            binding.layoutOsd.animate().cancel()
            if (TvFocusHelper.isReducedMotionEnabled(binding.root.context)) {
                binding.layoutOsd.alpha = 1f
                binding.layoutOsd.translationY = 0f
                binding.layoutOsd.visibility = View.VISIBLE
            } else {
                binding.layoutOsd.alpha = 0f
                binding.layoutOsd.translationY = 18f
                binding.layoutOsd.visibility = View.VISIBLE
                binding.layoutOsd
                    .animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(OSD_ANIM_DURATION_MS)
                    .setInterpolator(uiInterpolator)
                    .start()
            }
        }
        if (wasHidden || focusDefaultControl) {
            requestDefaultOsdFocusIfReady()
        }
        callbacks.onUpdateProgressRequested()
        resetOsdTimer()
    }

    fun hideOsd() {
        if (!isOsdVisible || isTrackDialogOpen) return
        if (!callbacks.isLive && !callbacks.isPlayWhenReady()) return
        isOsdVisible = false
        binding.layoutOsd.animate().cancel()
        if (TvFocusHelper.isReducedMotionEnabled(binding.root.context)) {
            binding.layoutOsd.alpha = 0f
            binding.layoutOsd.translationY = 0f
            binding.layoutOsd.visibility = View.GONE
            return
        }
        binding.layoutOsd
            .animate()
            .alpha(0f)
            .translationY(18f)
            .setDuration(OSD_ANIM_DURATION_MS)
            .setInterpolator(uiInterpolator)
            .withEndAction {
                if (!isOsdVisible) {
                    binding.layoutOsd.visibility = View.GONE
                }
            }.start()
    }

    fun resetOsdTimer() {
        osdHandler.removeCallbacks(hideOsdRunnable)
        scheduleHideOsd()
    }

    fun cancelAutoHide() {
        osdHandler.removeCallbacks(hideOsdRunnable)
    }

    fun scheduleHideOsd() {
        osdHandler.removeCallbacks(hideOsdRunnable)
        if (isTrackDialogOpen) return
        if (!callbacks.isLive && !callbacks.isPlayWhenReady()) {
            return
        }
        osdHandler.postDelayed(hideOsdRunnable, AppConstants.OSD_HIDE_DELAY_MS)
    }

    fun showSideDrawer() {
        if (isSideDrawerOpen) return
        isSideDrawerOpen = true
        binding.sideChannelDrawer.animate().cancel()
        if (TvFocusHelper.isReducedMotionEnabled(binding.root.context)) {
            binding.sideChannelDrawer.alpha = 1f
            binding.sideChannelDrawer.translationX = 0f
            binding.sideChannelDrawer.visibility = View.VISIBLE
        } else {
            binding.sideChannelDrawer.alpha = 0f
            binding.sideChannelDrawer.translationX = -48f
            binding.sideChannelDrawer.visibility = View.VISIBLE
            binding.sideChannelDrawer
                .animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(OSD_ANIM_DURATION_MS)
                .setInterpolator(uiInterpolator)
                .start()
        }

        val targetIdx = callbacks.getActiveChannelIndex()
        if (targetIdx >= 0) {
            (binding.rvQuickChannels.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(targetIdx, 120)
        }
        binding.rvQuickChannels.post {
            if (isSideDrawerOpen) {
                val vh =
                    if (targetIdx >= 0) {
                        binding.rvQuickChannels.findViewHolderForAdapterPosition(targetIdx)
                    } else {
                        null
                    }
                (vh?.itemView ?: binding.rvQuickChannels).requestFocus()
            }
        }
    }

    fun hideSideDrawer() {
        if (!isSideDrawerOpen) return
        isSideDrawerOpen = false
        binding.sideChannelDrawer.animate().cancel()
        if (TvFocusHelper.isReducedMotionEnabled(binding.root.context)) {
            binding.sideChannelDrawer.alpha = 0f
            binding.sideChannelDrawer.translationX = 0f
            binding.sideChannelDrawer.visibility = View.GONE
            return
        }
        binding.sideChannelDrawer
            .animate()
            .alpha(0f)
            .translationX(-48f)
            .setDuration(OSD_ANIM_DURATION_MS)
            .setInterpolator(uiInterpolator)
            .withEndAction {
                if (!isSideDrawerOpen) {
                    binding.sideChannelDrawer.visibility = View.GONE
                }
            }.start()
    }

    fun toggleSideDrawer() {
        if (isSideDrawerOpen) {
            hideSideDrawer()
        } else {
            showSideDrawer()
        }
    }

    fun updateProgressUI(
        positionMs: Long,
        durationMs: Long,
        bufferedMs: Long,
    ) {
        if (durationMs > 0L && !isTrackingSeekBar) {
            val safeDuration = durationMs.coerceAtMost(Int.MAX_VALUE.toLong())
            val safePosition = positionMs.coerceIn(0L, safeDuration)
            val safeBuffered = bufferedMs.coerceIn(0L, safeDuration)
            binding.playerSeekBar.max = safeDuration.toInt()
            binding.playerSeekBar.progress = safePosition.toInt()
            binding.playerSeekBar.secondaryProgress = safeBuffered.toInt()
            binding.tvCurrentTime.text = formatTime(safePosition)
            binding.tvTotalDuration.text = formatTime(safeDuration)
        }

        if (durationMs > 60_000L) {
            val remaining = durationMs - positionMs
            val canShowNext =
                remaining in 1L..15_000L &&
                    callbacks.hasNextEpisode() &&
                    !callbacks.hasCancelledNextEpisode() &&
                    !isNextEpisodeOverlayVisible &&
                    !isTrackDialogOpen
            if (isNextEpisodeOverlayVisible && remaining > 15_000L) {
                hideNextEpisodeOverlay()
            } else if (canShowNext) {
                showNextEpisodeOverlay()
            }
        }
    }

    fun showNextEpisodeOverlay() {
        if (!callbacks.hasNextEpisode() || isNextEpisodeOverlayVisible || callbacks.isFinishingOrDestroyed()) {
            return
        }
        val nextTitle = callbacks.nextEpisodeTitle() ?: return

        val context = binding.root.context
        binding.tvNextEpTitle.text = nextTitle
        binding.tvNextEpCountdown.text = context.getString(R.string.next_episode_countdown, 10)
        binding.pbNextEpCountdown.max = 100
        binding.pbNextEpCountdown.progress = 100

        isNextEpisodeOverlayVisible = true
        binding.nextEpisodeOverlay.animate().cancel()
        if (TvFocusHelper.isReducedMotionEnabled(context)) {
            binding.nextEpisodeOverlay.alpha = 1f
            binding.nextEpisodeOverlay.translationY = 0f
            binding.nextEpisodeOverlay.visibility = View.VISIBLE
        } else {
            val offsetPx = 24f * binding.root.resources.displayMetrics.density
            binding.nextEpisodeOverlay.alpha = 0f
            binding.nextEpisodeOverlay.translationY = offsetPx
            binding.nextEpisodeOverlay.visibility = View.VISIBLE
            binding.nextEpisodeOverlay
                .animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200L)
                .setInterpolator(uiInterpolator)
                .start()
        }

        binding.btnPlayNextNow.post {
            if (isNextEpisodeOverlayVisible) {
                binding.btnPlayNextNow.requestFocus()
            }
        }

        nextEpisodeJob?.cancel()
        nextEpisodeJob =
            scope.launch {
                val totalSteps = 100
                for (step in totalSteps downTo 1) {
                    val secondsRemaining = ((step + 9) / 10).coerceAtLeast(1)
                    binding.tvNextEpCountdown.text =
                        context.getString(R.string.next_episode_countdown, secondsRemaining)
                    binding.pbNextEpCountdown.progress = step
                    delay(100L)
                }
                callbacks.onPlayNextEpisode()
            }
    }

    fun hideNextEpisodeOverlay() {
        nextEpisodeJob?.cancel()
        nextEpisodeJob = null
        if (!isNextEpisodeOverlayVisible) return
        isNextEpisodeOverlayVisible = false
        binding.nextEpisodeOverlay.animate().cancel()
        if (TvFocusHelper.isReducedMotionEnabled(binding.root.context)) {
            binding.nextEpisodeOverlay.alpha = 0f
            binding.nextEpisodeOverlay.translationY = 0f
            binding.nextEpisodeOverlay.visibility = View.GONE
            return
        }
        val offsetPx = 24f * binding.root.resources.displayMetrics.density
        binding.nextEpisodeOverlay
            .animate()
            .alpha(0f)
            .translationY(offsetPx)
            .setDuration(OSD_ANIM_DURATION_MS)
            .setInterpolator(uiInterpolator)
            .withEndAction {
                if (!isNextEpisodeOverlayVisible) {
                    binding.nextEpisodeOverlay.visibility = View.GONE
                }
            }.start()
    }

    fun cancelNextEpisodeOverlay() {
        callbacks.onCancelNextEpisode()
        hideNextEpisodeOverlay()
    }

    fun handleTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = ev.x
                touchDownY = ev.y
                touchDownTime = System.currentTimeMillis()
                if (isOsdVisible) {
                    resetOsdTimer()
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = abs(ev.x - touchDownX)
                val dy = abs(ev.y - touchDownY)
                val duration = System.currentTimeMillis() - touchDownTime
                if (dx < 30 && dy < 30 && duration < 400) {
                    if (!isOsdVisible) {
                        showOsd()
                        return true
                    }
                }
            }
        }
        return false
    }

    fun handleGenericMotionEvent(ev: MotionEvent) {
        if (ev.action == MotionEvent.ACTION_HOVER_MOVE || ev.action == MotionEvent.ACTION_HOVER_ENTER) {
            val now = System.currentTimeMillis()
            if (now - lastHoverTimeMs < HOVER_DEBOUNCE_MS) return
            lastHoverTimeMs = now
            if (!isOsdVisible) {
                showOsd()
            } else {
                resetOsdTimer()
            }
        }
    }

    fun release() {
        nextEpisodeJob?.cancel()
        nextEpisodeJob = null
        osdHandler.removeCallbacks(hideOsdRunnable)
        binding.layoutOsd.animate().cancel()
        binding.sideChannelDrawer.animate().cancel()
        binding.nextEpisodeOverlay.animate().cancel()
    }

    companion object {
        private const val OSD_ANIM_DURATION_MS = 180L
        private const val HOVER_DEBOUNCE_MS = 250L

        fun formatTime(millis: Long): String {
            if (millis <= 0) return "00:00"
            val totalSeconds = millis / 1000
            val seconds = totalSeconds % 60
            val minutes = (totalSeconds / 60) % 60
            val hours = totalSeconds / 3600
            return if (hours > 0) {
                String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
    }
}
