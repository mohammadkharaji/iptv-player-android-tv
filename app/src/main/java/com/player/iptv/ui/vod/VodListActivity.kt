package com.player.iptv.ui.vod

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.SimpleItemAnimator
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.databinding.ActivityVodListBinding
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.ui.live.CategoryAdapter
import com.player.iptv.ui.tv.TvDialogHelper
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

typealias SortOrder = VodSortOrder

class VodListActivity : AppCompatActivity() {
    private lateinit var binding: ActivityVodListBinding

    private val viewModel: VodListViewModel by lazy {
        ViewModelProvider(
            this,
            VodListViewModel.factory((application as IptvApplication).container),
        )[VodListViewModel::class.java]
    }

    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var vodAdapter: VodAdapter
    private var skeletonAnimator: ObjectAnimator? = null
    private var suppressInitialSearchCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVodListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initViews()
        setupRecyclerViews()
        setupSearchAndSort()
        observeViewModel()
    }

    private fun initViews() {
        val state = viewModel.uiState.value
        val isMovie = state.contentType == AppConstants.TYPE_MOVIE
        binding.tvVodCategoryHeader.text =
            getString(
                if (isMovie) R.string.vod_categories_movies else R.string.vod_categories_series,
            )
        binding.tvCurrentVodCategory.text = state.currentCategoryTitle
        binding.etVodSearch.hint =
            getString(
                if (isMovie) R.string.vod_search_movies_hint else R.string.vod_search_series_hint,
            )

        if (state.searchQuery.isNotEmpty()) {
            suppressInitialSearchCallback = true
            binding.etVodSearch.setText(state.searchQuery)
            binding.etVodSearch.setSelection(state.searchQuery.length)
            suppressInitialSearchCallback = false
        }

        TvFocusHelper.attachFocusAnimation(binding.btnSortRecent, 1.04f)
        TvFocusHelper.attachFocusAnimation(binding.btnSortRating, 1.04f)
        TvFocusHelper.attachFocusAnimation(binding.btnSortName, 1.04f)
        TvFocusHelper.attachButtonFocus(binding.btnVodSearchClear)

        val hasQuery = state.searchQuery.isNotEmpty()
        binding.btnVodSearchClear.visibility = if (hasQuery) View.VISIBLE else View.GONE
        updateSearchClearFocusRouting(hasQuery = hasQuery)
        updateSortButtonsUI(state.currentSortOrder)
    }

    private fun updateSearchClearFocusRouting(hasQuery: Boolean) {
        binding.etVodSearch.nextFocusLeftId =
            if (hasQuery) R.id.btnVodSearchClear else R.id.btnSortRecent
        binding.btnSortRecent.nextFocusRightId =
            if (hasQuery) R.id.btnVodSearchClear else R.id.etVodSearch
    }

    private fun setupRecyclerViews() {
        categoryAdapter =
            CategoryAdapter { category ->
                viewModel.selectCategory(category)
            }
        binding.rvVodCategories.layoutManager = LinearLayoutManager(this)
        binding.rvVodCategories.setHasFixedSize(true)
        (binding.rvVodCategories.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvVodCategories.adapter = categoryAdapter

        vodAdapter =
            VodAdapter(
                onVodClick = { item ->
                    val intent =
                        Intent(this, VodDetailActivity::class.java).apply {
                            putExtra(AppConstants.EXTRA_STREAM_ID, item.streamId)
                            putExtra(AppConstants.EXTRA_STREAM_NAME, item.name)
                            putExtra(AppConstants.EXTRA_STREAM_ICON, item.streamIcon)
                            putExtra(AppConstants.EXTRA_STREAM_TYPE, item.streamType)
                            putExtra(AppConstants.EXTRA_CONTAINER, item.containerExtension)
                        }
                    startActivity(intent)
                },
                onVodLongClick = { item ->
                    if (viewModel.uiState.value.currentCategoryId == AppConstants.CATEGORY_LAST_SEEN_VOD) {
                        TvDialogHelper.showConfirmDialog(
                            context = this,
                            icon = "🗑",
                            title = getString(R.string.vod_remove_last_seen_title),
                            message = getString(R.string.vod_remove_last_seen_message, item.name),
                            confirmText = getString(R.string.action_remove),
                            confirmTextColor = getColor(R.color.accent_live),
                        ) {
                            removeItemFromLastSeen(item)
                        }
                    } else {
                        viewModel.toggleFavorite(item)
                    }
                },
                onRemoveLastSeen = { item ->
                    removeItemFromLastSeen(item)
                },
            )

        val displayMetrics = resources.displayMetrics
        val widthDp = (displayMetrics.widthPixels / displayMetrics.density).toInt()
        val columns =
            if (widthDp >= 1000) {
                5
            } else if (widthDp >= 650) {
                4
            } else {
                3
            }
        binding.rvVodGrid.layoutManager = GridLayoutManager(this, columns)
        binding.rvVodGrid.setHasFixedSize(true)
        binding.rvVodGrid.setPreserveFocusAfterLayout(true)
        (binding.rvVodGrid.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.rvVodGrid.adapter = vodAdapter

        vodAdapter.addLoadStateListener { loadState ->
            val state = viewModel.uiState.value
            if (state.isEmptyFtsQuery) {
                showVodSkeleton(false)
                binding.tvVodItemCount.visibility = View.GONE
                binding.layoutVodEmpty.visibility = View.VISIBLE
                binding.tvVodEmptyMessage.text =
                    getString(R.string.vod_empty_search_query, state.searchQuery)
                return@addLoadStateListener
            }

            if (state.isLastSeenMode) {
                showVodSkeleton(false)
                val count = vodAdapter.itemCount
                if (count > 0) {
                    binding.tvVodItemCount.visibility = View.VISIBLE
                    binding.tvVodItemCount.text = getString(R.string.vod_item_count, count)
                    binding.layoutVodEmpty.visibility = View.GONE
                } else {
                    binding.tvVodItemCount.visibility = View.GONE
                    binding.layoutVodEmpty.visibility = View.VISIBLE
                    binding.tvVodEmptyMessage.text =
                        if (state.searchQuery.isNotEmpty()) {
                            getString(R.string.vod_empty_search_query, state.searchQuery)
                        } else {
                            getString(R.string.vod_empty_last_seen)
                        }
                }
                return@addLoadStateListener
            }

            val refresh = loadState.refresh
            val endReached = loadState.append.endOfPaginationReached

            when (refresh) {
                is LoadState.Loading -> {
                    if (vodAdapter.itemCount == 0) {
                        showVodSkeleton(true)
                        binding.tvVodItemCount.visibility = View.GONE
                        binding.layoutVodEmpty.visibility = View.GONE
                    }
                }
                is LoadState.NotLoading -> {
                    val count = vodAdapter.itemCount
                    if (count > 0 || endReached) {
                        showVodSkeleton(false)
                    }
                    if (count == 0 && endReached) {
                        binding.tvVodItemCount.visibility = View.GONE
                        binding.layoutVodEmpty.visibility = View.VISIBLE
                        binding.tvVodEmptyMessage.text =
                            when {
                                state.currentCategoryId == AppConstants.CATEGORY_LAST_SEEN_VOD &&
                                    state.searchQuery.isEmpty() ->
                                    getString(R.string.vod_empty_last_seen)
                                state.searchQuery.isNotEmpty() ->
                                    getString(R.string.vod_empty_search_query, state.searchQuery)
                                else ->
                                    getString(R.string.vod_empty_category)
                            }
                    } else if (count > 0) {
                        binding.layoutVodEmpty.visibility = View.GONE
                        val displayCount =
                            if (endReached) {
                                count
                            } else {
                                state.cachedCategoryTotalCount ?: count
                            }
                        if (displayCount > 0) {
                            binding.tvVodItemCount.visibility = View.VISIBLE
                            binding.tvVodItemCount.text =
                                getString(R.string.vod_item_count, displayCount)
                        } else {
                            binding.tvVodItemCount.visibility = View.GONE
                        }
                    }
                }
                is LoadState.Error -> {
                    showVodSkeleton(false)
                    if (vodAdapter.itemCount == 0) {
                        binding.tvVodItemCount.visibility = View.GONE
                        binding.layoutVodEmpty.visibility = View.VISIBLE
                        binding.tvVodEmptyMessage.text = getString(R.string.vod_error_loading)
                    }
                }
            }
        }
    }

    private fun setupSearchAndSort() {
        binding.etVodSearch.doAfterTextChanged { text ->
            if (suppressInitialSearchCallback) return@doAfterTextChanged
            val newQuery = text?.toString()?.trim() ?: ""
            val hasQuery = newQuery.isNotEmpty()
            binding.btnVodSearchClear.visibility = if (hasQuery) View.VISIBLE else View.GONE
            updateSearchClearFocusRouting(hasQuery)
            viewModel.onSearchQueryChanged(newQuery)
        }

        binding.btnVodSearchClear.setOnClickListener {
            binding.etVodSearch.text.clear()
            binding.btnVodSearchClear.visibility = View.GONE
            updateSearchClearFocusRouting(hasQuery = false)
            binding.etVodSearch.requestFocus()
            viewModel.clearSearchQuery()
        }

        binding.btnSortRecent.setOnClickListener {
            viewModel.setSortOrder(VodSortOrder.RECENT)
        }

        binding.btnSortRating.setOnClickListener {
            viewModel.setSortOrder(VodSortOrder.RATING)
        }

        binding.btnSortName.setOnClickListener {
            viewModel.setSortOrder(VodSortOrder.NAME)
        }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        renderUiState(state)
                    }
                }
                launch {
                    viewModel.pagingDataFlow.collectLatest { pagingData ->
                        vodAdapter.submitData(pagingData)
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        handleEvent(event)
                    }
                }
            }
        }
    }

    private fun renderUiState(state: VodListUiState) {
        binding.tvCurrentVodCategory.text = state.currentCategoryTitle
        updateSortButtonsUI(state.currentSortOrder)
        vodAdapter.setLastSeenMode(state.isLastSeenMode)

        if (state.categories.isNotEmpty()) {
            binding.tvTotalCategoriesCount.text =
                getString(R.string.categories_count_badge, state.categories.size)
            categoryAdapter.submitList(state.categories, state.categoryCountsMap)
            categoryAdapter.setSelectedCategoryId(state.currentCategoryId)
            if (!state.isLastSeenMode && !state.isEmptyFtsQuery && state.searchQuery.isEmpty() && vodAdapter.itemCount > 0) {
                val realCount = state.categoryCountsMap[state.currentCategoryId]
                if (realCount != null && realCount > 0) {
                    binding.tvVodItemCount.visibility = View.VISIBLE
                    binding.tvVodItemCount.text = getString(R.string.vod_item_count, realCount)
                }
            }
        }

        if (state.isEmptyFtsQuery) {
            showVodSkeleton(false)
            binding.tvVodItemCount.visibility = View.GONE
            binding.layoutVodEmpty.visibility = View.VISIBLE
            binding.tvVodEmptyMessage.text =
                getString(R.string.vod_empty_search_query, state.searchQuery)
        } else if (state.isLastSeenMode) {
            showVodSkeleton(false)
            if (state.lastSeenSortedCount > 0) {
                binding.tvVodItemCount.visibility = View.VISIBLE
                binding.tvVodItemCount.text =
                    getString(R.string.vod_item_count, state.lastSeenSortedCount)
                binding.layoutVodEmpty.visibility = View.GONE
            } else {
                binding.tvVodItemCount.visibility = View.GONE
                binding.layoutVodEmpty.visibility = View.VISIBLE
                binding.tvVodEmptyMessage.text =
                    if (state.searchQuery.isNotEmpty()) {
                        getString(R.string.vod_empty_search_query, state.searchQuery)
                    } else {
                        getString(R.string.vod_empty_last_seen)
                    }
            }
        }
    }

    private fun handleEvent(event: VodListEvent) {
        when (event) {
            is VodListEvent.ShowToast -> {
                Toast.makeText(this, event.message, Toast.LENGTH_SHORT).show()
            }
            VodListEvent.EnqueueWatchNextSync -> {
                TvChannelSyncScheduler.enqueueWatchNextSync(this)
            }
            is VodListEvent.RestoreLastSeenFocus -> {
                val restoreIndex = event.targetIndex ?: return
                binding.rvVodGrid.post {
                    val count = vodAdapter.itemCount
                    if (!event.isEmpty && count > 0) {
                        val targetIdx = minOf(restoreIndex, count - 1)
                        val vh =
                            binding.rvVodGrid.findViewHolderForAdapterPosition(targetIdx)
                                as? VodAdapter.ViewHolder
                        (vh?.focusTarget ?: vh?.itemView)?.requestFocus()
                    } else {
                        binding.rvVodCategories.requestFocus()
                    }
                }
            }
        }
    }

    private fun updateSortButtonsUI(sortOrder: VodSortOrder) {
        binding.btnSortRecent.isSelected = (sortOrder == VodSortOrder.RECENT)
        binding.btnSortRating.isSelected = (sortOrder == VodSortOrder.RATING)
        binding.btnSortName.isSelected = (sortOrder == VodSortOrder.NAME)
    }

    private fun showVodSkeleton(show: Boolean) {
        if (show) {
            binding.skeletonVodGrid.visibility = View.VISIBLE
            if (TvFocusHelper.isReducedMotionEnabled(this)) {
                skeletonAnimator?.cancel()
                binding.skeletonVodGrid.alpha = 0.7f
                return
            }
            if (skeletonAnimator == null) {
                skeletonAnimator =
                    ObjectAnimator
                        .ofFloat(
                            binding.skeletonVodGrid,
                            View.ALPHA,
                            0.4f,
                            0.95f,
                        ).apply {
                            duration = 750
                            repeatMode = ValueAnimator.REVERSE
                            repeatCount = ValueAnimator.INFINITE
                        }
            }
            if (skeletonAnimator?.isRunning != true) {
                skeletonAnimator?.start()
            }
        } else {
            skeletonAnimator?.cancel()
            binding.skeletonVodGrid.alpha = 1f
            binding.skeletonVodGrid.visibility = View.GONE
        }
    }

    private fun removeItemFromLastSeen(item: StreamEntity) {
        val removedPos = vodAdapter.indexOfItem(item.streamId)
        viewModel.removeItemFromLastSeen(item, removedPos)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
    }

    override fun onDestroy() {
        super.onDestroy()
        skeletonAnimator?.cancel()
        skeletonAnimator = null
    }

    companion object {
        const val EXTRA_CONTENT_TYPE = AppConstants.EXTRA_CONTENT_TYPE
    }
}
