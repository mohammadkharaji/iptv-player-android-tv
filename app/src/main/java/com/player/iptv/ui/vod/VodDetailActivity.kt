package com.player.iptv.ui.vod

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
import com.player.iptv.data.model.SeasonModel
import com.player.iptv.databinding.ActivityVodDetailBinding
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.tv.TvFocusHelper
import com.player.iptv.util.EpisodeQueueBuilder
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class VodDetailActivity : AppCompatActivity() {
    private lateinit var binding: ActivityVodDetailBinding

    private val viewModel: VodDetailViewModel by lazy {
        ViewModelProvider(
            this,
            VodDetailViewModel.factory((application as IptvApplication).container),
        )[VodDetailViewModel::class.java]
    }

    private lateinit var seasonAdapter: SeasonAdapter
    private lateinit var episodeAdapter: EpisodeAdapter

    private var lastLoadedPosterUrl: String? = null
    private var lastSubmittedSeasons: List<SeasonModel> = emptyList()
    private var didFocusInitialSeason = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVodDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initViews()
        if (viewModel.uiState.value.isSeries) {
            setupSeriesUI()
        } else {
            setupMovieUI()
        }
        observeViewModel()
    }

    private fun initViews() {
        val state = viewModel.uiState.value
        binding.tvDetailTitle.text = state.title

        if (!state.posterUrl.isNullOrEmpty()) {
            lastLoadedPosterUrl = state.posterUrl
            binding.ivDetailPoster.load(state.posterUrl) {
                crossfade(true)
                placeholder(R.drawable.bg_tv_card)
                error(R.drawable.bg_tv_card)
            }
        }

        TvFocusHelper.attachFocusAnimation(binding.btnPlayVod, 1.05f)
        TvFocusHelper.attachFocusAnimation(binding.btnPlayFromStart, 1.05f)
        TvFocusHelper.attachFocusAnimation(binding.btnVodFavorite, 1.05f)

        binding.btnVodFavorite.setOnClickListener {
            viewModel.toggleFavorite()
        }
    }

    private fun setupMovieUI() {
        binding.btnPlayVod.visibility = View.VISIBLE
        binding.layoutSeriesSection.visibility = View.GONE
        binding.layoutSeriesLoading.visibility = View.GONE

        binding.btnPlayVod.setOnClickListener {
            viewModel.launchPrimaryCta(startFromZero = false)
        }

        binding.btnPlayFromStart.setOnClickListener {
            viewModel.launchPrimaryCta(startFromZero = true)
        }

        binding.btnPlayVod.requestFocus()
    }

    private fun setupSeriesUI() {
        binding.btnPlayVod.visibility = View.VISIBLE
        binding.layoutSeriesSection.visibility = View.VISIBLE
        binding.layoutSeriesLoading.visibility = View.VISIBLE

        binding.btnPlayVod.setOnClickListener {
            viewModel.launchPrimaryCta(startFromZero = false)
        }

        binding.btnPlayFromStart.setOnClickListener {
            viewModel.launchPrimaryCta(startFromZero = true)
        }

        seasonAdapter =
            SeasonAdapter { season ->
                viewModel.selectSeason(season)
            }
        binding.rvSeasons.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        (binding.rvSeasons.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvSeasons.adapter = seasonAdapter

        episodeAdapter =
            EpisodeAdapter { episode ->
                viewModel.playEpisode(episode)
            }
        binding.rvEpisodes.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        (binding.rvEpisodes.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvEpisodes.adapter = episodeAdapter
        binding.btnPlayVod.requestFocus()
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

    private fun renderUiState(state: VodDetailUiState) {
        binding.tvDetailTitle.text = state.title
        if (state.ratingText.isNotEmpty()) {
            binding.tvDetailRating.visibility = View.VISIBLE
            binding.tvDetailRating.text = state.ratingText
        } else {
            binding.tvDetailRating.visibility = View.GONE
        }
        if (!state.yearText.isNullOrEmpty()) {
            binding.tvDetailYear.visibility = View.VISIBLE
            binding.tvDetailYear.text = state.yearText
        } else {
            binding.tvDetailYear.visibility = View.GONE
        }
        if (state.genreText.isNotEmpty()) {
            binding.tvDetailGenre.text = state.genreText
        }
        if (!state.runTimeText.isNullOrEmpty()) {
            binding.tvDetailRunTime.visibility = View.VISIBLE
            binding.tvDetailRunTime.text = state.runTimeText
        } else {
            binding.tvDetailRunTime.visibility = View.GONE
        }
        binding.tvDetailPlot.text = state.plotText
        if (!state.castText.isNullOrEmpty()) {
            binding.tvDetailCast.visibility = View.VISIBLE
            binding.tvDetailCast.text = state.castText
        } else {
            binding.tvDetailCast.visibility = View.GONE
        }

        if (!state.posterUrl.isNullOrEmpty() && state.posterUrl != lastLoadedPosterUrl) {
            lastLoadedPosterUrl = state.posterUrl
            binding.ivDetailPoster.load(state.posterUrl) {
                crossfade(true)
                placeholder(R.drawable.bg_tv_card)
                error(R.drawable.bg_tv_card)
            }
        }

        updateFavoriteButton(state.isFavorite)
        binding.btnPlayVod.text = state.playButtonText
        binding.btnPlayFromStart.visibility = if (state.showPlayFromStart) View.VISIBLE else View.GONE

        if (state.isSeries) {
            binding.layoutSeriesLoading.visibility =
                if (state.isSeriesLoading) View.VISIBLE else View.GONE

            if (state.seasons.isNotEmpty()) {
                binding.tvTotalSeasonsBadge.visibility = View.VISIBLE
                binding.tvTotalSeasonsBadge.text =
                    getString(R.string.vod_seasons_count, state.seasons.size)
                if (state.seasons != lastSubmittedSeasons) {
                    lastSubmittedSeasons = state.seasons
                    seasonAdapter.submitList(state.seasons)
                    state.selectedSeasonNumber?.let { seasonAdapter.setSelectedSeasonNumber(it) }
                    if (!didFocusInitialSeason && currentFocus == null) {
                        didFocusInitialSeason = true
                        val targetIndex =
                            state.selectedSeasonNumber?.let { sel ->
                                state.seasons.indexOfFirst { it.seasonNumber == sel }.takeIf { it >= 0 }
                            } ?: 0
                        binding.rvSeasons.post {
                            if (currentFocus == null) {
                                binding.rvSeasons
                                    .findViewHolderForAdapterPosition(targetIndex)
                                    ?.itemView
                                    ?.requestFocus()
                            }
                        }
                    }
                } else {
                    state.selectedSeasonNumber?.let { seasonAdapter.setSelectedSeasonNumber(it) }
                }
            } else {
                binding.tvTotalSeasonsBadge.visibility = View.GONE
                binding.tvTotalSeasonsBadge.text = ""
            }

            binding.tvEpisodesHeader.text = state.episodesHeaderText
            binding.tvEpisodesCountBadge.text = state.episodesCountText

            if (state.episodes.isNotEmpty()) {
                binding.tvEpisodesEmpty.visibility = View.GONE
                binding.rvEpisodes.visibility = View.VISIBLE
                episodeAdapter.submitList(state.episodes)
            } else {
                episodeAdapter.submitList(emptyList())
                if (!state.episodesEmptyMessage.isNullOrEmpty()) {
                    binding.tvEpisodesEmpty.visibility = View.VISIBLE
                    binding.rvEpisodes.visibility = View.GONE
                    binding.tvEpisodesEmpty.text = state.episodesEmptyMessage
                } else {
                    binding.tvEpisodesEmpty.visibility = View.GONE
                }
            }
        }
    }

    private fun handleEvent(event: VodDetailEvent) {
        when (event) {
            is VodDetailEvent.ShowToast -> {
                Toast.makeText(this, event.message, Toast.LENGTH_SHORT).show()
            }
            is VodDetailEvent.LaunchPlayer -> {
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
        }
    }

    private fun updateFavoriteButton(isFavorite: Boolean) {
        binding.btnVodFavorite.text = getString(R.string.favorites)
        binding.btnVodFavorite.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (isFavorite) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark_outline,
            0,
            0,
            0,
        )
        binding.btnVodFavorite.setBackgroundResource(
            if (isFavorite) R.drawable.bg_detail_btn_glass_active else R.drawable.bg_detail_btn_glass,
        )
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
    }

    companion object {
        const val EXTRA_STREAM_ID = AppConstants.EXTRA_STREAM_ID
        const val EXTRA_STREAM_NAME = AppConstants.EXTRA_STREAM_NAME
        const val EXTRA_STREAM_ICON = AppConstants.EXTRA_STREAM_ICON
        const val EXTRA_STREAM_TYPE = AppConstants.EXTRA_STREAM_TYPE
        const val EXTRA_CONTAINER = AppConstants.EXTRA_CONTAINER
    }
}
