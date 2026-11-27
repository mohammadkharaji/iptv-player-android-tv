package com.player.iptv.ui.vod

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

class VodAdapter(
    private val onVodClick: (StreamEntity) -> Unit,
    private val onVodLongClick: ((StreamEntity) -> Unit)? = null,
    private val onRemoveLastSeen: ((StreamEntity) -> Unit)? = null
) : RecyclerView.Adapter<VodAdapter.ViewHolder>() {

    private val items = mutableListOf<StreamEntity>()
    var isLastSeenMode: Boolean = false

    fun submitList(list: List<StreamEntity>, lastSeenMode: Boolean = false) {
        isLastSeenMode = lastSeenMode
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_vod_card, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivPoster: ImageView = itemView.findViewById(R.id.ivVodPoster)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvVodTitle)
        private val tvRating: TextView = itemView.findViewById(R.id.tvVodRating)
        private val ivFavoriteBadge: ImageView = itemView.findViewById(R.id.ivVodFavoriteBadge)
        private val btnRemoveLastSeen: TextView = itemView.findViewById(R.id.btnVodRemoveLastSeen)

        init {
            TvFocusHelper.attachFocusAnimation(itemView, 1.04f)
        }

        fun bind(item: StreamEntity) {
            tvTitle.text = item.name
            tvRating.text = if (!item.rating.isNullOrEmpty()) "★ ${item.rating}" else ""
            tvRating.visibility = if (!item.rating.isNullOrEmpty()) View.VISIBLE else View.GONE
            ivFavoriteBadge.visibility = if (item.isFavorite) View.VISIBLE else View.GONE

            if (isLastSeenMode) {
                btnRemoveLastSeen.visibility = View.VISIBLE
                btnRemoveLastSeen.setOnClickListener {
                    onRemoveLastSeen?.invoke(item)
                }
            } else {
                btnRemoveLastSeen.visibility = View.GONE
            }

            if (!item.streamIcon.isNullOrEmpty()) {
                ivPoster.load(item.streamIcon) {
                    crossfade(true)
                    placeholder(R.drawable.bg_tv_card)
                    error(R.drawable.bg_tv_card)
                }
            } else {
                ivPoster.setImageResource(R.drawable.bg_tv_card)
            }

            itemView.setOnClickListener {
                onVodClick(item)
            }

            itemView.setOnLongClickListener {
                onVodLongClick?.invoke(item)
                true
            }
        }
    }
}
