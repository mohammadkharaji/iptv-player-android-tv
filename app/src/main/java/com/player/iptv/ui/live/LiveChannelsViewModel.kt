package com.player.iptv.ui.live

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.dao.ChannelListItem
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.di.AppContainer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LiveChannelsUiState(
    val categories: List<CategoryEntity> = emptyList(),
    val rawCategoriesCount: Int = 0,
    val currentCategoryId: String = AppConstants.CATEGORY_ALL_CHANNELS,
    val currentCategoryTitle: String = "همه شبکه‌ها",
    val channels: List<ChannelListItem> = emptyList(),
    val isLoadingChannels: Boolean = true,
    val selectedChannel: ChannelListItem? = null,
    val playingChannel: ChannelListItem? = null,
)

data class LiveEpgUiState(
    val title: String = "",
    val time: String = "",
    val description: String = "",
)

sealed interface LiveChannelsEvent {
    data class ShowToast(
        val message: String,
    ) : LiveChannelsEvent

    data class PlayInMiniPlayer(
        val channel: ChannelListItem,
        val streamUrl: String,
    ) : LiveChannelsEvent

    data class OpenFullscreenPlayer(
        val channel: ChannelListItem,
        val streamUrl: String,
        val categoryId: String,
    ) : LiveChannelsEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class LiveChannelsViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val iptvRepository: IptvRepository,
    private val epgDebounceMs: Long = AppConstants.EPG_DEBOUNCE_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val appContext: Context? = null,
) : ViewModel() {
    private val initialCategoryId: String =
        savedStateHandle.get<String>(KEY_CATEGORY_ID)
            ?: if (savedStateHandle.get<Boolean>(AppConstants.EXTRA_FILTER_FAVORITES) == true) {
                AppConstants.CATEGORY_FAVORITE_CHANNELS
            } else {
                AppConstants.CATEGORY_ALL_CHANNELS
            }

    private val initialCategoryTitle: String =
        if (initialCategoryId == AppConstants.CATEGORY_FAVORITE_CHANNELS) {
            appContext?.getString(R.string.favorites) ?: "علاقه‌مندی‌ها"
        } else {
            appContext?.getString(R.string.live_all_channels) ?: "همه شبکه‌ها"
        }

    private val categoryIdFlow = MutableStateFlow(initialCategoryId)

    private val _uiState =
        MutableStateFlow(
            LiveChannelsUiState(
                currentCategoryId = initialCategoryId,
                currentCategoryTitle = initialCategoryTitle,
            ),
        )
    val uiState: StateFlow<LiveChannelsUiState> = _uiState.asStateFlow()

    private val _epgState = MutableStateFlow(LiveEpgUiState())
    val epgState: StateFlow<LiveEpgUiState> = _epgState.asStateFlow()

    private val _events = Channel<LiveChannelsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var epgJob: Job? = null
    private var lastEpgStreamId: Int = -1

    init {
        savedStateHandle[KEY_CATEGORY_ID] = initialCategoryId
        viewModelScope.launch {
            withContext(ioDispatcher) {
                sessionManager.ensureLoaded()
            }
        }
        observeCategories()
        observeChannels()
    }

    private fun observeCategories() {
        viewModelScope.launch {
            iptvRepository.getLiveCategories().collectLatest { list ->
                val fullList = mutableListOf<CategoryEntity>()
                fullList.add(
                    CategoryEntity(
                        AppConstants.CATEGORY_ALL_CHANNELS,
                        appContext?.getString(R.string.live_all_channels) ?: "همه شبکه‌ها",
                        AppConstants.TYPE_LIVE,
                    ),
                )
                fullList.add(
                    CategoryEntity(
                        AppConstants.CATEGORY_FAVORITE_CHANNELS,
                        appContext?.getString(R.string.live_favorites_category) ?: "★ علاقه‌مندی‌ها",
                        AppConstants.TYPE_LIVE,
                    ),
                )
                fullList.addAll(list)
                val activeCatId = categoryIdFlow.value
                val matchedTitle = fullList.firstOrNull { it.categoryId == activeCatId }?.categoryName
                _uiState.update { state ->
                    state.copy(
                        categories = fullList,
                        rawCategoriesCount = list.size,
                        currentCategoryTitle = matchedTitle ?: state.currentCategoryTitle,
                    )
                }
            }
        }
    }

    private fun observeChannels() {
        viewModelScope.launch {
            categoryIdFlow
                .flatMapLatest { categoryId ->
                    _uiState.update { it.copy(isLoadingChannels = true) }
                    when (categoryId) {
                        AppConstants.CATEGORY_ALL_CHANNELS ->
                            database.streamDao().getChannelListByType(AppConstants.TYPE_LIVE)
                        AppConstants.CATEGORY_FAVORITE_CHANNELS ->
                            database.streamDao().getFavoriteChannelList()
                        else ->
                            database.streamDao().getChannelListByCategory(categoryId, AppConstants.TYPE_LIVE)
                    }
                }.collectLatest { channels ->
                    handleChannelListEmission(channels)
                }
        }
    }

    private fun handleChannelListEmission(channels: List<ChannelListItem>) {
        if (channels.isEmpty()) {
            epgJob?.cancel()
            epgJob = null
            savedStateHandle[KEY_SELECTED_STREAM_ID] = -1
            lastEpgStreamId = -1
            _epgState.value = LiveEpgUiState()
            _uiState.update {
                it.copy(
                    channels = emptyList(),
                    isLoadingChannels = false,
                    selectedChannel = null,
                )
            }
            return
        }

        val savedSelectedId = savedStateHandle.get<Int>(KEY_SELECTED_STREAM_ID) ?: -1
        val savedPlayingId = savedStateHandle.get<Int>(KEY_PLAYING_STREAM_ID) ?: -1

        val matchedSelected =
            if (savedSelectedId > 0) {
                channels.firstOrNull { it.streamId == savedSelectedId }
            } else {
                null
            }
        val resolvedSelected = matchedSelected ?: channels[0]
        val selectionChanged = matchedSelected == null || resolvedSelected.streamId != lastEpgStreamId
        savedStateHandle[KEY_SELECTED_STREAM_ID] = resolvedSelected.streamId

        val existingPlaying = _uiState.value.playingChannel
        val resolvedPlaying =
            when {
                existingPlaying != null -> {
                    channels.firstOrNull { it.streamId == existingPlaying.streamId } ?: existingPlaying
                }
                savedPlayingId > 0 -> {
                    channels.firstOrNull { it.streamId == savedPlayingId } ?: resolvedSelected
                }
                else -> resolvedSelected
            }

        val shouldAutoStartMiniPlayer = existingPlaying == null
        if (shouldAutoStartMiniPlayer) {
            savedStateHandle[KEY_PLAYING_STREAM_ID] = resolvedPlaying.streamId
        }

        _uiState.update {
            it.copy(
                channels = channels,
                isLoadingChannels = false,
                selectedChannel = resolvedSelected,
                playingChannel = resolvedPlaying,
            )
        }

        if (selectionChanged) {
            fetchEpgDebounced(resolvedSelected)
        }

        if (shouldAutoStartMiniPlayer) {
            viewModelScope.launch {
                val streamUrl =
                    withContext(ioDispatcher) {
                        sessionManager.ensureLoaded()
                        sessionManager.buildLiveStreamUrl(resolvedPlaying.streamId)
                    }
                _events.send(LiveChannelsEvent.PlayInMiniPlayer(resolvedPlaying, streamUrl))
            }
        }
    }

    fun selectCategory(category: CategoryEntity) {
        if (categoryIdFlow.value == category.categoryId) return
        savedStateHandle[KEY_CATEGORY_ID] = category.categoryId
        savedStateHandle[KEY_SELECTED_STREAM_ID] = -1
        lastEpgStreamId = -1
        _uiState.update {
            it.copy(
                currentCategoryId = category.categoryId,
                currentCategoryTitle = category.categoryName,
                selectedChannel = null,
                isLoadingChannels = true,
            )
        }
        categoryIdFlow.value = category.categoryId
    }

    fun onChannelFocused(channel: ChannelListItem) {
        val currentSelectedId = savedStateHandle.get<Int>(KEY_SELECTED_STREAM_ID) ?: -1
        savedStateHandle[KEY_SELECTED_STREAM_ID] = channel.streamId
        _uiState.update { it.copy(selectedChannel = channel) }
        if (currentSelectedId != channel.streamId || lastEpgStreamId != channel.streamId) {
            fetchEpgDebounced(channel)
        }
    }

    fun onChannelClicked(channel: ChannelListItem) {
        savedStateHandle[KEY_SELECTED_STREAM_ID] = channel.streamId
        val currentlyPlaying = _uiState.value.playingChannel
        if (currentlyPlaying?.streamId == channel.streamId) {
            openFullscreen(channel)
        } else {
            playInMiniPlayer(channel)
        }
    }

    fun playInMiniPlayer(channel: ChannelListItem) {
        savedStateHandle[KEY_PLAYING_STREAM_ID] = channel.streamId
        _uiState.update { it.copy(playingChannel = channel) }
        viewModelScope.launch {
            val streamUrl =
                withContext(ioDispatcher) {
                    sessionManager.ensureLoaded()
                    sessionManager.buildLiveStreamUrl(channel.streamId)
                }
            _events.send(LiveChannelsEvent.PlayInMiniPlayer(channel, streamUrl))
        }
    }

    fun openFullscreenForSelected() {
        val selected = _uiState.value.selectedChannel ?: return
        openFullscreen(selected)
    }

    fun openFullscreen(channel: ChannelListItem) {
        viewModelScope.launch {
            val streamUrl =
                withContext(ioDispatcher) {
                    sessionManager.ensureLoaded()
                    sessionManager.buildLiveStreamUrl(channel.streamId)
                }
            _events.send(
                LiveChannelsEvent.OpenFullscreenPlayer(
                    channel = channel,
                    streamUrl = streamUrl,
                    categoryId = categoryIdFlow.value,
                ),
            )
        }
    }

    fun toggleSelectedFavorite() {
        val selected = _uiState.value.selectedChannel ?: return
        toggleFavorite(selected)
    }

    fun toggleFavorite(channel: ChannelListItem) {
        val newFav = !channel.isFavorite
        val updated = channel.copy(isFavorite = newFav)
        _uiState.update { state ->
            state.copy(
                selectedChannel = if (state.selectedChannel?.streamId == channel.streamId) updated else state.selectedChannel,
                playingChannel = if (state.playingChannel?.streamId == channel.streamId) updated else state.playingChannel,
            )
        }
        viewModelScope.launch {
            withContext(ioDispatcher) {
                iptvRepository.toggleFavorite(channel.streamId, AppConstants.TYPE_LIVE, newFav)
            }
            val toastMsg =
                if (newFav) {
                    appContext?.getString(R.string.added_to_favorites) ?: "به علاقه‌مندی‌ها اضافه شد"
                } else {
                    appContext?.getString(R.string.removed_from_favorites) ?: "از علاقه‌مندی‌ها حذف شد"
                }
            _events.send(LiveChannelsEvent.ShowToast(toastMsg))
        }
    }

    suspend fun resolveLiveStreamUrl(streamId: Int): String =
        withContext(ioDispatcher) {
            sessionManager.ensureLoaded()
            sessionManager.buildLiveStreamUrl(streamId)
        }

    private fun fetchEpgDebounced(channel: ChannelListItem) {
        lastEpgStreamId = channel.streamId
        _epgState.value =
            LiveEpgUiState(
                title =
                    appContext?.getString(R.string.live_epg_loading)
                        ?: "در حال بارگذاری جدول پخش...",
                time = "",
                description = "",
            )
        epgJob?.cancel()
        epgJob =
            viewModelScope.launch {
                delay(epgDebounceMs)
                val epgId = channel.epgChannelId
                if (!epgId.isNullOrBlank()) {
                    iptvRepository.fetchChannelEpg(channel.streamId, epgId)
                    val currentEpg = iptvRepository.getCurrentEpg(epgId)
                    if (currentEpg != null) {
                        val startStr = currentEpg.startFormatted.orEmpty()
                        val endStr = currentEpg.endFormatted.orEmpty()
                        _epgState.value =
                            LiveEpgUiState(
                                title = currentEpg.title,
                                time =
                                    appContext?.getString(
                                        R.string.live_epg_time_range,
                                        startStr,
                                        endStr,
                                    ) ?: "$startStr - $endStr",
                                description =
                                    currentEpg.description
                                        ?: appContext?.getString(R.string.live_epg_no_description)
                                        ?: "توضیحاتی برای این برنامه ثبت نشده است.",
                            )
                    } else {
                        _epgState.value =
                            LiveEpgUiState(
                                title =
                                    appContext?.getString(R.string.live_epg_unavailable)
                                        ?: "اطلاعات برنامه در دسترس نیست",
                                time = "",
                                description =
                                    appContext?.getString(R.string.live_epg_not_found)
                                        ?: "برای این شبکه جدول EPG فعالی یافت نشد.",
                            )
                    }
                } else {
                    _epgState.value =
                        LiveEpgUiState(
                            title =
                                appContext?.getString(R.string.live_epg_unavailable)
                                    ?: "اطلاعات برنامه در دسترس نیست",
                            time = "",
                            description =
                                appContext?.getString(R.string.live_epg_missing_id)
                                    ?: "برای این شبکه شناسه EPG ثبت نشده است.",
                        )
                }
            }
    }

    override fun onCleared() {
        super.onCleared()
        epgJob?.cancel()
    }

    companion object {
        const val KEY_CATEGORY_ID = "live_category_id"
        const val KEY_SELECTED_STREAM_ID = "live_selected_stream_id"
        const val KEY_PLAYING_STREAM_ID = "live_playing_stream_id"

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    LiveChannelsViewModel(
                        savedStateHandle = createSavedStateHandle(),
                        database = container.database,
                        sessionManager = container.sessionManager,
                        iptvRepository = container.iptvRepository,
                        appContext = container.appContext,
                    )
                }
            }
    }
}
