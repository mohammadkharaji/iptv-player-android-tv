package com.player.iptv.ui.player

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.SimpleItemAnimator
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.logging.AppLogger
import com.player.iptv.databinding.ActivityPlayerBinding
import com.player.iptv.player.IptvPlayerManager
import com.player.iptv.player.TrackHelper
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@UnstableApi
class PlayerActivity :
    AppCompatActivity(),
    IptvPlayerManager.PlaybackListener {
    private lateinit var binding: ActivityPlayerBinding
    private lateinit var viewModel: PlayerViewModel
    private lateinit var osdController: PlayerOsdController
    private lateinit var keyHandler: PlayerKeyHandler
    private lateinit var playerManager: IptvPlayerManager
    private lateinit var quickChannelAdapter: QuickChannelAdapter

    private var isLifecyclePaused: Boolean = false
    private var hasPausedOnce: Boolean = false
    private var saveTickCounter = 0
    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressRunnable =
        object : Runnable {
            override fun run() {
                updateProgressUI()
                saveTickCounter++
                if (saveTickCounter % 4 == 0) {
                    val exo = playerManager.player
                    if (exo != null) {
                        viewModel.saveCurrentProgress(
                            exo.currentPosition,
                            exo.duration,
                            triggerWatchNextSync = false,
                        )
                    }
                }
                progressHandler.postDelayed(this, 500)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val container = (application as IptvApplication).container
        val factory =
            PlayerViewModel.factory(container) {
                TvChannelSyncScheduler.enqueueWatchNextSync(applicationContext)
            }
        viewModel = ViewModelProvider(this, factory)[PlayerViewModel::class.java]

        val isLive = viewModel.isLive
        playerManager =
            IptvPlayerManager(
                context = this,
                isLiveStream = isLive,
                okHttpClientOverride = if (isLive) container.liveStreamOkHttpClient else container.vodStreamOkHttpClient,
                enableMediaSession = true,
            ).apply {
                listener = this@PlayerActivity
                initializePlayer(binding.playerView)
            }

        osdController =
            PlayerOsdController(
                binding = binding,
                scope = lifecycleScope,
                callbacks =
                    object : PlayerOsdController.Callbacks {
                        override val isLive: Boolean get() = viewModel.isLive

                        override fun isPlayWhenReady(): Boolean = playerManager.isPlayWhenReady()

                        override fun isFinishingOrDestroyed(): Boolean = isFinishing || isDestroyed

                        override fun currentFocus(): View? = currentFocus

                        override fun getActiveChannelIndex(): Int = viewModel.currentChannelIndex

                        override fun hasNextEpisode(): Boolean = viewModel.hasNextQueuedEpisode()

                        override fun nextEpisodeTitle(): String? = viewModel.nextQueuedEpisodeTitle()

                        override fun hasCancelledNextEpisode(): Boolean = viewModel.hasCancelledNextEpForCurrent

                        override fun onSeekTo(positionMs: Long) = playerManager.seekTo(positionMs)

                        override fun onResetSeekAcceleration() = keyHandler.resetSeekAcceleration()

                        override fun onUpdateProgressRequested() = updateProgressUI()

                        override fun onPlayNextEpisode() = triggerNextQueuedEpisode()

                        override fun onCancelNextEpisode() = viewModel.cancelNextEpisodeForCurrent()
                    },
            )

        keyHandler =
            PlayerKeyHandler(
                host =
                    object : PlayerKeyHandler.Host {
                        override val isLive: Boolean get() = viewModel.isLive
                        override val isOsdVisible: Boolean get() = osdController.isOsdVisible
                        override val isSideDrawerOpen: Boolean get() = osdController.isSideDrawerOpen
                        override val isNextEpisodeOverlayVisible: Boolean get() = osdController.isNextEpisodeOverlayVisible

                        override fun isOsdControlFocused(): Boolean = osdController.isOsdControlFocused()

                        override fun isSeekBarFocused(): Boolean = osdController.isSeekBarFocused()

                        override fun requestDefaultOsdFocus() {
                            osdController.defaultOsdFocusTarget().requestFocus()
                        }

                        override fun showOsd(focusDefaultControl: Boolean) = osdController.showOsd(focusDefaultControl)

                        override fun resetOsdTimer() = osdController.resetOsdTimer()

                        override fun cancelOsdAutoHide() = osdController.cancelAutoHide()

                        override fun toggleSideDrawer() = osdController.toggleSideDrawer()

                        override fun hideSideDrawer() = osdController.hideSideDrawer()

                        override fun cancelNextEpisodeOverlay() = osdController.cancelNextEpisodeOverlay()

                        override fun switchChannelNext() {
                            keyHandler.resetSeekAcceleration()
                            viewModel.switchChannelNext()
                            osdController.showOsd()
                        }

                        override fun switchChannelPrev() {
                            keyHandler.resetSeekAcceleration()
                            viewModel.switchChannelPrev()
                            osdController.showOsd()
                        }

                        override fun togglePlayPause(): Boolean = playerManager.togglePlayPause()

                        override fun play() = playerManager.play()

                        override fun pause() = playerManager.pause()

                        override fun setPausedByUser(paused: Boolean) = viewModel.setPausedByUser(paused)

                        override fun updatePlayPauseIcon(isPlaying: Boolean) = osdController.updatePlayPauseIcon(isPlaying)

                        override fun seekBackward(deltaMs: Long) = playerManager.seekBackward(deltaMs)

                        override fun seekForward(deltaMs: Long) = playerManager.seekForward(deltaMs)

                        override fun updateProgressUI() = this@PlayerActivity.updateProgressUI()

                        override fun finishPlayer() = finish()
                    },
            )

        initViews()
        setupBackDispatcher()
        observeViewModel()
        if (savedInstanceState == null || playerManager.player?.mediaItemCount == 0) {
            viewModel.startPlayback()
        }
        osdController.requestDefaultOsdFocusIfReady()
        osdController.scheduleHideOsd()
    }

    private fun initViews() {
        binding.tvStreamName.text = viewModel.currentStreamName

        osdController.bindControls(
            onPlayPauseClick = { keyHandler.togglePlaybackAndRefreshOsd() },
            onRewindClick = { keyHandler.performSteppedSeekBackward(showOsd = false) },
            onForwardClick = { keyHandler.performSteppedSeekForward(showOsd = false) },
            onAspectRatioClick = {
                val mode = playerManager.toggleAspectRatio(binding.playerView)
                binding.tvAspectRatioBadge.text = mode.displayName(this)
                osdController.resetOsdTimer()
            },
            onAudioTracksClick = { showAudioTrackDialog() },
            onSubtitlesClick = { showSubtitleTrackDialog() },
            onQuickListClick = {
                osdController.toggleSideDrawer()
                osdController.resetOsdTimer()
            },
        )

        TvFocusHelper.attachButtonFocus(binding.btnPlayNextNow)
        TvFocusHelper.attachButtonFocus(binding.btnCancelNextEp)
        TvFocusHelper.attachButtonFocus(binding.btnPlayPause)
        TvFocusHelper.attachButtonFocus(binding.btnRewind)
        TvFocusHelper.attachButtonFocus(binding.btnForward)
        TvFocusHelper.attachButtonFocus(binding.btnAspectRatio)
        TvFocusHelper.attachButtonFocus(binding.btnAudioTracks)
        TvFocusHelper.attachButtonFocus(binding.btnSubtitles)
        TvFocusHelper.attachButtonFocus(binding.btnQuickList)

        if (viewModel.isLive) {
            setupQuickChannelDrawer()
        }
    }

    private fun setupQuickChannelDrawer() {
        quickChannelAdapter =
            QuickChannelAdapter { selectedChannel ->
                keyHandler.resetSeekAcceleration()
                viewModel.selectChannel(selectedChannel)
                osdController.hideSideDrawer()
                osdController.showOsd()
            }
        binding.rvQuickChannels.layoutManager = LinearLayoutManager(this)
        binding.rvQuickChannels.setHasFixedSize(true)
        (binding.rvQuickChannels.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvQuickChannels.adapter = quickChannelAdapter
    }

    private fun setupBackDispatcher() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    keyHandler.handleBackAction()
                }
            },
        )
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collectLatest { state ->
                        binding.tvStreamName.text = state.streamName
                        if (state.isLive && !state.epgText.isNullOrBlank()) {
                            binding.tvEpgInfo.text = state.epgText
                            binding.tvEpgInfo.visibility = View.VISIBLE
                        } else {
                            binding.tvEpgInfo.visibility = View.GONE
                        }
                        if (state.isLive && ::quickChannelAdapter.isInitialized) {
                            quickChannelAdapter.submitList(state.channels, state.streamId)
                        }
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is PlayerEvent.PlayStream -> {
                                binding.tvError.visibility = View.GONE
                                if (event.showResumeToast && event.startPositionMs > 0L) {
                                    Toast
                                        .makeText(
                                            this@PlayerActivity,
                                            getString(
                                                R.string.player_resuming_from,
                                                PlayerOsdController.formatTime(event.startPositionMs),
                                            ),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                }
                                playerManager.playStream(event.url, event.startPositionMs, event.title)
                                if (viewModel.wasPausedByUser && !viewModel.isLive) {
                                    playerManager.pause()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun showAudioTrackDialog() {
        val exo = playerManager.player
        if (exo == null) {
            osdController.resetOsdTimer()
            return
        }
        val tracks = TrackHelper.getAudioTracks(exo, this)
        osdController.setTrackDialogOpen(true)
        TrackSelectionDialog.show(
            context = this,
            title = getString(R.string.player_audio_dialog_title),
            tracks = tracks,
            onDismiss = { osdController.setTrackDialogOpen(false) },
        ) { selected ->
            selected?.let {
                TrackHelper.selectTrack(exo, it)
                viewModel.saveAudioPreference(it.language)
            }
        }
    }

    private fun showSubtitleTrackDialog() {
        val exo = playerManager.player
        if (exo == null) {
            osdController.resetOsdTimer()
            return
        }
        val tracks = TrackHelper.getSubtitleTracks(exo, this)
        osdController.setTrackDialogOpen(true)
        TrackSelectionDialog.show(
            context = this,
            title = getString(R.string.player_subtitle_dialog_title),
            tracks = tracks,
            allowDisable = true,
            onDismiss = { osdController.setTrackDialogOpen(false) },
        ) { selected ->
            if (selected != null) {
                TrackHelper.selectTrack(exo, selected)
                viewModel.saveSubtitlePreference(selected.language)
            } else {
                TrackHelper.disableSubtitles(exo)
                viewModel.saveSubtitlePreference(null)
            }
        }
    }

    private fun triggerNextQueuedEpisode() {
        keyHandler.resetSeekAcceleration()
        osdController.hideNextEpisodeOverlay()
        if (viewModel.playNextQueuedEpisode()) {
            osdController.showOsd()
        }
    }

    private fun updateProgressUI() {
        val exo = playerManager.player ?: return
        osdController.updateProgressUI(
            positionMs = exo.currentPosition,
            durationMs = exo.duration,
            bufferedMs = exo.bufferedPosition,
        )
    }

    private fun startProgressUpdates() {
        progressHandler.removeCallbacks(progressRunnable)
        progressHandler.post(progressRunnable)
    }

    private fun stopProgressUpdates() {
        progressHandler.removeCallbacks(progressRunnable)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (osdController.handleTouchEvent(ev)) {
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        osdController.handleGenericMotionEvent(ev)
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode !in IGNORED_LOG_KEYCODES) {
            val code = event.keyCode
            AppLogger.i(
                "Key",
                "down keyCode=$code (${KeyEvent.keyCodeToString(code)}) " +
                    "scan=${event.scanCode} live=${viewModel.isLive}",
            )
        }
        return keyHandler.dispatchKeyEvent(event) { super.dispatchKeyEvent(it) }
    }

    // PlaybackListener callbacks
    override fun onPlaybackStateChanged(
        isPlaying: Boolean,
        isBuffering: Boolean,
    ) {
        binding.loadingSpinner.visibility = if (isBuffering) View.VISIBLE else View.GONE
        val wantsPlay = playerManager.isPlayWhenReady()
        osdController.updatePlayPauseIcon(wantsPlay)

        val exoState = playerManager.player?.playbackState
        if (!isLifecyclePaused && !viewModel.isLive && exoState == Player.STATE_READY) {
            viewModel.setPausedByUser(!wantsPlay)
        }

        if (isPlaying) {
            binding.tvError.visibility = View.GONE
            if (!viewModel.isLive) {
                startProgressUpdates()
                if (osdController.isOsdVisible && !osdController.isTrackDialogOpen) {
                    osdController.resetOsdTimer()
                }
            }
        } else if (!viewModel.isLive && !wantsPlay) {
            osdController.cancelAutoHide()
        }
    }

    override fun onVideoSizeChanged(
        width: Int,
        height: Int,
        resolutionBadge: String,
    ) {
        binding.tvQualityBadge.text = resolutionBadge
    }

    override fun onError(
        errorMessage: String,
        isRetrying: Boolean,
    ) {
        binding.tvError.visibility = View.VISIBLE
        binding.tvError.text = errorMessage
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (viewModel.isLive) return
        val exo = playerManager.player ?: return
        if (tracks.groups.isEmpty()) return

        if (!viewModel.appliedPreferredAudio) {
            val audioTracks = TrackHelper.getAudioTracks(exo, this)
            if (audioTracks.isNotEmpty()) {
                viewModel.markPreferredAudioApplied()
                val match =
                    TrackHelper.findBestTrackForLanguage(
                        audioTracks,
                        viewModel.getPreferredAudioLanguage(),
                    )
                if (match != null && !match.isSelected) {
                    TrackHelper.selectTrack(exo, match)
                }
            }
        }

        if (!viewModel.appliedPreferredSubtitle) {
            if (viewModel.isSubtitlesDisabled()) {
                viewModel.markPreferredSubtitleApplied()
                TrackHelper.disableSubtitles(exo)
            } else {
                val subTracks = TrackHelper.getSubtitleTracks(exo, this)
                if (subTracks.isNotEmpty()) {
                    viewModel.markPreferredSubtitleApplied()
                    val match =
                        TrackHelper.findBestTrackForLanguage(
                            subTracks,
                            viewModel.getPreferredSubtitleLanguage(),
                        )
                    if (match != null && !match.isSelected) {
                        TrackHelper.selectTrack(exo, match)
                    }
                }
            }
        }
    }

    override fun onPlaybackEnded() {
        viewModel.onPlaybackEnded()
        if (viewModel.canShowNextEpisodeOverlay() && !osdController.isNextEpisodeOverlayVisible) {
            osdController.showNextEpisodeOverlay()
        }
    }

    override fun onResume() {
        super.onResume()
        isLifecyclePaused = false
        viewModel.resetWatchNextSynced()
        if (viewModel.isLive) {
            if (hasPausedOnce) {
                val resumeUrl = viewModel.buildLiveResumeUrl()
                if (resumeUrl != null && playerManager.player?.isPlaying != true) {
                    playerManager.playStream(resumeUrl, 0L, viewModel.currentStreamName)
                }
            }
        } else {
            if (hasPausedOnce && !viewModel.wasPausedByUser && playerManager.player?.playbackState != Player.STATE_ENDED) {
                playerManager.play()
            }
            startProgressUpdates()
        }
    }

    override fun onPause() {
        super.onPause()
        isLifecyclePaused = true
        hasPausedOnce = true
        keyHandler.resetSeekAcceleration()
        val exo = playerManager.player
        if (exo != null) {
            viewModel.saveCurrentProgress(
                exo.currentPosition,
                exo.duration,
                triggerWatchNextSync = true,
            )
        }
        osdController.hideNextEpisodeOverlay()
        if (viewModel.isLive) {
            // Release live connection immediately so max_connections=1 doesn't block with 403
            playerManager.stop()
        } else {
            playerManager.pause()
        }
        stopProgressUpdates()
    }

    override fun onDestroy() {
        super.onDestroy()
        osdController.release()
        stopProgressUpdates()
        playerManager.release()
    }

    companion object {
        private val IGNORED_LOG_KEYCODES =
            setOf(
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_VOLUME_MUTE,
            )
        const val EXTRA_STREAM_ID = AppConstants.EXTRA_STREAM_ID
        const val EXTRA_STREAM_NAME = AppConstants.EXTRA_STREAM_NAME
        const val EXTRA_STREAM_URL = AppConstants.EXTRA_STREAM_URL
        const val EXTRA_STREAM_TYPE = AppConstants.EXTRA_STREAM_TYPE
        const val EXTRA_CATEGORY_ID = AppConstants.EXTRA_CATEGORY_ID
        const val EXTRA_START_FROM_ZERO = AppConstants.EXTRA_START_FROM_ZERO
        const val EXTRA_SERIES_ID = AppConstants.EXTRA_SERIES_ID
        const val EXTRA_EPISODE_QUEUE_IDS = AppConstants.EXTRA_EPISODE_QUEUE_IDS
        const val EXTRA_EPISODE_QUEUE_TITLES = AppConstants.EXTRA_EPISODE_QUEUE_TITLES
        const val EXTRA_EPISODE_QUEUE_URLS = AppConstants.EXTRA_EPISODE_QUEUE_URLS
        const val EXTRA_EPISODE_QUEUE_EXTS = AppConstants.EXTRA_EPISODE_QUEUE_EXTS
        const val EXTRA_EPISODE_QUEUE_INDEX = AppConstants.EXTRA_EPISODE_QUEUE_INDEX
    }
}
