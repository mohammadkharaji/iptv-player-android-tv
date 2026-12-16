package com.player.iptv.ui.home

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.core.update.UpdateCheckResult
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.data.repository.SyncProgress
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.ui.live.LiveChannelsActivity
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.settings.SettingsActivity
import com.player.iptv.ui.tv.TvDialogHelper
import com.player.iptv.ui.tv.TvFocusHelper
import com.player.iptv.ui.update.UpdateDialog
import com.player.iptv.ui.vod.VodDetailActivity
import com.player.iptv.ui.vod.VodListActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeActivity : AppCompatActivity() {

    private lateinit var sessionManager: SessionManager
    private lateinit var iptvRepository: IptvRepository
    private lateinit var watchProgressManager: WatchProgressManager

    // Header Controls
    private lateinit var btnRefresh: Button
    private lateinit var btnSettings: Button
    private lateinit var btnExitApp: Button

    // Hero Carousel Views
    private lateinit var ivHeroBackdrop: ImageView
    private lateinit var tvHeroBadge: TextView
    private lateinit var tvHeroMeta: TextView
    private lateinit var tvHeroTitle: TextView
    private lateinit var btnHeroPlay: Button
    private lateinit var btnHeroNext: Button
    private lateinit var layoutHeroDots: LinearLayout

    // Quick Nav Strip
    private lateinit var cardLiveTv: View
    private lateinit var cardMovies: View
    private lateinit var cardSeries: View
    private lateinit var cardFavorites: View
    private lateinit var tvLiveCount: TextView
    private lateinit var tvMovieCount: TextView
    private lateinit var tvSeriesCount: TextView

    // Horizontal Shelves
    private lateinit var sectionContinueWatching: View
    private lateinit var rvContinueWatching: RecyclerView
    private lateinit var sectionRecentMovies: View
    private lateinit var rvRecentMovies: RecyclerView
    private lateinit var sectionRecentSeries: View
    private lateinit var rvRecentSeries: RecyclerView

    private lateinit var continueWatchingAdapter: HomePosterAdapter
    private lateinit var recentMoviesAdapter: HomePosterAdapter
    private lateinit var recentSeriesAdapter: HomePosterAdapter

    private var heroItems: List<StreamEntity> = emptyList()
    private var currentHeroIndex: Int = 0
    private var heroRotateJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        sessionManager = SessionManager(this)
        watchProgressManager = WatchProgressManager(this)
        iptvRepository = IptvRepository(
            (application as IptvApplication).database,
            sessionManager
        )

        initViews()
        setupShelves()
        setupListeners()
        observeCounts()
        loadShelves()
        refreshContinueWatching()
        checkAndAutoSync()
        checkForAppUpdate()
    }

    override fun onResume() {
        super.onResume()
        refreshContinueWatching()
        startHeroAutoRotate()
    }

    override fun onPause() {
        super.onPause()
        heroRotateJob?.cancel()
    }

    private fun initViews() {
        btnRefresh = findViewById(R.id.btnRefresh)
        btnSettings = findViewById(R.id.btnSettings)
        btnExitApp = findViewById(R.id.btnExitApp)

        ivHeroBackdrop = findViewById(R.id.ivHeroBackdrop)
        tvHeroBadge = findViewById(R.id.tvHeroBadge)
        tvHeroMeta = findViewById(R.id.tvHeroMeta)
        tvHeroTitle = findViewById(R.id.tvHeroTitle)
        btnHeroPlay = findViewById(R.id.btnHeroPlay)
        btnHeroNext = findViewById(R.id.btnHeroNext)
        layoutHeroDots = findViewById(R.id.layoutHeroDots)

        cardLiveTv = findViewById(R.id.cardLiveTv)
        cardMovies = findViewById(R.id.cardMovies)
        cardSeries = findViewById(R.id.cardSeries)
        cardFavorites = findViewById(R.id.cardFavorites)

        tvLiveCount = findViewById(R.id.tvLiveCount)
        tvMovieCount = findViewById(R.id.tvMovieCount)
        tvSeriesCount = findViewById(R.id.tvSeriesCount)

        sectionContinueWatching = findViewById(R.id.sectionContinueWatching)
        rvContinueWatching = findViewById(R.id.rvContinueWatching)
        sectionRecentMovies = findViewById(R.id.sectionRecentMovies)
        rvRecentMovies = findViewById(R.id.rvRecentMovies)
        sectionRecentSeries = findViewById(R.id.sectionRecentSeries)
        rvRecentSeries = findViewById(R.id.rvRecentSeries)

        TvFocusHelper.attachButtonFocus(btnRefresh)
        TvFocusHelper.attachButtonFocus(btnSettings)
        TvFocusHelper.attachButtonFocus(btnExitApp)
        TvFocusHelper.attachButtonFocus(btnHeroPlay)
        TvFocusHelper.attachButtonFocus(btnHeroNext)

        TvFocusHelper.attachCardFocus(cardLiveTv)
        TvFocusHelper.attachCardFocus(cardMovies)
        TvFocusHelper.attachCardFocus(cardSeries)
        TvFocusHelper.attachCardFocus(cardFavorites)

        btnHeroPlay.post {
            btnHeroPlay.requestFocus()
        }
    }

    private fun setupShelves() {
        continueWatchingAdapter = HomePosterAdapter(
            onClick = { item -> openContinueWatchingItem(item.stream) }
        )
        rvContinueWatching.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvContinueWatching.adapter = continueWatchingAdapter

        recentMoviesAdapter = HomePosterAdapter(
            onClick = { item -> openVodDetail(item.stream) }
        )
        rvRecentMovies.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvRecentMovies.adapter = recentMoviesAdapter

        recentSeriesAdapter = HomePosterAdapter(
            onClick = { item -> openVodDetail(item.stream) }
        )
        rvRecentSeries.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvRecentSeries.adapter = recentSeriesAdapter
    }

    private fun setupListeners() {
        btnHeroPlay.setOnClickListener {
            val current = heroItems.getOrNull(currentHeroIndex)
            if (current != null) {
                openVodDetail(current)
            } else {
                startActivity(Intent(this, VodListActivity::class.java).apply {
                    putExtra(VodListActivity.EXTRA_CONTENT_TYPE, AppConstants.TYPE_MOVIE)
                })
            }
        }

        btnHeroNext.setOnClickListener {
            if (heroItems.size > 1) {
                currentHeroIndex = (currentHeroIndex + 1) % heroItems.size
                bindHeroItem(heroItems[currentHeroIndex])
            }
        }

        cardLiveTv.setOnClickListener {
            startActivity(Intent(this, LiveChannelsActivity::class.java))
        }

        cardMovies.setOnClickListener {
            startActivity(Intent(this, VodListActivity::class.java).apply {
                putExtra(VodListActivity.EXTRA_CONTENT_TYPE, AppConstants.TYPE_MOVIE)
            })
        }

        cardSeries.setOnClickListener {
            startActivity(Intent(this, VodListActivity::class.java).apply {
                putExtra(VodListActivity.EXTRA_CONTENT_TYPE, AppConstants.TYPE_SERIES)
            })
        }

        cardFavorites.setOnClickListener {
            startActivity(Intent(this, LiveChannelsActivity::class.java).apply {
                putExtra(LiveChannelsActivity.EXTRA_FILTER_FAVORITES, true)
            })
        }

        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnRefresh.setOnClickListener {
            refreshData()
        }

        btnExitApp.setOnClickListener {
            performExitApp()
        }
    }

    private fun observeCounts() {
        val db = (application as IptvApplication).database

        lifecycleScope.launch {
            db.streamDao().observeStreamCountByType(AppConstants.TYPE_LIVE).collectLatest { count ->
                tvLiveCount.text = "$count شبکه"
            }
        }

        lifecycleScope.launch {
            db.streamDao().observeStreamCountByType(AppConstants.TYPE_MOVIE).collectLatest { count ->
                tvMovieCount.text = "$count فیلم"
            }
        }

        lifecycleScope.launch {
            db.streamDao().observeStreamCountByType(AppConstants.TYPE_SERIES).collectLatest { count ->
                tvSeriesCount.text = "$count سریال"
            }
        }
    }

    private fun loadShelves() {
        val db = (application as IptvApplication).database
        lifecycleScope.launch {
            val (recentMovies, recentSeries) = withContext(Dispatchers.IO) {
                val movies = db.streamDao().getRecentStreamsWithPoster(AppConstants.TYPE_MOVIE, 15)
                val series = db.streamDao().getRecentStreamsWithPoster(AppConstants.TYPE_SERIES, 15)
                movies to series
            }

            if (recentMovies.isNotEmpty()) {
                sectionRecentMovies.visibility = View.VISIBLE
                recentMoviesAdapter.submitList(recentMovies.map { HomePosterItem(it) })
            } else {
                sectionRecentMovies.visibility = View.GONE
            }

            if (recentSeries.isNotEmpty()) {
                sectionRecentSeries.visibility = View.VISIBLE
                recentSeriesAdapter.submitList(recentSeries.map { HomePosterItem(it) })
            } else {
                sectionRecentSeries.visibility = View.GONE
            }

            // Build interleaved hero carousel items (up to 6 featured recent movies & series)
            val featured = mutableListOf<StreamEntity>()
            val maxPairs = 3
            for (i in 0 until maxPairs) {
                recentMovies.getOrNull(i)?.let { featured.add(it) }
                recentSeries.getOrNull(i)?.let { featured.add(it) }
            }
            heroItems = featured
            if (heroItems.isNotEmpty()) {
                currentHeroIndex = currentHeroIndex.coerceIn(0, heroItems.lastIndex)
                bindHeroItem(heroItems[currentHeroIndex])
                btnHeroNext.visibility = if (heroItems.size > 1) View.VISIBLE else View.GONE
                startHeroAutoRotate()
            } else {
                btnHeroNext.visibility = View.GONE
                layoutHeroDots.removeAllViews()
            }
        }
    }

    private fun refreshContinueWatching() {
        val db = (application as IptvApplication).database
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                val movieIds = watchProgressManager.getLastSeenIds(AppConstants.TYPE_MOVIE)
                val seriesIds = watchProgressManager.getLastSeenIds(AppConstants.TYPE_SERIES)
                val combinedIds = (movieIds + seriesIds).distinct()
                if (combinedIds.isEmpty()) return@withContext emptyList<HomePosterItem>()

                val streamMap = db.streamDao().getStreamsByIds(combinedIds).associateBy { it.streamId }
                val candidates = mutableListOf<Pair<Long, HomePosterItem>>()

                for (id in movieIds) {
                    val stream = streamMap[id] ?: continue
                    val status = watchProgressManager.getWatchStatus(id)
                    if (status.isInProgress) {
                        val ts = watchProgressManager.getLastSeenTimestamp(AppConstants.TYPE_MOVIE, id)
                        candidates.add(
                            ts to HomePosterItem(
                                stream = stream,
                                progressPercent = status.progressPercent,
                                subtitle = "${status.progressPercent}٪ تماشا شده"
                            )
                        )
                    }
                }

                for (id in seriesIds) {
                    val stream = streamMap[id] ?: continue
                    val lastEp = watchProgressManager.getLastEpisode(id) ?: continue
                    val epStatus = watchProgressManager.getWatchStatus(lastEp.episodeId)
                    val ts = watchProgressManager.getLastSeenTimestamp(AppConstants.TYPE_SERIES, id)
                    val progress = if (epStatus.isInProgress) epStatus.progressPercent else if (epStatus.isWatched) 100 else 10
                    candidates.add(
                        ts to HomePosterItem(
                            stream = stream,
                            progressPercent = progress,
                            subtitle = lastEp.title.ifBlank { "ادامه سریال" }
                        )
                    )
                }

                candidates
                    .sortedByDescending { it.first }
                    .take(15)
                    .map { it.second }
            }

            if (items.isNotEmpty()) {
                sectionContinueWatching.visibility = View.VISIBLE
                continueWatchingAdapter.submitList(items)
            } else {
                sectionContinueWatching.visibility = View.GONE
                continueWatchingAdapter.submitList(emptyList())
            }
        }
    }

    private fun bindHeroItem(stream: StreamEntity) {
        val isSeries = stream.streamType == AppConstants.TYPE_SERIES
        tvHeroBadge.text = if (isSeries) "سریال جدید" else "فیلم جدید"
        tvHeroTitle.text = stream.name

        val cleanRating = stream.rating?.trim()
        val typeLabel = if (isSeries) "سریال" else "فیلم سینمایی"
        tvHeroMeta.text = if (!cleanRating.isNullOrEmpty() && cleanRating != "0" && cleanRating != "0.0") {
            "★ $cleanRating  •  $typeLabel"
        } else {
            "پیشنهاد ویژه  •  $typeLabel"
        }

        val fallbackArt = if (isSeries) R.drawable.art_apple_series else R.drawable.art_apple_movies
        if (!stream.streamIcon.isNullOrBlank()) {
            ivHeroBackdrop.load(stream.streamIcon) {
                crossfade(350)
                error(fallbackArt)
            }
        } else {
            ivHeroBackdrop.setImageResource(fallbackArt)
        }

        renderHeroDots()
    }

    private fun renderHeroDots() {
        layoutHeroDots.removeAllViews()
        if (heroItems.size <= 1) return

        val density = resources.displayMetrics.density
        val activeColor = ContextCompat.getColor(this, R.color.accent_primary)
        val inactiveColor = Color.parseColor("#59FFFFFF")

        heroItems.indices.forEach { index ->
            val isActive = index == currentHeroIndex
            val dot = View(this).apply {
                val w = ((if (isActive) 22 else 7) * density).toInt()
                val h = (7 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(w, h).apply {
                    marginStart = (5 * density).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 4f * density
                    setColor(if (isActive) activeColor else inactiveColor)
                }
            }
            layoutHeroDots.addView(dot)
        }
    }

    private fun startHeroAutoRotate() {
        heroRotateJob?.cancel()
        if (heroItems.size <= 1) return
        heroRotateJob = lifecycleScope.launch {
            while (isActive) {
                delay(8_000L)
                if (!btnHeroPlay.hasFocus() && !btnHeroNext.hasFocus() && heroItems.size > 1) {
                    currentHeroIndex = (currentHeroIndex + 1) % heroItems.size
                    bindHeroItem(heroItems[currentHeroIndex])
                }
            }
        }
    }

    private fun openVodDetail(stream: StreamEntity) {
        val intent = Intent(this, VodDetailActivity::class.java).apply {
            putExtra(VodDetailActivity.EXTRA_STREAM_ID, stream.streamId)
            putExtra(VodDetailActivity.EXTRA_STREAM_NAME, stream.name)
            putExtra(VodDetailActivity.EXTRA_STREAM_ICON, stream.streamIcon)
            putExtra(VodDetailActivity.EXTRA_STREAM_TYPE, stream.streamType)
            putExtra(VodDetailActivity.EXTRA_CONTAINER, stream.containerExtension)
        }
        startActivity(intent)
    }

    @OptIn(UnstableApi::class)
    private fun openContinueWatchingItem(stream: StreamEntity) {
        if (stream.streamType == AppConstants.TYPE_SERIES) {
            val lastEp = watchProgressManager.getLastEpisode(stream.streamId)
            if (lastEp != null) {
                val url = sessionManager.buildSeriesStreamUrl(lastEp.episodeId, lastEp.containerExt)
                val intent = Intent(this, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_STREAM_ID, lastEp.episodeId)
                    putExtra(PlayerActivity.EXTRA_STREAM_NAME, lastEp.title.ifBlank { stream.name })
                    putExtra(PlayerActivity.EXTRA_STREAM_URL, url)
                    putExtra(PlayerActivity.EXTRA_STREAM_TYPE, AppConstants.TYPE_SERIES)
                    putExtra(PlayerActivity.EXTRA_START_FROM_ZERO, false)
                }
                startActivity(intent)
            } else {
                openVodDetail(stream)
            }
        } else {
            val ext = stream.containerExtension?.ifBlank { "mp4" } ?: "mp4"
            val url = sessionManager.buildVodStreamUrl(stream.streamId, ext)
            val intent = Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_STREAM_ID, stream.streamId)
                putExtra(PlayerActivity.EXTRA_STREAM_NAME, stream.name)
                putExtra(PlayerActivity.EXTRA_STREAM_URL, url)
                putExtra(PlayerActivity.EXTRA_STREAM_TYPE, AppConstants.TYPE_MOVIE)
                putExtra(PlayerActivity.EXTRA_START_FROM_ZERO, false)
            }
            startActivity(intent)
        }
    }

    private fun checkAndAutoSync() {
        val db = (application as IptvApplication).database
        lifecycleScope.launch {
            val count = db.categoryDao().getCategoriesCount()
            if (count == 0) {
                refreshData()
            }
        }
    }

    private fun checkForAppUpdate() {
        val updateManager = AppUpdateManager(this)
        lifecycleScope.launch {
            val result = updateManager.checkForUpdate(force = false)
            if (result is UpdateCheckResult.Available && !isFinishing && !isDestroyed) {
                UpdateDialog.show(
                    activity = this@HomeActivity,
                    updateManager = updateManager,
                    info = result.info,
                    isManualCheck = false
                )
            }
        }
    }

    private fun refreshData() {
        Toast.makeText(this, "در حال به‌روزرسانی محتوا...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            iptvRepository.syncAll { progress ->
                runOnUiThread {
                    when (progress) {
                        is SyncProgress.Completed -> {
                            TvChannelSyncScheduler.enqueueImmediateSync(this@HomeActivity)
                            loadShelves()
                            Toast.makeText(this@HomeActivity, "همگام‌سازی انجام شد", Toast.LENGTH_SHORT).show()
                        }
                        is SyncProgress.Failed -> {
                            Toast.makeText(this@HomeActivity, "خطا: ${progress.error}", Toast.LENGTH_SHORT).show()
                        }
                        else -> {}
                    }
                }
            }
        }
    }

    private fun performExitApp() {
        TvDialogHelper.showConfirmDialog(
            context = this,
            icon = "⏻",
            title = "خروج از برنامه",
            message = "آیا می‌خواهید از برنامه E&M Player Pro خارج شوید؟",
            confirmText = "خروج از برنامه",
            confirmTextColor = getColor(R.color.accent_orange)
        ) {
            finishAffinity()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        performExitApp()
    }
}
