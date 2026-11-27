package com.player.iptv.ui.live

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.R
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.ui.tv.TvFocusHelper

class ChannelAdapter(
    private val onChannelClick: (StreamEntity) -> Unit,
    private val onChannelFocused: (StreamEntity) -> Unit,
    private val onFavoriteToggle: (StreamEntity) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.ViewHolder>() {

    companion object {
        private const val PAYLOAD_PLAYING = 1
        private const val PAYLOAD_SELECTED = 2
    }

    private val channels = mutableListOf<StreamEntity>()
    private var selectedIndex = -1
    var playingStreamId: Int = -1
        set(value) {
            val oldId = field
            field = value
            if (oldId != value) {
                val oldIndex = channels.indexOfFirst { it.streamId == oldId }
                val newIndex = channels.indexOfFirst { it.streamId == value }
                if (oldIndex != -1) notifyItemChanged(oldIndex, PAYLOAD_PLAYING)
                if (newIndex != -1) notifyItemChanged(newIndex, PAYLOAD_PLAYING)
            }
        }

    fun submitList(list: List<StreamEntity>) {
        channels.clear()
        channels.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_channel, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val channel = channels[position]
        holder.bind(channel, position == selectedIndex, channel.streamId == playingStreamId)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            val channel = channels[position]
            for (p in payloads) {
                when (p) {
                    PAYLOAD_PLAYING -> holder.updatePlaying(channel.streamId == playingStreamId)
                    PAYLOAD_SELECTED -> holder.updateSelected(position == selectedIndex)
                }
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun getItemCount(): Int = channels.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvNum: TextView = itemView.findViewById(R.id.tvChannelNum)
        private val ivLogo: ImageView = itemView.findViewById(R.id.ivChannelLogo)
        private val tvName: TextView = itemView.findViewById(R.id.tvChannelName)
        private val tvEpg: TextView = itemView.findViewById(R.id.tvChannelEpg)
        private val ivPlaying: ImageView = itemView.findViewById(R.id.ivPlayingIndicator)
        private val ivFavorite: ImageView = itemView.findViewById(R.id.ivFavorite)

        init {
            itemView.setOnFocusChangeListener { v, hasFocus ->
                TvFocusHelper.animateFocus(v, hasFocus, 1.02f)
                if (hasFocus && bindingAdapterPosition in channels.indices) {
                    onChannelFocused(channels[bindingAdapterPosition])
                }
            }
        }

        fun updatePlaying(isPlaying: Boolean) {
            if (isPlaying) {
                tvEpg.visibility = View.VISIBLE
                tvEpg.text = "در حال پخش پیش‌نمایش"
            } else {
                tvEpg.visibility = View.GONE
            }
            ivPlaying.visibility = if (isPlaying) View.VISIBLE else View.GONE
        }

        fun updateSelected(isSelected: Boolean) {
            itemView.isSelected = isSelected
        }

        fun bind(channel: StreamEntity, isSelected: Boolean, isPlaying: Boolean) {
            tvNum.text = if (channel.num > 0) channel.num.toString() else (bindingAdapterPosition + 1).toString()
            tvName.text = channel.name
            itemView.isSelected = isSelected

            updatePlaying(isPlaying)

            if (!channel.streamIcon.isNullOrEmpty()) {
                ivLogo.load(channel.streamIcon) {
                    crossfade(true)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                ivLogo.setImageResource(R.drawable.bg_tv_card)
            }

            ivFavorite.setImageResource(
                if (channel.isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
            )

            ivFavorite.setOnClickListener {
                onFavoriteToggle(channel)
            }

            itemView.setOnClickListener {
                val prev = selectedIndex
                selectedIndex = bindingAdapterPosition
                if (prev != -1) notifyItemChanged(prev, PAYLOAD_SELECTED)
                if (selectedIndex != -1) notifyItemChanged(selectedIndex, PAYLOAD_SELECTED)
                onChannelClick(channel)
            }

            itemView.setOnLongClickListener {
                onFavoriteToggle(channel)
                true
            }
        }
    }
}
