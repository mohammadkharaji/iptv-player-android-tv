package com.player.iptv.ui.vod

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.cachedIn
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.FtsQueryHelper
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.di.AppContainer
import com.player.iptv.util.CategorySorter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VodSortOrder {
    RECENT, // تاریخ اضافه شدن
    RATING, // بیشترین امتیاز
    NAME, // الفبا
}

data class VodQueryParams(
    val categoryId: String = AppConstants.CATEGORY_RECENT_VOD,
    val sortOrder: VodSortOrder = VodSortOrder.RECENT,
    val searchQuery: String = "",
    val refreshNonce: Long = 0L,
)

data class VodListUiState(
    val contentType: String = AppConstants.TYPE_MOVIE,
    val categories: List<CategoryEntity> = emptyList(),
    val categoryCountsMap: Map<String, Int> = emptyMap(),
    val currentCategoryId: String = AppConstants.CATEGORY_RECENT_VOD,
    val currentCategoryTitle: String = "تازه‌ترین‌ها",
    val currentSortOrder: VodSortOrder = VodSortOrder.RECENT,
    val searchQuery: String = "",
    val isLastSeenMode: Boolean = false,
    val isEmptyFtsQuery: Boolean = false,
    val cachedCategoryTotalCount: Int? = null,
    val lastSeenSortedCount: Int = 0,
)

sealed interface VodListEvent {
    data class ShowToast(
        val message: String,
    ) : VodListEvent

    object EnqueueWatchNextSync : VodListEvent

