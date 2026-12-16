package com.player.iptv.data.repository

import android.util.Log
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.player.iptv.BuildConfig
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.EpgEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.CatchUpEpgResponse
import com.player.iptv.data.model.CategoryModel
import com.player.iptv.data.model.LiveStreamModel
import com.player.iptv.data.model.SeriesModel
import com.player.iptv.data.model.VodModel
import com.player.iptv.data.model.SeriesInfoResponse
import com.player.iptv.data.model.SeasonModel
import com.player.iptv.data.model.EpisodeModel
import com.player.iptv.data.model.SeriesDetailInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

sealed class SyncProgress {
    object Idle : SyncProgress()
    data class Progress(val step: String, val percentage: Int) : SyncProgress()
    object Completed : SyncProgress()
    data class Failed(val error: String) : SyncProgress()
}

class IptvRepository(
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val gson: Gson = Gson()
) {

    private val categoryDao = database.categoryDao()
    private val streamDao = database.streamDao()
    private val epgDao = database.epgDao()

    // Flow getters for UI
    fun getLiveCategories(): Flow<List<CategoryEntity>> =
        categoryDao.getCategoriesByType(AppConstants.TYPE_LIVE)

    fun getVodCategories(): Flow<List<CategoryEntity>> =
        categoryDao.getCategoriesByType(AppConstants.TYPE_MOVIE)

    fun getSeriesCategories(): Flow<List<CategoryEntity>> =
        categoryDao.getCategoriesByType(AppConstants.TYPE_SERIES)

    fun getStreamsByCategory(categoryId: String): Flow<List<StreamEntity>> =
        streamDao.getStreamsByCategory(categoryId)

    fun getFavoriteStreams(): Flow<List<StreamEntity>> =
        streamDao.getFavoriteStreams()

    fun searchStreams(query: String): Flow<List<StreamEntity>> =
        streamDao.searchStreams(query)

    suspend fun toggleFavorite(streamId: Int, isFavorite: Boolean) {
        streamDao.setFavorite(streamId, isFavorite)
    }

    suspend fun getStreamById(streamId: Int): StreamEntity? =
        streamDao.getStreamById(streamId)

    fun getLatestStream(type: String): Flow<StreamEntity?> =
        streamDao.getLatestStreamByType(type)

    fun getFeaturedLiveStream(): Flow<StreamEntity?> =
        streamDao.getFeaturedLiveStream()

    fun getUpcomingEpg(channelId: String): Flow<List<EpgEntity>> =
        epgDao.getUpcomingEpg(channelId, System.currentTimeMillis() / 1000)

    suspend fun getCurrentEpg(channelId: String): EpgEntity? =
        epgDao.getCurrentProgram(channelId, System.currentTimeMillis() / 1000)

    /**
     * Perform full sync of categories and streams from Xtream Codes server.
     */
    suspend fun syncAll(onProgress: (SyncProgress) -> Unit) = withContext(Dispatchers.IO) {
        try {
            val serverUrl = sessionManager.serverUrl
            val username = sessionManager.username
            val password = sessionManager.password

            val api = ApiClient.getApiService(serverUrl)
            val savedFavoriteIds = streamDao.getAllFavoriteStreamIds().toHashSet()

            // 1. Sync Live Categories
            onProgress(SyncProgress.Progress("دریافت دسته‌بندی شبکه‌ها...", 10))
            val liveCatRes = api.getLiveCategories(username, password)
            if (liveCatRes.isSuccessful && liveCatRes.body() != null) {
                val type = object : TypeToken<List<CategoryModel>>() {}.type
                val categories: List<CategoryModel> = gson.fromJson(liveCatRes.body(), type)
                val entities = categories.map {
                    CategoryEntity(
                        categoryId = it.categoryId,
                        categoryName = it.categoryName,
                        type = AppConstants.TYPE_LIVE,
                        parentId = it.parentId
                    )
                }
                database.withTransaction {
                    categoryDao.clearCategoriesByType(AppConstants.TYPE_LIVE)
                    categoryDao.insertCategories(entities)
                }
            }

            // 2. Sync Live Streams
            onProgress(SyncProgress.Progress("دریافت لیست شبکه‌های زنده...", 30))
            val liveStreamsRes = api.getLiveStreams(username, password)
            if (liveStreamsRes.isSuccessful && liveStreamsRes.body() != null) {
                val type = object : TypeToken<List<LiveStreamModel>>() {}.type
                val streams: List<LiveStreamModel> = gson.fromJson(liveStreamsRes.body(), type)
                val entities = streams.map {
                    StreamEntity(
                        streamId = it.streamId,
                        num = it.num,
                        name = it.name,
                        streamType = AppConstants.TYPE_LIVE,
                        streamIcon = it.streamIcon,
                        epgChannelId = it.epgChannelId,
                        categoryId = it.categoryId,
                        customSid = it.customSid,
                        containerExtension = "ts",
                        isFavorite = savedFavoriteIds.contains(it.streamId),
                        streamUrl = ""
                    )
                }
                database.withTransaction {
                    streamDao.clearStreamsByType(AppConstants.TYPE_LIVE)
                    streamDao.insertStreams(entities)
                }
            }

            // 3. Sync VOD Categories & Streams
            onProgress(SyncProgress.Progress("دریافت فیلم‌ها...", 60))
            val vodCatRes = api.getVodCategories(username, password)
            if (vodCatRes.isSuccessful && vodCatRes.body() != null) {
                val type = object : TypeToken<List<CategoryModel>>() {}.type
                val categories: List<CategoryModel> = gson.fromJson(vodCatRes.body(), type)
                val entities = categories.map {
                    CategoryEntity(
                        categoryId = it.categoryId,
                        categoryName = it.categoryName,
                        type = AppConstants.TYPE_MOVIE,
                        parentId = it.parentId
                    )
                }
                database.withTransaction {
                    categoryDao.clearCategoriesByType(AppConstants.TYPE_MOVIE)
                    categoryDao.insertCategories(entities)
                }
            }

            val vodStreamsRes = api.getVodStreams(username, password)
            if (vodStreamsRes.isSuccessful && vodStreamsRes.body() != null) {
                val type = object : TypeToken<List<VodModel>>() {}.type
                val vods: List<VodModel> = gson.fromJson(vodStreamsRes.body(), type)
                val entities = vods.map {
                    StreamEntity(
                        streamId = it.streamId,
                        num = it.num,
                        name = it.name,
                        streamType = AppConstants.TYPE_MOVIE,
                        streamIcon = it.streamIcon,
                        categoryId = it.categoryId,
                        containerExtension = it.containerExtension ?: "mp4",
                        rating = it.rating,
                        addedTime = it.added?.toLongOrNull() ?: it.streamId.toLong(),
                        isFavorite = savedFavoriteIds.contains(it.streamId),
                        streamUrl = ""
                    )
                }
                database.withTransaction {
                    streamDao.clearStreamsByType(AppConstants.TYPE_MOVIE)
                    streamDao.insertStreams(entities)
                }
            }

            // 4. Sync Series Categories & Series
            onProgress(SyncProgress.Progress("دریافت سریال‌ها...", 85))
            val seriesCatRes = api.getSeriesCategories(username, password)
            if (seriesCatRes.isSuccessful && seriesCatRes.body() != null) {
                val type = object : TypeToken<List<CategoryModel>>() {}.type
                val categories: List<CategoryModel> = gson.fromJson(seriesCatRes.body(), type)
                val entities = categories.map {
                    CategoryEntity(
                        categoryId = it.categoryId,
                        categoryName = it.categoryName,
                        type = AppConstants.TYPE_SERIES,
                        parentId = it.parentId
                    )
                }
                database.withTransaction {
                    categoryDao.clearCategoriesByType(AppConstants.TYPE_SERIES)
                    categoryDao.insertCategories(entities)
                }
            }

            val seriesRes = api.getSeries(username, password)
            if (seriesRes.isSuccessful && seriesRes.body() != null) {
                val type = object : TypeToken<List<SeriesModel>>() {}.type
                val seriesList: List<SeriesModel> = gson.fromJson(seriesRes.body(), type)
                val entities = seriesList.map {
                    StreamEntity(
                        streamId = it.seriesId,
                        num = it.num,
                        name = it.name,
                        streamType = AppConstants.TYPE_SERIES,
                        streamIcon = it.cover,
                        categoryId = it.categoryId,
                        rating = it.rating,
                        addedTime = it.lastModified?.toLongOrNull() ?: it.seriesId.toLong(),
                        isFavorite = savedFavoriteIds.contains(it.seriesId),
                        streamUrl = ""
                    )
                }
                database.withTransaction {
                    streamDao.clearStreamsByType(AppConstants.TYPE_SERIES)
                    streamDao.insertStreams(entities)
                }
            }

            onProgress(SyncProgress.Progress("تکمیل اطلاعات...", 100))
            onProgress(SyncProgress.Completed)

        } catch (e: Exception) {
            onProgress(SyncProgress.Failed(e.localizedMessage ?: "Sync error occurred"))
        }
    }

    /**
     * Fetch channel EPG on-demand when user tunes into a channel.
     */
    suspend fun fetchChannelEpg(streamId: Int, epgChannelId: String) = withContext(Dispatchers.IO) {
        try {
            val api = ApiClient.getApiService(sessionManager.serverUrl)
            val response = api.getShortEpg(sessionManager.username, sessionManager.password, streamId)

            if (response.isSuccessful && response.body() != null) {
                val epgResponse = gson.fromJson(response.body(), CatchUpEpgResponse::class.java)
                val listings = epgResponse.epgListings
                if (!listings.isNullOrEmpty()) {
                    val entities = listings.map {
                        EpgEntity(
                            channelId = epgChannelId,
                            title = it.title,
                            description = it.description,
                            startTime = it.startTimestamp,
                            endTime = it.stopTimestamp,
                            startFormatted = it.start,
                            endFormatted = it.end
                        )
                    }
                    epgDao.pruneOldEpg(System.currentTimeMillis() / 1000)
                    epgDao.insertEpgList(entities)
                }
            }
        } catch (_: Exception) {
            // EPG fetch is non-fatal
        }
    }

    /**
     * Fetch full series seasons and episodes.
     */
    suspend fun fetchSeriesDetails(seriesId: Int): SeriesInfoResponse? = withContext(Dispatchers.IO) {
        try {
            val api = ApiClient.getApiService(sessionManager.serverUrl)
            val response = api.getSeriesInfo(sessionManager.username, sessionManager.password, seriesId)
            if (response.isSuccessful && response.body() != null) {
                val json = response.body()!!.asJsonObject
                val seasonsList = mutableListOf<SeasonModel>()
                if (json.has("seasons") && json.get("seasons").isJsonArray) {
                    val seasonsType = object : TypeToken<List<SeasonModel>>() {}.type
                    val parsed: List<SeasonModel> = gson.fromJson(json.get("seasons"), seasonsType)
                    seasonsList.addAll(parsed)
                }

                var seriesInfo: SeriesDetailInfo? = null
                if (json.has("info") && json.get("info").isJsonObject) {
                    seriesInfo = gson.fromJson(json.get("info"), SeriesDetailInfo::class.java)
                }

                val episodesMap = mutableMapOf<String, List<EpisodeModel>>()
                if (json.has("episodes") && json.get("episodes").isJsonObject) {
                    val epObj = json.getAsJsonObject("episodes")
                    for (key in epObj.keySet()) {
                        val elem = epObj.get(key)
                        if (elem != null && elem.isJsonArray) {
                            val epListType = object : TypeToken<List<EpisodeModel>>() {}.type
                            val epList: List<EpisodeModel> = gson.fromJson(elem, epListType)
                            episodesMap[key] = epList
                        }
                    }
                }

                return@withContext SeriesInfoResponse(
                    seasons = seasonsList,
                    info = seriesInfo,
                    episodes = episodesMap
                )
            }
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.e("IptvRepository", "Failed to fetch series details for $seriesId", e)
        }
        return@withContext null
    }

    /**
     * Fetch VOD movie details & plot info.
     */
    suspend fun fetchVodDetails(vodId: Int): com.player.iptv.data.model.VodInfoResponse? = withContext(Dispatchers.IO) {
        try {
            val api = ApiClient.getApiService(sessionManager.serverUrl)
            val response = api.getVodInfo(sessionManager.username, sessionManager.password, vodId)
            if (response.isSuccessful && response.body() != null) {
                val json = response.body()!!.asJsonObject
                var vodInfo: com.player.iptv.data.model.VodDetailInfo? = null
                if (json.has("info") && json.get("info").isJsonObject) {
                    vodInfo = gson.fromJson(json.get("info"), com.player.iptv.data.model.VodDetailInfo::class.java)
                }
                var movieData: com.player.iptv.data.model.VodMovieData? = null
                if (json.has("movie_data") && json.get("movie_data").isJsonObject) {
                    movieData = gson.fromJson(json.get("movie_data"), com.player.iptv.data.model.VodMovieData::class.java)
                }
                return@withContext com.player.iptv.data.model.VodInfoResponse(
                    info = vodInfo,
                    movieData = movieData
                )
            }
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.e("IptvRepository", "Failed to fetch VOD details for $vodId", e)
        }
        return@withContext null
    }
}
