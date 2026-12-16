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

/**
 * Background CoroutineWorker that refreshes Android TV Home Screen preview channels
 * and Watch Next programs from local Room data and WatchProgressManager.
 */
class TvChannelSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!TvChannelManager.isTvChannelsSupported(applicationContext)) {
            return Result.success()
        }

        return try {
            val sessionManager = SessionManager(applicationContext)
            if (!sessionManager.isLoggedIn) {
                TvChannelManager.clearAllChannels(applicationContext)
                WatchNextManager.clearAll(applicationContext)
                return Result.success()
            }

            val app = applicationContext as? IptvApplication ?: return Result.success()
            val streamDao = app.database.streamDao()
            val progressManager = WatchProgressManager(applicationContext)
            val watchNextOnly = inputData.getBoolean(KEY_WATCH_NEXT_ONLY, false)

            if (!watchNextOnly) {
                val recentMovies = streamDao.getRecentStreamsWithPoster(AppConstants.TYPE_MOVIE, 24)
                val recentSeries = streamDao.getRecentStreamsWithPoster(AppConstants.TYPE_SERIES, 24)
                TvChannelManager.syncChannels(applicationContext, recentMovies, recentSeries)
            }

            WatchNextManager.syncWatchNext(applicationContext, streamDao, progressManager)
            Result.success()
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
    }
}
