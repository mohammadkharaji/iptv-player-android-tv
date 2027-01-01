package com.player.iptv.ui.live

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.R
import com.player.iptv.data.db.dao.ChannelListItem
import com.player.iptv.databinding.ItemTvChannelBinding
import com.player.iptv.ui.tv.TvFocusHelper

class ChannelAdapter(
    private val onChannelClick: (ChannelListItem) -> Unit,
    private val onChannelFocused: (ChannelListItem) -> Unit,
    private val onFavoriteToggle: (ChannelListItem) -> Unit,
) : ListAdapter<ChannelListItem, ChannelAdapter.ViewHolder>(ChannelDiffCallback) {
    companion object {
        private const val PAYLOAD_PLAYING = 1
        private const val PAYLOAD_SELECTED = 2
        private const val PAYLOAD_FAVORITE = 3

        private val ChannelDiffCallback =
            object : DiffUtil.ItemCallback<ChannelListItem>() {
                override fun areItemsTheSame(
                    oldItem: ChannelListItem,
                    newItem: ChannelListItem,
                ): Boolean = oldItem.streamId == newItem.streamId && oldItem.streamType == newItem.streamType

                override fun areContentsTheSame(
                    oldItem: ChannelListItem,
                    newItem: ChannelListItem,
                ): Boolean = oldItem == newItem

                override fun getChangePayload(
                    oldItem: ChannelListItem,
                    newItem: ChannelListItem,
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

    var selectedStreamId: Int = -1
        set(value) {
            val oldId = field
            field = value
            if (oldId != value) {
                val list = currentList
                val oldIndex = list.indexOfFirst { it.streamId == oldId }
                val newIndex = list.indexOfFirst { it.streamId == value }
                if (oldIndex != -1) notifyItemChanged(oldIndex, PAYLOAD_SELECTED)
                if (newIndex != -1) notifyItemChanged(newIndex, PAYLOAD_SELECTED)
            }
        }

    var playingStreamId: Int = -1
        set(value) {
            val oldId = field
            field = value
            if (oldId != value) {
                val list = currentList
                val oldIndex = list.indexOfFirst { it.streamId == oldId }
                val newIndex = list.indexOfFirst { it.streamId == value }
                if (oldIndex != -1) notifyItemChanged(oldIndex, PAYLOAD_PLAYING)
                if (newIndex != -1) notifyItemChanged(newIndex, PAYLOAD_PLAYING)
            }
        }

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding =
            ItemTvChannelBinding.inflate(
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
        val channel = getItem(position)
        holder.bind(
            channel = channel,
            isSelected = channel.streamId == selectedStreamId,
            isPlaying = channel.streamId == playingStreamId,
        )
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.isNotEmpty()) {
            val channel = getItem(position)
            for (p in payloads) {
                when (p) {
                    PAYLOAD_PLAYING -> holder.updatePlaying(channel.streamId == playingStreamId)
                    PAYLOAD_SELECTED -> holder.updateSelected(channel.streamId == selectedStreamId)
                    PAYLOAD_FAVORITE -> holder.updateFavorite(channel)
                }
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    inner class ViewHolder(
        private val binding: ItemTvChannelBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var boundChannel: ChannelListItem? = null

        init {
            binding.channelMainArea.setOnFocusChangeListener { v, hasFocus ->
                TvFocusHelper.animateFocus(v, hasFocus, 1.02f)
                if (hasFocus) {
                    boundChannel?.let(onChannelFocused)
                }
            }

            binding.ivFavorite.setOnFocusChangeListener { v, hasFocus ->
                TvFocusHelper.animateButtonFocus(v, hasFocus)
                if (hasFocus) {
                    boundChannel?.let(onChannelFocused)
                }
            }

            binding.ivFavorite.setOnClickListener {
                boundChannel?.let(onFavoriteToggle)
            }

            binding.channelMainArea.setOnClickListener {
                boundChannel?.let { channel ->
                    selectedStreamId = channel.streamId
                    onChannelClick(channel)
                }
            }

            binding.channelMainArea.setOnLongClickListener {
                boundChannel?.let { channel ->
                    onFavoriteToggle(channel)
                    true
                } ?: false
            }
        }

        fun updatePlaying(isPlaying: Boolean) {
            if (isPlaying) {
                binding.tvChannelEpg.visibility = View.VISIBLE
                binding.tvChannelEpg.text =
                    binding.root.context.getString(R.string.live_preview_playing)
            } else {
                binding.tvChannelEpg.visibility = View.GONE
            }
            binding.ivPlayingIndicator.visibility = if (isPlaying) View.VISIBLE else View.GONE
        }

        fun updateSelected(isSelected: Boolean) {
            binding.channelMainArea.isSelected = isSelected
        }

        fun updateFavorite(channel: ChannelListItem) {
            boundChannel = channel
            binding.ivFavorite.setImageResource(
                if (channel.isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
            )
        }

        fun bind(
            channel: ChannelListItem,
            isSelected: Boolean,
            isPlaying: Boolean,
        ) {
            boundChannel = channel
            val pos = bindingAdapterPosition
            val fallbackNum = if (pos != RecyclerView.NO_POSITION) pos + 1 else 1
            binding.tvChannelNum.text = if (channel.num > 0) channel.num.toString() else fallbackNum.toString()
            binding.tvChannelName.text = channel.name
            binding.channelMainArea.isSelected = isSelected

            updatePlaying(isPlaying)
            updateFavorite(channel)

            if (!channel.streamIcon.isNullOrEmpty()) {
                binding.ivChannelLogo.load(channel.streamIcon) {
                    size(96, 96)
                    crossfade(false)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                binding.ivChannelLogo.setImageResource(R.drawable.bg_tv_card)
            }
        }
    }
}
