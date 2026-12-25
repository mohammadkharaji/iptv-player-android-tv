package com.player.iptv.ui.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.R
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.databinding.ItemHomePosterBinding
import com.player.iptv.ui.tv.TvFocusHelper

data class HomePosterItem(
    val stream: StreamEntity,
    val progressPercent: Int = 0,
    val subtitle: String? = null,
)

class HomePosterAdapter(
    private val onClick: (HomePosterItem) -> Unit,
    private val onFocused: ((HomePosterItem) -> Unit)? = null,
) : ListAdapter<HomePosterItem, HomePosterAdapter.ViewHolder>(DIFF_CALLBACK) {
    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding =
            ItemHomePosterBinding.inflate(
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

    inner class ViewHolder(
        private val binding: ItemHomePosterBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            if (onFocused != null) {
                binding.root.setOnFocusChangeListener { v, hasFocus ->
                    TvFocusHelper.animateCardFocus(v, hasFocus)
                    if (hasFocus) {
                        val pos = bindingAdapterPosition
                        if (pos in 0 until itemCount) {
                            onFocused.invoke(getItem(pos))
                        }
                    }
                }
            } else {
                TvFocusHelper.attachCardFocus(binding.root)
            }
        }

        fun bind(item: HomePosterItem) {
            val stream = item.stream
            binding.tvHomePosterTitle.text = stream.name

            if (!stream.streamIcon.isNullOrBlank()) {
                binding.ivHomePoster.load(stream.streamIcon) {
                    size(284, 424)
                    crossfade(150)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                binding.ivHomePoster.setImageResource(R.drawable.bg_tv_card)
            }

            val cleanRating = stream.rating?.trim()
            if (!cleanRating.isNullOrEmpty() && cleanRating != "0" && cleanRating != "0.0") {
                binding.tvHomePosterRating.text = "★ $cleanRating"
                binding.tvHomePosterRating.visibility = View.VISIBLE
            } else {
                binding.tvHomePosterRating.visibility = View.GONE
            }

            if (item.progressPercent > 0) {
                binding.pbHomePosterProgress.progress = item.progressPercent.coerceIn(1, 100)
                binding.pbHomePosterProgress.visibility = View.VISIBLE
            } else {
                binding.pbHomePosterProgress.visibility = View.GONE
            }

            if (!item.subtitle.isNullOrBlank()) {
                binding.tvHomePosterSubtitle.text = item.subtitle
                binding.tvHomePosterSubtitle.visibility = View.VISIBLE
            } else {
                binding.tvHomePosterSubtitle.visibility = View.GONE
            }

            binding.root.setOnClickListener {
                onClick(item)
            }
        }
    }

    companion object {
        private val DIFF_CALLBACK =
            object : DiffUtil.ItemCallback<HomePosterItem>() {
                override fun areItemsTheSame(
                    oldItem: HomePosterItem,
                    newItem: HomePosterItem,
                ): Boolean =
                    oldItem.stream.streamId == newItem.stream.streamId &&
                        oldItem.stream.streamType == newItem.stream.streamType

                override fun areContentsTheSame(
                    oldItem: HomePosterItem,
                    newItem: HomePosterItem,
                ): Boolean = oldItem == newItem
            }
    }
}
