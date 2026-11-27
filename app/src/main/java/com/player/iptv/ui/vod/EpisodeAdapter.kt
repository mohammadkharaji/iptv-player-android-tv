package com.player.iptv.ui.vod

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.R
import com.player.iptv.data.model.EpisodeModel
import com.player.iptv.ui.tv.TvFocusHelper

class EpisodeAdapter(
    private val defaultCoverUrl: String?,
    private val onEpisodeClick: (EpisodeModel) -> Unit
) : RecyclerView.Adapter<EpisodeAdapter.ViewHolder>() {

    private val episodes = mutableListOf<EpisodeModel>()

    fun submitList(list: List<EpisodeModel>) {
        episodes.clear()
        episodes.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_episode_card, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(episodes[position])
    }

    override fun getItemCount(): Int = episodes.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivThumb: ImageView = itemView.findViewById(R.id.ivEpisodeThumb)
        private val tvDuration: TextView = itemView.findViewById(R.id.tvEpisodeDuration)
        private val tvEpisodeNumBadge: TextView = itemView.findViewById(R.id.tvEpisodeNumBadge)
        private val tvWatchedBadge: TextView = itemView.findViewById(R.id.tvEpisodeWatchedBadge)
        private val pbProgress: android.widget.ProgressBar = itemView.findViewById(R.id.pbEpisodeProgress)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvEpisodeTitle)
        private val tvPlot: TextView = itemView.findViewById(R.id.tvEpisodePlot)
        private val watchProgressManager = com.player.iptv.core.session.WatchProgressManager(itemView.context)

        init {
            TvFocusHelper.attachFocusAnimation(itemView, 1.06f)
        }

        fun bind(episode: EpisodeModel) {
            val epInfo = episode.info

            // Title
            tvTitle.text = episode.title.takeIf { it.isNotBlank() } ?: "قسمت ${episode.episodeNum}"
            tvEpisodeNumBadge.text = "E%02d".format(episode.episodeNum)

            // Duration
            val dur = epInfo?.duration?.takeIf { it.isNotBlank() }
            if (dur != null) {
                tvDuration.visibility = View.VISIBLE
                tvDuration.text = dur
            } else {
                tvDuration.visibility = View.GONE
            }

            // Plot
            val plot = epInfo?.plot?.takeIf { it.isNotBlank() }
            if (plot != null) {
                tvPlot.visibility = View.VISIBLE
                tvPlot.text = plot
            } else {
                tvPlot.visibility = View.GONE
            }

            // Image
            val imgUrl = epInfo?.movieImage?.takeIf { it.isNotBlank() } ?: defaultCoverUrl
            if (!imgUrl.isNullOrEmpty()) {
                ivThumb.load(imgUrl) {
                    crossfade(true)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                ivThumb.setImageResource(R.drawable.bg_tv_card)
            }

            // Watch Progress & Watched Indicator
            val epId = episode.id.toIntOrNull() ?: -1
            val watchStatus = watchProgressManager.getWatchStatus(epId)
            when {
                watchStatus.isWatched -> {
                    tvWatchedBadge.visibility = View.VISIBLE
                    tvWatchedBadge.text = "✓ دیده شده"
                    tvWatchedBadge.setTextColor(itemView.context.getColor(R.color.accent_emerald))
                    pbProgress.visibility = View.VISIBLE
                    pbProgress.progress = 100
                }
                watchStatus.isInProgress -> {
                    tvWatchedBadge.visibility = View.VISIBLE
                    tvWatchedBadge.text = "ادامه پخش (${watchStatus.progressPercent}%)"
                    tvWatchedBadge.setTextColor(itemView.context.getColor(R.color.accent_gold))
                    pbProgress.visibility = View.VISIBLE
                    pbProgress.progress = watchStatus.progressPercent
                }
                else -> {
                    tvWatchedBadge.visibility = View.GONE
                    pbProgress.visibility = View.GONE
                }
            }

            itemView.setOnClickListener {
                onEpisodeClick(episode)
            }
        }
    }
}
