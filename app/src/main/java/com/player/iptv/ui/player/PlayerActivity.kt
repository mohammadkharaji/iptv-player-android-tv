package com.player.iptv.ui.player

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RelativeLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.player.AspectRatioMode
import com.player.iptv.player.IptvPlayerManager
import com.player.iptv.player.TrackHelper
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.ui.live.LiveChannelsActivity
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

@UnstableApi
class PlayerActivity : AppCompatActivity(), IptvPlayerManager.PlaybackListener {

    private lateinit var playerView: PlayerView
    private lateinit var layoutOsd: RelativeLayout
    private lateinit var sideChannelDrawer: LinearLayout
    private lateinit var rvQuickChannels: RecyclerView
    private lateinit var tvStreamName: TextView
    private lateinit var tvEpgInfo: TextView
    private lateinit var tvQualityBadge: TextView
    private lateinit var tvAspectRatioBadge: TextView
    private lateinit var tvError: TextView
    private lateinit var loadingSpinner: ProgressBar

    // Bottom Controls & Scrubber
    private lateinit var layoutScrubber: LinearLayout
    private lateinit var playerSeekBar: AppCompatSeekBar
    private lateinit var tvCurrentTime: TextView
    private lateinit var tvTotalDuration: TextView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnRewind: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var btnAspectRatio: ImageButton
    private lateinit var btnAudioTracks: ImageButton
    private lateinit var btnSubtitles: ImageButton
    private lateinit var btnQuickList: ImageButton

    // Next Episode Auto-Play Overlay
    private lateinit var nextEpisodeOverlay: LinearLayout
    private lateinit var tvNextEpCountdown: TextView
    private lateinit var tvNextEpTitle: TextView
    private lateinit var pbNextEpCountdown: ProgressBar
    private lateinit var btnPlayNextNow: AppCompatButton
    private lateinit var btnCancelNextEp: AppCompatButton

    private lateinit var playerManager: IptvPlayerManager
    private lateinit var sessionManager: SessionManager
    private lateinit var iptvRepository: IptvRepository
    private lateinit var watchProgressManager: com.player.iptv.core.session.WatchProgressManager
    private lateinit var quickChannelAdapter: QuickChannelAdapter

    private var currentStreamId: Int = -1
    private var currentStreamType: String = AppConstants.TYPE_LIVE
    private var currentCategoryId: String = ""
    private var allChannelsInGroup = listOf<StreamEntity>()
    private var currentChannelIndex = -1
    private var epgJob: Job? = null
    private var isSideDrawerOpen = false
    private var watchNextSynced = false
    private val uiInterpolator = DecelerateInterpolator()

    // Series Next Episode Queue state
    private var seriesId: Int = -1
    private var episodeQueueIds: IntArray = intArrayOf()
    private var episodeQueueTitles: ArrayList<String> = arrayListOf()
    private var episodeQueueUrls: ArrayList<String> = arrayListOf()
    private var episodeQueueExts: ArrayList<String> = arrayListOf()
    private var currentQueueIndex: Int = 0
    private var hasCancelledNextEpForCurrent: Boolean = false
    private var isNextEpisodeOverlayVisible: Boolean = false
    private var nextEpisodeJob: Job? = null

    private val osdHandler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { hideOsd() }
    private var isOsdVisible = true

    // Scrubber update loop & tracking
    private var isTrackingSeekBar = false
    private var saveTickCounter = 0
    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updateProgressUI()
            saveTickCounter++
            if (saveTickCounter % 4 == 0) {
                saveCurrentProgress(sync = false)
            }
            progressHandler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        sessionManager = SessionManager(this)
        iptvRepository = IptvRepository(
            (application as IptvApplication).database,
            sessionManager
        )
        watchProgressManager = com.player.iptv.core.session.WatchProgressManager(this)

        // Read intent extras
        currentStreamId = intent.getIntExtra(EXTRA_STREAM_ID, -1)
        val streamName = intent.getStringExtra(EXTRA_STREAM_NAME) ?: "پخش زنده"
        val streamUrl = intent.getStringExtra(EXTRA_STREAM_URL)
        currentStreamType = intent.getStringExtra(EXTRA_STREAM_TYPE) ?: AppConstants.TYPE_LIVE
        currentCategoryId = intent.getStringExtra(EXTRA_CATEGORY_ID) ?: ""

