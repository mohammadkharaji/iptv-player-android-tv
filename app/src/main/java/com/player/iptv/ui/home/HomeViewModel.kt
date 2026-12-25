package com.player.iptv.ui.home

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.player.iptv.BuildConfig
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.core.update.UpdateCheckResult
import com.player.iptv.core.update.UpdateInfo
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.data.repository.SyncProgress
import com.player.iptv.di.AppContainer
import com.player.iptv.util.EpisodeQueueBuilder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class HomeUiState(
    val liveCount: Int = 0,
    val movieCount: Int = 0,
    val seriesCount: Int = 0,
    val continueWatching: List<HomePosterItem> = emptyList(),
    val recentMovies: List<HomePosterItem> = emptyList(),
    val recentSeries: List<HomePosterItem> = emptyList(),
    val heroItems: List<StreamEntity> = emptyList(),
    val currentHeroIndex: Int = 0,
    val isSyncing: Boolean = false,
    val isOpeningContinueWatching: Boolean = false,
)

sealed interface HomeEvent {
    data class ShowToast(
        val message: String,
    ) : HomeEvent

    data class AvailableUpdate(
        val info: UpdateInfo,
    ) : HomeEvent

    data class LaunchPlayer(
        val streamId: Int,
        val streamName: String,
        val streamUrl: String,
        val streamType: String,
        val startFromZero: Boolean,
        val seriesId: Int? = null,
        val queue: EpisodeQueueBuilder.QueueExtras? = null,
    ) : HomeEvent

    data class LaunchVodDetail(
        val stream: StreamEntity,
    ) : HomeEvent

    object SyncSucceeded : HomeEvent
}

class HomeViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val iptvRepository: IptvRepository,
    private val watchProgressManager: WatchProgressManager,
    private val appUpdateManager: AppUpdateManager,
    private val isSelfUpdateEnabled: Boolean = BuildConfig.ENABLE_SELF_UPDATE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val appContext: Context? = null,
) : ViewModel() {
    private val _uiState =
        MutableStateFlow(
            HomeUiState(currentHeroIndex = savedStateHandle.get<Int>(KEY_HERO_INDEX) ?: 0),
        )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HomeEvent> = _events.asSharedFlow()

    private var syncJob: Job? = null
    private var updateCheckStarted = false

    init {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                sessionManager.ensureLoaded()
            }
        }
        observeCounts()
        loadShelves()
        refreshContinueWatching()
    }

    private fun observeCounts() {
        val streamDao = database.streamDao()
        viewModelScope.launch {
            streamDao.observeStreamCountByType(AppConstants.TYPE_LIVE).collectLatest { count ->
                _uiState.update { it.copy(liveCount = count) }
            }
        }
        viewModelScope.launch {
            streamDao.observeStreamCountByType(AppConstants.TYPE_MOVIE).collectLatest { count ->
                _uiState.update { it.copy(movieCount = count) }
            }
        }
        viewModelScope.launch {
            streamDao.observeStreamCountByType(AppConstants.TYPE_SERIES).collectLatest { count ->
                _uiState.update { it.copy(seriesCount = count) }
            }
        }
    }

    fun loadShelves() {
        viewModelScope.launch {
            val (recentMovies, recentSeries) =
                withContext(ioDispatcher) {
                    val movies = database.streamDao().getRecentStreamsWithPoster(AppConstants.TYPE_MOVIE, 15)
                    val series = database.streamDao().getRecentStreamsWithPoster(AppConstants.TYPE_SERIES, 15)
                    movies to series
                }

            val featured = mutableListOf<StreamEntity>()
            val maxPairs = 3
            for (i in 0 until maxPairs) {
                recentMovies.getOrNull(i)?.let { featured.add(it) }
                recentSeries.getOrNull(i)?.let { featured.add(it) }
            }

            val savedIndex = savedStateHandle.get<Int>(KEY_HERO_INDEX) ?: 0
            val coercedIndex = if (featured.isNotEmpty()) savedIndex.coerceIn(0, featured.lastIndex) else 0
            savedStateHandle[KEY_HERO_INDEX] = coercedIndex

            _uiState.update {
                it.copy(
                    recentMovies = recentMovies.map { stream -> HomePosterItem(stream) },
                    recentSeries = recentSeries.map { stream -> HomePosterItem(stream) },
                    heroItems = featured,
                    currentHeroIndex = coercedIndex,
                )
            }
        }
    }

    fun refreshContinueWatching() {
        viewModelScope.launch {
            val items =
                withContext(ioDispatcher) {
                    watchProgressManager.ensureMigratedAndLoaded()
                    val movieIds = watchProgressManager.getLastSeenIdsAsync(AppConstants.TYPE_MOVIE)
                    val seriesIds = watchProgressManager.getLastSeenIdsAsync(AppConstants.TYPE_SERIES)
                    if (movieIds.isEmpty() && seriesIds.isEmpty()) return@withContext emptyList<HomePosterItem>()

                    val movieMap =
                        if (movieIds.isNotEmpty()) {
                            database
                                .streamDao()
                                .getStreamsByIds(movieIds, AppConstants.TYPE_MOVIE)
                                .associateBy { it.streamId }
                        } else {
                            emptyMap()
                        }
                    val seriesMap =
                        if (seriesIds.isNotEmpty()) {
                            database
                                .streamDao()
                                .getStreamsByIds(seriesIds, AppConstants.TYPE_SERIES)
                                .associateBy { it.streamId }
                        } else {
                            emptyMap()
                        }
                    val candidates = mutableListOf<Pair<Long, HomePosterItem>>()

                    for (id in movieIds) {
                        val stream = movieMap[id] ?: continue
                        val status = watchProgressManager.getWatchStatusAsync(id, AppConstants.TYPE_MOVIE)
                        if (status.isInProgress) {
                            val ts = watchProgressManager.getLastSeenTimestampAsync(AppConstants.TYPE_MOVIE, id)
                            val watchedSubtitle =
                                appContext?.getString(
                                    R.string.home_continue_percent,
                                    status.progressPercent,
                                ) ?: "${status.progressPercent}٪ تماشا شده"
                            candidates.add(
                                ts to
                                    HomePosterItem(
                                        stream = stream,
                                        progressPercent = status.progressPercent,
                                        subtitle = watchedSubtitle,
                                    ),
                            )
                        }
                    }

                    for (id in seriesIds) {
                        val stream = seriesMap[id] ?: continue
                        val lastEp = watchProgressManager.getLastEpisodeAsync(id) ?: continue
                        val epStatus = watchProgressManager.getWatchStatusAsync(lastEp.episodeId, AppConstants.TYPE_SERIES)
                        val ts = watchProgressManager.getLastSeenTimestampAsync(AppConstants.TYPE_SERIES, id)
                        val progress =
                            when {
                                epStatus.isInProgress -> epStatus.progressPercent
                                epStatus.isWatched -> 100
                                else -> 10
                            }
                        val seriesFallback =
                            appContext?.getString(R.string.home_continue_series_fallback)
                                ?: "ادامه سریال"
                        candidates.add(
                            ts to
                                HomePosterItem(
                                    stream = stream,
                                    progressPercent = progress,
                                    subtitle = lastEp.title.ifBlank { seriesFallback },
                                ),
                        )
                    }

                    candidates
                        .sortedByDescending { it.first }
                        .take(15)
                        .map { it.second }
                }

            _uiState.update { it.copy(continueWatching = items) }
        }
    }

    fun nextHero() {
        val heroList = _uiState.value.heroItems
        if (heroList.size <= 1) return
        val nextIndex = (_uiState.value.currentHeroIndex + 1) % heroList.size
        savedStateHandle[KEY_HERO_INDEX] = nextIndex
        _uiState.update { it.copy(currentHeroIndex = nextIndex) }
    }

    fun onResume() {
        _uiState.update { it.copy(isOpeningContinueWatching = false) }
        refreshContinueWatching()
    }

    fun checkAndAutoSync(needsResyncV2: Boolean) {
        viewModelScope.launch {
            val count = withContext(ioDispatcher) { database.categoryDao().getCategoriesCount() }
            if (count == 0 || needsResyncV2) {
                refreshData()
            }
        }
    }

    fun checkForAppUpdate(force: Boolean = false) {
        if (!isSelfUpdateEnabled) return
        if (!force && updateCheckStarted) return
        updateCheckStarted = true
        viewModelScope.launch {
            val result = appUpdateManager.checkForUpdate(force = force)
            if (result is UpdateCheckResult.Available) {
                _events.emit(HomeEvent.AvailableUpdate(result.info))
            }
        }
    }

    fun refreshData() {
        if (_uiState.value.isSyncing || syncJob?.isActive == true) return
        _uiState.update { it.copy(isSyncing = true) }
        val syncStartedMsg =
            appContext?.getString(R.string.home_sync_started)
                ?: "در حال به‌روزرسانی محتوا..."
        _events.tryEmit(HomeEvent.ShowToast(syncStartedMsg))

        syncJob =
            viewModelScope.launch {
                try {
                    iptvRepository.syncAll().collect { progress ->
                        when (progress) {
                            is SyncProgress.Completed -> {
                                loadShelves()
                                _events.emit(HomeEvent.SyncSucceeded)
                                val completedMsg =
                                    appContext?.getString(R.string.home_sync_completed)
                                        ?: "همگام‌سازی انجام شد"
                                _events.emit(HomeEvent.ShowToast(completedMsg))
                            }
                            is SyncProgress.Failed -> {
                                val errMsg =
                                    appContext?.getString(
                                        R.string.error_with_message,
                                        progress.error,
                                    ) ?: "خطا: ${progress.error}"
                                _events.emit(HomeEvent.ShowToast(errMsg))
                            }
                            else -> Unit
                        }
                    }
                } finally {
                    _uiState.update { it.copy(isSyncing = false) }
                }
            }
    }

    fun openContinueWatchingItem(stream: StreamEntity) {
        if (_uiState.value.isOpeningContinueWatching) return
        if (stream.streamType == AppConstants.TYPE_SERIES) {
            _uiState.update { it.copy(isOpeningContinueWatching = true) }
            viewModelScope.launch {
                try {
                    withContext(ioDispatcher) {
                        sessionManager.ensureLoaded()
                        watchProgressManager.ensureMigratedAndLoaded()
                    }
                    val lastEp = watchProgressManager.getLastEpisodeAsync(stream.streamId)
                    if (lastEp != null) {
                        val url = sessionManager.buildSeriesStreamUrl(lastEp.episodeId, lastEp.containerExt)
                        val details =
                            withTimeoutOrNull(AppConstants.DEEP_LINK_SERIES_TIMEOUT_MS) {
                                iptvRepository.fetchSeriesDetails(stream.streamId)
                            }
                        val queue =
                            EpisodeQueueBuilder.buildQueueFromEpisodeId(
                                seriesName = stream.name,
                                startEpisodeId = lastEp.episodeId,
                                seriesDetails = details,
                                sessionManager = sessionManager,
                                context = appContext,
                            )
                        _events.emit(
                            HomeEvent.LaunchPlayer(
                                streamId = lastEp.episodeId,
                                streamName = lastEp.title.ifBlank { stream.name },
                                streamUrl = url,
                                streamType = AppConstants.TYPE_SERIES,
                                startFromZero = false,
                                seriesId = stream.streamId,
                                queue = queue,
                            ),
                        )
                    } else {
                        _events.emit(HomeEvent.LaunchVodDetail(stream))
                    }
                } finally {
                    _uiState.update { it.copy(isOpeningContinueWatching = false) }
                }
            }
        } else {
            viewModelScope.launch {
                withContext(ioDispatcher) {
                    sessionManager.ensureLoaded()
                }
                val ext = stream.containerExtension?.ifBlank { "mp4" } ?: "mp4"
                val url = sessionManager.buildVodStreamUrl(stream.streamId, ext)
                _events.emit(
                    HomeEvent.LaunchPlayer(
                        streamId = stream.streamId,
                        streamName = stream.name,
                        streamUrl = url,
                        streamType = AppConstants.TYPE_MOVIE,
                        startFromZero = false,
                    ),
                )
            }
        }
    }

    companion object {
        const val KEY_HERO_INDEX = "home_hero_index"

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    HomeViewModel(
                        savedStateHandle = createSavedStateHandle(),
                        database = container.database,
                        sessionManager = container.sessionManager,
                        iptvRepository = container.iptvRepository,
                        watchProgressManager = container.watchProgressManager,
                        appUpdateManager = container.appUpdateManager,
                        appContext = container.appContext,
                    )
                }
            }
    }
}
