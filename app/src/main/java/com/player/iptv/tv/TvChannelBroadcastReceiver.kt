package com.player.iptv.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.tvprovider.media.tv.TvContractCompat
import com.player.iptv.BuildConfig
import com.player.iptv.IptvApplication
import com.player.iptv.core.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Triggers Android TV Home Screen channel & Watch Next synchronization on initial TV launcher
 * program initialization and after device boot.
 */
class TvChannelBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        val action = intent?.action ?: return
        if (action == TvContractCompat.ACTION_INITIALIZE_PROGRAMS ||
            action == Intent.ACTION_BOOT_COMPLETED
        ) {
            val pendingResult: PendingResult? = goAsync()
            val appContext = context.applicationContext
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    val sessionManager =
                        (appContext as? IptvApplication)?.container?.sessionManager
                            ?: SessionManager(appContext)
                    sessionManager.ensureLoaded()
                    if (sessionManager.isLoggedIn) {
                        TvChannelSyncScheduler.enqueueImmediateSync(appContext)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (BuildConfig.DEBUG) Log.w("TvChannelReceiver", "Failed to trigger TV sync: ${e.message}")
                } finally {
                    pendingResult?.finish()
                }
            }
        }
    }
}
