package com.player.iptv

import android.app.Application
import com.player.iptv.data.db.AppDatabase

class IptvApplication : Application() {

    val database: AppDatabase by lazy {
        AppDatabase.getDatabase(this)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: IptvApplication
            private set
    }
}
