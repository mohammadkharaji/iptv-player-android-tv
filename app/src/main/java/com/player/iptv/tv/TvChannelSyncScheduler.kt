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
import java.util.concurrent.TimeUnit

object TvChannelSyncScheduler {
    private const val TAG = "TvChannelSyncScheduler"
    private const val UNIQUE_SYNC_CHAIN = "tv_channel_sync_chain"
    private const val UNIQUE_WATCH_NEXT_CHAIN = "tv_watch_next_sync_chain"
    private const val UNIQUE_PERIODIC_SYNC = "tv_channel_periodic_sync"

    fun enqueueImmediateSync(context: Context) {
        val appCtx = context.applicationContext
        if (!TvChannelManager.isTvChannelsSupported(appCtx)) return

        try {
            val constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            val request =
                OneTimeWorkRequestBuilder<TvChannelSyncWorker>()
                    .setConstraints(constraints)
                    .build()
            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                UNIQUE_SYNC_CHAIN,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to enqueue immediate TV sync: ${e.message}")
        }
    }

    fun enqueueWatchNextSync(context: Context) {
        val appCtx = context.applicationContext
        if (!TvChannelManager.isTvChannelsSupported(appCtx)) return

        try {
            val request =
                OneTimeWorkRequestBuilder<TvChannelSyncWorker>()
                    .setInputData(workDataOf(TvChannelSyncWorker.KEY_WATCH_NEXT_ONLY to true))
                    .build()
            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                UNIQUE_WATCH_NEXT_CHAIN,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to enqueue Watch Next sync: ${e.message}")
        }
    }

    fun schedulePeriodicSync(context: Context) {
        val appCtx = context.applicationContext
        if (!TvChannelManager.isTvChannelsSupported(appCtx)) return

        try {
            val constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            val request =
                PeriodicWorkRequestBuilder<TvChannelSyncWorker>(6, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .build()
            WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_SYNC,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to schedule periodic TV sync: ${e.message}")
        }
    }

    fun clearChannelsNow(context: Context) {
        val appCtx = context.applicationContext
        try {
            val wm = WorkManager.getInstance(appCtx)
            val clearRequest =
                OneTimeWorkRequestBuilder<TvChannelSyncWorker>()
                    .setInputData(workDataOf(TvChannelSyncWorker.KEY_CLEAR_ONLY to true))
                    .build()
            wm.enqueueUniqueWork(
                UNIQUE_SYNC_CHAIN,
                ExistingWorkPolicy.REPLACE,
                clearRequest,
            )
            wm.cancelUniqueWork(UNIQUE_WATCH_NEXT_CHAIN)
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to schedule TV cache cleanup: ${e.message}")
        }
    }

    fun clearOnLogout(context: Context) {
        val appCtx = context.applicationContext
        try {
            val wm = WorkManager.getInstance(appCtx)
            wm.cancelUniqueWork(UNIQUE_PERIODIC_SYNC)
            wm.cancelUniqueWork(UNIQUE_WATCH_NEXT_CHAIN)
            val clearRequest =
                OneTimeWorkRequestBuilder<TvChannelSyncWorker>()
                    .setInputData(workDataOf(TvChannelSyncWorker.KEY_CLEAR_ONLY to true))
                    .build()
            wm.enqueueUniqueWork(
                UNIQUE_SYNC_CHAIN,
                ExistingWorkPolicy.REPLACE,
                clearRequest,
            )
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to schedule TV cleanup on logout: ${e.message}")
        }
    }
}
