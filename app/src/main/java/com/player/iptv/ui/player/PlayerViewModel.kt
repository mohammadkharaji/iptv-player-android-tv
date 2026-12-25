package com.player.iptv.ui.player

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
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.dao.ChannelListItem
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.di.AppContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerUiState(
    val streamId: Int = -1,
    val streamName: String = "پخش زنده",
    val streamType: String = AppConstants.TYPE_LIVE,
    val isLive: Boolean = true,
    val epgText: String? = null,
    val channels: List<ChannelListItem> = emptyList(),
    val currentChannelIndex: Int = -1,
    val hasNextEpisode: Boolean = false,
    val nextEpisodeTitle: String? = null,
)

sealed class PlayerEvent {
    data class PlayStream(
        val url: String,
        val startPositionMs: Long,
        val title: String,
        val showResumeToast: Boolean = false,
    ) : PlayerEvent()
}

class PlayerViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val iptvRepository: IptvRepository,
    private val watchProgressManager: WatchProgressManager,
    private val enqueueWatchNextSync: () -> Unit = {},
    private val appContext: Context? = null,
) : ViewModel() {
    val currentStreamId: Int
        get() = savedStateHandle.get<Int>(AppConstants.EXTRA_STREAM_ID) ?: -1

    val currentStreamName: String
        get() =
            savedStateHandle.get<String>(AppConstants.EXTRA_STREAM_NAME)
                ?: appContext?.getString(R.string.live_tv)
                ?: "پخش زنده"

    val currentStreamUrl: String?
        get() = savedStateHandle.get<String>(AppConstants.EXTRA_STREAM_URL)

    val currentStreamType: String
        get() = savedStateHandle.get<String>(AppConstants.EXTRA_STREAM_TYPE) ?: AppConstants.TYPE_LIVE

    val isLive: Boolean
        get() = currentStreamType == AppConstants.TYPE_LIVE

    val currentCategoryId: String
        get() = savedStateHandle.get<String>(AppConstants.EXTRA_CATEGORY_ID) ?: ""

    val seriesId: Int
        get() = savedStateHandle.get<Int>(AppConstants.EXTRA_SERIES_ID) ?: -1

    val episodeQueueIds: IntArray
        get() = savedStateHandle.get<IntArray>(AppConstants.EXTRA_EPISODE_QUEUE_IDS) ?: intArrayOf()

    val episodeQueueTitles: List<String>
        get() = savedStateHandle.get<List<String>>(AppConstants.EXTRA_EPISODE_QUEUE_TITLES) ?: emptyList()

    val episodeQueueUrls: List<String>
        get() = savedStateHandle.get<List<String>>(AppConstants.EXTRA_EPISODE_QUEUE_URLS) ?: emptyList()

    val episodeQueueExts: List<String>
        get() = savedStateHandle.get<List<String>>(AppConstants.EXTRA_EPISODE_QUEUE_EXTS) ?: emptyList()

    val currentQueueIndex: Int
        get() = (savedStateHandle.get<Int>(AppConstants.EXTRA_EPISODE_QUEUE_INDEX) ?: 0).coerceAtLeast(0)

    val resumePositionMs: Long
        get() = savedStateHandle.get<Long>(KEY_RESUME_POSITION_MS) ?: 0L

    val wasPausedByUser: Boolean
        get() = savedStateHandle.get<Boolean>(KEY_WAS_PAUSED_BY_USER) ?: false

    private var pendingStartFromZero: Boolean =
        savedStateHandle.get<Boolean>(AppConstants.EXTRA_START_FROM_ZERO) == true

    private var allChannelsInGroup: List<ChannelListItem> = emptyList()
    var currentChannelIndex: Int = -1
        private set

    var hasCancelledNextEpForCurrent: Boolean = false
        private set

    var appliedPreferredAudio: Boolean = false
        private set

    var appliedPreferredSubtitle: Boolean = false
        private set

    private var watchNextSynced: Boolean = false
    private var epgJob: Job? = null

    private val _uiState =
        MutableStateFlow(
            PlayerUiState(
                streamId = currentStreamId,
                streamName = currentStreamName,
                streamType = currentStreamType,
                isLive = isLive,
                hasNextEpisode = hasNextQueuedEpisode(),
                nextEpisodeTitle = nextQueuedEpisodeTitle(),
            ),
        )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _events = Channel<PlayerEvent>(Channel.BUFFERED)
    val events: Flow<PlayerEvent> = _events.receiveAsFlow()

    init {
        if (pendingStartFromZero) {
            savedStateHandle[AppConstants.EXTRA_START_FROM_ZERO] = false
        }
        if (isLive) {
            observeChannelsInGroup()
            loadCurrentChannelEpg(currentStreamId)
        }
    }

    fun startPlayback() {
        appliedPreferredAudio = false
        appliedPreferredSubtitle = false
        val streamId = currentStreamId
        val streamType = currentStreamType
        val streamName = currentStreamName
        val explicitUrl = currentStreamUrl
        val startFromZero = pendingStartFromZero
        pendingStartFromZero = false
        savedStateHandle[AppConstants.EXTRA_START_FROM_ZERO] = false

        viewModelScope.launch {
            sessionManager.ensureLoaded()
            val targetUrl = resolveStreamUrl(streamId, streamType, explicitUrl)
            if (streamType != AppConstants.TYPE_LIVE && streamId > 0) {
                watchProgressManager.ensureMigratedAndLoaded()
                if (streamType == AppConstants.TYPE_MOVIE) {
                    watchProgressManager.recordLastSeenAsync(AppConstants.TYPE_MOVIE, streamId)
                }
                val resumePos =
                    if (startFromZero) {
                        watchProgressManager.resetResumePositionAsync(streamId, streamType)
                        savedStateHandle[KEY_RESUME_POSITION_MS] = 0L
                        0L
                    } else {
                        val savedPos = savedStateHandle.get<Long>(KEY_RESUME_POSITION_MS) ?: 0L
                        val dbPos = watchProgressManager.getResumePositionAsync(streamId, streamType)
                        val resolved = if (savedPos >= 5_000L) savedPos else dbPos
                        savedStateHandle[KEY_RESUME_POSITION_MS] = resolved
                        resolved
                    }
                _events.send(
                    PlayerEvent.PlayStream(
                        url = targetUrl,
                        startPositionMs = resumePos,
                        title = streamName,
                        showResumeToast = resumePos > 0L,
                    ),
                )
            } else {
                savedStateHandle[KEY_RESUME_POSITION_MS] = 0L
                _events.send(
                    PlayerEvent.PlayStream(
                        url = targetUrl,
                        startPositionMs = 0L,
                        title = streamName,
                        showResumeToast = false,
                    ),
                )
            }
        }
    }

    fun buildLiveResumeUrl(): String? {
        if (!isLive || currentStreamId <= 0) return null
        return sessionManager.buildLiveStreamUrl(currentStreamId)
    }

    private fun resolveStreamUrl(
        streamId: Int,
        streamType: String,
        explicitUrl: String?,
    ): String =
        when {
            streamType == AppConstants.TYPE_LIVE -> sessionManager.buildLiveStreamUrl(streamId)
            !explicitUrl.isNullOrEmpty() -> explicitUrl
            streamType == AppConstants.TYPE_SERIES -> sessionManager.buildSeriesStreamUrl(streamId)
            else -> sessionManager.buildVodStreamUrl(streamId)
        }

    private fun observeChannelsInGroup() {
        viewModelScope.launch {
            val flow =
                when (currentCategoryId) {
                    "", AppConstants.CATEGORY_ALL_CHANNELS ->
                        database.streamDao().getChannelListByType(AppConstants.TYPE_LIVE)
                    AppConstants.CATEGORY_FAVORITE_CHANNELS, "favorites" ->
                        database.streamDao().getFavoriteChannelList()
                    else ->
                        database.streamDao().getChannelListByCategory(currentCategoryId, AppConstants.TYPE_LIVE)
                }
            flow.collectLatest { list ->
                allChannelsInGroup = list
                currentChannelIndex = list.indexOfFirst { it.streamId == currentStreamId }
                _uiState.update {
                    it.copy(
                        channels = list,
                        currentChannelIndex = currentChannelIndex,
                    )
                }
            }
        }
    }

    fun loadCurrentChannelEpg(streamId: Int = currentStreamId) {
        epgJob?.cancel()
        if (!isLive || streamId <= 0) {
            _uiState.update { it.copy(epgText = null) }
            return
        }
        epgJob =
            viewModelScope.launch {
                val epgId =
                    allChannelsInGroup.firstOrNull { it.streamId == streamId }?.epgChannelId
                        ?: iptvRepository.getStreamById(streamId, AppConstants.TYPE_LIVE)?.epgChannelId
                if (epgId.isNullOrBlank()) {
                    _uiState.update { it.copy(epgText = null) }
                    return@launch
                }

                var currentEpg = iptvRepository.getCurrentEpg(epgId)
                if (currentEpg == null) {
                    iptvRepository.fetchChannelEpg(streamId, epgId)
                    currentEpg = iptvRepository.getCurrentEpg(epgId)
                }

                val formatted =
                    if (currentEpg != null) {
                        val timePart =
                            if (!currentEpg.startFormatted.isNullOrEmpty() && !currentEpg.endFormatted.isNullOrEmpty()) {
                                val range =
                                    appContext?.getString(
                                        R.string.live_epg_time_range,
                                        currentEpg.startFormatted,
                                        currentEpg.endFormatted,
                                    ) ?: "${currentEpg.startFormatted} - ${currentEpg.endFormatted}"
                                " ($range)"
                            } else {
                                ""
                            }
                        appContext?.getString(
                            R.string.player_epg_now_playing_format,
                            currentEpg.title,
                            timePart,
                        ) ?: "در حال پخش: ${currentEpg.title}$timePart"
                    } else {
                        null
                    }
                _uiState.update { it.copy(epgText = formatted) }
            }
    }

    fun selectChannel(channel: ChannelListItem) {
        val idx = allChannelsInGroup.indexOfFirst { it.streamId == channel.streamId }
        if (idx >= 0) {
            currentChannelIndex = idx
        }
        appliedPreferredAudio = false
        appliedPreferredSubtitle = false
        savedStateHandle[AppConstants.EXTRA_STREAM_ID] = channel.streamId
        savedStateHandle[AppConstants.EXTRA_STREAM_NAME] = channel.name
        savedStateHandle[AppConstants.EXTRA_STREAM_URL] = null
        savedStateHandle[KEY_RESUME_POSITION_MS] = 0L
        savedStateHandle[KEY_WAS_PAUSED_BY_USER] = false

        _uiState.update {
            it.copy(
                streamId = channel.streamId,
                streamName = channel.name,
                currentChannelIndex = currentChannelIndex,
            )
        }
        loadCurrentChannelEpg(channel.streamId)
        viewModelScope.launch {
            sessionManager.ensureLoaded()
            val url = sessionManager.buildLiveStreamUrl(channel.streamId)
            _events.send(
                PlayerEvent.PlayStream(
                    url = url,
                    startPositionMs = 0L,
                    title = channel.name,
                ),
            )
        }
    }

    fun switchChannelNext() {
        if (allChannelsInGroup.isEmpty()) return
        val nextIndex = if (currentChannelIndex < 0) 0 else (currentChannelIndex + 1) % allChannelsInGroup.size
        currentChannelIndex = nextIndex
        selectChannel(allChannelsInGroup[nextIndex])
    }

    fun switchChannelPrev() {
        if (allChannelsInGroup.isEmpty()) return
        val prevIndex = if (currentChannelIndex - 1 < 0) allChannelsInGroup.size - 1 else currentChannelIndex - 1
        currentChannelIndex = prevIndex
        selectChannel(allChannelsInGroup[prevIndex])
    }

    fun setPausedByUser(paused: Boolean) {
        savedStateHandle[KEY_WAS_PAUSED_BY_USER] = paused
    }

    fun resetWatchNextSynced() {
        watchNextSynced = false
    }

    fun markPreferredAudioApplied() {
        appliedPreferredAudio = true
    }

    fun markPreferredSubtitleApplied() {
        appliedPreferredSubtitle = true
    }

    fun getPreferredAudioLanguage(): String? = sessionManager.preferredAudioLanguage

    fun getPreferredSubtitleLanguage(): String? = sessionManager.preferredSubtitleLanguage

    fun isSubtitlesDisabled(): Boolean = sessionManager.subtitlesDisabled

    fun saveAudioPreference(language: String?) {
        appliedPreferredAudio = true
        sessionManager.preferredAudioLanguage =
            language?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
    }

    fun saveSubtitlePreference(language: String?) {
        appliedPreferredSubtitle = true
        if (language != null) {
            sessionManager.subtitlesDisabled = false
            sessionManager.preferredSubtitleLanguage =
                language.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
        } else {
            sessionManager.subtitlesDisabled = true
            sessionManager.preferredSubtitleLanguage = null
        }
    }

    fun saveCurrentProgress(
        positionMs: Long,
        durationMs: Long,
        triggerWatchNextSync: Boolean,
    ) {
        val streamId = currentStreamId
        val streamType = currentStreamType
        if (streamType == AppConstants.TYPE_LIVE || streamId <= 0) return
        if (durationMs > 0L && positionMs >= 0L) {
            savedStateHandle[KEY_RESUME_POSITION_MS] = positionMs
            watchProgressManager.saveProgress(streamId, streamType, positionMs, durationMs, commitSync = false)
            if (triggerWatchNextSync && !watchNextSynced) {
                watchNextSynced = true
                enqueueWatchNextSync()
            }
        }
    }

    fun hasNextQueuedEpisode(): Boolean {
        val nextIndex = currentQueueIndex + 1
        return currentStreamType == AppConstants.TYPE_SERIES &&
            nextIndex < episodeQueueIds.size &&
            nextIndex < episodeQueueTitles.size &&
            nextIndex < episodeQueueUrls.size
    }

    fun nextQueuedEpisodeTitle(): String? {
        val nextIndex = currentQueueIndex + 1
        return if (hasNextQueuedEpisode()) episodeQueueTitles[nextIndex] else null
    }

    fun canShowNextEpisodeOverlay(): Boolean = hasNextQueuedEpisode() && !hasCancelledNextEpForCurrent

    fun cancelNextEpisodeForCurrent() {
        hasCancelledNextEpForCurrent = true
    }

    fun onPlaybackEnded() {
        val streamId = currentStreamId
        val streamType = currentStreamType
        if (streamType != AppConstants.TYPE_LIVE && streamId > 0) {
            watchProgressManager.markCompleted(streamId, streamType)
            val currentSeriesId = seriesId
            if (streamType == AppConstants.TYPE_SERIES && currentSeriesId > 0) {
                watchProgressManager.setSeriesCompleted(
                    currentSeriesId,
                    episodeQueueIds.isNotEmpty() && !hasNextQueuedEpisode(),
                )
            }
            watchNextSynced = true
            enqueueWatchNextSync()
        }
    }

    fun playNextQueuedEpisode(): Boolean {
        if (!hasNextQueuedEpisode()) {
            return false
        }
        val previousStreamId = currentStreamId
        val streamType = currentStreamType
        if (previousStreamId > 0) {
            watchProgressManager.markCompleted(previousStreamId, streamType)
        }

        val nextIndex = currentQueueIndex + 1
        val nextStreamId = episodeQueueIds[nextIndex]
        val nextTitle = episodeQueueTitles[nextIndex]
        val nextUrl = episodeQueueUrls[nextIndex]
        val nextExt = episodeQueueExts.getOrNull(nextIndex)?.takeIf { it.isNotBlank() } ?: "mp4"

        savedStateHandle[AppConstants.EXTRA_EPISODE_QUEUE_INDEX] = nextIndex
        savedStateHandle[AppConstants.EXTRA_STREAM_ID] = nextStreamId
        savedStateHandle[AppConstants.EXTRA_STREAM_NAME] = nextTitle
        savedStateHandle[AppConstants.EXTRA_STREAM_URL] = nextUrl
        savedStateHandle[KEY_WAS_PAUSED_BY_USER] = false

        hasCancelledNextEpForCurrent = false
        watchNextSynced = false
        appliedPreferredAudio = false
        appliedPreferredSubtitle = false

        _uiState.update {
            it.copy(
                streamId = nextStreamId,
                streamName = nextTitle,
                hasNextEpisode = hasNextQueuedEpisode(),
                nextEpisodeTitle = nextQueuedEpisodeTitle(),
            )
        }

        val currentSeriesId = seriesId
        if (currentSeriesId > 0) {
            watchProgressManager.recordLastSeen(AppConstants.TYPE_SERIES, currentSeriesId)
            watchProgressManager.recordLastEpisode(currentSeriesId, nextStreamId, nextTitle, nextExt)
        }
        enqueueWatchNextSync()

        viewModelScope.launch {
            watchProgressManager.ensureMigratedAndLoaded()
            val resumePos = watchProgressManager.getResumePositionAsync(nextStreamId, streamType)
            savedStateHandle[KEY_RESUME_POSITION_MS] = resumePos
            _events.send(
                PlayerEvent.PlayStream(
                    url = nextUrl,
                    startPositionMs = resumePos,
                    title = nextTitle,
                ),
            )
        }
        return true
    }

    override fun onCleared() {
        super.onCleared()
        epgJob?.cancel()
    }

    companion object {
        const val KEY_RESUME_POSITION_MS = "player_resume_position_ms"
        const val KEY_WAS_PAUSED_BY_USER = "player_was_paused_by_user"

        fun factory(
            container: AppContainer,
            enqueueWatchNextSync: () -> Unit = {},
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    PlayerViewModel(
                        savedStateHandle = createSavedStateHandle(),
                        database = container.database,
                        sessionManager = container.sessionManager,
                        iptvRepository = container.iptvRepository,
                        watchProgressManager = container.watchProgressManager,
                        enqueueWatchNextSync = enqueueWatchNextSync,
                        appContext = container.appContext,
                    )
                }
            }
    }
}
