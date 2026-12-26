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

    private var selectedSeasonNumber: Int? = null
    private val focusHandler = Handler(Looper.getMainLooper())
    private var pendingFocusRunnable: Runnable? = null
    private var pendingFocusPosition: Int = RecyclerView.NO_POSITION

    private fun clearPendingFocus() {
        pendingFocusRunnable?.let { focusHandler.removeCallbacks(it) }
        pendingFocusRunnable = null
        pendingFocusPosition = RecyclerView.NO_POSITION
    }

    private fun resolveSelectedIndex(list: List<SeasonModel> = currentList): Int {
        if (list.isEmpty()) return RecyclerView.NO_POSITION
        val target = selectedSeasonNumber ?: return 0
        val idx = list.indexOfFirst { it.seasonNumber == target }
        return if (idx >= 0) idx else 0
    }

    override fun submitList(list: List<SeasonModel>?) {
        clearPendingFocus()
        if (list.isNullOrEmpty()) {
            selectedSeasonNumber = null
        } else if (selectedSeasonNumber == null || list.none { it.seasonNumber == selectedSeasonNumber }) {
            selectedSeasonNumber = list.first().seasonNumber
        }
        super.submitList(list)
    }

    fun setSelectedSeasonNumber(seasonNumber: Int) {
        val prevIndex = resolveSelectedIndex()
        selectedSeasonNumber = seasonNumber
        val targetIndex = currentList.indexOfFirst { it.seasonNumber == seasonNumber }
        if (targetIndex < 0 || targetIndex == prevIndex) return
        if (prevIndex in 0 until itemCount) {
            notifyItemChanged(prevIndex, PAYLOAD_SELECTED)
        }
        notifyItemChanged(targetIndex, PAYLOAD_SELECTED)
    }

    fun getSelectedSeason(): SeasonModel? = currentList.getOrNull(resolveSelectedIndex())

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
        holder.bind(getItem(position), position == resolveSelectedIndex())
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.contains(PAYLOAD_SELECTED)) {
            holder.updateSelected(position == resolveSelectedIndex())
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
                if (pos == resolveSelectedIndex()) return@setOnFocusChangeListener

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
            val prev = resolveSelectedIndex()
            val season = currentList.getOrNull(pos) ?: return
            selectedSeasonNumber = season.seasonNumber
            if (prev == pos) return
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
