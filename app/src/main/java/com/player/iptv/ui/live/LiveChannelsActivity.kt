package com.player.iptv.ui.live

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.SimpleItemAnimator
import coil.load
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.dao.ChannelListItem
import com.player.iptv.databinding.ActivityLiveChannelsBinding
import com.player.iptv.player.IptvPlayerManager
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class LiveChannelsActivity :
    AppCompatActivity(),
    IptvPlayerManager.PlaybackListener {
    private lateinit var binding: ActivityLiveChannelsBinding

    private val viewModel: LiveChannelsViewModel by lazy {
        ViewModelProvider(
            this,
            LiveChannelsViewModel.factory((application as IptvApplication).container),
        )[LiveChannelsViewModel::class.java]
    }

    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var miniPlayerManager: IptvPlayerManager

    private var skeletonAnimator: ObjectAnimator? = null
    private var lastDetailSignature: Pair<Int, String?>? = null
    private var initialMiniPlayerStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLiveChannelsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initViews()
        setupMiniPlayer()
        setupRecyclerViews()
        observeViewModel()
    }

    private fun initViews() {
        TvFocusHelper.attachButtonFocus(binding.btnWatchFullscreen)
        TvFocusHelper.attachButtonFocus(binding.btnChannelFavorite)

        binding.btnWatchFullscreen.setOnClickListener {
            viewModel.openFullscreenForSelected()
        }

        binding.btnChannelFavorite.setOnClickListener {
            viewModel.toggleSelectedFavorite()
        }
    }

    private fun setupMiniPlayer() {
        val container = (application as IptvApplication).container
        miniPlayerManager =
            IptvPlayerManager(
                context = this,
                isLiveStream = true,
                okHttpClientOverride = container.liveStreamOkHttpClient,
                enableMediaSession = false,
            ).apply {
                listener = this@LiveChannelsActivity
                initializePlayer(binding.miniPlayerView)
            }
    }

    private fun setupRecyclerViews() {
        categoryAdapter =
            CategoryAdapter { category ->
                viewModel.selectCategory(category)
            }
        binding.rvCategories.layoutManager = LinearLayoutManager(this)
        binding.rvCategories.setHasFixedSize(true)
        (binding.rvCategories.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvCategories.adapter = categoryAdapter

        channelAdapter =
            ChannelAdapter(
                onChannelClick = { channel ->
                    viewModel.onChannelClicked(channel)
                },
                onChannelFocused = { channel ->
                    viewModel.onChannelFocused(channel)
                },
                onFavoriteToggle = { channel ->
                    viewModel.toggleFavorite(channel)
                },
            )
        binding.rvChannels.layoutManager = LinearLayoutManager(this)
        binding.rvChannels.setHasFixedSize(true)
        (binding.rvChannels.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvChannels.adapter = channelAdapter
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
                    viewModel.epgState.collect { epg ->
                        binding.tvEpgProgramTitle.text = epg.title
                        binding.tvEpgProgramTime.text = epg.time
                        binding.tvEpgProgramDesc.text = epg.description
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

    private fun renderUiState(state: LiveChannelsUiState) {
        binding.tvTotalCategoriesCount.text =
            getString(R.string.categories_count_badge, state.rawCategoriesCount)
        binding.tvCurrentCategoryTitle.text = state.currentCategoryTitle

        if (state.categories.isNotEmpty()) {
            categoryAdapter.submitList(state.categories)
            categoryAdapter.setSelectedCategoryId(state.currentCategoryId)
        }

        showChannelSkeleton(state.isLoadingChannels)

        if (!state.isLoadingChannels && state.channels.isNotEmpty()) {
            binding.tvChannelsCount.visibility = View.VISIBLE
            binding.tvChannelsCount.text =
                getString(R.string.live_channels_count_badge, state.channels.size)
        } else {
            binding.tvChannelsCount.visibility = View.GONE
        }

        channelAdapter.submitList(state.channels)

        val selected = state.selectedChannel
        channelAdapter.selectedStreamId = selected?.streamId ?: -1
        channelAdapter.playingStreamId = state.playingChannel?.streamId ?: -1

        if (selected != null) {
            binding.tvDetailName.visibility = View.VISIBLE
            binding.tvDetailCategory.visibility = View.VISIBLE
            binding.btnWatchFullscreen.isEnabled = true
            binding.btnChannelFavorite.isEnabled = true
            renderSelectedChannelDetails(selected, state.currentCategoryTitle)
        } else if (!state.isLoadingChannels) {
            lastDetailSignature = null
            binding.tvDetailName.text = ""
            binding.tvDetailCategory.text = ""
            binding.ivDetailLogo.setImageResource(R.drawable.bg_tv_card)
            binding.btnWatchFullscreen.isEnabled = false
            binding.btnChannelFavorite.isEnabled = false
        }
    }

    private fun handleEvent(event: LiveChannelsEvent) {
        when (event) {
            is LiveChannelsEvent.ShowToast -> {
                Toast.makeText(this, event.message, Toast.LENGTH_SHORT).show()
            }
            is LiveChannelsEvent.PlayInMiniPlayer -> {
                initialMiniPlayerStarted = true
                playInMiniPlayer(event.channel, event.streamUrl)
            }
            is LiveChannelsEvent.OpenFullscreenPlayer -> {
                openPlayer(event.channel, event.streamUrl, event.categoryId)
            }
        }
    }

    private fun showChannelSkeleton(show: Boolean) {
        if (show) {
            binding.skeletonLiveChannels.visibility = View.VISIBLE
            if (TvFocusHelper.isReducedMotionEnabled(this)) {
                skeletonAnimator?.cancel()
                binding.skeletonLiveChannels.alpha = 0.7f
                return
            }
            if (skeletonAnimator == null) {
                skeletonAnimator =
                    ObjectAnimator
                        .ofFloat(
                            binding.skeletonLiveChannels,
                            View.ALPHA,
                            0.4f,
                            0.95f,
                        ).apply {
                            duration = 750
                            repeatMode = ValueAnimator.REVERSE
                            repeatCount = ValueAnimator.INFINITE
                        }
            }
            if (skeletonAnimator?.isRunning != true) {
                skeletonAnimator?.start()
            }
        } else {
            skeletonAnimator?.cancel()
            binding.skeletonLiveChannels.alpha = 1f
            binding.skeletonLiveChannels.visibility = View.GONE
        }
    }

    private fun updateChannelFavoriteIcon(isFavorite: Boolean) {
        binding.btnChannelFavorite.setImageResource(
            if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
        )
    }

    private fun renderSelectedChannelDetails(
        channel: ChannelListItem,
        categoryTitle: String,
    ) {
        updateChannelFavoriteIcon(channel.isFavorite)
        binding.tvDetailName.text = channel.name
        binding.tvDetailCategory.text = getString(R.string.live_detail_category_format, categoryTitle)

        val sig = channel.streamId to channel.streamIcon
        if (lastDetailSignature != sig) {
            lastDetailSignature = sig
            if (!channel.streamIcon.isNullOrEmpty()) {
                binding.ivDetailLogo.load(channel.streamIcon) {
                    size(128, 128)
                    crossfade(true)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                binding.ivDetailLogo.setImageResource(R.drawable.bg_tv_card)
            }
        }
    }

    private fun playInMiniPlayer(
        channel: ChannelListItem,
        streamUrl: String,
    ) {
        channelAdapter.playingStreamId = channel.streamId
        binding.tvMiniPlayerChannelTitle.text = channel.name
        binding.tvMiniPlayerQualityBadge.text = ""
        binding.tvMiniPlayerQualityBadge.visibility = View.GONE
        binding.miniLoadingSpinner.visibility = View.VISIBLE
        miniPlayerManager.playStream(streamUrl, title = channel.name)
    }

    private fun openPlayer(
        channel: ChannelListItem,
        streamUrl: String,
        categoryId: String,
    ) {
        miniPlayerManager.stop()
        val intent =
            Intent(this, PlayerActivity::class.java).apply {
                putExtra(AppConstants.EXTRA_STREAM_ID, channel.streamId)
                putExtra(AppConstants.EXTRA_STREAM_NAME, channel.name)
                putExtra(AppConstants.EXTRA_STREAM_URL, streamUrl)
                putExtra(AppConstants.EXTRA_STREAM_TYPE, AppConstants.TYPE_LIVE)
                putExtra(AppConstants.EXTRA_CATEGORY_ID, categoryId)
            }
        startActivity(intent)
    }

    // PlaybackListener Implementation
    override fun onPlaybackStateChanged(
        isPlaying: Boolean,
        isBuffering: Boolean,
    ) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                binding.miniLoadingSpinner.visibility = if (isBuffering) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onVideoSizeChanged(
        width: Int,
        height: Int,
        resolutionBadge: String,
    ) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val shortBadge =
                when {
                    resolutionBadge.isBlank() && width <= 0 && height <= 0 -> ""
                    height >= 2160 || width >= 3840 || resolutionBadge.startsWith("4K", ignoreCase = true) -> "4K"
                    height >= 1080 || width >= 1920 || resolutionBadge.startsWith("FHD", ignoreCase = true) -> "FHD"
                    height >= 720 || width >= 1280 || resolutionBadge.startsWith("HD", ignoreCase = true) -> "HD"
                    height > 0 || resolutionBadge.startsWith("SD", ignoreCase = true) -> "SD"
                    else -> ""
                }
            if (shortBadge.isBlank()) {
                binding.tvMiniPlayerQualityBadge.visibility = View.GONE
            } else {
                binding.tvMiniPlayerQualityBadge.text = shortBadge
                binding.tvMiniPlayerQualityBadge.visibility = View.VISIBLE
            }
        }
    }

    override fun onError(
        errorMessage: String,
        isRetrying: Boolean,
    ) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed && !isRetrying) {
                binding.miniLoadingSpinner.visibility = View.GONE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val playing = viewModel.uiState.value.playingChannel
        if (playing != null && (initialMiniPlayerStarted || !miniPlayerManager.isPlaying())) {
            lifecycleScope.launch {
                val url = viewModel.resolveLiveStreamUrl(playing.streamId)
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    initialMiniPlayerStarted = true
                    playInMiniPlayer(playing, url)
                }
            }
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
        miniPlayerManager.release()
    }

    companion object {
        const val CATEGORY_ALL = AppConstants.CATEGORY_ALL_CHANNELS
        const val CATEGORY_FAVORITES = AppConstants.CATEGORY_FAVORITE_CHANNELS
        const val EXTRA_FILTER_FAVORITES = AppConstants.EXTRA_FILTER_FAVORITES
        const val EXTRA_SHOW_EPG = AppConstants.EXTRA_SHOW_EPG
    }
}
