package com.player.iptv.di

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.repository.AuthRepository
import com.player.iptv.data.repository.IptvRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(
    context: Context,
) {
    val appContext: Context = context.applicationContext

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Single shared Dispatcher & ConnectionPool (HTTP + HTTPS permitted for IPTV cleartext endpoints)
    val rootOkHttpClient: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 8
                },
            ).connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .build()
    }

    val apiOkHttpClient: OkHttpClient by lazy {
        rootOkHttpClient
            .newBuilder()
            .connectTimeout(AppConstants.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(AppConstants.API_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(AppConstants.API_WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .addInterceptor(ApiClient.createLoggingInterceptor())
            .build()
    }

    val liveStreamOkHttpClient: OkHttpClient by lazy {
        rootOkHttpClient
            .newBuilder()
            .connectTimeout(AppConstants.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(AppConstants.LIVE_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(AppConstants.API_WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    val vodStreamOkHttpClient: OkHttpClient by lazy {
        rootOkHttpClient
            .newBuilder()
            .connectTimeout(AppConstants.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(AppConstants.API_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(AppConstants.API_WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    val posterHttpClient: OkHttpClient by lazy {
        rootOkHttpClient
            .newBuilder()
            .connectTimeout(AppConstants.POSTER_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(AppConstants.POSTER_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val updateApiOkHttpClient: OkHttpClient by lazy {
        rootOkHttpClient
            .newBuilder()
            .connectTimeout(AppConstants.UPDATE_API_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(AppConstants.UPDATE_API_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    // Must keep followRedirects(false) and followSslRedirects(false) so AppUpdateManager's
    // manual redirect host validator inspects every hop.
    val updateDownloadOkHttpClient: OkHttpClient by lazy {
        rootOkHttpClient
            .newBuilder()
            .connectTimeout(AppConstants.UPDATE_DL_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(AppConstants.UPDATE_DL_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    internal val coilOkHttpClient: OkHttpClient by lazy {
        rootOkHttpClient
            .newBuilder()
            .connectTimeout(AppConstants.COIL_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(AppConstants.COIL_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val imageLoader: ImageLoader by lazy {
        ImageLoader
            .Builder(appContext)
            .okHttpClient(coilOkHttpClient)
            .memoryCache {
                MemoryCache
                    .Builder(appContext)
                    .maxSizePercent(AppConstants.COIL_MEMORY_CACHE_PERCENT)
                    .build()
            }.diskCache {
                DiskCache
                    .Builder()
                    .directory(File(appContext.cacheDir, AppConstants.COIL_CACHE_DIR))
                    .maxSizeBytes(AppConstants.COIL_DISK_CACHE_MAX_BYTES)
                    .build()
            }.respectCacheHeaders(false)
            .crossfade(true)
            .build()
    }

    val database: AppDatabase by lazy { AppDatabase.getDatabase(appContext) }

    val sessionManager: SessionManager by lazy { SessionManager(appContext) }

    val watchProgressManager: WatchProgressManager by lazy {
        WatchProgressManager(appContext, database.watchProgressDao())
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(sessionManager, context = appContext)
    }

    val iptvRepository: IptvRepository by lazy {
        IptvRepository(database, sessionManager, context = appContext)
    }

    val appUpdateManager: AppUpdateManager by lazy {
        AppUpdateManager(appContext, updateApiOkHttpClient, updateDownloadOkHttpClient)
    }

    init {
        ApiClient.configureClients(apiOkHttpClient, liveStreamOkHttpClient)
    }
}
