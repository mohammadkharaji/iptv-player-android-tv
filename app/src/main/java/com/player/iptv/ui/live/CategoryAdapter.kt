package com.player.iptv.ui.live

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.databinding.ItemTvCategoryBinding
import com.player.iptv.ui.tv.TvFocusHelper

data class CategoryUiItem(
    val category: CategoryEntity,
    val count: Int? = null,
)

class CategoryAdapter(
    private val onCategoryClick: (CategoryEntity) -> Unit,
) : ListAdapter<CategoryUiItem, CategoryAdapter.ViewHolder>(CategoryDiffCallback) {
    companion object {
        private const val PAYLOAD_SELECTED = 1

        private val CategoryDiffCallback =
            object : DiffUtil.ItemCallback<CategoryUiItem>() {
                override fun areItemsTheSame(
                    oldItem: CategoryUiItem,
                    newItem: CategoryUiItem,
                ): Boolean =
                    oldItem.category.categoryId == newItem.category.categoryId &&
                        oldItem.category.type == newItem.category.type

                override fun areContentsTheSame(
                    oldItem: CategoryUiItem,
                    newItem: CategoryUiItem,
                ): Boolean = oldItem == newItem
            }
    }

    private var selectedCategoryId: String? = null

    fun submitList(
        list: List<CategoryEntity>,
        counts: Map<String, Int> = emptyMap(),
    ) {
        val currentSelectedId = selectedCategoryId
        if (currentSelectedId == null || list.none { it.categoryId == currentSelectedId }) {
            selectedCategoryId = list.firstOrNull()?.categoryId
        }
        val uiItems =
            list.map { category ->
                CategoryUiItem(
                    category = category,
                    count = counts[category.categoryId],
                )
            }
        super.submitList(uiItems)
    }

    fun setSelectedCategoryId(categoryId: String?) {
        val oldId = selectedCategoryId
        if (oldId == categoryId) return
        selectedCategoryId = categoryId
        val list = currentList
        val oldIndex = if (oldId != null) list.indexOfFirst { it.category.categoryId == oldId } else -1
        val newIndex = if (categoryId != null) list.indexOfFirst { it.category.categoryId == categoryId } else -1
        if (oldIndex != -1) notifyItemChanged(oldIndex, PAYLOAD_SELECTED)
        if (newIndex != -1) notifyItemChanged(newIndex, PAYLOAD_SELECTED)
    }

    fun setSelectedIndex(index: Int) {
        val item = currentList.getOrNull(index) ?: return
        setSelectedCategoryId(item.category.categoryId)
    }

    fun getSelectedIndex(): Int {
        val targetId = selectedCategoryId ?: return -1
        return currentList.indexOfFirst { it.category.categoryId == targetId }
    }

    fun getSelectedCategoryId(): String? = selectedCategoryId

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val binding =
            ItemTvCategoryBinding.inflate(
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
        val isSelected = item.category.categoryId == selectedCategoryId
        holder.bind(item.category, isSelected, item.count)
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.isNotEmpty()) {
            val item = getItem(position)
            if (payloads.any { it == PAYLOAD_SELECTED }) {
                holder.updateSelected(item.category.categoryId == selectedCategoryId)
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    inner class ViewHolder(
        private val binding: ItemTvCategoryBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var boundCategory: CategoryEntity? = null

        init {
            TvFocusHelper.attachFocusAnimation(binding.root, 1.04f)
            binding.root.setOnClickListener {
                val category = boundCategory ?: return@setOnClickListener
                setSelectedCategoryId(category.categoryId)
                onCategoryClick(category)
            }
        }

        fun updateSelected(isSelected: Boolean) {
            binding.root.isSelected = isSelected
        }

        fun bind(
            category: CategoryEntity,
            isSelected: Boolean,
            count: Int?,
        ) {
            boundCategory = category
            binding.tvCategoryName.text = category.categoryName
            binding.root.isSelected = isSelected

            if (count != null && count > 0) {
                binding.tvCategoryCount.visibility = View.VISIBLE
                binding.tvCategoryCount.text = count.toString()
            } else {
                binding.tvCategoryCount.visibility = View.GONE
            }
        }
    }
}
