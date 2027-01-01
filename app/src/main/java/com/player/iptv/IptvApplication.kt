package com.player.iptv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.player.iptv.core.logging.AppLogger
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.di.AppContainer
import com.player.iptv.tv.TvChannelSyncScheduler
import kotlinx.coroutines.launch

class IptvApplication :
    Application(),
    ImageLoaderFactory {
    val container: AppContainer by lazy { AppContainer(this) }

    val database: AppDatabase
        get() = container.database

    override fun newImageLoader(): ImageLoader = container.imageLoader

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        AppLogger.installCrashHandler()
        val appContainer = container
        appContainer.applicationScope.launch {
            appContainer.sessionManager.ensureLoaded()
        }
        TvChannelSyncScheduler.schedulePeriodicSync(this)
    }
}
