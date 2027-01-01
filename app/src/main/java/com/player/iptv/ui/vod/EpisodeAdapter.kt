package com.player.iptv.ui.vod

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import com.player.iptv.R
import com.player.iptv.data.model.EpisodeModel
import com.player.iptv.databinding.ItemTvEpisodeCardBinding
import com.player.iptv.ui.tv.TvFocusHelper

data class EpisodeUiModel(
    val episode: EpisodeModel,
    val resolvedThumbUrl: String?,
    val isWatched: Boolean,
    val isInProgress: Boolean,
    val progressPercent: Int,
)

class EpisodeAdapter(
    private val onEpisodeClick: (EpisodeModel) -> Unit,
) : ListAdapter<EpisodeUiModel, EpisodeAdapter.ViewHolder>(DIFF_CALLBACK) {
    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding =
            ItemTvEpisodeCardBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
    ) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.contains(PAYLOAD_WATCH_STATUS)) {
            holder.bindWatchStatus(getItem(position))
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    inner class ViewHolder(
        private val binding: ItemTvEpisodeCardBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            TvFocusHelper.attachFocusAnimation(binding.root, 1.06f)
        }

        fun bind(uiModel: EpisodeUiModel) {
            val episode = uiModel.episode
            val epInfo = episode.info

            // Title
            val context = binding.root.context
            binding.tvEpisodeTitle.text = episode.title?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.episode_number_title, episode.episodeNum)
            binding.tvEpisodeNumBadge.text =
                context.getString(R.string.episode_number_badge, episode.episodeNum)

            // Duration
            val dur = epInfo?.duration?.takeIf { it.isNotBlank() }
            if (dur != null) {
                binding.tvEpisodeDuration.visibility = View.VISIBLE
                binding.tvEpisodeDuration.text = dur
            } else {
                binding.tvEpisodeDuration.visibility = View.GONE
            }

            // Plot
            val plot = epInfo?.plot?.takeIf { it.isNotBlank() }
            if (plot != null) {
                binding.tvEpisodePlot.visibility = View.VISIBLE
                binding.tvEpisodePlot.text = plot
            } else {
                binding.tvEpisodePlot.visibility = View.GONE
            }

            // Image
            val imgUrl = uiModel.resolvedThumbUrl
            if (!imgUrl.isNullOrEmpty()) {
                binding.ivEpisodeThumb.load(imgUrl) {
                    size(568, 300)
                    crossfade(false)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                binding.ivEpisodeThumb.dispose()
                binding.ivEpisodeThumb.setImageResource(R.drawable.bg_tv_card)
            }

            bindWatchStatus(uiModel)

            binding.root.setOnClickListener {
                onEpisodeClick(episode)
            }
        }

        fun bindWatchStatus(uiModel: EpisodeUiModel) {
            val context = binding.root.context
            when {
                uiModel.isWatched -> {
                    binding.tvEpisodeWatchedBadge.visibility = View.VISIBLE
                    binding.tvEpisodeWatchedBadge.text =
                        context.getString(R.string.episode_watched_badge)
                    binding.tvEpisodeWatchedBadge.setTextColor(context.getColor(R.color.accent_emerald))
                    binding.pbEpisodeProgress.visibility = View.VISIBLE
                    binding.pbEpisodeProgress.progress = 100
                }
                uiModel.isInProgress -> {
                    binding.tvEpisodeWatchedBadge.visibility = View.VISIBLE
                    binding.tvEpisodeWatchedBadge.text =
                        context.getString(
                            R.string.episode_in_progress_badge,
                            uiModel.progressPercent,
                        )
                    binding.tvEpisodeWatchedBadge.setTextColor(context.getColor(R.color.accent_gold))
                    binding.pbEpisodeProgress.visibility = View.VISIBLE
                    binding.pbEpisodeProgress.progress = uiModel.progressPercent
                }
                else -> {
                    binding.tvEpisodeWatchedBadge.visibility = View.GONE
                    binding.pbEpisodeProgress.visibility = View.GONE
                }
            }
        }
    }

    companion object {
        const val PAYLOAD_WATCH_STATUS = "payload_watch_status"

        private val DIFF_CALLBACK =
            object : DiffUtil.ItemCallback<EpisodeUiModel>() {
                override fun areItemsTheSame(
                    oldItem: EpisodeUiModel,
                    newItem: EpisodeUiModel,
                ): Boolean {
                    val oldId = oldItem.episode.id
                    val newId = newItem.episode.id
                    return if (!oldId.isNullOrBlank() && !newId.isNullOrBlank()) {
                        oldId == newId
                    } else {
                        oldItem.episode.season == newItem.episode.season &&
                            oldItem.episode.episodeNum == newItem.episode.episodeNum
                    }
                }

                override fun areContentsTheSame(
                    oldItem: EpisodeUiModel,
                    newItem: EpisodeUiModel,
                ): Boolean = oldItem == newItem

                override fun getChangePayload(
                    oldItem: EpisodeUiModel,
                    newItem: EpisodeUiModel,
                ): Any? {
                    val onlyWatchStatusChanged =
                        oldItem.episode == newItem.episode &&
                            oldItem.resolvedThumbUrl == newItem.resolvedThumbUrl &&
                            (
                                oldItem.isWatched != newItem.isWatched ||
                                    oldItem.isInProgress != newItem.isInProgress ||
                                    oldItem.progressPercent != newItem.progressPercent
                            )
                    return if (onlyWatchStatusChanged) PAYLOAD_WATCH_STATUS else null
                }
            }
    }
}
