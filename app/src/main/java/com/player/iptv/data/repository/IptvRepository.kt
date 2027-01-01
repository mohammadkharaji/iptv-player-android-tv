package com.player.iptv.data.repository

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.player.iptv.BuildConfig
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.logging.AppLogger
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.api.EpisodesMapTypeAdapter
import com.player.iptv.data.api.SeasonsListTypeAdapter
import com.player.iptv.data.api.XtreamGson
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.FtsQueryHelper
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.EpgEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.CatchUpEpgResponse
import com.player.iptv.data.model.CategoryModel
import com.player.iptv.data.model.LiveStreamModel
import com.player.iptv.data.model.SeriesDetailInfo
import com.player.iptv.data.model.SeriesInfoResponse
import com.player.iptv.data.model.SeriesModel
import com.player.iptv.data.model.VodDetailInfo
import com.player.iptv.data.model.VodInfoResponse
import com.player.iptv.data.model.VodModel
import com.player.iptv.data.model.VodMovieData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

sealed class SyncProgress {
    object Idle : SyncProgress()

    data class Progress(
        val step: String,
        val percentage: Int,
    ) : SyncProgress()

    object Completed : SyncProgress()

    data class Failed(
        val error: String,
    ) : SyncProgress()
}

class IptvRepository(
    private val database: AppDatabase,
    private val sessionManager: SessionManager,
    private val gson: Gson = XtreamGson.gson,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val context: Context? = null,
) {
    private val categoryDao = database.categoryDao()
    private val streamDao = database.streamDao()
    private val epgDao = database.epgDao()
    private val epgLastFetchMs = ConcurrentHashMap<String, Long>()
    private val syncMutex = Mutex()

    // Flow getters for UI
    fun getLiveCategories(): Flow<List<CategoryEntity>> = categoryDao.getCategoriesByType(AppConstants.TYPE_LIVE)

    fun getVodCategories(): Flow<List<CategoryEntity>> = categoryDao.getCategoriesByType(AppConstants.TYPE_MOVIE)

    fun getSeriesCategories(): Flow<List<CategoryEntity>> = categoryDao.getCategoriesByType(AppConstants.TYPE_SERIES)

    fun getStreamsByCategory(
        categoryId: String,
        streamType: String,
    ): Flow<List<StreamEntity>> = streamDao.getStreamsByCategory(categoryId, streamType)

    fun getFavoriteStreams(): Flow<List<StreamEntity>> = streamDao.getFavoriteStreams()

    fun searchStreams(
        query: String,
        streamType: String,
    ): Flow<List<StreamEntity>> {
        val ftsQuery = FtsQueryHelper.toFtsPrefixQuery(query) ?: return flowOf(emptyList())
        return streamDao.searchStreamsFts(streamType, ftsQuery)
    }

    suspend fun toggleFavorite(
        streamId: Int,
        streamType: String,
        isFavorite: Boolean,
    ) {
        streamDao.setFavorite(streamId, streamType, isFavorite)
    }

    suspend fun getStreamById(
        streamId: Int,
        streamType: String,
    ): StreamEntity? = streamDao.getStreamById(streamId, streamType)

    fun getLatestStream(type: String): Flow<StreamEntity?> = streamDao.getLatestStreamByType(type)

    fun getFeaturedLiveStream(): Flow<StreamEntity?> = streamDao.getFeaturedLiveStream()

    fun getUpcomingEpg(channelId: String): Flow<List<EpgEntity>> = epgDao.getUpcomingEpg(channelId, clockMs() / 1000L)

    suspend fun getCurrentEpg(channelId: String): EpgEntity? = epgDao.getCurrentProgram(channelId, clockMs() / 1000L)

    /**
     * Perform atomic full sync of categories and streams from Xtream Codes server.
     * Streams responses via JsonReader in 500-item batches and deletes stale rows only after
     * all 6 endpoints succeed.
     */
    fun syncAll(): Flow<SyncProgress> =
        flow {
            if (!syncMutex.tryLock()) {
                AppLogger.w("Sync", "syncAll skipped: already running")
                return@flow
            }
            val syncStartMs = clockMs()
            AppLogger.i("Sync", "syncAll started")
            try {
                sessionManager.ensureLoaded()
                val serverUrl = sessionManager.serverUrl
                val username = sessionManager.username
                val password = sessionManager.password

                val api = ApiClient.getApiService(serverUrl)
                val maxExistingGen =
                    maxOf(
                        streamDao.getMaxSyncGeneration() ?: 0L,
                        categoryDao.getMaxSyncGeneration() ?: 0L,
                    )
                val currentGen = maxOf(clockMs(), maxExistingGen + 1L)
                val nowSec = clockMs() / 1000L

                // 1. Sync Live Categories
                val stepLiveCats =
                    context?.getString(R.string.sync_step_live_categories)
                        ?: "دریافت دسته‌بندی شبکه‌ها..."
                emit(SyncProgress.Progress(stepLiveCats, 10))
                val liveCatsCount =
                    streamJsonArrayInBatches(
                        response = api.getLiveCategories(username, password),
                        dtoClass = CategoryModel::class.java,
                        mapItem = { mapCategory(it, AppConstants.TYPE_LIVE, currentGen) },
                        onBatch = { batch -> categoryDao.upsertCategories(batch) },
                    )

                // 2. Sync Live Streams
                val stepLiveStreams =
                    context?.getString(R.string.sync_step_live_streams)
                        ?: "دریافت لیست شبکه‌های زنده..."
                emit(SyncProgress.Progress(stepLiveStreams, 30))
                val liveStreamsCount =
                    streamJsonArrayInBatches(
                        response = api.getLiveStreams(username, password),
                        dtoClass = LiveStreamModel::class.java,
                        mapItem = { model ->
                            if (model.streamId <= 0) {
                                null
                            } else {
                                val safeName =
                                    model.name?.trim().orEmpty().ifEmpty {
                                        context?.getString(R.string.sync_default_channel_name, model.streamId)
                                            ?: "کانال ${model.streamId}"
                                    }
                                StreamEntity(
                                    streamId = model.streamId,
                                    num = model.num,
                                    name = safeName,
                                    streamType = AppConstants.TYPE_LIVE,
                                    streamIcon = model.streamIcon,
                                    epgChannelId = model.epgChannelId,
                                    categoryId = model.categoryId?.trim().orEmpty(),
                                    customSid = model.customSid,
                                    containerExtension = "ts",
                                    addedTime =
                                        model.added
                                            ?.let { EpgUtils.normalizeEpochSeconds(it.toLongOrNull() ?: 0L, it) }
                                            ?.takeIf { it > 0L } ?: nowSec,
                                    isFavorite = false,
                                    streamUrl = "",
                                    syncGeneration = currentGen,
                                    ratingScore = 0.0,
                                    isIranianPriority = computeStreamIranianPriority(safeName),
                                )
                            }
                        },
                        onBatch = { batch -> streamDao.upsertStreamBatch(AppConstants.TYPE_LIVE, batch) },
                    )

                // 3. Sync VOD Categories & Streams
                val stepVodCats =
                    context?.getString(R.string.sync_step_vod_categories)
                        ?: "دریافت فیلم‌ها..."
                emit(SyncProgress.Progress(stepVodCats, 55))
                val vodCatsCount =
                    streamJsonArrayInBatches(
                        response = api.getVodCategories(username, password),
                        dtoClass = CategoryModel::class.java,
                        mapItem = { mapCategory(it, AppConstants.TYPE_MOVIE, currentGen) },
                        onBatch = { batch -> categoryDao.upsertCategories(batch) },
                    )

                val stepVodStreams =
                    context?.getString(R.string.sync_step_vod_streams)
                        ?: "دریافت لیست فیلم‌ها..."
                emit(SyncProgress.Progress(stepVodStreams, 70))
                val vodStreamsCount =
                    streamJsonArrayInBatches(
                        response = api.getVodStreams(username, password),
                        dtoClass = VodModel::class.java,
                        mapItem = { model ->
                            if (model.streamId <= 0) {
                                null
                            } else {
                                val safeName =
                                    model.name?.trim().orEmpty().ifEmpty {
                                        context?.getString(R.string.sync_default_movie_name, model.streamId)
                                            ?: "فیلم ${model.streamId}"
                                    }
                                StreamEntity(
                                    streamId = model.streamId,
                                    num = model.num,
                                    name = safeName,
                                    streamType = AppConstants.TYPE_MOVIE,
                                    streamIcon = model.streamIcon,
                                    categoryId = model.categoryId?.trim().orEmpty(),
                                    containerExtension = model.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4",
                                    rating = model.rating,
                                    addedTime =
                                        model.added
                                            ?.let { EpgUtils.normalizeEpochSeconds(it.toLongOrNull() ?: 0L, it) }
                                            ?.takeIf { it > 0L } ?: 0L,
                                    isFavorite = false,
                                    streamUrl = "",
                                    syncGeneration = currentGen,
                                    ratingScore = computeRatingScore(model.rating, model.rating5Based),
                                    isIranianPriority = computeStreamIranianPriority(safeName),
                                )
                            }
                        },
                        onBatch = { batch -> streamDao.upsertStreamBatch(AppConstants.TYPE_MOVIE, batch) },
                    )

                // 4. Sync Series Categories & Series
                val stepSeriesCats =
                    context?.getString(R.string.sync_step_series_categories)
                        ?: "دریافت سریال‌ها..."
                emit(SyncProgress.Progress(stepSeriesCats, 85))
                val seriesCatsCount =
                    streamJsonArrayInBatches(
                        response = api.getSeriesCategories(username, password),
                        dtoClass = CategoryModel::class.java,
                        mapItem = { mapCategory(it, AppConstants.TYPE_SERIES, currentGen) },
                        onBatch = { batch -> categoryDao.upsertCategories(batch) },
                    )

                val stepSeriesStreams =
                    context?.getString(R.string.sync_step_series_streams)
                        ?: "دریافت لیست سریال‌ها..."
                emit(SyncProgress.Progress(stepSeriesStreams, 95))
                val seriesStreamsCount =
                    streamJsonArrayInBatches(
                        response = api.getSeries(username, password),
                        dtoClass = SeriesModel::class.java,
                        mapItem = { model ->
                            if (model.seriesId <= 0) {
                                null
                            } else {
                                val safeName =
                                    model.name?.trim().orEmpty().ifEmpty {
                                        context?.getString(R.string.sync_default_series_name, model.seriesId)
                                            ?: "سریال ${model.seriesId}"
                                    }
                                StreamEntity(
                                    streamId = model.seriesId,
                                    num = model.num,
                                    name = safeName,
                                    streamType = AppConstants.TYPE_SERIES,
                                    streamIcon = model.cover,
                                    categoryId = model.categoryId?.trim().orEmpty(),
                                    rating = model.rating,
                                    addedTime =
                                        model.lastModified
                                            ?.let { EpgUtils.normalizeEpochSeconds(it.toLongOrNull() ?: 0L, it) }
                                            ?.takeIf { it > 0L } ?: 0L,
                                    isFavorite = false,
                                    streamUrl = "",
                                    syncGeneration = currentGen,
                                    ratingScore = computeRatingScore(model.rating, model.rating5Based),
                                    isIranianPriority = computeStreamIranianPriority(safeName),
                                )
                            }
                        },
                        onBatch = { batch -> streamDao.upsertStreamBatch(AppConstants.TYPE_SERIES, batch) },
                    )

                // 5. Commit stale deletions & EPG pruning atomically only after ALL endpoints succeed
                val stepFinalizing =
                    context?.getString(R.string.sync_step_finalizing)
                        ?: "تکمیل اطلاعات..."
                emit(SyncProgress.Progress(stepFinalizing, 98))
                pruneStaleEntries(
                    currentGen = currentGen,
                    nowSec = nowSec,
                    counts =
                        SyncCounts(
                            liveStreams = liveStreamsCount,
                            vodStreams = vodStreamsCount,
                            seriesStreams = seriesStreamsCount,
                            liveCats = liveCatsCount,
                            vodCats = vodCatsCount,
                            seriesCats = seriesCatsCount,
                        ),
                )
                AppLogger.i(
                    "Sync",
                    "syncAll completed in ${clockMs() - syncStartMs}ms " +
                        "(live=$liveStreamsCount, vod=$vodStreamsCount, series=$seriesStreamsCount, " +
                        "cats=$liveCatsCount/$vodCatsCount/$seriesCatsCount)",
                )
                emit(SyncProgress.Progress(stepFinalizing, 100))
                emit(SyncProgress.Completed)
            } catch (e: CancellationException) {
                AppLogger.w("Sync", "syncAll cancelled after ${clockMs() - syncStartMs}ms")
                throw e
            } catch (e: Exception) {
                AppLogger.e("Sync", "syncAll failed after ${clockMs() - syncStartMs}ms", e)
                val genericErr =
                    context?.getString(R.string.sync_error_generic)
                        ?: "خطا در همگام‌سازی اطلاعات"
                emit(SyncProgress.Failed(e.localizedMessage ?: genericErr))
            } finally {
                syncMutex.unlock()
            }
        }.flowOn(Dispatchers.IO)

    private data class SyncCounts(
        val liveStreams: Int,
        val vodStreams: Int,
        val seriesStreams: Int,
        val liveCats: Int,
        val vodCats: Int,
        val seriesCats: Int,
    )

    private fun mapCategory(
        model: CategoryModel,
        type: String,
        currentGen: Long,
    ): CategoryEntity? {
        val catId = model.categoryId?.trim().orEmpty()
        val catName = model.categoryName?.trim().orEmpty()
        if (catId.isEmpty() || catName.isEmpty()) return null
        return CategoryEntity(
            categoryId = catId,
            categoryName = catName,
            type = type,
            parentId = model.parentId,
            syncGeneration = currentGen,
            isIranianPriority = computeCategoryIranianPriority(catName),
        )
    }

    private suspend fun pruneStaleEntries(
        currentGen: Long,
        nowSec: Long,
        counts: SyncCounts,
    ) {
        // Skip pruning a type when endpoint returned 0 items to prevent wiping favorites on transient empty responses
        database.withTransaction {
            if (counts.liveStreams > 0) streamDao.deleteStaleStreamsByType(AppConstants.TYPE_LIVE, currentGen)
            if (counts.vodStreams > 0) streamDao.deleteStaleStreamsByType(AppConstants.TYPE_MOVIE, currentGen)
            if (counts.seriesStreams > 0) streamDao.deleteStaleStreamsByType(AppConstants.TYPE_SERIES, currentGen)
            if (counts.liveCats > 0) categoryDao.deleteStaleCategoriesByType(AppConstants.TYPE_LIVE, currentGen)
            if (counts.vodCats > 0) categoryDao.deleteStaleCategoriesByType(AppConstants.TYPE_MOVIE, currentGen)
            if (counts.seriesCats > 0) categoryDao.deleteStaleCategoriesByType(AppConstants.TYPE_SERIES, currentGen)
            epgDao.pruneOldEpg(nowSec)
        }
        epgLastFetchMs.clear()
    }

    private suspend fun <T, E> streamJsonArrayInBatches(
        response: Response<ResponseBody>,
        dtoClass: Class<T>,
        mapItem: (T) -> E?,
        onBatch: suspend (List<E>) -> Unit,
        batchSize: Int = SYNC_BATCH_SIZE,
    ): Int {
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            val code = response.code()
            val msg =
                context?.getString(R.string.sync_error_http, code)
                    ?: "خطای سرور (کد $code)"
            throw IOException(msg)
        }
        val body =
            response.body() ?: throw IOException(
                context?.getString(R.string.sync_error_empty_body) ?: "پاسخ سرور خالی است",
            )
        val adapter = gson.getAdapter(dtoClass)
        var parsedCount = 0

        body.use { responseBody ->
            JsonReader(BufferedReader(InputStreamReader(responseBody.byteStream(), Charsets.UTF_8))).use { reader ->
                reader.setStrictness(Strictness.LENIENT)
                when (val rootToken = reader.peek()) {
                    JsonToken.NULL -> {
                        reader.nextNull()
                        return 0
                    }
                    JsonToken.BEGIN_ARRAY -> {
                        val batch = ArrayList<E>(batchSize)
                        var skippedItems = 0
                        var consecutiveFailures = 0
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.NULL) {
                                reader.nextNull()
                                continue
                            }
                            val item =
                                try {
                                    adapter.read(reader).also { consecutiveFailures = 0 }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    skippedItems++
                                    consecutiveFailures++
                                    val skipResult = runCatching { reader.skipValue() }
                                    if (skipResult.isFailure || consecutiveFailures >= MAX_CONSECUTIVE_PARSE_FAILURES) {
                                        AppLogger.e(
                                            "Sync",
                                            "Aborting JSON array parse for ${dtoClass.simpleName}: " +
                                                "skipped=$skippedItems consecutive=$consecutiveFailures " +
                                                "skipFailed=${skipResult.isFailure}",
                                            skipResult.exceptionOrNull() ?: e,
                                        )
                                        throw e
                                    }
                                    null
                                }
                            if (item != null) {
                                mapItem(item)?.let {
                                    batch.add(it)
                                    parsedCount++
                                }
                            }
                            if (batch.size >= batchSize) {
                                onBatch(batch.toList())
                                batch.clear()
                            }
                        }
                        if (skippedItems > 0) {
                            AppLogger.w(
                                "Sync",
                                "Skipped $skippedItems malformed items while parsing ${dtoClass.simpleName}",
                            )
                        }
                        reader.endArray()
                        if (batch.isNotEmpty()) {
                            onBatch(batch.toList())
                            batch.clear()
                        }
                    }
                    else -> {
                        val msg =
                            context?.getString(
                                R.string.sync_error_invalid_json,
                                rootToken.toString(),
                            ) ?: "فرمت نامعتبر پاسخ سرور ($rootToken)"
                        throw JsonParseException(msg)
                    }
                }
            }
        }
        return parsedCount
    }

    /**
     * Fetch channel EPG on-demand when user tunes into a channel, with 30-min TTL cache,
     * strict UTF-8 Base64 auto-decode, and local timezone formatting.
     */
    suspend fun fetchChannelEpg(
        streamId: Int,
        epgChannelId: String,
        forceRefresh: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        if (streamId <= 0 || epgChannelId.isBlank()) return@withContext
        val cacheKey = "${streamId}_$epgChannelId"
        val nowMs = clockMs()
        val lastFetch = epgLastFetchMs[cacheKey]
        if (!forceRefresh && lastFetch != null && (nowMs - lastFetch) < EPG_TTL_MS) {
            return@withContext
        }

        try {
            sessionManager.ensureLoaded()
            val api = ApiClient.getApiService(sessionManager.serverUrl)
            val response = api.getShortEpg(sessionManager.username, sessionManager.password, streamId)

            if (response.isSuccessful) {
                val body = response.body() ?: return@withContext
                val epgResponse = gson.fromJson(body, CatchUpEpgResponse::class.java)
                epgLastFetchMs[cacheKey] = nowMs
                val listings = epgResponse?.epgListings
                if (!listings.isNullOrEmpty()) {
                    val entities =
                        listings.mapNotNull { listing ->
                            val startSec = EpgUtils.normalizeEpochSeconds(listing.startTimestamp, listing.start)
                            val endSec = EpgUtils.normalizeEpochSeconds(listing.stopTimestamp, listing.end)
                            if (startSec <= 0L && endSec <= 0L) return@mapNotNull null

                            val defaultTitle =
                                context?.getString(R.string.epg_default_program_title)
                                    ?: "برنامه"
                            val decodedTitle =
                                EpgUtils
                                    .decodeBase64IfValid(listing.title)
                                    .ifBlank { defaultTitle }
                            val decodedDesc =
                                listing.description
                                    ?.let { EpgUtils.decodeBase64IfValid(it) }
                                    ?.takeIf { it.isNotBlank() }

                            EpgEntity(
                                channelId = epgChannelId,
                                title = decodedTitle,
                                description = decodedDesc,
                                startTime = startSec,
                                endTime = endSec,
                                startFormatted = EpgUtils.formatLocalTime(startSec, listing.start),
                                endFormatted = EpgUtils.formatLocalTime(endSec, listing.end),
                            )
                        }
                    if (entities.isNotEmpty()) {
                        epgDao.pruneOldEpg(nowMs / 1000L)
                        epgDao.insertEpgList(entities)
                    }
                }
            } else {
                response.errorBody()?.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // EPG fetch is non-fatal
        }
    }

    /**
     * Fetch full series seasons and episodes.
     */
    suspend fun fetchSeriesDetails(seriesId: Int): SeriesInfoResponse? =
        withContext(Dispatchers.IO) {
            val startMs = clockMs()
            try {
                sessionManager.ensureLoaded()
                val api = ApiClient.getApiService(sessionManager.serverUrl)
                val response = api.getSeriesInfo(sessionManager.username, sessionManager.password, seriesId)
                val body = response.body()
                if (response.isSuccessful && body != null && body.isJsonObject) {
                    val json = body.asJsonObject
                    val seasonsList =
                        if (json.has("seasons")) {
                            SeasonsListTypeAdapter().fromJsonTree(json.get("seasons")).orEmpty()
                        } else {
                            emptyList()
                        }

                    val seriesInfo =
                        if (json.has("info") && json.get("info").isJsonObject) {
                            gson.fromJson(json.get("info"), SeriesDetailInfo::class.java)
                        } else {
                            null
                        }

                    val episodesMap =
                        if (json.has("episodes")) {
                            EpisodesMapTypeAdapter().fromJsonTree(json.get("episodes")).orEmpty()
                        } else {
                            emptyMap()
                        }

                    val episodeTotal = episodesMap.values.sumOf { it.size }
                    AppLogger.i(
                        "Series",
                        "fetchSeriesDetails id=$seriesId ok in ${clockMs() - startMs}ms " +
                            "(seasons=${seasonsList.size}, episodes=$episodeTotal)",
                    )
                    return@withContext SeriesInfoResponse(
                        seasons = seasonsList,
                        info = seriesInfo,
                        episodes = episodesMap,
                    )
                } else {
                    AppLogger.w(
                        "Series",
                        "fetchSeriesDetails id=$seriesId invalid response http=${response.code()} " +
                            "in ${clockMs() - startMs}ms",
                    )
                    response.errorBody()?.close()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("Series", "fetchSeriesDetails id=$seriesId failed in ${clockMs() - startMs}ms", e)
                if (BuildConfig.DEBUG) Log.e("IptvRepository", "Failed to fetch series details for $seriesId", e)
            }
            return@withContext null
        }

    /**
     * Fetch VOD movie details & plot info.
     */
    suspend fun fetchVodDetails(vodId: Int): VodInfoResponse? =
        withContext(Dispatchers.IO) {
            try {
                sessionManager.ensureLoaded()
                val api = ApiClient.getApiService(sessionManager.serverUrl)
                val response = api.getVodInfo(sessionManager.username, sessionManager.password, vodId)
                val body = response.body()
                if (response.isSuccessful && body != null && body.isJsonObject) {
                    val json = body.asJsonObject
                    val vodInfo =
                        if (json.has("info") && json.get("info").isJsonObject) {
                            gson.fromJson(json.get("info"), VodDetailInfo::class.java)
                        } else {
                            null
                        }
                    val movieData =
                        if (json.has("movie_data") && json.get("movie_data").isJsonObject) {
                            gson.fromJson(json.get("movie_data"), VodMovieData::class.java)
                        } else {
                            null
                        }
                    return@withContext VodInfoResponse(
                        info = vodInfo,
                        movieData = movieData,
                    )
                } else {
                    response.errorBody()?.close()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) Log.e("IptvRepository", "Failed to fetch VOD details for $vodId", e)
            }
            return@withContext null
        }

    companion object {
        const val SYNC_BATCH_SIZE = 500
        const val EPG_TTL_MS = 30L * 60L * 1000L
        const val MAX_CONSECUTIVE_PARSE_FAILURES = 20

        internal fun computeStreamIranianPriority(name: String): Boolean {
            val upper = name.uppercase(Locale.ROOT)
            return upper.startsWith("IR:") ||
                upper.contains("IRAN") ||
                name.contains("ایران") ||
                upper.contains("IRIB") ||
                upper.contains("PERSIAN")
        }

        internal fun computeCategoryIranianPriority(categoryName: String): Boolean {
            val upper = categoryName.uppercase(Locale.ROOT)
            return upper.contains("IRAN") ||
                categoryName.contains("ایران") ||
                upper.contains("PERSIAN")
        }

        internal fun computeRatingScore(
            rating: String?,
            rating5Based: Double,
        ): Double {
            val parsed =
                rating
                    ?.trim()
                    ?.replace(',', '.')
                    ?.substringBefore('/')
                    ?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it >= 0.0 }
            if (parsed != null) return parsed
            return rating5Based.takeIf { it.isFinite() && it > 0.0 }?.times(2.0) ?: 0.0
        }
    }
}
