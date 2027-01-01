package com.player.iptv.ui.vod

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import com.player.iptv.R
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.databinding.ItemTvVodCardBinding
import com.player.iptv.ui.tv.TvFocusHelper

class VodAdapter(
    private val onVodClick: (StreamEntity) -> Unit,
    private val onVodLongClick: ((StreamEntity) -> Unit)? = null,
    private val onRemoveLastSeen: ((StreamEntity) -> Unit)? = null,
) : PagingDataAdapter<StreamEntity, VodAdapter.ViewHolder>(DIFF_CALLBACK) {
    var isLastSeenMode: Boolean = false
        private set

    fun setLastSeenMode(enabled: Boolean) {
        if (isLastSeenMode == enabled) return
        isLastSeenMode = enabled
        val count = itemCount
        if (count > 0) {
            notifyItemRangeChanged(0, count, PAYLOAD_LAST_SEEN)
        }
    }

    fun indexOfItem(streamId: Int): Int = snapshot().items.indexOfFirst { it.streamId == streamId }

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding =
            ItemTvVodCardBinding.inflate(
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
        val item = getItem(position)
        if (item != null) {
            holder.bind(item)
        } else {
            holder.clear()
        }
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
            return
        }
        val item = getItem(position)
        if (item == null) {
            holder.clear()
            return
        }
        var handled = false
        for (payload in payloads) {
            when (payload) {
                PAYLOAD_FAVORITE -> {
                    holder.updateFavorite(item.isFavorite)
                    handled = true
                }
                PAYLOAD_LAST_SEEN -> {
                    holder.updateLastSeenMode(item)
                    handled = true
                }
            }
        }
        if (!handled) {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class ViewHolder(
        private val binding: ItemTvVodCardBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        val focusTarget: View
            get() = binding.vodCardMainArea

        init {
            TvFocusHelper.attachFocusAnimation(binding.vodCardMainArea, 1.04f)
            TvFocusHelper.attachButtonFocus(binding.btnVodRemoveLastSeen)
        }

        fun bind(item: StreamEntity) {
            binding.tvVodTitle.text = item.name
            val ratingText = item.rating?.trim().orEmpty()
            val ratingValue = ratingText.replace(',', '.').substringBefore('/').toDoubleOrNull()
            val showRating = ratingText.isNotEmpty() && (ratingValue == null || ratingValue > 0.0)
            binding.tvVodRating.text = if (showRating) "\u2066★ $ratingText\u2069" else ""
            binding.tvVodRating.visibility = if (showRating) View.VISIBLE else View.GONE
            updateFavorite(item.isFavorite)
            updateLastSeenMode(item)

            if (!item.streamIcon.isNullOrEmpty()) {
                binding.ivVodPoster.load(item.streamIcon) {
                    size(360, 430)
                    crossfade(false)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                binding.ivVodPoster.dispose()
                binding.ivVodPoster.setImageResource(R.drawable.bg_tv_card)
            }

            binding.vodCardMainArea.setOnClickListener {
                onVodClick(item)
            }

            binding.vodCardMainArea.setOnLongClickListener {
                onVodLongClick?.invoke(item)
                true
            }
        }

        fun updateFavorite(isFavorite: Boolean) {
            binding.ivVodFavoriteBadge.visibility = if (isFavorite) View.VISIBLE else View.GONE
        }

        fun updateLastSeenMode(item: StreamEntity) {
            if (isLastSeenMode) {
                binding.btnVodRemoveLastSeen.visibility = View.VISIBLE
                binding.btnVodRemoveLastSeen.isFocusable = true
                binding.btnVodRemoveLastSeen.setOnClickListener {
                    onRemoveLastSeen?.invoke(item)
                }
                binding.vodCardMainArea.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        (
                            keyCode == KeyEvent.KEYCODE_DEL ||
                                keyCode == KeyEvent.KEYCODE_FORWARD_DEL ||
                                keyCode == KeyEvent.KEYCODE_MENU
                        )
                    ) {
                        onVodLongClick?.invoke(item)
                        true
                    } else {
                        false
                    }
                }
            } else {
                binding.btnVodRemoveLastSeen.visibility = View.GONE
                binding.btnVodRemoveLastSeen.isFocusable = false
                binding.btnVodRemoveLastSeen.setOnClickListener(null)
                binding.vodCardMainArea.setOnKeyListener(null)
            }
        }

        fun clear() {
            binding.tvVodTitle.text = ""
            binding.tvVodRating.visibility = View.GONE
            binding.ivVodFavoriteBadge.visibility = View.GONE
            binding.btnVodRemoveLastSeen.visibility = View.GONE
            binding.btnVodRemoveLastSeen.isFocusable = false
            binding.btnVodRemoveLastSeen.setOnClickListener(null)
            binding.vodCardMainArea.setOnKeyListener(null)
            binding.vodCardMainArea.setOnClickListener(null)
            binding.vodCardMainArea.setOnLongClickListener(null)
            binding.ivVodPoster.dispose()
            binding.ivVodPoster.setImageResource(R.drawable.bg_tv_card)
        }
    }

    companion object {
        const val PAYLOAD_FAVORITE = "payload_favorite"
        const val PAYLOAD_LAST_SEEN = "payload_last_seen"

        private val DIFF_CALLBACK =
            object : DiffUtil.ItemCallback<StreamEntity>() {
                override fun areItemsTheSame(
                    oldItem: StreamEntity,
                    newItem: StreamEntity,
                ): Boolean =
                    oldItem.streamId == newItem.streamId &&
                        oldItem.streamType == newItem.streamType

                override fun areContentsTheSame(
                    oldItem: StreamEntity,
                    newItem: StreamEntity,
                ): Boolean = oldItem == newItem

                override fun getChangePayload(
                    oldItem: StreamEntity,
                    newItem: StreamEntity,
                ): Any? =
                    if (oldItem.isFavorite != newItem.isFavorite &&
                        oldItem.copy(isFavorite = newItem.isFavorite) == newItem
                    ) {
                        PAYLOAD_FAVORITE
                    } else {
                        null
                    }
            }
    }
}
