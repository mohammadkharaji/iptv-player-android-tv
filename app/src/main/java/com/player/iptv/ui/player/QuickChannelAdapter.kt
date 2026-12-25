package com.player.iptv.ui.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.R
import com.player.iptv.data.db.dao.ChannelListItem
import com.player.iptv.databinding.ItemQuickChannelBinding

class QuickChannelAdapter(
    private val onChannelSelected: (ChannelListItem) -> Unit,
) : ListAdapter<ChannelListItem, QuickChannelAdapter.ViewHolder>(QuickChannelDiffCallback) {
    companion object {
        private const val PAYLOAD_ACTIVE = 1

        private val QuickChannelDiffCallback =
            object : DiffUtil.ItemCallback<ChannelListItem>() {
                override fun areItemsTheSame(
                    oldItem: ChannelListItem,
                    newItem: ChannelListItem,
                ): Boolean = oldItem.streamId == newItem.streamId && oldItem.streamType == newItem.streamType

                override fun areContentsTheSame(
                    oldItem: ChannelListItem,
                    newItem: ChannelListItem,
                ): Boolean = oldItem == newItem
            }
    }

    private var activeStreamId: Int = -1

    fun submitList(
        list: List<ChannelListItem>,
        currentActiveId: Int,
    ) {
        setActiveStreamId(currentActiveId)
        super.submitList(list)
    }

    fun setActiveStreamId(streamId: Int) {
        val oldId = activeStreamId
        if (oldId == streamId) return
        activeStreamId = streamId
        val list = currentList
        val oldIndex = list.indexOfFirst { it.streamId == oldId }
        val newIndex = list.indexOfFirst { it.streamId == streamId }
        if (oldIndex != -1) notifyItemChanged(oldIndex, PAYLOAD_ACTIVE)
        if (newIndex != -1) notifyItemChanged(newIndex, PAYLOAD_ACTIVE)
    }

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding =
            ItemQuickChannelBinding.inflate(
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
        holder.bind(channel, channel.streamId == activeStreamId)
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.isNotEmpty()) {
            val channel = getItem(position)
            if (payloads.any { it == PAYLOAD_ACTIVE }) {
                holder.updateActive(channel.streamId == activeStreamId)
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    inner class ViewHolder(
        private val binding: ItemQuickChannelBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var boundChannel: ChannelListItem? = null

        init {
            binding.root.setOnClickListener {
                boundChannel?.let(onChannelSelected)
            }
        }

        fun updateActive(isActive: Boolean) {
            binding.indicatorActive.visibility = if (isActive) View.VISIBLE else View.GONE
        }

        fun bind(
            channel: ChannelListItem,
            isActive: Boolean,
        ) {
            boundChannel = channel
            binding.tvChannelName.text = channel.name
            val pos = bindingAdapterPosition
            val fallbackNum = if (pos != RecyclerView.NO_POSITION) pos + 1 else 1
            binding.tvChannelNum.text = if (channel.num > 0) channel.num.toString() else fallbackNum.toString()
            updateActive(isActive)

            if (!channel.streamIcon.isNullOrEmpty()) {
                binding.ivChannelLogo.load(channel.streamIcon) {
                    size(128, 128)
                    crossfade(true)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                binding.ivChannelLogo.setImageResource(R.drawable.bg_tv_card)
            }
        }
    }
}
