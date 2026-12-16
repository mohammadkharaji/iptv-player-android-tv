package com.player.iptv.ui.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.R
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.ui.tv.TvFocusHelper

data class HomePosterItem(
    val stream: StreamEntity,
    val progressPercent: Int = 0,
    val subtitle: String? = null
)

class HomePosterAdapter(
    private val onClick: (HomePosterItem) -> Unit,
    private val onFocused: ((HomePosterItem) -> Unit)? = null
) : ListAdapter<HomePosterItem, HomePosterAdapter.ViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_home_poster, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivPoster: ImageView = itemView.findViewById(R.id.ivHomePoster)
        private val tvRating: TextView = itemView.findViewById(R.id.tvHomePosterRating)
        private val pbProgress: ProgressBar = itemView.findViewById(R.id.pbHomePosterProgress)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvHomePosterTitle)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvHomePosterSubtitle)

        init {
            if (onFocused != null) {
                itemView.setOnFocusChangeListener { v, hasFocus ->
                    TvFocusHelper.animateCardFocus(v, hasFocus)
                    if (hasFocus) {
                        val pos = bindingAdapterPosition
                        if (pos in 0 until itemCount) {
                            onFocused.invoke(getItem(pos))
                        }
                    }
                }
            } else {
                TvFocusHelper.attachCardFocus(itemView)
            }
        }

        fun bind(item: HomePosterItem) {
            val stream = item.stream
            tvTitle.text = stream.name

            if (!stream.streamIcon.isNullOrBlank()) {
                ivPoster.load(stream.streamIcon) {
                    size(284, 424)
                    crossfade(150)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                ivPoster.setImageResource(R.drawable.bg_tv_card)
            }

            val cleanRating = stream.rating?.trim()
            if (!cleanRating.isNullOrEmpty() && cleanRating != "0" && cleanRating != "0.0") {
                tvRating.text = "★ $cleanRating"
                tvRating.visibility = View.VISIBLE
            } else {
                tvRating.visibility = View.GONE
            }

            if (item.progressPercent > 0) {
                pbProgress.progress = item.progressPercent.coerceIn(1, 100)
                pbProgress.visibility = View.VISIBLE
            } else {
                pbProgress.visibility = View.GONE
            }

            if (!item.subtitle.isNullOrBlank()) {
                tvSubtitle.text = item.subtitle
                tvSubtitle.visibility = View.VISIBLE
            } else {
                tvSubtitle.visibility = View.GONE
            }

            itemView.setOnClickListener {
                onClick(item)
            }
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<HomePosterItem>() {
            override fun areItemsTheSame(oldItem: HomePosterItem, newItem: HomePosterItem): Boolean =
                oldItem.stream.streamId == newItem.stream.streamId &&
                    oldItem.stream.streamType == newItem.stream.streamType

            override fun areContentsTheSame(oldItem: HomePosterItem, newItem: HomePosterItem): Boolean =
                oldItem == newItem
        }
    }
}
