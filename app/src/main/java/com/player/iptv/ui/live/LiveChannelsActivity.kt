package com.player.iptv.ui.live

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.player.IptvPlayerManager
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class LiveChannelsActivity : AppCompatActivity(), IptvPlayerManager.PlaybackListener {

    private lateinit var iptvRepository: IptvRepository
    private lateinit var sessionManager: SessionManager

    // RecyclerViews & Adapters
    private lateinit var rvCategories: RecyclerView
    private lateinit var rvChannels: RecyclerView
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter

    // Headers & Labels
    private lateinit var tvTotalCategoriesCount: TextView
    private lateinit var tvCurrentCategoryTitle: TextView
    private lateinit var tvChannelsCount: TextView

    // Detail Pane
    private lateinit var ivDetailLogo: ImageView
    private lateinit var tvDetailName: TextView
    private lateinit var tvDetailCategory: TextView
    private lateinit var tvEpgProgramTitle: TextView
    private lateinit var tvEpgProgramTime: TextView
    private lateinit var tvEpgProgramDesc: TextView
    private lateinit var btnWatchFullscreen: Button
    private lateinit var btnChannelFavorite: android.widget.ImageButton

    // Mini Preview Player
    private lateinit var miniPlayerView: PlayerView
    private lateinit var miniLoadingSpinner: ProgressBar
    private lateinit var tvMiniPlayerChannelTitle: TextView
    private lateinit var miniPlayerManager: IptvPlayerManager

    private var selectedChannel: StreamEntity? = null
    private var currentlyPlayingChannel: StreamEntity? = null
    private var currentCategoryId: String = CATEGORY_ALL

    private var loadChannelsJob: Job? = null
    private var epgJob: Job? = null
    private var initialLoaded = false
    private lateinit var skeletonLiveChannels: View
    private var skeletonAnimator: android.animation.ObjectAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live_channels)

        sessionManager = SessionManager(this)
        iptvRepository = IptvRepository(
            (application as IptvApplication).database,
            sessionManager
        )

        initViews()
        setupMiniPlayer()
        setupRecyclerViews()
        loadCategories()
    }

    private fun initViews() {
        rvCategories = findViewById(R.id.rvCategories)
        rvChannels = findViewById(R.id.rvChannels)
        tvTotalCategoriesCount = findViewById(R.id.tvTotalCategoriesCount)
        tvCurrentCategoryTitle = findViewById(R.id.tvCurrentCategoryTitle)
        tvChannelsCount = findViewById(R.id.tvChannelsCount)

        ivDetailLogo = findViewById(R.id.ivDetailLogo)
        tvDetailName = findViewById(R.id.tvDetailName)
        tvDetailCategory = findViewById(R.id.tvDetailCategory)
        tvEpgProgramTitle = findViewById(R.id.tvEpgProgramTitle)
        tvEpgProgramTime = findViewById(R.id.tvEpgProgramTime)
        tvEpgProgramDesc = findViewById(R.id.tvEpgProgramDesc)
        btnWatchFullscreen = findViewById(R.id.btnWatchFullscreen)
        btnChannelFavorite = findViewById(R.id.btnChannelFavorite)

        miniPlayerView = findViewById(R.id.miniPlayerView)
        miniLoadingSpinner = findViewById(R.id.miniLoadingSpinner)
        tvMiniPlayerChannelTitle = findViewById(R.id.tvMiniPlayerChannelTitle)
        skeletonLiveChannels = findViewById(R.id.skeletonLiveChannels)

        TvFocusHelper.attachButtonFocus(btnWatchFullscreen)
        TvFocusHelper.attachButtonFocus(btnChannelFavorite)

        btnWatchFullscreen.setOnClickListener {
            selectedChannel?.let { openPlayer(it) }
        }

        btnChannelFavorite.setOnClickListener {
            selectedChannel?.let { ch ->
                val newFav = !ch.isFavorite
                val updated = ch.copy(isFavorite = newFav)
                selectedChannel = updated
                updateChannelFavoriteIcon(newFav)
                lifecycleScope.launch {
                    iptvRepository.toggleFavorite(ch.streamId, newFav)
                }
                android.widget.Toast.makeText(
                    this,
                    if (newFav) "به علاقه‌مندی‌ها اضافه شد" else "از علاقه‌مندی‌ها حذف شد",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun setupMiniPlayer() {
        miniPlayerManager = IptvPlayerManager(this, isLiveStream = true).apply {
            listener = this@LiveChannelsActivity
            initializePlayer(miniPlayerView)
        }
    }

    private fun setupRecyclerViews() {
        categoryAdapter = CategoryAdapter { category ->
            currentCategoryId = category.categoryId
            tvCurrentCategoryTitle.text = category.categoryName
            loadChannels(category.categoryId)
        }
        rvCategories.layoutManager = LinearLayoutManager(this)
        rvCategories.adapter = categoryAdapter

        channelAdapter = ChannelAdapter(
            onChannelClick = { channel ->
                if (currentlyPlayingChannel?.streamId == channel.streamId) {
                    // Second click on the same active channel opens fullscreen!
                    openPlayer(channel)
                } else {
                    // First click plays in the Mini Preview box
                    playInMiniPlayer(channel)
                }
            },
            onChannelFocused = { channel ->
                displayChannelDetails(channel)
            },
            onFavoriteToggle = { channel ->
                val newFav = !channel.isFavorite
                if (selectedChannel?.streamId == channel.streamId) {
                    selectedChannel = channel.copy(isFavorite = newFav)
                    updateChannelFavoriteIcon(newFav)
                }
                lifecycleScope.launch {
                    iptvRepository.toggleFavorite(channel.streamId, newFav)
                }
                android.widget.Toast.makeText(
                    this,
                    if (newFav) "به علاقه‌مندی‌ها اضافه شد" else "از علاقه‌مندی‌ها حذف شد",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        )
        rvChannels.layoutManager = LinearLayoutManager(this)
        rvChannels.adapter = channelAdapter
    }

    private fun playInMiniPlayer(channel: StreamEntity) {
        currentlyPlayingChannel = channel
        channelAdapter.playingStreamId = channel.streamId
        tvMiniPlayerChannelTitle.text = channel.name
        miniLoadingSpinner.visibility = View.VISIBLE

        val streamUrl = sessionManager.buildLiveStreamUrl(channel.streamId)
        miniPlayerManager.playStream(streamUrl)
    }

    private fun loadCategories() {
        val filterFav = intent.getBooleanExtra(EXTRA_FILTER_FAVORITES, false)

        lifecycleScope.launch {
            iptvRepository.getLiveCategories().collectLatest { list ->
                tvTotalCategoriesCount.text = "${list.size} دسته"

                val fullList = mutableListOf<CategoryEntity>()
                fullList.add(CategoryEntity(CATEGORY_ALL, "همه شبکه‌ها", AppConstants.TYPE_LIVE))
                fullList.add(CategoryEntity(CATEGORY_FAVORITES, "★ علاقه‌مندی‌ها", AppConstants.TYPE_LIVE))
                fullList.addAll(list)
                categoryAdapter.submitList(fullList)

                if (!initialLoaded) {
                    initialLoaded = true
                    if (filterFav) {
                        currentCategoryId = CATEGORY_FAVORITES
                        tvCurrentCategoryTitle.text = "علاقه‌مندی‌ها"
                        loadChannels(CATEGORY_FAVORITES)
                    } else {
                        loadChannels(CATEGORY_ALL)
                    }
                }
            }
        }
    }

    private fun showChannelSkeleton(show: Boolean) {
        if (show) {
            skeletonLiveChannels.visibility = View.VISIBLE
            if (skeletonAnimator == null) {
                skeletonAnimator = android.animation.ObjectAnimator.ofFloat(skeletonLiveChannels, View.ALPHA, 0.4f, 0.95f).apply {
                    duration = 750
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = android.animation.ValueAnimator.INFINITE
                }
            }
            skeletonAnimator?.start()
        } else {
            skeletonAnimator?.cancel()
            skeletonLiveChannels.visibility = View.GONE
        }
    }

    private fun loadChannels(categoryId: String) {
        val db = (application as IptvApplication).database
        loadChannelsJob?.cancel()
        showChannelSkeleton(true)
        tvChannelsCount.visibility = View.GONE
        loadChannelsJob = lifecycleScope.launch {
            val flow = when (categoryId) {
                CATEGORY_ALL -> db.streamDao().getStreamsByType(AppConstants.TYPE_LIVE)
                CATEGORY_FAVORITES -> db.streamDao().getFavoriteStreams()
                else -> db.streamDao().getStreamsByCategory(categoryId)
            }

            flow.collectLatest { channels ->
                showChannelSkeleton(false)
                if (channels.isNotEmpty()) {
                    tvChannelsCount.visibility = View.VISIBLE
                    tvChannelsCount.text = "${channels.size} شبکه"
                } else {
                    tvChannelsCount.visibility = View.GONE
                }
                channelAdapter.submitList(channels)
                if (channels.isNotEmpty()) {
                    displayChannelDetails(channels[0])
                    // Auto-start preview on first channel if nothing playing yet
                    if (currentlyPlayingChannel == null) {
                        playInMiniPlayer(channels[0])
                    }
                }
            }
        }
    }

    private fun updateChannelFavoriteIcon(isFavorite: Boolean) {
        btnChannelFavorite.setImageResource(
            if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
    }

    private fun displayChannelDetails(channel: StreamEntity) {
        selectedChannel = channel
        updateChannelFavoriteIcon(channel.isFavorite)
        tvDetailName.text = channel.name
        tvDetailCategory.text = "دسته: ${tvCurrentCategoryTitle.text}"

        if (!channel.streamIcon.isNullOrEmpty()) {
            ivDetailLogo.load(channel.streamIcon) {
                crossfade(true)
                placeholder(R.drawable.bg_tv_card)
                error(R.drawable.bg_tv_card)
            }
        } else {
            ivDetailLogo.setImageResource(R.drawable.bg_tv_card)
        }

        // Fetch on-demand EPG
        tvEpgProgramTitle.text = "در حال بارگذاری جدول پخش..."
        tvEpgProgramTime.text = ""
        tvEpgProgramDesc.text = ""

        epgJob?.cancel()
        epgJob = lifecycleScope.launch {
            // Debounce EPG network fetch during rapid D-pad scrolling
            delay(350L)
            channel.epgChannelId?.let { epgId ->
                iptvRepository.fetchChannelEpg(channel.streamId, epgId)
                val currentEpg = iptvRepository.getCurrentEpg(epgId)
                if (currentEpg != null) {
                    tvEpgProgramTitle.text = currentEpg.title
                    tvEpgProgramTime.text = "${currentEpg.startFormatted ?: ""} - ${currentEpg.endFormatted ?: ""}"
                    tvEpgProgramDesc.text = currentEpg.description ?: "توضیحاتی برای این برنامه ثبت نشده است."
                } else {
                    tvEpgProgramTitle.text = "اطلاعات برنامه در دسترس نیست"
                    tvEpgProgramDesc.text = "برای این شبکه جدول EPG فعالی یافت نشد."
                }
            } ?: run {
                tvEpgProgramTitle.text = "اطلاعات برنامه در دسترس نیست"
                tvEpgProgramDesc.text = "برای این شبکه شناسه EPG ثبت نشده است."
            }
        }
    }

    private fun openPlayer(channel: StreamEntity) {
        miniPlayerManager.stop()

        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_STREAM_ID, channel.streamId)
            putExtra(PlayerActivity.EXTRA_STREAM_NAME, channel.name)
            putExtra(PlayerActivity.EXTRA_STREAM_URL, sessionManager.buildLiveStreamUrl(channel.streamId))
            putExtra(PlayerActivity.EXTRA_STREAM_TYPE, AppConstants.TYPE_LIVE)
            putExtra(PlayerActivity.EXTRA_CATEGORY_ID, currentCategoryId)
        }
        startActivity(intent)
    }

    // PlaybackListener Implementation
    override fun onPlaybackStateChanged(isPlaying: Boolean, isBuffering: Boolean) {
        runOnUiThread {
            miniLoadingSpinner.visibility = if (isBuffering) View.VISIBLE else View.GONE
        }
    }

    override fun onVideoSizeChanged(width: Int, height: Int, resolutionBadge: String) {}

    override fun onError(errorMessage: String, isRetrying: Boolean) {
        runOnUiThread {
            if (!isRetrying) {
                miniLoadingSpinner.visibility = View.GONE
            }
        }
    }

    override fun onPositionDiscontinuity(currentPositionMs: Long, durationMs: Long) {}

    override fun onResume() {
        super.onResume()
        currentlyPlayingChannel?.let {
            playInMiniPlayer(it)
        }
    }

    override fun onPause() {
        super.onPause()
        miniPlayerManager.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        skeletonAnimator?.cancel()
        skeletonAnimator = null
        epgJob?.cancel()
        miniPlayerManager.release()
    }

    companion object {
        const val CATEGORY_ALL = "all_channels"
        const val CATEGORY_FAVORITES = "favorite_channels"
        const val EXTRA_FILTER_FAVORITES = "extra_filter_favorites"
        const val EXTRA_SHOW_EPG = "extra_show_epg"
    }
}
