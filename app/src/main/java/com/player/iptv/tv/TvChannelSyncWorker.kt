package com.player.iptv.tv

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.player.iptv.BuildConfig
import com.player.iptv.IptvApplication
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Background CoroutineWorker that refreshes Android TV Home Screen preview channels
 * and Watch Next programs from local Room data and WatchProgressManager.
 */
class TvChannelSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (isStopped) return Result.success()

        val clearOnly = inputData.getBoolean(KEY_CLEAR_ONLY, false)
        if (clearOnly) {
            return try {
                TvChannelManager.clearAllChannels(applicationContext)
                WatchNextManager.clearAll(applicationContext)
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "TvChannelSyncWorker clearOnly failed: ${e.message}")
                }
                Result.failure()
            }
        }

        if (!TvChannelManager.isTvChannelsSupported(applicationContext)) {
            return Result.success()
        }

        return try {
            currentCoroutineContext().ensureActive()
            val container = (applicationContext as? IptvApplication)?.container
            val sessionManager = container?.sessionManager ?: SessionManager(applicationContext)
            sessionManager.ensureLoaded()
            if (!sessionManager.isLoggedIn) {
                TvChannelManager.clearAllChannels(applicationContext)
                WatchNextManager.clearAll(applicationContext)
                return Result.success()
            }

            val database = container?.database ?: AppDatabase.getDatabase(applicationContext)
            database.epgDao().pruneOldEpg(System.currentTimeMillis() / 1000L)

            val streamDao = database.streamDao()
            val progressManager =
                container?.watchProgressManager
                    ?: WatchProgressManager(applicationContext, database.watchProgressDao())
            progressManager.ensureMigratedAndLoaded()

            val watchNextOnly = inputData.getBoolean(KEY_WATCH_NEXT_ONLY, false)
            var channelPosters = emptySet<String>()

            if (!watchNextOnly) {
                if (isStopped) return Result.success()
                currentCoroutineContext().ensureActive()
                val recentMovies = streamDao.getRecentStreamsWithPoster(AppConstants.TYPE_MOVIE, 24)
                val recentSeries = streamDao.getRecentStreamsWithPoster(AppConstants.TYPE_SERIES, 24)
                channelPosters =
                    TvChannelManager.syncChannels(
                        applicationContext,
                        recentMovies,
                        recentSeries,
                    )
            }

            if (isStopped) return Result.success()
            currentCoroutineContext().ensureActive()
            val watchNextPosters =
                WatchNextManager.syncWatchNext(
                    applicationContext,
                    streamDao,
                    progressManager,
                )

            PosterProxyProvider.pruneCache(
                context = applicationContext,
                activeFileNames = if (!watchNextOnly) channelPosters + watchNextPosters else null,
            )
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "TvChannelSyncWorker failed (attempt $runAttemptCount): ${e.message}")
            }
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "TvChannelSyncWorker"
        const val KEY_WATCH_NEXT_ONLY = "watch_next_only"
        const val KEY_CLEAR_ONLY = "clear_only"
    }
}
