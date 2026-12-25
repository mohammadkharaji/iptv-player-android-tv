package com.player.iptv.ui.vod

import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.model.SeasonModel
import com.player.iptv.databinding.ItemTvSeasonTabBinding
import com.player.iptv.ui.tv.TvFocusHelper

class SeasonAdapter(
    private val onSeasonClick: (SeasonModel) -> Unit,
) : ListAdapter<SeasonModel, SeasonAdapter.ViewHolder>(DIFF_CALLBACK) {
    companion object {
        private const val PAYLOAD_SELECTED = 1
        private const val FOCUS_DEBOUNCE_MS = AppConstants.SEASON_FOCUS_DEBOUNCE_MS

        private val DIFF_CALLBACK =
            object : DiffUtil.ItemCallback<SeasonModel>() {
                override fun areItemsTheSame(
                    oldItem: SeasonModel,
                    newItem: SeasonModel,
                ): Boolean =
                    if (oldItem.id != null && newItem.id != null) {
                        oldItem.id == newItem.id
                    } else {
                        oldItem.seasonNumber == newItem.seasonNumber
                    }

                override fun areContentsTheSame(
                    oldItem: SeasonModel,
                    newItem: SeasonModel,
                ): Boolean = oldItem == newItem
            }
    }

    private var selectedIndex = 0
    private val focusHandler = Handler(Looper.getMainLooper())
    private var pendingFocusRunnable: Runnable? = null
    private var pendingFocusPosition: Int = RecyclerView.NO_POSITION

    private fun clearPendingFocus() {
        pendingFocusRunnable?.let { focusHandler.removeCallbacks(it) }
        pendingFocusRunnable = null
        pendingFocusPosition = RecyclerView.NO_POSITION
    }

    override fun submitList(list: List<SeasonModel>?) {
        clearPendingFocus()
        selectedIndex = 0
        super.submitList(list)
    }

    fun setSelectedSeasonNumber(seasonNumber: Int) {
        val targetIndex = currentList.indexOfFirst { it.seasonNumber == seasonNumber }
        if (targetIndex < 0 || targetIndex == selectedIndex) return
        val prev = selectedIndex
        selectedIndex = targetIndex
        if (prev in 0 until itemCount) {
            notifyItemChanged(prev, PAYLOAD_SELECTED)
        }
        notifyItemChanged(targetIndex, PAYLOAD_SELECTED)
    }

    fun getSelectedSeason(): SeasonModel? = currentList.getOrNull(selectedIndex)

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding =
            ItemTvSeasonTabBinding.inflate(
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
        holder.bind(getItem(position), position == selectedIndex)
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.contains(PAYLOAD_SELECTED)) {
            holder.updateSelected(position == selectedIndex)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onViewDetachedFromWindow(holder: ViewHolder) {
        super.onViewDetachedFromWindow(holder)
        holder.itemView.animate().cancel()
        if (pendingFocusPosition == holder.bindingAdapterPosition) {
            clearPendingFocus()
        }
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        clearPendingFocus()
    }

    inner class ViewHolder(
        private val binding: ItemTvSeasonTabBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION || pos !in 0 until itemCount) return@setOnClickListener
                clearPendingFocus()
                selectPosition(pos)
                onSeasonClick(getItem(pos))
            }

            binding.root.setOnFocusChangeListener { v, hasFocus ->
                TvFocusHelper.animateFocus(v, hasFocus, 1.08f)
                val pos = bindingAdapterPosition
                if (!hasFocus) {
                    if (pendingFocusPosition == pos) {
                        clearPendingFocus()
                    }
                    return@setOnFocusChangeListener
                }
                if (pos == RecyclerView.NO_POSITION || pos !in 0 until itemCount) return@setOnFocusChangeListener
                clearPendingFocus()
                if (pos == selectedIndex) return@setOnFocusChangeListener

                pendingFocusPosition = pos
                val runnable =
                    Runnable {
                        val currentPos = bindingAdapterPosition
                        if (currentPos == pos &&
                            currentPos in 0 until itemCount &&
                            binding.root.isAttachedToWindow &&
                            binding.root.hasFocus()
                        ) {
                            selectPosition(currentPos)
                            onSeasonClick(getItem(currentPos))
                        }
                    }
                pendingFocusRunnable = runnable
                focusHandler.postDelayed(runnable, FOCUS_DEBOUNCE_MS)
            }
        }

        private fun selectPosition(pos: Int) {
            val prev = selectedIndex
            if (prev == pos) return
            selectedIndex = pos
            if (prev in 0 until itemCount) {
                notifyItemChanged(prev, PAYLOAD_SELECTED)
            }
            binding.root.isSelected = true
        }

        fun updateSelected(isSelected: Boolean) {
            binding.root.isSelected = isSelected
        }

        fun bind(
            season: SeasonModel,
            isSelected: Boolean,
        ) {
            val context = binding.root.context
            val nameStr =
                season.name?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.vod_season_number, season.seasonNumber)
            binding.tvSeasonName.text =
                if (season.episodeCount > 0) {
                    context.getString(R.string.vod_season_tab_with_count, nameStr, season.episodeCount)
                } else {
                    nameStr
                }
            binding.root.isSelected = isSelected
        }
    }
}