        // Read optional series episode queue extras
        seriesId = intent.getIntExtra(EXTRA_SERIES_ID, -1)
        episodeQueueIds = intent.getIntArrayExtra(EXTRA_EPISODE_QUEUE_IDS) ?: intArrayOf()
        episodeQueueTitles = intent.getStringArrayListExtra(EXTRA_EPISODE_QUEUE_TITLES) ?: arrayListOf()
        episodeQueueUrls = intent.getStringArrayListExtra(EXTRA_EPISODE_QUEUE_URLS) ?: arrayListOf()
        episodeQueueExts = intent.getStringArrayListExtra(EXTRA_EPISODE_QUEUE_EXTS) ?: arrayListOf()
        currentQueueIndex = intent.getIntExtra(EXTRA_EPISODE_QUEUE_INDEX, 0).coerceAtLeast(0)

        initViews(streamName)
        setupPlayer(streamUrl)
        if (currentStreamType == AppConstants.TYPE_LIVE) {
            setupQuickChannelDrawer()
            loadCurrentChannelEpg(currentStreamId)
        } else {
            tvEpgInfo.visibility = View.GONE
        }
        scheduleHideOsd()
    }

    private fun initViews(name: String) {
        playerView = findViewById(R.id.playerView)
        layoutOsd = findViewById(R.id.layoutOsd)
        sideChannelDrawer = findViewById(R.id.sideChannelDrawer)
        rvQuickChannels = findViewById(R.id.rvQuickChannels)
        tvStreamName = findViewById(R.id.tvStreamName)
        tvEpgInfo = findViewById(R.id.tvEpgInfo)
        tvQualityBadge = findViewById(R.id.tvQualityBadge)
        tvAspectRatioBadge = findViewById(R.id.tvAspectRatioBadge)
        tvError = findViewById(R.id.tvError)
        loadingSpinner = findViewById(R.id.loadingSpinner)

        layoutScrubber = findViewById(R.id.layoutScrubber)
        playerSeekBar = findViewById(R.id.playerSeekBar)
        tvCurrentTime = findViewById(R.id.tvCurrentTime)
        tvTotalDuration = findViewById(R.id.tvTotalDuration)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnRewind = findViewById(R.id.btnRewind)
        btnForward = findViewById(R.id.btnForward)
        btnAspectRatio = findViewById(R.id.btnAspectRatio)
        btnAudioTracks = findViewById(R.id.btnAudioTracks)
        btnSubtitles = findViewById(R.id.btnSubtitles)
        btnQuickList = findViewById(R.id.btnQuickList)

        nextEpisodeOverlay = findViewById(R.id.nextEpisodeOverlay)
        tvNextEpCountdown = findViewById(R.id.tvNextEpCountdown)
        tvNextEpTitle = findViewById(R.id.tvNextEpTitle)
        pbNextEpCountdown = findViewById(R.id.pbNextEpCountdown)
        btnPlayNextNow = findViewById(R.id.btnPlayNextNow)
        btnCancelNextEp = findViewById(R.id.btnCancelNextEp)

        btnPlayNextNow.setOnClickListener {
            playNextQueuedEpisode()
        }
        btnCancelNextEp.setOnClickListener {
            cancelNextEpisodeOverlay()
        }
        TvFocusHelper.attachButtonFocus(btnPlayNextNow)
        TvFocusHelper.attachButtonFocus(btnCancelNextEp)

        tvStreamName.text = name

        // Screen tap / click toggles OSD
        playerView.setOnClickListener {
            if (isOsdVisible) hideOsd() else showOsd()
        }
        layoutOsd.setOnClickListener {
            hideOsd()
        }

        // Mouse hover motion listener to show OSD when mouse moves over screen
        val hoverListener = View.OnHoverListener { _, event ->
            if (event.action == MotionEvent.ACTION_HOVER_MOVE || event.action == MotionEvent.ACTION_HOVER_ENTER) {
                showOsd()
            }
            false
        }
        playerView.setOnHoverListener(hoverListener)
        layoutOsd.setOnHoverListener(hoverListener)

        val isLive = currentStreamType == AppConstants.TYPE_LIVE
        layoutScrubber.visibility = if (isLive) View.GONE else View.VISIBLE
        btnRewind.visibility = if (isLive) View.GONE else View.VISIBLE
        btnForward.visibility = if (isLive) View.GONE else View.VISIBLE
        btnQuickList.visibility = if (isLive) View.VISIBLE else View.GONE

        // Seek Bar / Scrubber Listener
        playerSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    tvCurrentTime.text = formatTime(progress.toLong())
                    resetOsdTimer()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isTrackingSeekBar = true
                osdHandler.removeCallbacks(hideOsdRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isTrackingSeekBar = false
                seekBar?.let {
                    playerManager.seekTo(it.progress.toLong())
                }
                resetOsdTimer()
            }
        })

        // Button Click Listeners
        btnPlayPause.setOnClickListener {
            playerManager.togglePlayPause()
            resetOsdTimer()
        }

        btnRewind.setOnClickListener {
            playerManager.seekBackward(10_000)
            updateProgressUI()
            resetOsdTimer()
        }

        btnForward.setOnClickListener {
            playerManager.seekForward(10_000)
            updateProgressUI()
            resetOsdTimer()
        }

        btnAspectRatio.setOnClickListener {
            val mode = playerManager.toggleAspectRatio(playerView)
            tvAspectRatioBadge.text = mode.displayName
            resetOsdTimer()
        }

        btnAudioTracks.setOnClickListener {
            playerManager.player?.let { exo ->
                val tracks = TrackHelper.getAudioTracks(exo)
                TrackSelectionDialog.show(this, "انتخاب زبان صدا", tracks) { selected ->
                    selected?.let { TrackHelper.selectTrack(exo, it) }
                }
            }
            resetOsdTimer()
        }

        btnSubtitles.setOnClickListener {
            playerManager.player?.let { exo ->
                val tracks = TrackHelper.getSubtitleTracks(exo)
                TrackSelectionDialog.show(this, "انتخاب زیرنویس", tracks, allowDisable = true) { selected ->
                    if (selected != null) {
                        TrackHelper.selectTrack(exo, selected)
                    } else {
                        TrackHelper.disableSubtitles(exo)
                    }
                }
            }
            resetOsdTimer()
        }

        btnQuickList.setOnClickListener {
            toggleSideDrawer()
            resetOsdTimer()
        }

        // Attach smooth TV focus animation to OSD buttons
        TvFocusHelper.attachButtonFocus(btnPlayPause)
        TvFocusHelper.attachButtonFocus(btnRewind)
        TvFocusHelper.attachButtonFocus(btnForward)
        TvFocusHelper.attachButtonFocus(btnAspectRatio)
        TvFocusHelper.attachButtonFocus(btnAudioTracks)
        TvFocusHelper.attachButtonFocus(btnSubtitles)
        TvFocusHelper.attachButtonFocus(btnQuickList)
    }

    private fun setupPlayer(url: String?) {
        val isLive = currentStreamType == AppConstants.TYPE_LIVE
        playerManager = IptvPlayerManager(this, isLive).apply {
            listener = this@PlayerActivity
            initializePlayer(playerView)
        }

        val targetUrl = when {
            isLive -> sessionManager.buildLiveStreamUrl(currentStreamId)
            !url.isNullOrEmpty() -> url
            currentStreamType == AppConstants.TYPE_SERIES -> sessionManager.buildSeriesStreamUrl(currentStreamId)
            else -> sessionManager.buildVodStreamUrl(currentStreamId)
        }

        if (currentStreamType == AppConstants.TYPE_MOVIE && currentStreamId > 0) {
            watchProgressManager.recordLastSeen(AppConstants.TYPE_MOVIE, currentStreamId)
        }

        val startFromZero = intent.getBooleanExtra(EXTRA_START_FROM_ZERO, false)
        if (startFromZero && currentStreamId > 0) {
            watchProgressManager.resetResumePosition(currentStreamId)
        }

        val resumePos = if (!isLive && !startFromZero && currentStreamId > 0) {
            watchProgressManager.getResumePosition(currentStreamId)
        } else {
            0L
        }

        if (resumePos > 0L) {
            android.widget.Toast.makeText(
                this,
                "ادامه پخش از ${formatTime(resumePos)}",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }

        playerManager.playStream(targetUrl, resumePos)
    }

    private fun setupQuickChannelDrawer() {
        quickChannelAdapter = QuickChannelAdapter { selectedChannel ->
            playChannel(selectedChannel)
            hideSideDrawer()
        }
        rvQuickChannels.layoutManager = LinearLayoutManager(this)
        rvQuickChannels.adapter = quickChannelAdapter

        // Load channel list for this category (handle virtual categories all_channels / favorites)
        val db = (application as IptvApplication).database
        lifecycleScope.launch {
            val flow = when (currentCategoryId) {
                "", LiveChannelsActivity.CATEGORY_ALL -> db.streamDao().getStreamsByType(AppConstants.TYPE_LIVE)
                LiveChannelsActivity.CATEGORY_FAVORITES, "favorites" -> db.streamDao().getFavoriteStreams()
                else -> db.streamDao().getStreamsByCategory(currentCategoryId)
            }
            flow.collectLatest { list ->
                allChannelsInGroup = list
                currentChannelIndex = list.indexOfFirst { it.streamId == currentStreamId }
                quickChannelAdapter.submitList(list, currentStreamId)
            }
        }
    }

    private fun loadCurrentChannelEpg(streamId: Int) {
        epgJob?.cancel()
        if (currentStreamType != AppConstants.TYPE_LIVE || streamId <= 0) {
            tvEpgInfo.visibility = View.GONE
            return
        }
        epgJob = lifecycleScope.launch {
            val stream = allChannelsInGroup.firstOrNull { it.streamId == streamId }
                ?: iptvRepository.getStreamById(streamId)
            val epgId = stream?.epgChannelId
            if (epgId.isNullOrBlank()) {
                tvEpgInfo.visibility = View.GONE
                return@launch
            }

            var currentEpg = iptvRepository.getCurrentEpg(epgId)
            if (currentEpg == null) {
                iptvRepository.fetchChannelEpg(streamId, epgId)
                currentEpg = iptvRepository.getCurrentEpg(epgId)
            }

            if (currentEpg != null) {
                val timePart = if (!currentEpg.startFormatted.isNullOrEmpty() && !currentEpg.endFormatted.isNullOrEmpty()) {
                    " (${currentEpg.startFormatted} - ${currentEpg.endFormatted})"
                } else {
                    ""
                }
                tvEpgInfo.text = "در حال پخش: ${currentEpg.title}$timePart"
                tvEpgInfo.visibility = View.VISIBLE
            } else {
                tvEpgInfo.visibility = View.GONE
            }
        }
    }

    private fun playChannel(channel: StreamEntity) {
        currentStreamId = channel.streamId
        tvStreamName.text = channel.name
        val url = sessionManager.buildLiveStreamUrl(channel.streamId)
        playerManager.playStream(url)
        quickChannelAdapter.submitList(allChannelsInGroup, currentStreamId)
        loadCurrentChannelEpg(channel.streamId)
        showOsd()
    }

    private fun switchChannelNext() {
        if (allChannelsInGroup.isNotEmpty()) {
            currentChannelIndex = (currentChannelIndex + 1) % allChannelsInGroup.size
            playChannel(allChannelsInGroup[currentChannelIndex])
        }
    }

    private fun switchChannelPrev() {
        if (allChannelsInGroup.isNotEmpty()) {
            currentChannelIndex = if (currentChannelIndex - 1 < 0) allChannelsInGroup.size - 1 else currentChannelIndex - 1
            playChannel(allChannelsInGroup[currentChannelIndex])
        }
    }

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L

    // Touch tap anywhere on screen shows OSD
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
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
                val dx = kotlin.math.abs(ev.x - touchDownX)
                val dy = kotlin.math.abs(ev.y - touchDownY)
                val duration = System.currentTimeMillis() - touchDownTime
                // If it was a clean tap (moved less than 30px, under 400ms)
                if (dx < 30 && dy < 30 && duration < 400) {
                    if (!isOsdVisible) {
                        showOsd()
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    // Mouse movement / Pointer hover on screen
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_HOVER_MOVE || ev.action == MotionEvent.ACTION_MOVE) {
            showOsd()
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_HOVER_MOVE || event.action == MotionEvent.ACTION_MOVE) {
            showOsd()
        }
        return super.onGenericMotionEvent(event)
    }

    // Android TV Remote D-Pad & Key Handling
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (isNextEpisodeOverlayVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                        cancelNextEpisodeOverlay()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        return super.dispatchKeyEvent(event)
                    }
                }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE -> {
                    if (!isOsdVisible) {
                        showOsd()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (!isOsdVisible && currentStreamType == AppConstants.TYPE_LIVE) {
                        switchChannelNext()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (!isOsdVisible && currentStreamType == AppConstants.TYPE_LIVE) {
                        switchChannelPrev()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (currentStreamType != AppConstants.TYPE_LIVE) {
                        // Only intercept DPAD_LEFT for direct seeking when OSD is hidden or seekbar is focused
                        if (!isOsdVisible || playerSeekBar.hasFocus()) {
                            playerManager.seekBackward(10_000)
                            showOsd()
                            return true
                        }
                    } else {
                        if (!isOsdVisible) {
                            toggleSideDrawer()
                            return true
                        }
                    }
                }
                KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> {
                    if (currentStreamType != AppConstants.TYPE_LIVE) {
                        playerManager.seekBackward(10_000)
                        showOsd()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (currentStreamType != AppConstants.TYPE_LIVE) {
                        // Only intercept DPAD_RIGHT for direct seeking when OSD is hidden or seekbar is focused
                        if (!isOsdVisible || playerSeekBar.hasFocus()) {
                            playerManager.seekForward(10_000)
                            showOsd()
                            return true
                        }
                    }
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> {
                    if (currentStreamType != AppConstants.TYPE_LIVE) {
                        playerManager.seekForward(10_000)
                        showOsd()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    playerManager.togglePlayPause()
                    showOsd()
                    return true
                }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (isNextEpisodeOverlayVisible) {
                        cancelNextEpisodeOverlay()
                        return true
                    }
                    if (isSideDrawerOpen) {
                        hideSideDrawer()
                        return true
                    }
                    saveCurrentProgress(sync = true)
                    finish()
                    return true
                }
            }
        }
        resetOsdTimer()
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isNextEpisodeOverlayVisible) {
            cancelNextEpisodeOverlay()
            return
        }
        if (isSideDrawerOpen) {
            hideSideDrawer()
            return
        }
        saveCurrentProgress(sync = true)
        finish()
    }

    private fun updateProgressUI() {
        val exo = playerManager.player ?: return
        val duration = exo.duration
        val position = exo.currentPosition
        val buffered = exo.bufferedPosition

        if (duration > 0 && !isTrackingSeekBar) {
            playerSeekBar.max = duration.toInt()
            playerSeekBar.progress = position.toInt()
            playerSeekBar.secondaryProgress = buffered.toInt()
            tvCurrentTime.text = formatTime(position)
            tvTotalDuration.text = formatTime(duration)
        }

        if (duration > 60_000L && hasNextQueuedEpisode() && !hasCancelledNextEpForCurrent && !isNextEpisodeOverlayVisible) {
            val remaining = duration - position
            if (remaining in 1L..15_000L) {
                showNextEpisodeOverlay()
            }
        }
    }

    private fun formatTime(millis: Long): String {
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

    private fun startProgressUpdates() {
        progressHandler.removeCallbacks(progressRunnable)
        progressHandler.post(progressRunnable)
    }

    private fun stopProgressUpdates() {
        progressHandler.removeCallbacks(progressRunnable)
    }

    private fun showOsd() {
        if (!isOsdVisible) {
            isOsdVisible = true
            layoutOsd.animate().cancel()
            layoutOsd.alpha = 0f
            layoutOsd.translationY = 18f
            layoutOsd.visibility = View.VISIBLE
            layoutOsd.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .setInterpolator(uiInterpolator)
                .start()
        }
        updateProgressUI()
        resetOsdTimer()
    }

    private fun hideOsd() {
        if (!isOsdVisible) return
        isOsdVisible = false
        layoutOsd.animate().cancel()
        layoutOsd.animate()
            .alpha(0f)
            .translationY(18f)
            .setDuration(180L)
            .setInterpolator(uiInterpolator)
            .withEndAction {
                if (!isOsdVisible) {
                    layoutOsd.visibility = View.GONE
                }
            }
            .start()
    }

    private fun resetOsdTimer() {
        osdHandler.removeCallbacks(hideOsdRunnable)
        scheduleHideOsd()
    }

    private fun scheduleHideOsd() {
        osdHandler.postDelayed(hideOsdRunnable, 5000)
    }

    private fun showSideDrawer() {
        if (isSideDrawerOpen) return
        isSideDrawerOpen = true
        sideChannelDrawer.animate().cancel()
        sideChannelDrawer.alpha = 0f
        sideChannelDrawer.translationX = -48f
        sideChannelDrawer.visibility = View.VISIBLE
        sideChannelDrawer.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(180L)
            .setInterpolator(uiInterpolator)
            .start()
        rvQuickChannels.requestFocus()
    }

    private fun hideSideDrawer() {
        if (!isSideDrawerOpen) return
        isSideDrawerOpen = false
        sideChannelDrawer.animate().cancel()
        sideChannelDrawer.animate()
            .alpha(0f)
            .translationX(-48f)
            .setDuration(180L)
            .setInterpolator(uiInterpolator)
            .withEndAction {
                if (!isSideDrawerOpen) {
                    sideChannelDrawer.visibility = View.GONE
                }
            }
            .start()
    }

    private fun toggleSideDrawer() {
        if (isSideDrawerOpen) {
            hideSideDrawer()
        } else {
            showSideDrawer()
        }
    }

    // PlaybackListener callbacks
    override fun onPlaybackStateChanged(isPlaying: Boolean, isBuffering: Boolean) {
        loadingSpinner.visibility = if (isBuffering) View.VISIBLE else View.GONE
        btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        if (isPlaying) {
            tvError.visibility = View.GONE
            if (currentStreamType != AppConstants.TYPE_LIVE) {
                startProgressUpdates()
            }
        }
    }

    override fun onVideoSizeChanged(width: Int, height: Int, resolutionBadge: String) {
        tvQualityBadge.text = resolutionBadge
    }

    override fun onError(errorMessage: String, isRetrying: Boolean) {
        tvError.visibility = View.VISIBLE
        tvError.text = errorMessage
    }

    override fun onPositionDiscontinuity(currentPositionMs: Long, durationMs: Long) {
        updateProgressUI()
    }

    override fun onPlaybackEnded() {
        if (currentStreamType != AppConstants.TYPE_LIVE && currentStreamId > 0) {
            watchProgressManager.markCompleted(currentStreamId)
            watchNextSynced = true
            TvChannelSyncScheduler.enqueueWatchNextSync(this)
        }
        if (hasNextQueuedEpisode() && !hasCancelledNextEpForCurrent && !isNextEpisodeOverlayVisible) {
            showNextEpisodeOverlay()
        }
    }

    private fun hasNextQueuedEpisode(): Boolean {
        val nextIndex = currentQueueIndex + 1
        return currentStreamType == AppConstants.TYPE_SERIES &&
            nextIndex < episodeQueueIds.size &&
            nextIndex < episodeQueueTitles.size &&
            nextIndex < episodeQueueUrls.size
    }

    private fun showNextEpisodeOverlay() {
        if (!hasNextQueuedEpisode() || isNextEpisodeOverlayVisible || isFinishing || isDestroyed) return
        val nextIndex = currentQueueIndex + 1
        val nextTitle = episodeQueueTitles[nextIndex]

        tvNextEpTitle.text = nextTitle
        tvNextEpCountdown.text = "قسمت بعدی تا 10 ثانیه دیگر"
        pbNextEpCountdown.max = 100
        pbNextEpCountdown.progress = 100

        isNextEpisodeOverlayVisible = true
        val offsetPx = 24f * resources.displayMetrics.density
        nextEpisodeOverlay.animate().cancel()
        nextEpisodeOverlay.alpha = 0f
        nextEpisodeOverlay.translationY = offsetPx
        nextEpisodeOverlay.visibility = View.VISIBLE
        nextEpisodeOverlay.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(200L)
            .setInterpolator(uiInterpolator)
            .start()

        btnPlayNextNow.post {
            if (isNextEpisodeOverlayVisible) {
                btnPlayNextNow.requestFocus()
            }
        }

        nextEpisodeJob?.cancel()
        nextEpisodeJob = lifecycleScope.launch {
            val totalSteps = 100
            for (step in totalSteps downTo 1) {
                val secondsRemaining = ((step + 9) / 10).coerceAtLeast(1)
                tvNextEpCountdown.text = "قسمت بعدی تا $secondsRemaining ثانیه دیگر"
                pbNextEpCountdown.progress = step
                delay(100L)
            }
            playNextQueuedEpisode()
        }
    }

    private fun hideNextEpisodeOverlay() {
        nextEpisodeJob?.cancel()
        nextEpisodeJob = null
        if (!isNextEpisodeOverlayVisible) return
        isNextEpisodeOverlayVisible = false
        val offsetPx = 24f * resources.displayMetrics.density
        nextEpisodeOverlay.animate().cancel()
        nextEpisodeOverlay.animate()
            .alpha(0f)
            .translationY(offsetPx)
            .setDuration(180L)
            .setInterpolator(uiInterpolator)
            .withEndAction {
                if (!isNextEpisodeOverlayVisible) {
                    nextEpisodeOverlay.visibility = View.GONE
                }
            }
            .start()
    }

    private fun cancelNextEpisodeOverlay() {
        hasCancelledNextEpForCurrent = true
        hideNextEpisodeOverlay()
    }

    private fun playNextQueuedEpisode() {
        if (!hasNextQueuedEpisode()) {
            hideNextEpisodeOverlay()
            return
        }
        nextEpisodeJob?.cancel()
        nextEpisodeJob = null

        if (currentStreamId > 0) {
            watchProgressManager.markCompleted(currentStreamId)
        }

        currentQueueIndex++
        currentStreamId = episodeQueueIds[currentQueueIndex]
        val nextTitle = episodeQueueTitles[currentQueueIndex]
        val nextUrl = episodeQueueUrls[currentQueueIndex]
        val nextExt = episodeQueueExts.getOrNull(currentQueueIndex)?.takeIf { it.isNotBlank() } ?: "mp4"

        hasCancelledNextEpForCurrent = false
        watchNextSynced = false
        tvStreamName.text = nextTitle
        hideNextEpisodeOverlay()

        if (seriesId > 0) {
            watchProgressManager.recordLastSeen(AppConstants.TYPE_SERIES, seriesId)
            watchProgressManager.recordLastEpisode(seriesId, currentStreamId, nextTitle, nextExt)
        }
        TvChannelSyncScheduler.enqueueWatchNextSync(this)

        val resumePos = watchProgressManager.getResumePosition(currentStreamId)
        playerManager.playStream(nextUrl, resumePos)
        showOsd()
    }

    private fun saveCurrentProgress(sync: Boolean) {
        if (currentStreamType == AppConstants.TYPE_LIVE || currentStreamId <= 0) return
        val exo = playerManager.player ?: return
        val pos = exo.currentPosition
        val dur = exo.duration
        if (dur > 0L && pos >= 0L) {
            watchProgressManager.saveProgress(currentStreamId, pos, dur, commitSync = sync)
            if (sync && !watchNextSynced) {
                watchNextSynced = true
                TvChannelSyncScheduler.enqueueWatchNextSync(this)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        watchNextSynced = false
        if (currentStreamType == AppConstants.TYPE_LIVE) {
            if (playerManager.player?.isPlaying != true && currentStreamId > 0) {
                playerManager.playStream(sessionManager.buildLiveStreamUrl(currentStreamId))
            }
        } else {
            playerManager.player?.play()
            startProgressUpdates()
        }
    }

    override fun onPause() {
        super.onPause()
        saveCurrentProgress(sync = true)
        if (currentStreamType == AppConstants.TYPE_LIVE) {
            // Release live connection immediately so max_connections=1 doesn't block with 403
            playerManager.stop()
        } else {
            playerManager.player?.pause()
        }
        stopProgressUpdates()
    }

    override fun onStop() {
        super.onStop()
        saveCurrentProgress(sync = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        saveCurrentProgress(sync = true)
        epgJob?.cancel()
        nextEpisodeJob?.cancel()
        osdHandler.removeCallbacks(hideOsdRunnable)
        stopProgressUpdates()
        playerManager.release()
    }

    companion object {
        const val EXTRA_STREAM_ID = "extra_stream_id"
        const val EXTRA_STREAM_NAME = "extra_stream_name"
        const val EXTRA_STREAM_URL = "extra_stream_url"
        const val EXTRA_STREAM_TYPE = "extra_stream_type"
        const val EXTRA_CATEGORY_ID = "extra_category_id"
        const val EXTRA_START_FROM_ZERO = "extra_start_from_zero"
        const val EXTRA_SERIES_ID = "extra_series_id"
        const val EXTRA_EPISODE_QUEUE_IDS = "extra_episode_queue_ids"
        const val EXTRA_EPISODE_QUEUE_TITLES = "extra_episode_queue_titles"
        const val EXTRA_EPISODE_QUEUE_URLS = "extra_episode_queue_urls"
        const val EXTRA_EPISODE_QUEUE_EXTS = "extra_episode_queue_exts"
        const val EXTRA_EPISODE_QUEUE_INDEX = "extra_episode_queue_index"
    }
}
