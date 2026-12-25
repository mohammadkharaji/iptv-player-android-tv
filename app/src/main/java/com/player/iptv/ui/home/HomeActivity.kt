package com.player.iptv.ui.home

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.databinding.ActivityHomeBinding
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.ui.live.LiveChannelsActivity
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.settings.SettingsActivity
import com.player.iptv.ui.tv.TvDialogHelper
import com.player.iptv.ui.tv.TvFocusHelper
import com.player.iptv.ui.update.UpdateDialog
import com.player.iptv.ui.vod.VodDetailActivity
import com.player.iptv.ui.vod.VodListActivity
import com.player.iptv.util.EpisodeQueueBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HomeActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHomeBinding

    private val viewModel: HomeViewModel by lazy {
        ViewModelProvider(
            this,
            HomeViewModel.factory((application as IptvApplication).container),
        )[HomeViewModel::class.java]
    }

    private lateinit var continueWatchingAdapter: HomePosterAdapter
    private lateinit var recentMoviesAdapter: HomePosterAdapter
    private lateinit var recentSeriesAdapter: HomePosterAdapter

    private var heroRotateJob: Job? = null
    private var lastHeroBindingSignature: Triple<Int, Int, Int>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initViews()
        setupShelves()
        setupListeners()
        setupBackHandler()
        observeViewModel()

        viewModel.checkAndAutoSync(AppDatabase.needsResyncV2(this))
        viewModel.checkForAppUpdate(force = false)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
        startHeroAutoRotate()
    }

    override fun onPause() {
        super.onPause()
        heroRotateJob?.cancel()
    }

    private fun initViews() {
        TvFocusHelper.attachButtonFocus(binding.btnRefresh)
        TvFocusHelper.attachButtonFocus(binding.btnSettings)
        TvFocusHelper.attachButtonFocus(binding.btnExitApp)
        TvFocusHelper.attachButtonFocus(binding.btnHeroPlay)
        TvFocusHelper.attachButtonFocus(binding.btnHeroNext)

        TvFocusHelper.attachCardFocus(binding.cardLiveTv)
        TvFocusHelper.attachCardFocus(binding.cardMovies)
        TvFocusHelper.attachCardFocus(binding.cardSeries)
        TvFocusHelper.attachCardFocus(binding.cardFavorites)

        binding.btnHeroPlay.post {
            binding.btnHeroPlay.requestFocus()
        }
    }

    private fun setupShelves() {
        continueWatchingAdapter =
            HomePosterAdapter(
                onClick = { item -> viewModel.openContinueWatchingItem(item.stream) },
            )
        binding.rvContinueWatching.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvContinueWatching.adapter = continueWatchingAdapter

        recentMoviesAdapter =
            HomePosterAdapter(
                onClick = { item -> openVodDetail(item.stream) },
            )
        binding.rvRecentMovies.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvRecentMovies.adapter = recentMoviesAdapter

        recentSeriesAdapter =
            HomePosterAdapter(
                onClick = { item -> openVodDetail(item.stream) },
            )
        binding.rvRecentSeries.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvRecentSeries.adapter = recentSeriesAdapter
    }

    private fun setupListeners() {
        binding.btnHeroPlay.setOnClickListener {
            val state = viewModel.uiState.value
            val current = state.heroItems.getOrNull(state.currentHeroIndex)
            if (current != null) {
                openVodDetail(current)
            } else {
                startActivity(
                    Intent(this, VodListActivity::class.java).apply {
                        putExtra(AppConstants.EXTRA_CONTENT_TYPE, AppConstants.TYPE_MOVIE)
                    },
                )
            }
        }

        binding.btnHeroNext.setOnClickListener {
            if (viewModel.uiState.value.heroItems.size > 1) {
                viewModel.nextHero()
                startHeroAutoRotate()
            }
        }

        binding.cardLiveTv.setOnClickListener {
            startActivity(Intent(this, LiveChannelsActivity::class.java))
        }

        binding.cardMovies.setOnClickListener {
            startActivity(
                Intent(this, VodListActivity::class.java).apply {
                    putExtra(AppConstants.EXTRA_CONTENT_TYPE, AppConstants.TYPE_MOVIE)
                },
            )
        }

        binding.cardSeries.setOnClickListener {
            startActivity(
                Intent(this, VodListActivity::class.java).apply {
                    putExtra(AppConstants.EXTRA_CONTENT_TYPE, AppConstants.TYPE_SERIES)
                },
            )
        }

        binding.cardFavorites.setOnClickListener {
            startActivity(
                Intent(this, LiveChannelsActivity::class.java).apply {
                    putExtra(AppConstants.EXTRA_FILTER_FAVORITES, true)
                },
            )
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnRefresh.setOnClickListener {
            viewModel.refreshData()
        }

        binding.btnExitApp.setOnClickListener {
            performExitApp()
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    performExitApp()
                }
            },
        )
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        renderUiState(state)
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        handleEvent(event)
                    }
                }
            }
        }
    }

    private fun renderUiState(state: HomeUiState) {
        binding.tvLiveCount.text = getString(R.string.home_live_count, state.liveCount)
        binding.tvMovieCount.text = getString(R.string.home_movie_count, state.movieCount)
        binding.tvSeriesCount.text = getString(R.string.home_series_count, state.seriesCount)
        binding.btnRefresh.isEnabled = !state.isSyncing

        if (state.continueWatching.isNotEmpty()) {
            binding.sectionContinueWatching.visibility = View.VISIBLE
            continueWatchingAdapter.submitList(state.continueWatching)
        } else {
            binding.sectionContinueWatching.visibility = View.GONE
            continueWatchingAdapter.submitList(emptyList())
        }

        if (state.recentMovies.isNotEmpty()) {
            binding.sectionRecentMovies.visibility = View.VISIBLE
            recentMoviesAdapter.submitList(state.recentMovies)
        } else {
            binding.sectionRecentMovies.visibility = View.GONE
            recentMoviesAdapter.submitList(emptyList())
        }

        if (state.recentSeries.isNotEmpty()) {
            binding.sectionRecentSeries.visibility = View.VISIBLE
            recentSeriesAdapter.submitList(state.recentSeries)
        } else {
            binding.sectionRecentSeries.visibility = View.GONE
            recentSeriesAdapter.submitList(emptyList())
        }

        val heroItems = state.heroItems
        if (heroItems.isNotEmpty()) {
            val safeIndex = state.currentHeroIndex.coerceIn(0, heroItems.lastIndex)
            val currentHero = heroItems[safeIndex]
            binding.btnHeroNext.visibility = if (heroItems.size > 1) View.VISIBLE else View.GONE
            val signature = Triple(currentHero.streamId, safeIndex, heroItems.size)
            if (lastHeroBindingSignature != signature) {
                lastHeroBindingSignature = signature
                bindHeroItem(currentHero, heroItems.size, safeIndex)
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && heroRotateJob?.isActive != true) {
                    startHeroAutoRotate()
                }
            }
        } else {
            lastHeroBindingSignature = null
            binding.btnHeroNext.visibility = View.GONE
            if (binding.layoutHeroDots.childCount > 0) {
                binding.layoutHeroDots.removeAllViews()
            }
            heroRotateJob?.cancel()
        }
    }

    @OptIn(UnstableApi::class)
    private fun handleEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.ShowToast -> {
                Toast.makeText(this, event.message, Toast.LENGTH_SHORT).show()
            }
            is HomeEvent.AvailableUpdate -> {
                if (!isFinishing && !isDestroyed) {
                    val container = (application as IptvApplication).container
                    UpdateDialog.show(
                        activity = this,
                        updateManager = container.appUpdateManager,
                        info = event.info,
                        isManualCheck = false,
                    )
                }
            }
            is HomeEvent.LaunchPlayer -> {
                val intent =
                    Intent(this, PlayerActivity::class.java).apply {
                        putExtra(AppConstants.EXTRA_STREAM_ID, event.streamId)
                        putExtra(AppConstants.EXTRA_STREAM_NAME, event.streamName)
                        putExtra(AppConstants.EXTRA_STREAM_URL, event.streamUrl)
                        putExtra(AppConstants.EXTRA_STREAM_TYPE, event.streamType)
                        putExtra(AppConstants.EXTRA_START_FROM_ZERO, event.startFromZero)
                        if (event.seriesId != null) {
                            EpisodeQueueBuilder.applyToIntent(this, event.seriesId, event.queue)
                        }
                    }
                startActivity(intent)
            }
            is HomeEvent.LaunchVodDetail -> {
                openVodDetail(event.stream)
            }
            HomeEvent.SyncSucceeded -> {
                AppDatabase.clearNeedsResyncV2(this)
                TvChannelSyncScheduler.enqueueImmediateSync(this)
            }
        }
    }

    private fun bindHeroItem(
        stream: StreamEntity,
        totalCount: Int,
        activeIndex: Int,
    ) {
        val isSeries = stream.streamType == AppConstants.TYPE_SERIES
        binding.tvHeroBadge.text =
            getString(
                if (isSeries) R.string.home_hero_new_series else R.string.home_hero_new_movie,
            )
        binding.tvHeroTitle.text = stream.name

        val cleanRating = stream.rating?.trim()
        val typeLabel =
            getString(
                if (isSeries) R.string.home_hero_type_series else R.string.home_hero_type_movie,
            )
        binding.tvHeroMeta.text =
            if (!cleanRating.isNullOrEmpty() && cleanRating != "0" && cleanRating != "0.0") {
                getString(R.string.home_hero_meta_rating, cleanRating, typeLabel)
            } else {
                getString(R.string.home_hero_meta_featured, typeLabel)
            }

        val fallbackArt = if (isSeries) R.drawable.art_apple_series else R.drawable.art_apple_movies
        if (!stream.streamIcon.isNullOrBlank()) {
            binding.ivHeroBackdrop.load(stream.streamIcon) {
                crossfade(350)
                error(fallbackArt)
            }
        } else {
            binding.ivHeroBackdrop.setImageResource(fallbackArt)
        }

        renderHeroDots(totalCount, activeIndex)
    }

    private fun renderHeroDots(
        count: Int,
        activeIndex: Int,
    ) {
        if (count <= 1) {
            if (binding.layoutHeroDots.childCount > 0) {
                binding.layoutHeroDots.removeAllViews()
            }
            return
        }

        val density = resources.displayMetrics.density
        val activeColor = ContextCompat.getColor(this, R.color.accent_primary)
        val inactiveColor = Color.parseColor("#59FFFFFF")
        val activeWidth = (22 * density).toInt()
        val inactiveWidth = (7 * density).toInt()
        val dotHeight = (7 * density).toInt()
        val marginStartPx = (5 * density).toInt()
        val cornerRadiusPx = 4f * density

        if (binding.layoutHeroDots.childCount != count) {
            binding.layoutHeroDots.removeAllViews()
            repeat(count) {
                val dot =
                    View(this).apply {
                        layoutParams =
                            LinearLayout.LayoutParams(inactiveWidth, dotHeight).apply {
                                marginStart = marginStartPx
                            }
                        background =
                            GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = cornerRadiusPx
                                setColor(inactiveColor)
                            }
                    }
                binding.layoutHeroDots.addView(dot)
            }
        }

        for (index in 0 until count) {
            val dot = binding.layoutHeroDots.getChildAt(index)
            val isActive = index == activeIndex
            val targetWidth = if (isActive) activeWidth else inactiveWidth
            val lp = dot.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && lp.width != targetWidth) {
                lp.width = targetWidth
                dot.layoutParams = lp
            }
            (dot.background as? GradientDrawable)?.setColor(
                if (isActive) activeColor else inactiveColor,
            )
        }
    }

    private fun startHeroAutoRotate() {
        heroRotateJob?.cancel()
        if (viewModel.uiState.value.heroItems.size <= 1) return
        heroRotateJob =
            lifecycleScope.launch {
                while (isActive) {
                    delay(AppConstants.HERO_ROTATE_INTERVAL_MS)
                    if (!binding.btnHeroNext.hasFocus() && viewModel.uiState.value.heroItems.size > 1) {
                        viewModel.nextHero()
                    }
                }
            }
    }

    private fun openVodDetail(stream: StreamEntity) {
        val intent =
            Intent(this, VodDetailActivity::class.java).apply {
                putExtra(AppConstants.EXTRA_STREAM_ID, stream.streamId)
                putExtra(AppConstants.EXTRA_STREAM_NAME, stream.name)
                putExtra(AppConstants.EXTRA_STREAM_ICON, stream.streamIcon)
                putExtra(AppConstants.EXTRA_STREAM_TYPE, stream.streamType)
                putExtra(AppConstants.EXTRA_CONTAINER, stream.containerExtension)
            }
        startActivity(intent)
    }

    private fun performExitApp() {
        TvDialogHelper.showConfirmDialog(
            context = this,
            icon = "⏻",
            title = getString(R.string.home_exit_title),
            message = getString(R.string.home_exit_message),
            confirmText = getString(R.string.home_exit_confirm),
            confirmTextColor = getColor(R.color.accent_orange),
        ) {
            finishAffinity()
        }
    }
}
