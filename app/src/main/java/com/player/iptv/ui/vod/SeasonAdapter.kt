package com.player.iptv.ui.vod

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.player.iptv.R
import com.player.iptv.data.model.SeasonModel
import com.player.iptv.ui.tv.TvFocusHelper

class SeasonAdapter(
    private val onSeasonClick: (SeasonModel) -> Unit
) : RecyclerView.Adapter<SeasonAdapter.ViewHolder>() {

    private val seasons = mutableListOf<SeasonModel>()
    private var selectedIndex = 0

    fun submitList(list: List<SeasonModel>) {
        seasons.clear()
        seasons.addAll(list)
        selectedIndex = 0
        notifyDataSetChanged()
    }

    fun getSelectedSeason(): SeasonModel? {
        return seasons.getOrNull(selectedIndex)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_season_tab, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(seasons[position], position == selectedIndex)
    }

    override fun getItemCount(): Int = seasons.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvSeasonName)

        init {
            TvFocusHelper.attachFocusAnimation(itemView, 1.08f)
        }

        fun bind(season: SeasonModel, isSelected: Boolean) {
            val nameStr = season.name?.takeIf { it.isNotBlank() } ?: "فصل ${season.seasonNumber}"
            val countStr = if (season.episodeCount > 0) " (${season.episodeCount} قسمت)" else ""
            tvName.text = "$nameStr$countStr"

            itemView.isSelected = isSelected

            itemView.setOnClickListener {
                val prev = selectedIndex
                selectedIndex = bindingAdapterPosition
                notifyItemChanged(prev)
                notifyItemChanged(selectedIndex)
                onSeasonClick(season)
            }

            itemView.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus && selectedIndex != bindingAdapterPosition) {
                    val prev = selectedIndex
                    selectedIndex = bindingAdapterPosition
                    notifyItemChanged(prev)
                    notifyItemChanged(selectedIndex)
                    onSeasonClick(season)
                }
            }
        }
    }
}