    data class RestoreLastSeenFocus(
        val targetIndex: Int?,
        val isEmpty: Boolean,
    ) : VodListEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class VodListViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val database: AppDatabase,
    private val iptvRepository: IptvRepository,
    private val watchProgressManager: WatchProgressManager,
    private val searchDebounceMs: Long = AppConstants.SEARCH_DEBOUNCE_MS,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val appContext: Context? = null,
) : ViewModel() {
    val contentType: String =
        savedStateHandle.get<String>(AppConstants.EXTRA_CONTENT_TYPE) ?: AppConstants.TYPE_MOVIE

    private val initialCategoryId: String =
        savedStateHandle.get<String>(KEY_CATEGORY_ID) ?: AppConstants.CATEGORY_RECENT_VOD

    private val initialSortOrder: VodSortOrder =
        savedStateHandle
            .get<String>(KEY_SORT_ORDER)
            ?.let { raw -> VodSortOrder.entries.firstOrNull { it.name == raw } }
            ?: VodSortOrder.RECENT

    private val initialSearchQuery: String =
        savedStateHandle.get<String>(KEY_SEARCH_QUERY) ?: ""

    private val queryParamsFlow =
        MutableStateFlow(
            VodQueryParams(
                categoryId = initialCategoryId,
                sortOrder = initialSortOrder,
                searchQuery = initialSearchQuery,
            ),
        )

    private val _uiState =
        MutableStateFlow(
            VodListUiState(
                contentType = contentType,
                currentCategoryId = initialCategoryId,
                currentCategoryTitle = defaultCategoryTitle(initialCategoryId),
                currentSortOrder = initialSortOrder,
                searchQuery = initialSearchQuery,
                isLastSeenMode = initialCategoryId == AppConstants.CATEGORY_LAST_SEEN_VOD,
            ),
        )
    val uiState: StateFlow<VodListUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<VodListEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<VodListEvent> = _events.asSharedFlow()

    private var searchDebounceJob: Job? = null

    val pagingDataFlow: Flow<PagingData<StreamEntity>> =
        queryParamsFlow
            .flatMapLatest { params ->
                buildPagingFlowForParams(params)
            }.cachedIn(viewModelScope)

    init {
        savedStateHandle[AppConstants.EXTRA_CONTENT_TYPE] = contentType
        savedStateHandle[KEY_CATEGORY_ID] = initialCategoryId
        savedStateHandle[KEY_SORT_ORDER] = initialSortOrder.name
        savedStateHandle[KEY_SEARCH_QUERY] = initialSearchQuery
        observeCategories()
    }

    private fun defaultCategoryTitle(categoryId: String): String =
        when (categoryId) {
            AppConstants.CATEGORY_RECENT_VOD ->
                appContext?.getString(R.string.vod_category_recent) ?: "تازه‌ترین‌ها"
            AppConstants.CATEGORY_ALL_VOD ->
                if (contentType == AppConstants.TYPE_MOVIE) {
                    appContext?.getString(R.string.vod_category_all_movies) ?: "همه فیلم‌ها"
                } else {
                    appContext?.getString(R.string.vod_category_all_series) ?: "همه سریال‌ها"
                }
            AppConstants.CATEGORY_LAST_SEEN_VOD ->
                appContext?.getString(R.string.vod_category_last_seen) ?: "آخرین بازدیدها"
            AppConstants.CATEGORY_FAV_VOD ->
                appContext?.getString(R.string.favorites) ?: "علاقه‌مندی‌ها"
            else ->
                appContext?.getString(R.string.vod_category_recent) ?: "تازه‌ترین‌ها"
        }

    private fun observeCategories() {
        viewModelScope.launch {
            val flow =
                if (contentType == AppConstants.TYPE_MOVIE) {
                    iptvRepository.getVodCategories()
                } else {
                    iptvRepository.getSeriesCategories()
                }

            flow.collectLatest { list ->
                val fullList = mutableListOf<CategoryEntity>()
                val isMovie = contentType == AppConstants.TYPE_MOVIE
                val recentTitle = appContext?.getString(R.string.vod_category_recent) ?: "تازه‌ترین‌ها"
                fullList.add(CategoryEntity(AppConstants.CATEGORY_RECENT_VOD, recentTitle, contentType))
                val allTitle =
                    if (isMovie) {
                        appContext?.getString(R.string.vod_category_all_movies) ?: "همه فیلم‌ها"
                    } else {
                        appContext?.getString(R.string.vod_category_all_series) ?: "همه سریال‌ها"
                    }
                fullList.add(CategoryEntity(AppConstants.CATEGORY_ALL_VOD, allTitle, contentType))
                val lastSeenTitle =
                    appContext?.getString(R.string.vod_category_last_seen) ?: "آخرین بازدیدها"
                fullList.add(CategoryEntity(AppConstants.CATEGORY_LAST_SEEN_VOD, lastSeenTitle, contentType))
                val favTitle = appContext?.getString(R.string.favorites) ?: "علاقه‌مندی‌ها"
                fullList.add(CategoryEntity(AppConstants.CATEGORY_FAV_VOD, favTitle, contentType))

                val sortedCategories =
                    withContext(defaultDispatcher) {
                        CategorySorter.sortCategories(list)
                    }
                fullList.addAll(sortedCategories)

                val countsMap =
                    withContext(ioDispatcher) {
                        watchProgressManager.ensureMigratedAndLoaded()
                        val totalCount = database.streamDao().getStreamCountByType(contentType)
                        val countsResults = database.streamDao().getCategoryCounts(contentType)
                        val map = mutableMapOf<String, Int>()
                        map[AppConstants.CATEGORY_RECENT_VOD] = minOf(300, totalCount)
                        map[AppConstants.CATEGORY_ALL_VOD] = totalCount
                        map[AppConstants.CATEGORY_LAST_SEEN_VOD] =
                            watchProgressManager.getLastSeenIdsAsync(contentType).size
                        countsResults.forEach { map[it.categoryId] = it.count }
                        map
                    }

                _uiState.update { state ->
                    val matchedTitle =
                        fullList
                            .firstOrNull {
                                it.categoryId == state.currentCategoryId
                            }?.categoryName ?: state.currentCategoryTitle
                    val total =
                        if (
                            state.searchQuery.isEmpty() &&
                            state.currentCategoryId != AppConstants.CATEGORY_LAST_SEEN_VOD
                        ) {
                            countsMap[state.currentCategoryId]
                        } else {
                            state.cachedCategoryTotalCount
                        }
                    state.copy(
                        categories = fullList,
                        categoryCountsMap = countsMap,
                        currentCategoryTitle = matchedTitle,
                        cachedCategoryTotalCount = total,
                    )
                }
            }
        }
    }

    private suspend fun buildPagingFlowForParams(params: VodQueryParams): Flow<PagingData<StreamEntity>> {
        if (params.categoryId == AppConstants.CATEGORY_LAST_SEEN_VOD) {
            val sorted =
                withContext(ioDispatcher) {
                    watchProgressManager.ensureMigratedAndLoaded()
                    val ids = watchProgressManager.getLastSeenIdsAsync(contentType)
                    val fetched =
                        if (ids.isNotEmpty()) {
                            database.streamDao().getStreamsByIds(ids, contentType)
                        } else {
                            emptyList()
                        }
                    val orderMap = ids.withIndex().associate { it.value to it.index }
                    fetched
                        .filter {
                            params.searchQuery.isEmpty() ||
                                it.name.contains(params.searchQuery, ignoreCase = true)
                        }.sortedBy { orderMap[it.streamId] ?: Int.MAX_VALUE }
                }
            _uiState.update {
                it.copy(
                    isLastSeenMode = true,
                    isEmptyFtsQuery = false,
                    cachedCategoryTotalCount = sorted.size,
                    lastSeenSortedCount = sorted.size,
                )
            }
            return flowOf(PagingData.from(sorted))
        }

        val totalCount =
            if (params.searchQuery.isEmpty()) {
                _uiState.value.categoryCountsMap[params.categoryId]
            } else {
                null
            }

        if (params.searchQuery.isNotEmpty()) {
            val ftsQuery = FtsQueryHelper.toFtsPrefixQuery(params.searchQuery)
            if (ftsQuery == null) {
                _uiState.update {
                    it.copy(
                        isLastSeenMode = false,
                        isEmptyFtsQuery = true,
                        cachedCategoryTotalCount = null,
                    )
                }
                return flowOf(PagingData.empty())
            }
            _uiState.update {
                it.copy(
                    isLastSeenMode = false,
                    isEmptyFtsQuery = false,
                    cachedCategoryTotalCount = null,
                )
            }
            return Pager(
                config =
                    PagingConfig(
                        pageSize = AppConstants.VOD_PAGE_SIZE,
                        prefetchDistance = AppConstants.VOD_PREFETCH_DISTANCE,
                        enablePlaceholders = false,
                        initialLoadSize = AppConstants.VOD_PAGE_SIZE,
                    ),
            ) {
                if (params.categoryId == AppConstants.CATEGORY_ALL_VOD ||
                    params.categoryId == AppConstants.CATEGORY_RECENT_VOD ||
                    params.categoryId == AppConstants.CATEGORY_FAV_VOD
                ) {
                    database.streamDao().searchStreamsFtsPaged(contentType, ftsQuery)
                } else {
                    database.streamDao().searchStreamsFtsByCategoryPaged(
                        params.categoryId,
                        contentType,
                        ftsQuery,
                    )
                }
            }.flow
        }

        _uiState.update {
            it.copy(
                isLastSeenMode = false,
                isEmptyFtsQuery = false,
                cachedCategoryTotalCount = totalCount,
            )
        }
        return Pager(
            config =
                PagingConfig(
                    pageSize = AppConstants.VOD_PAGE_SIZE,
                    prefetchDistance = AppConstants.VOD_PREFETCH_DISTANCE,
                    enablePlaceholders = false,
                    initialLoadSize = AppConstants.VOD_PAGE_SIZE,
                ),
        ) {
            createCatalogPagingSource(params.categoryId, params.sortOrder)
        }.flow
    }

    internal fun createCatalogPagingSource(
        categoryId: String,
        sortOrder: VodSortOrder,
    ): PagingSource<Int, StreamEntity> {
        val streamDao = database.streamDao()
        return when (categoryId) {
            AppConstants.CATEGORY_RECENT_VOD -> {
                when (sortOrder) {
                    VodSortOrder.RECENT -> streamDao.getRecentlyAddedStreamsPaged(contentType, 300)
                    VodSortOrder.RATING -> streamDao.getStreamsByTypeByRatingPaged(contentType)
                    VodSortOrder.NAME -> streamDao.getStreamsByTypeByNamePaged(contentType)
                }
            }
            AppConstants.CATEGORY_ALL_VOD -> {
                when (sortOrder) {
                    VodSortOrder.RECENT -> streamDao.getStreamsByTypeByDatePaged(contentType)
                    VodSortOrder.RATING -> streamDao.getStreamsByTypeByRatingPaged(contentType)
                    VodSortOrder.NAME -> streamDao.getStreamsByTypeByNamePaged(contentType)
                }
            }
            AppConstants.CATEGORY_FAV_VOD -> {
                streamDao.getFavoriteStreamsByTypePaged(contentType)
            }
            else -> {
                when (sortOrder) {
                    VodSortOrder.RECENT -> streamDao.getStreamsByCategoryByDatePaged(categoryId, contentType)
                    VodSortOrder.RATING -> streamDao.getStreamsByCategoryByRatingPaged(categoryId, contentType)
                    VodSortOrder.NAME -> streamDao.getStreamsByCategoryByNamePaged(categoryId, contentType)
                }
            }
        }
    }

    fun selectCategory(category: CategoryEntity) {
        val current = queryParamsFlow.value
        savedStateHandle[KEY_CATEGORY_ID] = category.categoryId
        val isLastSeen = category.categoryId == AppConstants.CATEGORY_LAST_SEEN_VOD
        val total =
            if (current.searchQuery.isEmpty() && !isLastSeen) {
                _uiState.value.categoryCountsMap[category.categoryId]
            } else {
                null
            }
        _uiState.update {
            it.copy(
                currentCategoryId = category.categoryId,
                currentCategoryTitle = category.categoryName,
                isLastSeenMode = isLastSeen,
                cachedCategoryTotalCount = total,
            )
        }
        queryParamsFlow.value =
            current.copy(
                categoryId = category.categoryId,
                refreshNonce = if (isLastSeen) System.nanoTime() else current.refreshNonce,
            )
    }

    fun setSortOrder(sortOrder: VodSortOrder) {
        val current = queryParamsFlow.value
        if (current.sortOrder == sortOrder) return
        savedStateHandle[KEY_SORT_ORDER] = sortOrder.name
        _uiState.update { it.copy(currentSortOrder = sortOrder) }
        queryParamsFlow.value = current.copy(sortOrder = sortOrder)
    }

    fun onSearchQueryChanged(rawQuery: String) {
        val newQuery = rawQuery.trim()
        if (newQuery == _uiState.value.searchQuery && searchDebounceJob?.isActive != true) {
            return
        }
        savedStateHandle[KEY_SEARCH_QUERY] = newQuery
        _uiState.update { it.copy(searchQuery = newQuery) }
        searchDebounceJob?.cancel()
        searchDebounceJob =
            viewModelScope.launch {
                delay(searchDebounceMs)
                queryParamsFlow.update { it.copy(searchQuery = newQuery) }
            }
    }

    fun clearSearchQuery() {
        searchDebounceJob?.cancel()
        savedStateHandle[KEY_SEARCH_QUERY] = ""
        _uiState.update { it.copy(searchQuery = "", isEmptyFtsQuery = false) }
        queryParamsFlow.update { it.copy(searchQuery = "") }
    }

    fun setSearchQueryImmediate(rawQuery: String) {
        val newQuery = rawQuery.trim()
        searchDebounceJob?.cancel()
        savedStateHandle[KEY_SEARCH_QUERY] = newQuery
        _uiState.update { it.copy(searchQuery = newQuery) }
        queryParamsFlow.update { it.copy(searchQuery = newQuery) }
    }

    fun onResume() {
        if (queryParamsFlow.value.categoryId == AppConstants.CATEGORY_LAST_SEEN_VOD) {
            refreshLastSeen(restoreFocusIndex = null)
        }
    }

    private fun refreshLastSeen(restoreFocusIndex: Int?) {
        viewModelScope.launch {
            val remainingCount =
                withContext(ioDispatcher) {
                    watchProgressManager.ensureMigratedAndLoaded()
                    watchProgressManager.getLastSeenIdsAsync(contentType).size
                }
            _uiState.update { state ->
                val updatedCounts =
                    state.categoryCountsMap.toMutableMap().apply {
                        put(AppConstants.CATEGORY_LAST_SEEN_VOD, remainingCount)
                    }
                state.copy(categoryCountsMap = updatedCounts)
            }
            queryParamsFlow.update { it.copy(refreshNonce = System.nanoTime()) }
            if (restoreFocusIndex != null) {
                _events.emit(
                    VodListEvent.RestoreLastSeenFocus(
                        targetIndex = restoreFocusIndex,
                        isEmpty = remainingCount == 0,
                    ),
                )
            }
        }
    }

    fun removeItemFromLastSeen(
        item: StreamEntity,
        removedPosition: Int,
    ) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                watchProgressManager.removeFromLastSeenAsync(contentType, item.streamId)
            }
            _events.emit(VodListEvent.EnqueueWatchNextSync)
            val removedMsg =
                appContext?.getString(R.string.vod_removed_from_last_seen, item.name)
                    ?: "«${item.name}» از آخرین بازدیدها حذف شد"
            _events.emit(VodListEvent.ShowToast(removedMsg))
            refreshLastSeen(restoreFocusIndex = removedPosition.takeIf { it >= 0 })
        }
    }

    fun toggleFavorite(item: StreamEntity) {
        val newFav = !item.isFavorite
        viewModelScope.launch {
            withContext(ioDispatcher) {
                iptvRepository.toggleFavorite(item.streamId, item.streamType, newFav)
            }
            val toastMsg =
                if (newFav) {
                    appContext?.getString(R.string.added_to_favorites) ?: "به علاقه‌مندی‌ها اضافه شد"
                } else {
                    appContext?.getString(R.string.removed_from_favorites) ?: "از علاقه‌مندی‌ها حذف شد"
                }
            _events.emit(VodListEvent.ShowToast(toastMsg))
        }
    }

    override fun onCleared() {
        super.onCleared()
        searchDebounceJob?.cancel()
    }

    companion object {
        const val KEY_CATEGORY_ID = "vod_category_id"
        const val KEY_SORT_ORDER = "vod_sort_order"
        const val KEY_SEARCH_QUERY = "vod_search_query"

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    VodListViewModel(
                        savedStateHandle = createSavedStateHandle(),
                        database = container.database,
                        iptvRepository = container.iptvRepository,
                        watchProgressManager = container.watchProgressManager,
                        appContext = container.appContext,
                    )
                }
            }
    }
}
