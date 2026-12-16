package com.player.iptv.tv

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.player.iptv.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

object TvChannelSyncScheduler {

    private const val TAG = "TvChannelSyncScheduler"
    private const val UNIQUE_IMMEDIATE_SYNC = "tv_channel_immediate_sync"
    private const val UNIQUE_WATCH_NEXT_SYNC = "tv_watch_next_sync"
    private const val UNIQUE_PERIODIC_SYNC = "tv_channel_periodic_sync"

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun enqueueImmediateSync(context: Context) {
        val appCtx = context.applicationContext
        if (!TvChannelManager.isTvChannelsSupported(appCtx)) return

        try {
            val request = OneTimeWorkRequestBuilder<TvChannelSyncWorker>()
                .build()
            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                UNIQUE_IMMEDIATE_SYNC,
                ExistingWorkPolicy.REPLACE,
                request
            )
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to enqueue immediate TV sync: ${e.message}")
        }
    }

    fun enqueueWatchNextSync(context: Context) {
        val appCtx = context.applicationContext
        if (!TvChannelManager.isTvChannelsSupported(appCtx)) return

        try {
            val request = OneTimeWorkRequestBuilder<TvChannelSyncWorker>()
                .setInputData(workDataOf(TvChannelSyncWorker.KEY_WATCH_NEXT_ONLY to true))
                .build()
            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                UNIQUE_WATCH_NEXT_SYNC,
                ExistingWorkPolicy.REPLACE,
                request
            )
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to enqueue Watch Next sync: ${e.message}")
        }
    }

    fun schedulePeriodicSync(context: Context) {
        val appCtx = context.applicationContext
        if (!TvChannelManager.isTvChannelsSupported(appCtx)) return

        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<TvChannelSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_SYNC,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to schedule periodic TV sync: ${e.message}")
        }
    }

    fun clearOnLogout(context: Context) {
        val appCtx = context.applicationContext
        try {
            val wm = WorkManager.getInstance(appCtx)
            wm.cancelUniqueWork(UNIQUE_IMMEDIATE_SYNC)
            wm.cancelUniqueWork(UNIQUE_WATCH_NEXT_SYNC)
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to cancel pending TV sync work: ${e.message}")
        }

        cleanupScope.launch {
            try {
                TvChannelManager.clearAllChannels(appCtx)
                WatchNextManager.clearAll(appCtx)
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) Log.w(TAG, "Failed to clear TV channels on logout: ${e.message}")
            }
        }
    }
}
