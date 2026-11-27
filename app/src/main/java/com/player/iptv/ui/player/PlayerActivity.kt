package com.player.iptv.ui.player

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RelativeLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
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
import com.player.iptv.player.AspectRatioMode
import com.player.iptv.player.IptvPlayerManager
import com.player.iptv.player.TrackHelper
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

    private lateinit var playerManager: IptvPlayerManager
    private lateinit var sessionManager: SessionManager
    private lateinit var watchProgressManager: com.player.iptv.core.session.WatchProgressManager
    private lateinit var quickChannelAdapter: QuickChannelAdapter

    private var currentStreamId: Int = -1
    private var currentStreamType: String = AppConstants.TYPE_LIVE
    private var currentCategoryId: String = ""
    private var allChannelsInGroup = listOf<StreamEntity>()
    private var currentChannelIndex = -1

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
        watchProgressManager = com.player.iptv.core.session.WatchProgressManager(this)

        // Read intent extras
        currentStreamId = intent.getIntExtra(EXTRA_STREAM_ID, -1)
        val streamName = intent.getStringExtra(EXTRA_STREAM_NAME) ?: "پخش زنده"
        val streamUrl = intent.getStringExtra(EXTRA_STREAM_URL)
        currentStreamType = intent.getStringExtra(EXTRA_STREAM_TYPE) ?: AppConstants.TYPE_LIVE
        currentCategoryId = intent.getStringExtra(EXTRA_CATEGORY_ID) ?: ""

        initViews(streamName)
        setupPlayer(streamUrl)
        setupQuickChannelDrawer()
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
            sideChannelDrawer.visibility = View.GONE
        }
        rvQuickChannels.layoutManager = LinearLayoutManager(this)
        rvQuickChannels.adapter = quickChannelAdapter

        // Load channel list for this category
        val db = (application as IptvApplication).database
        lifecycleScope.launch {
            db.streamDao().getStreamsByCategory(currentCategoryId).collectLatest { list ->
                allChannelsInGroup = list
                currentChannelIndex = list.indexOfFirst { it.streamId == currentStreamId }
                quickChannelAdapter.submitList(list, currentStreamId)
            }
        }
    }

    private fun playChannel(channel: StreamEntity) {
        currentStreamId = channel.streamId
        tvStreamName.text = channel.name
        val url = sessionManager.buildLiveStreamUrl(channel.streamId)
        playerManager.playStream(url)
        quickChannelAdapter.submitList(allChannelsInGroup, currentStreamId)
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
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> {
                    if (currentStreamType != AppConstants.TYPE_LIVE) {
                        playerManager.seekBackward(10_000)
                        showOsd()
                        return true
                    } else {
                        if (!isOsdVisible) {
                            toggleSideDrawer()
                            return true
                        }
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> {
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
                    if (sideChannelDrawer.visibility == View.VISIBLE) {
                        sideChannelDrawer.visibility = View.GONE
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
        if (sideChannelDrawer.visibility == View.VISIBLE) {
            sideChannelDrawer.visibility = View.GONE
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
            layoutOsd.visibility = View.VISIBLE
            isOsdVisible = true
        }
        updateProgressUI()
        resetOsdTimer()
    }

    private fun hideOsd() {
        layoutOsd.visibility = View.GONE
        isOsdVisible = false
    }

    private fun resetOsdTimer() {
        osdHandler.removeCallbacks(hideOsdRunnable)
        scheduleHideOsd()
    }

    private fun scheduleHideOsd() {
        osdHandler.postDelayed(hideOsdRunnable, 5000)
    }

    private fun toggleSideDrawer() {
        if (sideChannelDrawer.visibility == View.VISIBLE) {
            sideChannelDrawer.visibility = View.GONE
        } else {
            sideChannelDrawer.visibility = View.VISIBLE
            rvQuickChannels.requestFocus()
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
        }
    }

    private fun saveCurrentProgress(sync: Boolean) {
        if (currentStreamType == AppConstants.TYPE_LIVE || currentStreamId <= 0) return
        val exo = playerManager.player ?: return
        val pos = exo.currentPosition
        val dur = exo.duration
        if (dur > 0L && pos >= 0L) {
            watchProgressManager.saveProgress(currentStreamId, pos, dur, commitSync = sync)
        }
    }

    override fun onResume() {
        super.onResume()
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
    }
}
