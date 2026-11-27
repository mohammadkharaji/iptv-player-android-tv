package com.player.iptv.ui.live

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.player.iptv.R
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.ui.tv.TvFocusHelper

class CategoryAdapter(
    private val onCategoryClick: (CategoryEntity) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.ViewHolder>() {

    private val categories = mutableListOf<CategoryEntity>()
    private var selectedIndex = 0
    private var categoryCounts: Map<String, Int> = emptyMap()

    fun submitList(list: List<CategoryEntity>, counts: Map<String, Int> = emptyMap()) {
        categories.clear()
        categories.addAll(list)
        categoryCounts = counts
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_category, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val category = categories[position]
        val count = categoryCounts[category.categoryId]
        holder.bind(category, position == selectedIndex, count)
    }

    override fun getItemCount(): Int = categories.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvCategoryName)
        private val tvCount: TextView = itemView.findViewById(R.id.tvCategoryCount)

        init {
            TvFocusHelper.attachFocusAnimation(itemView, 1.04f)
        }

        fun bind(category: CategoryEntity, isSelected: Boolean, count: Int?) {
            tvName.text = category.categoryName
            itemView.isSelected = isSelected

            if (count != null && count > 0) {
                tvCount.visibility = View.VISIBLE
                tvCount.text = count.toString()
            } else {
                tvCount.visibility = View.GONE
            }

            itemView.setOnClickListener {
                val prev = selectedIndex
                selectedIndex = bindingAdapterPosition
                notifyItemChanged(prev)
                notifyItemChanged(selectedIndex)
                onCategoryClick(category)
            }
        }
    }
}
