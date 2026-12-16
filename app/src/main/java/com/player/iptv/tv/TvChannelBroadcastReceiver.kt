package com.player.iptv.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.tvprovider.media.tv.TvContractCompat
import com.player.iptv.core.session.SessionManager

/**
 * Triggers Android TV Home Screen channel & Watch Next synchronization on initial TV launcher
 * program initialization and after device boot.
 */
class TvChannelBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == TvContractCompat.ACTION_INITIALIZE_PROGRAMS ||
            action == Intent.ACTION_BOOT_COMPLETED
        ) {
            if (SessionManager(context).isLoggedIn) {
                TvChannelSyncScheduler.enqueueImmediateSync(context)
            }
        }
    }
}
