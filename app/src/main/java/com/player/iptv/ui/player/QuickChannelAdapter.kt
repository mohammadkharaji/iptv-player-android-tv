package com.player.iptv.ui.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.R
import com.player.iptv.data.db.entity.StreamEntity

class QuickChannelAdapter(
    private val onChannelSelected: (StreamEntity) -> Unit
) : RecyclerView.Adapter<QuickChannelAdapter.ViewHolder>() {

    private val channels = mutableListOf<StreamEntity>()
    private var activeStreamId: Int = -1

    fun submitList(list: List<StreamEntity>, currentActiveId: Int) {
        channels.clear()
        channels.addAll(list)
        activeStreamId = currentActiveId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_quick_channel, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val channel = channels[position]
        holder.bind(channel, channel.streamId == activeStreamId)
    }

    override fun getItemCount(): Int = channels.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvChannelName)
        private val tvNum: TextView = itemView.findViewById(R.id.tvChannelNum)
        private val ivLogo: ImageView = itemView.findViewById(R.id.ivChannelLogo)
        private val indicatorActive: View = itemView.findViewById(R.id.indicatorActive)

        fun bind(channel: StreamEntity, isActive: Boolean) {
            tvName.text = channel.name
            tvNum.text = if (channel.num > 0) channel.num.toString() else (bindingAdapterPosition + 1).toString()
            indicatorActive.visibility = if (isActive) View.VISIBLE else View.GONE

            if (!channel.streamIcon.isNullOrEmpty()) {
                ivLogo.load(channel.streamIcon) {
                    crossfade(true)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                ivLogo.setImageResource(R.drawable.bg_tv_card)
            }

            itemView.setOnClickListener {
                onChannelSelected(channel)
            }
        }
    }
}
