package com.player.iptv.ui.vod

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.ui.live.CategoryAdapter
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class VodListActivity : AppCompatActivity() {

    enum class SortOrder {
        RECENT, // تاریخ اضافه شدن
        RATING, // بیشترین امتیاز
        NAME    // الفبا
    }

    private lateinit var iptvRepository: IptvRepository
    private lateinit var sessionManager: SessionManager

    private lateinit var rvVodCategories: RecyclerView
    private lateinit var rvVodGrid: RecyclerView
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var vodAdapter: VodAdapter

    private lateinit var tvVodCategoryHeader: TextView
    private lateinit var tvTotalCategoriesCount: TextView
    private lateinit var tvCurrentVodCategory: TextView
    private lateinit var tvVodItemCount: TextView

    private lateinit var etVodSearch: EditText
    private lateinit var btnVodSearchClear: ImageView
    private lateinit var btnSortRecent: AppCompatButton
    private lateinit var btnSortRating: AppCompatButton
    private lateinit var btnSortName: AppCompatButton
    private lateinit var layoutVodEmpty: View
    private lateinit var tvVodEmptyMessage: TextView
    private lateinit var skeletonVodGrid: View
    private var skeletonAnimator: android.animation.ObjectAnimator? = null

    private var contentType: String = AppConstants.TYPE_MOVIE
    private var currentCategoryId: String = "recent_vod"
    private var currentSortOrder: SortOrder = SortOrder.RECENT
    private var currentSearchQuery: String = ""
    private var loadItemsJob: Job? = null
    private var searchDebounceJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vod_list)

        sessionManager = SessionManager(this)
        iptvRepository = IptvRepository(
            (application as IptvApplication).database,
            sessionManager
        )

        contentType = intent.getStringExtra(EXTRA_CONTENT_TYPE) ?: AppConstants.TYPE_MOVIE

        initViews()
        setupRecyclerViews()
        setupSearchAndSort()
        loadCategories()
    }

    private fun initViews() {
        rvVodCategories = findViewById(R.id.rvVodCategories)
        rvVodGrid = findViewById(R.id.rvVodGrid)
        tvVodCategoryHeader = findViewById(R.id.tvVodCategoryHeader)
        tvTotalCategoriesCount = findViewById(R.id.tvTotalCategoriesCount)
        tvCurrentVodCategory = findViewById(R.id.tvCurrentVodCategory)
        tvVodItemCount = findViewById(R.id.tvVodItemCount)

        etVodSearch = findViewById(R.id.etVodSearch)
        btnVodSearchClear = findViewById(R.id.btnVodSearchClear)
        btnSortRecent = findViewById(R.id.btnSortRecent)
        btnSortRating = findViewById(R.id.btnSortRating)
        btnSortName = findViewById(R.id.btnSortName)
        layoutVodEmpty = findViewById(R.id.layoutVodEmpty)
        tvVodEmptyMessage = findViewById(R.id.tvVodEmptyMessage)
        skeletonVodGrid = findViewById(R.id.skeletonVodGrid)

        val isMovie = contentType == AppConstants.TYPE_MOVIE
        tvVodCategoryHeader.text = if (isMovie) "دسته‌بندی فیلم‌ها" else "دسته‌بندی سریال‌ها"
        tvCurrentVodCategory.text = "تازه‌ترین‌ها"
        etVodSearch.hint = if (isMovie) "جستجو در فیلم‌ها..." else "جستجو در سریال‌ها..."

        // Attach TV focus zoom
        TvFocusHelper.attachFocusAnimation(btnSortRecent, 1.04f)
        TvFocusHelper.attachFocusAnimation(btnSortRating, 1.04f)
        TvFocusHelper.attachFocusAnimation(btnSortName, 1.04f)

        updateSortButtonsUI()
    }

    private fun setupRecyclerViews() {
        categoryAdapter = CategoryAdapter { category ->
            currentCategoryId = category.categoryId
            tvCurrentVodCategory.text = category.categoryName
            loadVodItems()
        }
        rvVodCategories.layoutManager = LinearLayoutManager(this)
        rvVodCategories.adapter = categoryAdapter

        vodAdapter = VodAdapter(
            onVodClick = { item ->
                val intent = Intent(this, VodDetailActivity::class.java).apply {
                    putExtra(VodDetailActivity.EXTRA_STREAM_ID, item.streamId)
                    putExtra(VodDetailActivity.EXTRA_STREAM_NAME, item.name)
                    putExtra(VodDetailActivity.EXTRA_STREAM_ICON, item.streamIcon)
                    putExtra(VodDetailActivity.EXTRA_STREAM_TYPE, item.streamType)
                    putExtra(VodDetailActivity.EXTRA_CONTAINER, item.containerExtension)
                }
                startActivity(intent)
            },
            onVodLongClick = { item ->
                if (currentCategoryId == "last_seen_vod") {
                    com.player.iptv.ui.tv.TvDialogHelper.showConfirmDialog(
                        context = this,
                        icon = "🗑",
                        title = "حذف از آخرین بازدیدها",
                        message = "آیا «${item.name}» از لیست آخرین بازدیدها حذف شود؟",
                        confirmText = "حذف",
                        confirmTextColor = getColor(R.color.accent_live)
                    ) {
                        removeItemFromLastSeen(item)
                    }
                } else {
                    toggleItemFavorite(item)
                }
            },
            onRemoveLastSeen = { item ->
                removeItemFromLastSeen(item)
            }
        )
        // Responsive TV/Tablet grid columns
        val displayMetrics = resources.displayMetrics
        val widthDp = (displayMetrics.widthPixels / displayMetrics.density).toInt()
        val columns = if (widthDp >= 1000) 5 else if (widthDp >= 650) 4 else 3
        rvVodGrid.layoutManager = GridLayoutManager(this, columns)
        rvVodGrid.adapter = vodAdapter
    }

    private fun setupSearchAndSort() {
        // Search text watcher with 300ms debounce to avoid querying SQLite on every keystroke
        etVodSearch.doAfterTextChanged { text ->
            val newQuery = text?.toString()?.trim() ?: ""
            btnVodSearchClear.visibility = if (newQuery.isNotEmpty()) View.VISIBLE else View.GONE
            if (newQuery == currentSearchQuery) return@doAfterTextChanged
            currentSearchQuery = newQuery
            searchDebounceJob?.cancel()
            searchDebounceJob = lifecycleScope.launch {
                delay(300L)
                loadVodItems()
            }
        }

        btnVodSearchClear.setOnClickListener {
            searchDebounceJob?.cancel()
            currentSearchQuery = ""
            etVodSearch.text.clear()
            btnVodSearchClear.visibility = View.GONE
            loadVodItems()
        }

        // Sort Buttons
        btnSortRecent.setOnClickListener {
            if (currentSortOrder != SortOrder.RECENT) {
                currentSortOrder = SortOrder.RECENT
                updateSortButtonsUI()
                loadVodItems()
            }
        }

        btnSortRating.setOnClickListener {
            if (currentSortOrder != SortOrder.RATING) {
                currentSortOrder = SortOrder.RATING
                updateSortButtonsUI()
                loadVodItems()
            }
        }

        btnSortName.setOnClickListener {
            if (currentSortOrder != SortOrder.NAME) {
                currentSortOrder = SortOrder.NAME
                updateSortButtonsUI()
                loadVodItems()
            }
        }
    }

    private fun updateSortButtonsUI() {
        btnSortRecent.isSelected = (currentSortOrder == SortOrder.RECENT)
        btnSortRating.isSelected = (currentSortOrder == SortOrder.RATING)
        btnSortName.isSelected = (currentSortOrder == SortOrder.NAME)
    }

    private fun loadCategories() {
        lifecycleScope.launch {
            val flow = if (contentType == AppConstants.TYPE_MOVIE) {
                iptvRepository.getVodCategories()
            } else {
                iptvRepository.getSeriesCategories()
            }

            flow.collectLatest { list ->
                val fullList = mutableListOf<CategoryEntity>()
                val isMovie = contentType == AppConstants.TYPE_MOVIE

                // 1. Recently Added
                fullList.add(CategoryEntity("recent_vod", "تازه‌ترین‌ها", contentType))
                // 2. All Items
                val allTitle = if (isMovie) "همه فیلم‌ها" else "همه سریال‌ها"
                fullList.add(CategoryEntity("all_vod", allTitle, contentType))
                // 3. Last Seen (right before Favorites)
                fullList.add(CategoryEntity("last_seen_vod", "آخرین بازدیدها", contentType))
                // 4. Favorites
                fullList.add(CategoryEntity("fav_vod", "علاقه‌مندی‌ها", contentType))
                // 5. Synced Categories sorted by user rules:
                // - Irani New first, then Dahe 90, 80, 70, 60, Classic
                // - Years descending (2027 down to 1940s) with 4K directly below each year
                val sortedCategories = sortCategories(list)
                fullList.addAll(sortedCategories)

                val db = (application as IptvApplication).database
                val totalCount = db.streamDao().getStreamCountByType(contentType)
                val countsResults = db.streamDao().getCategoryCounts(contentType)
                val countsMap = mutableMapOf<String, Int>()
                countsMap["recent_vod"] = minOf(300, totalCount)
                countsMap["all_vod"] = totalCount
                countsMap["last_seen_vod"] = com.player.iptv.core.session.WatchProgressManager(this@VodListActivity).getLastSeenIds(contentType).size
                countsResults.forEach { countsMap[it.categoryId] = it.count }

                tvTotalCategoriesCount.text = "${fullList.size} دسته"
                categoryAdapter.submitList(fullList, countsMap)

                // Initial load: Recently Added
                loadVodItems()
            }
        }
    }

    private fun showVodSkeleton(show: Boolean) {
        if (show) {
            skeletonVodGrid.visibility = View.VISIBLE
            if (skeletonAnimator == null) {
                skeletonAnimator = android.animation.ObjectAnimator.ofFloat(skeletonVodGrid, View.ALPHA, 0.4f, 0.95f).apply {
                    duration = 750
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = android.animation.ValueAnimator.INFINITE
                }
            }
            skeletonAnimator?.start()
        } else {
            skeletonAnimator?.cancel()
            skeletonVodGrid.visibility = View.GONE
        }
    }

    private fun removeItemFromLastSeen(item: com.player.iptv.data.db.entity.StreamEntity) {
        com.player.iptv.core.session.WatchProgressManager(this).removeFromLastSeen(contentType, item.streamId)
        android.widget.Toast.makeText(this, "«${item.name}» از آخرین بازدیدها حذف شد", android.widget.Toast.LENGTH_SHORT).show()
        loadVodItems()
    }

    private fun toggleItemFavorite(item: com.player.iptv.data.db.entity.StreamEntity) {
        val newFav = !item.isFavorite
        lifecycleScope.launch {
            iptvRepository.toggleFavorite(item.streamId, newFav)
            android.widget.Toast.makeText(
                this@VodListActivity,
                if (newFav) "به علاقه‌مندی‌ها اضافه شد" else "از علاقه‌مندی‌ها حذف شد",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (currentCategoryId == "last_seen_vod") {
            loadVodItems()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        searchDebounceJob?.cancel()
        skeletonAnimator?.cancel()
        skeletonAnimator = null
    }

    private fun loadVodItems() {
        loadItemsJob?.cancel()
        val db = (application as IptvApplication).database
        showVodSkeleton(true)
        tvVodItemCount.visibility = View.GONE
        layoutVodEmpty.visibility = View.GONE

        loadItemsJob = lifecycleScope.launch {
            if (currentCategoryId == "last_seen_vod") {
                val ids = com.player.iptv.core.session.WatchProgressManager(this@VodListActivity)
                    .getLastSeenIds(contentType)
                val fetched = if (ids.isNotEmpty()) db.streamDao().getStreamsByIds(ids) else emptyList()
                val orderMap = ids.withIndex().associate { it.value to it.index }
                val sorted = fetched
                    .filter { currentSearchQuery.isEmpty() || it.name.contains(currentSearchQuery, ignoreCase = true) }
                    .sortedBy { orderMap[it.streamId] ?: Int.MAX_VALUE }

                showVodSkeleton(false)
                vodAdapter.submitList(sorted, lastSeenMode = true)
                if (sorted.isNotEmpty()) {
                    tvVodItemCount.visibility = View.VISIBLE
                    tvVodItemCount.text = "${sorted.size} مورد"
                    layoutVodEmpty.visibility = View.GONE
                } else {
                    tvVodItemCount.visibility = View.GONE
                    layoutVodEmpty.visibility = View.VISIBLE
                    tvVodEmptyMessage.text = "لیست آخرین بازدیدها خالی است"
                }
                return@launch
            }

            val flow = if (currentSearchQuery.isNotEmpty()) {
                // Search query active
                if (currentCategoryId == "all_vod" || currentCategoryId == "recent_vod" || currentCategoryId == "fav_vod") {
                    db.streamDao().searchStreamsByType(contentType, currentSearchQuery)
                } else {
                    db.streamDao().searchStreamsByCategory(currentCategoryId, currentSearchQuery)
                }
            } else {
                // No search query: filter by category & sort order
                when (currentCategoryId) {
                    "recent_vod" -> {
                        when (currentSortOrder) {
                            SortOrder.RECENT -> db.streamDao().getRecentlyAddedStreams(contentType, 300)
                            SortOrder.RATING -> db.streamDao().getStreamsByTypeByRating(contentType)
                            SortOrder.NAME -> db.streamDao().getStreamsByTypeByName(contentType)
                        }
                    }
                    "all_vod" -> {
                        when (currentSortOrder) {
                            SortOrder.RECENT -> db.streamDao().getStreamsByTypeByDate(contentType)
                            SortOrder.RATING -> db.streamDao().getStreamsByTypeByRating(contentType)
                            SortOrder.NAME -> db.streamDao().getStreamsByTypeByName(contentType)
                        }
                    }
                    "fav_vod" -> {
                        db.streamDao().getFavoriteStreamsByType(contentType)
                    }
                    else -> {
                        when (currentSortOrder) {
                            SortOrder.RECENT -> db.streamDao().getStreamsByCategoryByDate(currentCategoryId)
                            SortOrder.RATING -> db.streamDao().getStreamsByCategoryByRating(currentCategoryId)
                            SortOrder.NAME -> db.streamDao().getStreamsByCategoryByName(currentCategoryId)
                        }
                    }
                }
            }

            flow.collectLatest { items ->
                showVodSkeleton(false)
                vodAdapter.submitList(items)
                if (items.isNotEmpty()) {
                    tvVodItemCount.visibility = View.VISIBLE
                    tvVodItemCount.text = "${items.size} مورد"
                } else {
                    tvVodItemCount.visibility = View.GONE
                }

                if (items.isEmpty()) {
                    layoutVodEmpty.visibility = View.VISIBLE
                    tvVodEmptyMessage.text = if (currentSearchQuery.isNotEmpty()) {
                        "هیچ موردی مطابق «$currentSearchQuery» یافت نشد"
                    } else {
                        "محتوایی در این بخش موجود نیست"
                    }
                } else {
                    layoutVodEmpty.visibility = View.GONE
                }
            }
        }
    }

    private fun sortCategories(list: List<CategoryEntity>): List<CategoryEntity> {
        return list.sortedWith { c1, c2 ->
            val k1 = getCategorySortKey(c1.categoryName)
            val k2 = getCategorySortKey(c2.categoryName)
            k1.compareTo(k2)
        }
    }

    private data class CategorySortKey(
        val group: Int,
        val primaryScore: Int,
        val is4k: Int,
        val name: String
    ) : Comparable<CategorySortKey> {
        override fun compareTo(other: CategorySortKey): Int {
            if (group != other.group) return group.compareTo(other.group)
            if (primaryScore != other.primaryScore) return other.primaryScore.compareTo(primaryScore) // descending (higher first)
            if (is4k != other.is4k) return is4k.compareTo(other.is4k) // normal before 4k
            return name.compareTo(other.name, ignoreCase = true)
        }
    }

    private fun getCategorySortKey(name: String): CategorySortKey {
        val u = name.uppercase()
        val isIrani = u.contains("IRAN") || u.contains("ایران") || u.contains("PERSIAN")
        if (isIrani) {
            val score = when {
                u.contains("NEW") || u.contains("جدید") -> 1000
                u.contains("VOD") -> 950
                u.contains("IRIB") -> 920
                u.contains("90") || u.contains("۹۰") -> 900
                u.contains("80") || u.contains("۸۰") -> 800
                u.contains("70") || u.contains("۷۰") -> 700
                u.contains("60") || u.contains("۶۰") -> 600
                u.contains("50") || u.contains("۵۰") -> 500
                u.contains("CLASSIC") || u.contains("کلاسیک") -> 100
                else -> 200
            }
            return CategorySortKey(group = 0, primaryScore = score, is4k = 0, name = name)
        }

        // Check for 4-digit years (e.g. 2027, 2026, or ranges 1940~1949)
        val yearRegex = Regex("(\\d{4})")
        val match = yearRegex.find(name)
        if (match != null) {
            var year = match.groupValues[1].toIntOrNull() ?: 0
            val rangeRegex = Regex("\\d{4}~(\\d{4})")
            val rangeMatch = rangeRegex.find(name)
            if (rangeMatch != null) {
                year = rangeMatch.groupValues[1].toIntOrNull() ?: year
            }
            val is4k = if (u.contains("4K")) 1 else 0
            return CategorySortKey(group = 1, primaryScore = year, is4k = is4k, name = name)
        }

        // Other foreign categories (e.g. Animations, Turkish, Korean)
        return CategorySortKey(group = 2, primaryScore = 0, is4k = 0, name = name)
    }

    companion object {
        const val EXTRA_CONTENT_TYPE = "extra_content_type"
    }
}
