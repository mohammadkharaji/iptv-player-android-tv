package com.player.iptv.core.session

import android.content.Context
import android.content.SharedPreferences
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.dao.WatchProgressDao
import com.player.iptv.data.db.entity.WatchProgressEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

class WatchProgressManager(
    context: Context,
    private val dao: WatchProgressDao = AppDatabase.getDatabase(context).watchProgressDao(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    data class WatchStatus(
        val isWatched: Boolean,
        val isInProgress: Boolean,
        val progressPercent: Int,
        val positionMs: Long,
        val durationMs: Long,
    )

    data class LastEpisodeInfo(
        val episodeId: Int,
        val title: String,
        val containerExt: String,
    )

    private data class ProgressKey(
        val streamId: Int,
        val streamType: String,
    )

    private class ProgressStore {
        val cache = ConcurrentHashMap<ProgressKey, WatchProgressEntity>()
        val cacheLock = Any()
        val migrationMutex = Mutex()
        val writeMutex = Mutex()
        val queueLock = Any()
        var tailWriteJob: Job? = null
        val pendingWrites: MutableSet<Job> = ConcurrentHashMap.newKeySet()
        val lastWriteError = AtomicReference<Throwable?>(null)

        @Volatile
        var isLoaded: Boolean = false
    }

    private val appContext: Context = context.applicationContext
    private val legacyPrefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_WATCH_PROGRESS, Context.MODE_PRIVATE)
    private val migrationPrefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_DB_MIGRATION, Context.MODE_PRIVATE)

    private val store: ProgressStore = storeFor(dao)
    private val writeExceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                store.lastWriteError.compareAndSet(null, throwable)
            }
        }
    private val writeScope = CoroutineScope(SupervisorJob() + ioDispatcher + writeExceptionHandler)

    private fun normalizeType(streamType: String): String = streamType.trim().lowercase(Locale.US).ifEmpty { AppConstants.TYPE_MOVIE }

    private inline fun updateCacheEntry(
        key: ProgressKey,
        transform: (WatchProgressEntity) -> WatchProgressEntity,
    ): WatchProgressEntity {
        synchronized(store.cacheLock) {
            val current =
                store.cache[key] ?: WatchProgressEntity(
                    streamId = key.streamId,
                    streamType = key.streamType,
                )
            val updated = transform(current)
            store.cache[key] = updated
            return updated
        }
    }

    private fun <R> enqueueCacheAndWrite(
        cacheMutation: () -> R?,
        dbWrite: suspend (R) -> Unit,
    ) {
        synchronized(store.queueLock) {
            val result = cacheMutation() ?: return
            val prev = store.tailWriteJob
            lateinit var job: Job
            job =
                writeScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        try {
                            prev?.join()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Ignore prior write failure so queued progress writes continue
                        }
                        store.writeMutex.withLock {
                            dbWrite(result)
                        }
                    } finally {
                        store.pendingWrites.remove(job)
                        synchronized(store.queueLock) {
                            if (store.tailWriteJob === job) {
                                store.tailWriteJob = null
                            }
                        }
                    }
                }
            store.tailWriteJob = job
            store.pendingWrites.add(job)
            job.start()
        }
    }

    private suspend fun <R> runCacheAndWriteAsync(
        cacheMutation: () -> R?,
        dbWrite: suspend (R) -> Unit,
    ) {
        val deferred = CompletableDeferred<Unit>()
        synchronized(store.queueLock) {
            val result = cacheMutation() ?: return
            val prev = store.tailWriteJob
            lateinit var job: Job
            job =
                writeScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        try {
                            prev?.join()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Ignore prior write failure so queued progress writes continue
                        }
                        store.writeMutex.withLock {
                            dbWrite(result)
                        }
                        deferred.complete(Unit)
                    } catch (e: CancellationException) {
                        deferred.completeExceptionally(e)
                        throw e
                    } catch (t: Throwable) {
                        deferred.completeExceptionally(t)
                    } finally {
                        store.pendingWrites.remove(job)
                        synchronized(store.queueLock) {
                            if (store.tailWriteJob === job) {
                                store.tailWriteJob = null
                            }
                        }
                    }
                }
            store.tailWriteJob = job
            store.pendingWrites.add(job)
            job.start()
        }
        deferred.await()
    }

    suspend fun awaitPendingWrites() {
        while (true) {
            val snapshot = store.pendingWrites.toList()
            val tail = synchronized(store.queueLock) { store.tailWriteJob }
            if (snapshot.isEmpty() && tail == null) break
            snapshot.forEach { it.join() }
            tail?.join()
        }
        store.lastWriteError.getAndSet(null)?.let { throw it }
    }

    suspend fun ensureMigratedAndLoaded() {
        if (store.isLoaded) return
        withContext(ioDispatcher) {
            store.migrationMutex.withLock {
                if (store.isLoaded) return@withLock
                if (!migrationPrefs.getBoolean(KEY_MIGRATED_V3, false)) {
                    migrateLegacyPrefsInternal()
                    migrationPrefs.edit().putBoolean(KEY_MIGRATED_V3, true).apply()
                }
                val rows = dao.getAll()
                synchronized(store.cacheLock) {
                    rows.forEach { row ->
                        val normalized = row.copy(streamType = normalizeType(row.streamType))
                        val key = ProgressKey(normalized.streamId, normalized.streamType)
                        // Keep any in-memory writes made before ensureMigratedAndLoaded completed
                        if (!store.cache.containsKey(key)) {
                            store.cache[key] = normalized
                        }
                    }
                }
                store.isLoaded = true
            }
        }
    }

    internal suspend fun forceMigrateLegacyPrefsForTest() {
        withContext(ioDispatcher) {
            store.migrationMutex.withLock {
                migrateLegacyPrefsInternal()
                migrationPrefs.edit().putBoolean(KEY_MIGRATED_V3, true).apply()
                val rows = dao.getAll()
                synchronized(store.cacheLock) {
                    store.cache.clear()
                    rows.forEach { row ->
                        val normalized = row.copy(streamType = normalizeType(row.streamType))
                        store.cache[ProgressKey(normalized.streamId, normalized.streamType)] = normalized
                    }
                }
                store.isLoaded = true
            }
        }
    }

    private suspend fun migrateLegacyPrefsInternal() {
        val entries = legacyPrefs.all
        if (entries.isEmpty()) return

        val merged = linkedMapOf<ProgressKey, WatchProgressEntity>()

        fun getOrCreate(
            streamId: Int,
            rawType: String,
        ): WatchProgressEntity {
            val type = normalizeType(rawType)
            val key = ProgressKey(streamId, type)
            return merged.getOrPut(key) {
                WatchProgressEntity(streamId = streamId, streamType = type)
            }
        }

        fun updateEntry(
            streamId: Int,
            rawType: String,
            transform: (WatchProgressEntity) -> WatchProgressEntity,
        ) {
            val type = normalizeType(rawType)
            val key = ProgressKey(streamId, type)
            val current = getOrCreate(streamId, type)
            merged[key] = transform(current)
        }

        val typedPosKeys = mutableSetOf<ProgressKey>()
        val typedDurKeys = mutableSetOf<ProgressKey>()
        val typedWatchedKeys = mutableSetOf<ProgressKey>()

        // Pass 1: Typed keys and series last-episode keys
        for ((key, value) in entries) {
            when {
                key.startsWith("pos_") -> {
                    val rest = key.removePrefix("pos_")
                    val splitIdx = rest.lastIndexOf('_')
                    if (splitIdx > 0) {
                        val rawType = rest.substring(0, splitIdx)
                        val id = rest.substring(splitIdx + 1).toIntOrNull()
                        val pos = (value as? Number)?.toLong()
                        if (id != null && id > 0 && pos != null) {
                            val type = normalizeType(rawType)
                            typedPosKeys.add(ProgressKey(id, type))
                            updateEntry(id, type) { it.copy(positionMs = pos) }
                        }
                    }
                }
                key.startsWith("dur_") -> {
                    val rest = key.removePrefix("dur_")
                    val splitIdx = rest.lastIndexOf('_')
                    if (splitIdx > 0) {
                        val rawType = rest.substring(0, splitIdx)
                        val id = rest.substring(splitIdx + 1).toIntOrNull()
                        val dur = (value as? Number)?.toLong()
                        if (id != null && id > 0 && dur != null) {
                            val type = normalizeType(rawType)
                            typedDurKeys.add(ProgressKey(id, type))
                            updateEntry(id, type) { it.copy(durationMs = dur) }
                        }
                    }
                }
                key.startsWith("watched_") -> {
                    val rest = key.removePrefix("watched_")
                    val splitIdx = rest.lastIndexOf('_')
                    if (splitIdx > 0) {
                        val rawType = rest.substring(0, splitIdx)
                        val id = rest.substring(splitIdx + 1).toIntOrNull()
                        val watched = value as? Boolean
                        if (id != null && id > 0 && watched != null) {
                            val type = normalizeType(rawType)
                            typedWatchedKeys.add(ProgressKey(id, type))
                            updateEntry(id, type) { it.copy(watched = watched) }
                        }
                    }
                }
                key.startsWith("last_seen_") -> {
                    val rest = key.removePrefix("last_seen_")
                    val splitIdx = rest.lastIndexOf('_')
                    if (splitIdx > 0) {
                        val rawType = rest.substring(0, splitIdx)
                        val id = rest.substring(splitIdx + 1).toIntOrNull()
                        val ts = (value as? Number)?.toLong()
                        if (id != null && id > 0 && ts != null && ts > 0L) {
                            updateEntry(id, rawType) { it.copy(lastSeenAt = ts) }
                        }
                    }
                }
                key.startsWith("last_ep_id_") -> {
                    val seriesId = key.removePrefix("last_ep_id_").toIntOrNull()
                    val epId = (value as? Number)?.toInt()
                    if (seriesId != null && seriesId > 0 && epId != null && epId > 0) {
                        updateEntry(seriesId, AppConstants.TYPE_SERIES) { it.copy(lastEpisodeId = epId) }
                    }
                }
                key.startsWith("last_ep_title_") -> {
                    val seriesId = key.removePrefix("last_ep_title_").toIntOrNull()
                    val title = value as? String
                    if (seriesId != null && seriesId > 0 && title != null) {
                        updateEntry(seriesId, AppConstants.TYPE_SERIES) { it.copy(lastEpisodeTitle = title) }
                    }
                }
                key.startsWith("last_ep_ext_") -> {
                    val seriesId = key.removePrefix("last_ep_ext_").toIntOrNull()
                    val ext = value as? String
                    if (seriesId != null && seriesId > 0 && ext != null) {
                        updateEntry(seriesId, AppConstants.TYPE_SERIES) { it.copy(lastEpisodeExt = ext) }
                    }
                }
            }
        }

        // Pass 2: Legacy untyped keys (pos_<id>, dur_<id>, watched_<id>) fallback
        for ((key, value) in entries) {
            when {
                key.startsWith("pos_") -> {
                    val suffix = key.removePrefix("pos_")
                    val id = suffix.toIntOrNull()
                    val pos = (value as? Number)?.toLong()
                    if (id != null && id > 0 && pos != null) {
                        for (type in listOf(AppConstants.TYPE_MOVIE, AppConstants.TYPE_SERIES)) {
                            if (ProgressKey(id, type) !in typedPosKeys) {
                                updateEntry(id, type) { it.copy(positionMs = pos) }
                            }
                        }
                    }
                }
                key.startsWith("dur_") -> {
                    val suffix = key.removePrefix("dur_")
                    val id = suffix.toIntOrNull()
                    val dur = (value as? Number)?.toLong()
                    if (id != null && id > 0 && dur != null) {
                        for (type in listOf(AppConstants.TYPE_MOVIE, AppConstants.TYPE_SERIES)) {
                            if (ProgressKey(id, type) !in typedDurKeys) {
                                updateEntry(id, type) { it.copy(durationMs = dur) }
                            }
                        }
                    }
                }
                key.startsWith("watched_") -> {
                    val suffix = key.removePrefix("watched_")
                    val id = suffix.toIntOrNull()
                    val watched = value as? Boolean
                    if (id != null && id > 0 && watched != null) {
                        for (type in listOf(AppConstants.TYPE_MOVIE, AppConstants.TYPE_SERIES)) {
                            if (ProgressKey(id, type) !in typedWatchedKeys) {
                                updateEntry(id, type) { it.copy(watched = watched) }
                            }
                        }
                    }
                }
            }
        }

        if (merged.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val entities =
                merged.values.map { entity ->
                    if (entity.updatedAt == 0L && (entity.positionMs > 0L || entity.watched)) {
                        entity.copy(updatedAt = now)
                    } else {
                        entity
                    }
                }
            store.writeMutex.withLock {
                dao.upsertAll(entities)
            }
        }
        legacyPrefs.edit().clear().apply()
    }

    fun saveProgress(
        streamId: Int,
        streamType: String,
        positionMs: Long,
        durationMs: Long,
        @Suppress("UNUSED_PARAMETER") commitSync: Boolean = false,
    ) {
        enqueueCacheAndWrite(
            cacheMutation = { applyProgressToCache(streamId, streamType, positionMs, durationMs) },
            dbWrite = { updated ->
                dao.upsertPlaybackProgress(
                    streamId = updated.streamId,
                    streamType = updated.streamType,
                    positionMs = updated.positionMs,
                    durationMs = updated.durationMs,
                    watched = updated.watched,
                    updatedAt = updated.updatedAt,
                )
            },
        )
    }

    suspend fun saveProgressAsync(
        streamId: Int,
        streamType: String,
        positionMs: Long,
        durationMs: Long,
    ) {
        ensureMigratedAndLoaded()
        runCacheAndWriteAsync(
            cacheMutation = { applyProgressToCache(streamId, streamType, positionMs, durationMs) },
            dbWrite = { updated ->
                dao.upsertPlaybackProgress(
                    streamId = updated.streamId,
                    streamType = updated.streamType,
                    positionMs = updated.positionMs,
                    durationMs = updated.durationMs,
                    watched = updated.watched,
                    updatedAt = updated.updatedAt,
                )
            },
        )
    }

    private fun applyProgressToCache(
        streamId: Int,
        streamType: String,
        positionMs: Long,
        durationMs: Long,
    ): WatchProgressEntity? {
        if (streamId <= 0 || durationMs <= 0L) return null
        val type = normalizeType(streamType)
        val ratio = positionMs.toFloat() / durationMs.toFloat()
        val now = System.currentTimeMillis()
        val key = ProgressKey(streamId, type)
        return updateCacheEntry(key) { current ->
            when {
                ratio >= 0.88f ->
                    current.copy(
                        durationMs = durationMs,
                        watched = true,
                        positionMs = 0L,
                        updatedAt = now,
                    )
                positionMs >= 5_000L ->
                    current.copy(
                        durationMs = durationMs,
                        watched = false,
                        positionMs = positionMs,
                        updatedAt = now,
                    )
                else ->
                    current.copy(
                        durationMs = durationMs,
                        updatedAt = now,
                    )
            }
        }
    }

    fun markCompleted(
        streamId: Int,
        streamType: String,
    ) {
        if (streamId <= 0) return
        val type = normalizeType(streamType)
        enqueueCacheAndWrite(
            cacheMutation = {
                val now = System.currentTimeMillis()
                updateCacheEntry(ProgressKey(streamId, type)) { current ->
                    current.copy(watched = true, positionMs = 0L, updatedAt = now)
                }
            },
            dbWrite = { updated ->
                dao.markCompleted(streamId, type, updated.updatedAt)
            },
        )
    }

    suspend fun markCompletedAsync(
        streamId: Int,
        streamType: String,
    ) {
        if (streamId <= 0) return
        ensureMigratedAndLoaded()
        val type = normalizeType(streamType)
        runCacheAndWriteAsync(
            cacheMutation = {
                val now = System.currentTimeMillis()
                updateCacheEntry(ProgressKey(streamId, type)) { current ->
                    current.copy(watched = true, positionMs = 0L, updatedAt = now)
                }
            },
            dbWrite = { updated ->
                dao.markCompleted(streamId, type, updated.updatedAt)
            },
        )
    }

    fun getResumePosition(
        streamId: Int,
        streamType: String,
    ): Long {
        if (streamId <= 0) return 0L
        val pos = store.cache[ProgressKey(streamId, normalizeType(streamType))]?.positionMs ?: 0L
        return if (pos >= 5_000L) pos else 0L
    }

    suspend fun getResumePositionAsync(
        streamId: Int,
        streamType: String,
    ): Long {
        if (streamId <= 0) return 0L
        ensureMigratedAndLoaded()
        return getResumePosition(streamId, streamType)
    }

    fun resetResumePosition(
        streamId: Int,
        streamType: String,
    ) {
        if (streamId <= 0) return
        val type = normalizeType(streamType)
        enqueueCacheAndWrite(
            cacheMutation = {
                val now = System.currentTimeMillis()
                updateCacheEntry(ProgressKey(streamId, type)) { current ->
                    current.copy(positionMs = 0L, updatedAt = now)
                }
            },
            dbWrite = { updated ->
                dao.resetResumePosition(streamId, type, updated.updatedAt)
            },
        )
    }

    suspend fun resetResumePositionAsync(
        streamId: Int,
        streamType: String,
    ) {
        if (streamId <= 0) return
        ensureMigratedAndLoaded()
        val type = normalizeType(streamType)
        runCacheAndWriteAsync(
            cacheMutation = {
                val now = System.currentTimeMillis()
                updateCacheEntry(ProgressKey(streamId, type)) { current ->
                    current.copy(positionMs = 0L, updatedAt = now)
                }
            },
            dbWrite = { updated ->
                dao.resetResumePosition(streamId, type, updated.updatedAt)
            },
        )
    }

    fun recordLastEpisode(
        seriesId: Int,
        episodeId: Int,
        title: String,
        containerExt: String,
    ) {
        if (seriesId <= 0 || episodeId <= 0) return
        enqueueCacheAndWrite(
            cacheMutation = {
                updateCacheEntry(ProgressKey(seriesId, AppConstants.TYPE_SERIES)) { current ->
                    current.copy(
                        lastEpisodeId = episodeId,
                        lastEpisodeTitle = title,
                        lastEpisodeExt = containerExt,
                        seriesCompleted = false,
                    )
                }
            },
            dbWrite = {
                dao.recordLastEpisode(seriesId, AppConstants.TYPE_SERIES, episodeId, title, containerExt)
            },
        )
    }

    suspend fun recordLastEpisodeAsync(
        seriesId: Int,
        episodeId: Int,
        title: String,
        containerExt: String,
    ) {
        if (seriesId <= 0 || episodeId <= 0) return
        ensureMigratedAndLoaded()
        runCacheAndWriteAsync(
            cacheMutation = {
                updateCacheEntry(ProgressKey(seriesId, AppConstants.TYPE_SERIES)) { current ->
                    current.copy(
                        lastEpisodeId = episodeId,
                        lastEpisodeTitle = title,
                        lastEpisodeExt = containerExt,
                        seriesCompleted = false,
                    )
                }
            },
            dbWrite = {
                dao.recordLastEpisode(seriesId, AppConstants.TYPE_SERIES, episodeId, title, containerExt)
            },
        )
    }

    fun getLastEpisode(seriesId: Int): LastEpisodeInfo? {
        if (seriesId <= 0) return null
        val row = store.cache[ProgressKey(seriesId, AppConstants.TYPE_SERIES)] ?: return null
        val epId = row.lastEpisodeId ?: return null
        if (epId <= 0) return null
        return LastEpisodeInfo(
            episodeId = epId,
            title = row.lastEpisodeTitle ?: "",
            containerExt = row.lastEpisodeExt ?: "mp4",
        )
    }

    suspend fun getLastEpisodeAsync(seriesId: Int): LastEpisodeInfo? {
        if (seriesId <= 0) return null
        ensureMigratedAndLoaded()
        return getLastEpisode(seriesId)
    }

    fun setSeriesCompleted(
        seriesId: Int,
        completed: Boolean,
    ) {
        if (seriesId <= 0) return
        enqueueCacheAndWrite(
            cacheMutation = {
                updateCacheEntry(ProgressKey(seriesId, AppConstants.TYPE_SERIES)) { current ->
                    current.copy(seriesCompleted = completed)
                }
            },
            dbWrite = {
                dao.setSeriesCompleted(seriesId, AppConstants.TYPE_SERIES, completed)
            },
        )
    }

    suspend fun setSeriesCompletedAsync(
        seriesId: Int,
        completed: Boolean,
    ) {
        if (seriesId <= 0) return
        ensureMigratedAndLoaded()
        runCacheAndWriteAsync(
            cacheMutation = {
                updateCacheEntry(ProgressKey(seriesId, AppConstants.TYPE_SERIES)) { current ->
                    current.copy(seriesCompleted = completed)
                }
            },
            dbWrite = {
                dao.setSeriesCompleted(seriesId, AppConstants.TYPE_SERIES, completed)
            },
        )
    }

    fun isSeriesCompleted(seriesId: Int): Boolean {
        if (seriesId <= 0) return false
        return store.cache[ProgressKey(seriesId, AppConstants.TYPE_SERIES)]?.seriesCompleted == true
    }

    suspend fun isSeriesCompletedAsync(seriesId: Int): Boolean {
        if (seriesId <= 0) return false
        ensureMigratedAndLoaded()
        return isSeriesCompleted(seriesId)
    }

    fun getWatchStatus(
        streamId: Int,
        streamType: String,
    ): WatchStatus {
        if (streamId <= 0) return WatchStatus(false, false, 0, 0L, 0L)
        val row = store.cache[ProgressKey(streamId, normalizeType(streamType))]
        val watched = row?.watched ?: false
        val pos = row?.positionMs ?: 0L
        val dur = row?.durationMs ?: 0L

        val percent =
            when {
                watched -> 100
                dur > 0L && pos > 0L -> ((pos * 100L) / dur).toInt().coerceIn(1, 99)
                else -> 0
            }

        val inProgress = !watched && pos >= 5_000L
        return WatchStatus(
            isWatched = watched,
            isInProgress = inProgress,
            progressPercent = percent,
            positionMs = pos,
            durationMs = dur,
        )
    }

    suspend fun getWatchStatusAsync(
        streamId: Int,
        streamType: String,
    ): WatchStatus {
        if (streamId <= 0) return WatchStatus(false, false, 0, 0L, 0L)
        ensureMigratedAndLoaded()
        return getWatchStatus(streamId, streamType)
    }

    fun recordLastSeen(
        type: String,
        streamId: Int,
    ) {
        if (streamId <= 0) return
        val normalized = normalizeType(type)
        enqueueCacheAndWrite(
            cacheMutation = {
                val now = System.currentTimeMillis()
                updateCacheEntry(ProgressKey(streamId, normalized)) { current ->
                    current.copy(lastSeenAt = now)
                }
            },
            dbWrite = { updated ->
                dao.recordLastSeen(streamId, normalized, updated.lastSeenAt)
            },
        )
    }

    suspend fun recordLastSeenAsync(
        type: String,
        streamId: Int,
    ) {
        if (streamId <= 0) return
        ensureMigratedAndLoaded()
        val normalized = normalizeType(type)
        runCacheAndWriteAsync(
            cacheMutation = {
                val now = System.currentTimeMillis()
                updateCacheEntry(ProgressKey(streamId, normalized)) { current ->
                    current.copy(lastSeenAt = now)
                }
            },
            dbWrite = { updated ->
                dao.recordLastSeen(streamId, normalized, updated.lastSeenAt)
            },
        )
    }

    fun removeFromLastSeen(
        type: String,
        streamId: Int,
    ) {
        if (streamId <= 0) return
        val normalized = normalizeType(type)
        enqueueCacheAndWrite(
            cacheMutation = {
                updateCacheEntry(ProgressKey(streamId, normalized)) { current ->
                    current.copy(lastSeenAt = 0L)
                }
            },
            dbWrite = {
                dao.removeFromLastSeen(streamId, normalized)
            },
        )
    }

    suspend fun removeFromLastSeenAsync(
        type: String,
        streamId: Int,
    ) {
        if (streamId <= 0) return
        ensureMigratedAndLoaded()
        val normalized = normalizeType(type)
        runCacheAndWriteAsync(
            cacheMutation = {
                updateCacheEntry(ProgressKey(streamId, normalized)) { current ->
                    current.copy(lastSeenAt = 0L)
                }
            },
            dbWrite = {
                dao.removeFromLastSeen(streamId, normalized)
            },
        )
    }

    fun getLastSeenTimestamp(
        contentType: String,
        streamId: Int,
    ): Long {
        if (streamId <= 0) return 0L
        return store.cache[ProgressKey(streamId, normalizeType(contentType))]?.lastSeenAt ?: 0L
    }

    suspend fun getLastSeenTimestampAsync(
        contentType: String,
        streamId: Int,
    ): Long {
        if (streamId <= 0) return 0L
        ensureMigratedAndLoaded()
        return getLastSeenTimestamp(contentType, streamId)
    }

    fun getLastSeenIds(type: String): List<Int> {
        val normalized = normalizeType(type)
        return store.cache.values
            .filter { it.streamType == normalized && it.lastSeenAt > 0L }
            .sortedByDescending { it.lastSeenAt }
            .map { it.streamId }
    }

    suspend fun getLastSeenIdsAsync(type: String): List<Int> {
        ensureMigratedAndLoaded()
        awaitPendingWrites()
        val normalized = normalizeType(type)
        return withContext(ioDispatcher) {
            dao.getLastSeenIds(normalized)
        }
    }

    suspend fun clearAll() {
        withContext(ioDispatcher) {
            store.migrationMutex.withLock {
                var prev: Job?
                val done = CompletableDeferred<Unit>()
                synchronized(store.queueLock) {
                    synchronized(store.cacheLock) {
                        store.cache.clear()
                    }
                    prev = store.tailWriteJob
                    store.tailWriteJob = done
                    store.pendingWrites.add(done)
                }
                try {
                    try {
                        prev?.join()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Ignore prior write failure so queued progress writes continue
                    }
                    store.writeMutex.withLock {
                        legacyPrefs.edit().clear().apply()
                        dao.clearAll()
                        migrationPrefs.edit().putBoolean(KEY_MIGRATED_V3, true).apply()
                        store.isLoaded = true
                    }
                } finally {
                    done.complete(Unit)
                    store.pendingWrites.remove(done)
                    synchronized(store.queueLock) {
                        if (store.tailWriteJob === done) {
                            store.tailWriteJob = null
                        }
                    }
                }
                awaitPendingWrites()
            }
        }
    }

    companion object {
        private const val PREFS_WATCH_PROGRESS = "iptv_watch_progress"
        private const val PREFS_DB_MIGRATION = "iptv_db_migration_prefs"
        private const val KEY_MIGRATED_V3 = "watch_progress_migrated_v3"

        private val storesLock = Any()
        private val storesByDao = WeakHashMap<WatchProgressDao, ProgressStore>()

        private fun storeFor(dao: WatchProgressDao): ProgressStore =
            synchronized(storesLock) {
                storesByDao.getOrPut(dao) { ProgressStore() }
            }

        internal fun clearStoreForTests(dao: WatchProgressDao) {
            synchronized(storesLock) {
                storesByDao.remove(dao)
            }
        }
    }
}
