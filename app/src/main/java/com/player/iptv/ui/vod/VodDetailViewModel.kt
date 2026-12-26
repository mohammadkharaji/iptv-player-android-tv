package com.player.iptv.ui.vod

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
import com.player.iptv.data.model.EpisodeModel
import com.player.iptv.data.model.SeasonModel
import com.player.iptv.data.model.SeriesInfoResponse
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.di.AppContainer
import com.player.iptv.util.EpisodeQueueBuilder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class VodDetailUiState(
    val streamId: Int = -1,
    val streamName: String = "محتوا",
    val streamType: String = AppConstants.TYPE_MOVIE,
    val containerExt: String = "mp4",
    val posterUrl: String? = null,
    val title: String = "محتوا",
    val ratingText: String = "",
    val yearText: String? = null,
    val genreText: String = "",
    val runTimeText: String? = null,
    val plotText: String = "",
    val castText: String? = null,
    val isFavorite: Boolean = false,
    val playButtonText: String = "پخش فیلم",
    val showPlayFromStart: Boolean = false,
    val isSeries: Boolean = false,
    val isSeriesLoading: Boolean = false,
    val seasons: List<SeasonModel> = emptyList(),
    val selectedSeasonNumber: Int? = null,
    val episodesHeaderText: String = "قسمت‌ها",
    val episodesCountText: String = "",
    val episodes: List<EpisodeUiModel> = emptyList(),
    val episodesEmptyMessage: String? = null,
)

sealed interface VodDetailEvent {
    data class ShowToast(
        val message: String,
    ) : VodDetailEvent

    data class LaunchPlayer(
        val streamId: Int,
        val streamName: String,
        val streamUrl: String,
        val streamType: String,
        val startFromZero: Boolean,
        val seriesId: Int? = null,
        val queue: EpisodeQueueBuilder.QueueExtras? = null,
    ) : VodDetailEvent
}

class VodDetailViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val iptvRepository: IptvRepository,
    private val watchProgressManager: WatchProgressManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val appContext: Context? = null,
) : ViewModel() {
    val streamId: Int = savedStateHandle.get<Int>(AppConstants.EXTRA_STREAM_ID) ?: -1
    val streamName: String =
        savedStateHandle.get<String>(AppConstants.EXTRA_STREAM_NAME)
            ?: appContext?.getString(R.string.vod_default_content_name)
            ?: "محتوا"
    val streamType: String = savedStateHandle.get<String>(AppConstants.EXTRA_STREAM_TYPE) ?: AppConstants.TYPE_MOVIE
    val containerExt: String = savedStateHandle.get<String>(AppConstants.EXTRA_CONTAINER) ?: "mp4"
    private val initialIcon: String? = savedStateHandle.get<String>(AppConstants.EXTRA_STREAM_ICON)

    private val isSeries: Boolean = streamType == AppConstants.TYPE_SERIES

    private val _uiState =
        MutableStateFlow(
            VodDetailUiState(
                streamId = streamId,
                streamName = streamName,
                streamType = streamType,
                containerExt = containerExt,
                posterUrl = initialIcon,
                title = streamName,
                playButtonText =
                    if (isSeries) {
                        appContext?.getString(R.string.vod_play_series) ?: "پخش"
                    } else {
                        appContext?.getString(R.string.vod_play_movie) ?: "پخش فیلم"
                    },
                isSeries = isSeries,
                isSeriesLoading = isSeries,
                plotText =
                    if (isSeries) {
                        ""
                    } else {
                        appContext?.getString(R.string.vod_loading_movie_plot)
                            ?: "در حال بارگذاری خلاصه و اطلاعات فیلم..."
                    },
                episodesHeaderText = appContext?.getString(R.string.vod_episodes_title) ?: "قسمت‌ها",
                selectedSeasonNumber = savedStateHandle.get<Int>(KEY_SELECTED_SEASON),
            ),
        )
    val uiState: StateFlow<VodDetailUiState> = _uiState.asStateFlow()

    private val _events = Channel<VodDetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var seriesDetails: SeriesInfoResponse? = null

    init {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                sessionManager.ensureLoaded()
            }
        }
        loadLocalMetadata()
        refreshProgressAndEpisodes()
        if (isSeries) {
            loadSeriesOnlineDetails()
        } else {
            loadMovieOnlineDetails()
        }
    }

    private fun loadLocalMetadata() {
        viewModelScope.launch {
            val stream =
                withContext(ioDispatcher) {
                    database.streamDao().getStreamById(streamId, streamType)
                }
            if (stream != null) {
                _uiState.update { state ->
                    state.copy(
                        isFavorite = stream.isFavorite,
                        ratingText =
                            state.ratingText.ifEmpty {
                                val r = stream.rating?.trim().orEmpty()
                                val rNum = r.replace(',', '.').substringBefore('/').toDoubleOrNull()
                                if (r.isNotEmpty() && (rNum == null || rNum > 0.0)) "\u2066★ $r\u2069" else ""
                            },
                        genreText =
                            state.genreText.ifEmpty {
                                if (streamType == AppConstants.TYPE_MOVIE) {
                                    val fmt = stream.containerExtension?.uppercase() ?: "MP4"
                                    appContext?.getString(R.string.vod_format_label, fmt)
                                        ?: "فرمت: $fmt"
                                } else {
                                    appContext?.getString(R.string.vod_tv_series_label)
                                        ?: "سریال تلویزیونی (TV Series)"
                                }
                            },
                    )
                }
            }
        }
    }

    fun onResume() {
        refreshProgressAndEpisodes()
    }

    private fun refreshProgressAndEpisodes() {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                watchProgressManager.ensureMigratedAndLoaded()
            }
            val (btnText, showFromStart) =
                withContext(ioDispatcher) {
                    val resumeLabel = appContext?.getString(R.string.vod_resume_play) ?: "ادامه پخش"
                    if (!isSeries) {
                        val resumePos = watchProgressManager.getResumePosition(streamId, AppConstants.TYPE_MOVIE)
                        val playMovieLabel = appContext?.getString(R.string.vod_play_movie) ?: "پخش فیلم"
                        (if (resumePos > 0L) resumeLabel else playMovieLabel) to (resumePos > 0L)
                    } else {
                        val lastEp = watchProgressManager.getLastEpisode(streamId)
                        val resumePos =
                            if (lastEp != null) {
                                watchProgressManager.getResumePosition(lastEp.episodeId, AppConstants.TYPE_SERIES)
                            } else {
                                0L
                            }
                        val playSeriesLabel = appContext?.getString(R.string.vod_play_series) ?: "پخش"
                        (if (resumePos > 0L) resumeLabel else playSeriesLabel) to (resumePos > 0L)
                    }
                }

            val currentSeasonNum = _uiState.value.selectedSeasonNumber
            val updatedEpisodes =
                if (isSeries && currentSeasonNum != null && seriesDetails != null) {
                    val eps = getEpisodesForSeason(currentSeasonNum)
                    buildEpisodeUiModels(eps, _uiState.value.posterUrl)
                } else {
                    _uiState.value.episodes
                }

            _uiState.update { state ->
                state.copy(
                    playButtonText = btnText,
                    showPlayFromStart = showFromStart,
                    episodes = updatedEpisodes,
                )
            }
        }
    }

    private fun loadMovieOnlineDetails() {
        viewModelScope.launch {
            val response = iptvRepository.fetchVodDetails(streamId)
            val info = response?.info
            if (info != null) {
                _uiState.update { state ->
                    val newTitle = info.name?.takeIf { it.isNotEmpty() } ?: state.title
                    val ratingVal = info.rating?.takeIf { it.isNotBlank() }
                    val newRating =
                        if (ratingVal != null) {
                            val rNum = ratingVal.replace(',', '.').toDoubleOrNull()
                            if (rNum != null && rNum <= 0.0) {
                                state.ratingText
                            } else {
                                val rFormatted = rNum?.let { String.format(Locale.US, "%.1f", it) } ?: ratingVal
                                "\u2066★ $rFormatted / 10\u2069"
                            }
                        } else {
                            state.ratingText
                        }
                    val newYear = info.releaseDate?.takeIf { it.isNotEmpty() }?.take(4) ?: state.yearText
                    val newGenre = info.genre?.takeIf { it.isNotEmpty() } ?: state.genreText
                    val runTime =
                        info.duration ?: info.episodeRunTime?.let {
                            appContext?.getString(R.string.vod_runtime_minutes, it) ?: "$it دقیقه"
                        }
                    val newRunTime = runTime?.takeIf { it.isNotEmpty() } ?: state.runTimeText
                    val plotText = info.plot?.takeIf { it.isNotBlank() } ?: info.description
                    val newPlot =
                        plotText?.takeIf { it.isNotEmpty() }
                            ?: appContext?.getString(R.string.vod_plot_not_recorded)
                            ?: "خلاصه داستانی برای این فیلم ثبت نشده است."
                    val castText = info.cast?.takeIf { it.isNotBlank() } ?: info.actors
                    val newCast =
                        castText?.takeIf { it.isNotEmpty() }?.let {
                            appContext?.getString(R.string.vod_cast_format, it) ?: "بازیگران: $it"
                        } ?: state.castText
                    val posterCandidate = info.coverBig ?: info.movieImage
                    val newPoster =
                        if (state.posterUrl.isNullOrEmpty() && !posterCandidate.isNullOrEmpty()) {
                            posterCandidate
                        } else {
                            state.posterUrl
                        }

                    state.copy(
                        title = newTitle,
                        ratingText = newRating,
                        yearText = newYear,
                        genreText = newGenre,
                        runTimeText = newRunTime,
                        plotText = newPlot,
                        castText = newCast,
                        posterUrl = newPoster,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        plotText =
                            appContext?.getString(R.string.vod_plot_unavailable)
                                ?: "خلاصه داستانی برای این فیلم در دسترس نیست.",
                    )
                }
            }
        }
    }

    private fun loadSeriesOnlineDetails() {
        viewModelScope.launch {
            val response = iptvRepository.fetchSeriesDetails(streamId)
            if (response != null) {
                seriesDetails = response
                val info = response.info

                val seasonsList = mutableListOf<SeasonModel>()
                if (!response.seasons.isNullOrEmpty()) {
                    seasonsList.addAll(response.seasons)
                } else if (!response.episodes.isNullOrEmpty()) {
                    response.episodes.keys.sortedBy { it.toIntOrNull() ?: 1 }.forEach { sKey ->
                        val sNum = sKey.toIntOrNull() ?: 1
                        val count = response.episodes[sKey]?.size ?: 0
                        val sName =
                            appContext?.getString(R.string.vod_season_number, sNum)
                                ?: "فصل $sNum"
                        seasonsList.add(SeasonModel(seasonNumber = sNum, name = sName, episodeCount = count))
                    }
                }

                val savedSeasonNum = savedStateHandle.get<Int>(KEY_SELECTED_SEASON)
                val targetSeason =
                    seasonsList.firstOrNull { it.seasonNumber == savedSeasonNum }
                        ?: seasonsList.firstOrNull()

                val updatedPoster =
                    if (_uiState.value.posterUrl.isNullOrEmpty() && !info?.cover.isNullOrEmpty()) {
                        info?.cover
                    } else {
                        _uiState.value.posterUrl
                    }

                if (targetSeason != null) {
                    savedStateHandle[KEY_SELECTED_SEASON] = targetSeason.seasonNumber
                    val sNum = targetSeason.seasonNumber
                    val nameStr =
                        targetSeason.name?.takeIf { it.isNotBlank() }
                            ?: appContext?.getString(R.string.vod_season_number, sNum)
                            ?: "فصل $sNum"
                    val rawEpisodes = getEpisodesForSeason(sNum)
                    val uiEpisodes =
                        withContext(ioDispatcher) {
                            watchProgressManager.ensureMigratedAndLoaded()
                            buildEpisodeUiModels(rawEpisodes, updatedPoster)
                        }

                    _uiState.update { state ->
                        applySeriesInfo(state, info, updatedPoster).copy(
                            isSeriesLoading = false,
                            seasons = seasonsList,
                            selectedSeasonNumber = sNum,
                            episodesHeaderText =
                                appContext?.getString(
                                    R.string.vod_episodes_season_header,
                                    nameStr,
                                ) ?: "قسمت‌های $nameStr",
                            episodesCountText =
                                appContext?.getString(
                                    R.string.vod_episodes_count,
                                    uiEpisodes.size,
                                ) ?: "${uiEpisodes.size} قسمت",
                            episodes = uiEpisodes,
                            episodesEmptyMessage =
                                if (uiEpisodes.isEmpty()) {
                                    appContext?.getString(R.string.vod_episodes_empty_season, nameStr)
                                        ?: "هیچ قسمتی برای $nameStr ثبت نشده است"
                                } else {
                                    null
                                },
                        )
                    }
                } else {
                    _uiState.update { state ->
                        applySeriesInfo(state, info, updatedPoster).copy(
                            isSeriesLoading = false,
                            seasons = emptyList(),
                            selectedSeasonNumber = null,
                            episodes = emptyList(),
                            episodesEmptyMessage =
                                appContext?.getString(
                                    R.string.vod_series_empty_all,
                                ) ?: "هیچ فصل و قسمتی برای این سریال ثبت نشده است",
                        )
                    }
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSeriesLoading = false,
                        episodes = emptyList(),
                        episodesEmptyMessage =
                            appContext?.getString(R.string.vod_series_error_loading)
                                ?: "خطا در دریافت لیست قسمت‌ها از سرور",
                    )
                }
            }
        }
    }

    private fun applySeriesInfo(
        state: VodDetailUiState,
        info: com.player.iptv.data.model.SeriesDetailInfo?,
        updatedPoster: String?,
    ): VodDetailUiState {
        if (info == null) return state.copy(posterUrl = updatedPoster)
        return state.copy(
            title = info.name?.takeIf { it.isNotEmpty() } ?: state.title,
            ratingText =
                info.rating
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { raw ->
                        val rNum = raw.replace(',', '.').toDoubleOrNull()
                        if (rNum != null && rNum <= 0.0) {
                            null
                        } else {
                            val rFormatted = rNum?.let { String.format(Locale.US, "%.1f", it) } ?: raw
                            "\u2066★ $rFormatted / 10\u2069"
                        }
                    } ?: state.ratingText,
            yearText = info.releaseDate?.takeIf { it.isNotEmpty() }?.take(4) ?: state.yearText,
            genreText = info.genre?.takeIf { it.isNotEmpty() } ?: state.genreText,
            runTimeText =
                info.episodeRunTime?.takeIf { it.isNotEmpty() }?.let {
                    appContext?.getString(R.string.vod_runtime_minutes, it) ?: "$it دقیقه"
                } ?: state.runTimeText,
            plotText = info.plot?.takeIf { it.isNotEmpty() } ?: state.plotText,
            castText =
                info.cast?.takeIf { it.isNotEmpty() }?.let {
                    appContext?.getString(R.string.vod_cast_format, it) ?: "بازیگران: $it"
                } ?: state.castText,
            posterUrl = updatedPoster,
        )
    }

    fun selectSeason(season: SeasonModel) {
        val sNum = season.seasonNumber
        if (_uiState.value.selectedSeasonNumber == sNum) return
        savedStateHandle[KEY_SELECTED_SEASON] = sNum
        val nameStr =
            season.name?.takeIf { it.isNotBlank() }
                ?: appContext?.getString(R.string.vod_season_number, sNum)
                ?: "فصل $sNum"
        val rawEpisodes = getEpisodesForSeason(sNum)
        val uiEpisodes = buildEpisodeUiModels(rawEpisodes, _uiState.value.posterUrl)
        _uiState.update { state ->
            state.copy(
                selectedSeasonNumber = sNum,
                episodesHeaderText =
                    appContext?.getString(
                        R.string.vod_episodes_season_header,
                        nameStr,
                    ) ?: "قسمت‌های $nameStr",
                episodesCountText =
                    appContext?.getString(
                        R.string.vod_episodes_count,
                        uiEpisodes.size,
                    ) ?: "${uiEpisodes.size} قسمت",
                episodes = uiEpisodes,
                episodesEmptyMessage =
                    if (uiEpisodes.isEmpty()) {
                        appContext?.getString(R.string.vod_episodes_empty_season, nameStr)
                            ?: "هیچ قسمتی برای $nameStr ثبت نشده است"
                    } else {
                        null
                    },
            )
        }
    }

    fun toggleFavorite() {
        viewModelScope.launch {
            val newFav =
                withContext(ioDispatcher) {
                    val stream = database.streamDao().getStreamById(streamId, streamType) ?: return@withContext null
                    val toggled = !stream.isFavorite
                    database.streamDao().setFavorite(streamId, streamType, toggled)
                    toggled
                } ?: return@launch

            _uiState.update { it.copy(isFavorite = newFav) }
            val toastMsg =
                if (newFav) {
                    appContext?.getString(R.string.added_to_favorites) ?: "به علاقه‌مندی‌ها اضافه شد"
                } else {
                    appContext?.getString(R.string.removed_from_favorites) ?: "از علاقه‌مندی‌ها حذف شد"
                }
            _events.send(VodDetailEvent.ShowToast(toastMsg))
        }
    }

    fun launchPrimaryCta(startFromZero: Boolean) {
        if (isSeries) {
            launchSeriesCta(startFromZero)
        } else {
            launchMoviePlayer(startFromZero)
        }
    }

    private fun launchMoviePlayer(startFromZero: Boolean) {
        viewModelScope.launch {
            val streamUrl =
                withContext(ioDispatcher) {
                    sessionManager.ensureLoaded()
                    watchProgressManager.recordLastSeen(AppConstants.TYPE_MOVIE, streamId)
                    sessionManager.buildVodStreamUrl(streamId, containerExt)
                }
            _events.send(
                VodDetailEvent.LaunchPlayer(
                    streamId = streamId,
                    streamName = streamName,
                    streamUrl = streamUrl,
                    streamType = streamType,
                    startFromZero = startFromZero,
                ),
            )
        }
    }

    private fun launchSeriesCta(startFromZero: Boolean) {
        viewModelScope.launch {
            val lastEp =
                withContext(ioDispatcher) {
                    watchProgressManager.ensureMigratedAndLoaded()
                    watchProgressManager.getLastEpisodeAsync(streamId)
                }
            if (lastEp != null) {
                val matchedEp = findEpisodeById(lastEp.episodeId)
                if (matchedEp != null) {
                    playEpisode(matchedEp, startFromZero)
                    return@launch
                }
                val (url, queue) =
                    withContext(ioDispatcher) {
                        sessionManager.ensureLoaded()
                        watchProgressManager.recordLastSeen(AppConstants.TYPE_SERIES, streamId)
                        val builtUrl = sessionManager.buildSeriesStreamUrl(lastEp.episodeId, lastEp.containerExt)
                        val builtQueue =
                            EpisodeQueueBuilder.buildQueueFromEpisodeId(
                                seriesName = streamName,
                                startEpisodeId = lastEp.episodeId,
                                seriesDetails = seriesDetails,
                                sessionManager = sessionManager,
                                context = appContext,
                            )
                        builtUrl to builtQueue
                    }
                _events.send(
                    VodDetailEvent.LaunchPlayer(
                        streamId = lastEp.episodeId,
                        streamName = lastEp.title,
                        streamUrl = url,
                        streamType = AppConstants.TYPE_SERIES,
                        startFromZero = startFromZero,
                        seriesId = streamId,
                        queue = queue,
                    ),
                )
            } else {
                val firstSeasonKey =
                    seriesDetails
                        ?.episodes
                        ?.keys
                        ?.minByOrNull { it.toIntOrNull() ?: Int.MAX_VALUE }
                val firstEp = firstSeasonKey?.let { seriesDetails?.episodes?.get(it)?.firstOrNull() }
                if (firstEp != null) {
                    playEpisode(firstEp, startFromZero)
                } else {
                    val prompt =
                        appContext?.getString(R.string.vod_select_episode_prompt)
                            ?: "لطفاً یک قسمت را انتخاب کنید"
                    _events.send(VodDetailEvent.ShowToast(prompt))
                }
            }
        }
    }

    fun playEpisode(
        episode: EpisodeModel,
        startFromZero: Boolean = false,
    ) {
        val epId = episode.id?.toIntOrNull() ?: return
        val ext = episode.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4"
        val fullTitle =
            appContext?.getString(
                R.string.episode_full_title,
                streamName,
                episode.season,
                episode.episodeNum,
            ) ?: "$streamName - فصل ${episode.season} قسمت ${episode.episodeNum}"

        viewModelScope.launch {
            val (episodeStreamUrl, queue) =
                withContext(ioDispatcher) {
                    sessionManager.ensureLoaded()
                    watchProgressManager.recordLastSeen(AppConstants.TYPE_SERIES, streamId)
                    watchProgressManager.recordLastEpisode(streamId, epId, fullTitle, ext)
                    val url = sessionManager.buildSeriesStreamUrl(epId, ext)
                    val builtQueue =
                        EpisodeQueueBuilder.buildQueueFromEpisodeId(
                            seriesName = streamName,
                            startEpisodeId = epId,
                            seriesDetails = seriesDetails,
                            sessionManager = sessionManager,
                            context = appContext,
                        )
                    url to builtQueue
                }

            _events.send(
                VodDetailEvent.LaunchPlayer(
                    streamId = epId,
                    streamName = fullTitle,
                    streamUrl = episodeStreamUrl,
                    streamType = AppConstants.TYPE_SERIES,
                    startFromZero = startFromZero,
                    seriesId = streamId,
                    queue = queue,
                ),
            )
        }
    }

    internal fun buildEpisodeUiModels(
        episodes: List<EpisodeModel>,
        coverUrl: String?,
    ): List<EpisodeUiModel> =
        episodes.map { episode ->
            val epId = episode.id?.toIntOrNull() ?: -1
            val status = watchProgressManager.getWatchStatus(epId, AppConstants.TYPE_SERIES)
            val resolvedThumb = episode.info?.movieImage?.takeIf { it.isNotBlank() } ?: coverUrl
            EpisodeUiModel(
                episode = episode,
                resolvedThumbUrl = resolvedThumb,
                isWatched = status.isWatched,
                isInProgress = status.isInProgress,
                progressPercent = status.progressPercent,
            )
        }

    internal fun getEpisodesForSeason(seasonNumber: Int): List<EpisodeModel> {
        val allEpisodes = seriesDetails?.episodes ?: return emptyList()

        allEpisodes[seasonNumber.toString()]?.let { return it }
        allEpisodes[String.format(Locale.US, "%02d", seasonNumber)]?.let { return it }

        for ((_, list) in allEpisodes) {
            val matched = list.filter { it.season == seasonNumber }
            if (matched.isNotEmpty()) return matched
        }

        if (allEpisodes.size == 1) {
            return allEpisodes.values.first()
        }

        return emptyList()
    }

    private fun findEpisodeById(episodeId: Int): EpisodeModel? {
        val episodesMap = seriesDetails?.episodes ?: return null
        return episodesMap.keys
            .sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
            .flatMap { key -> episodesMap[key].orEmpty() }
            .firstOrNull { it.id?.toIntOrNull() == episodeId }
    }

    companion object {
        const val KEY_SELECTED_SEASON = "vod_detail_selected_season"

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    VodDetailViewModel(
                        savedStateHandle = createSavedStateHandle(),
                        database = container.database,
                        sessionManager = container.sessionManager,
                        iptvRepository = container.iptvRepository,
                        watchProgressManager = container.watchProgressManager,
                        appContext = container.appContext,
                    )
                }
            }
    }
}
