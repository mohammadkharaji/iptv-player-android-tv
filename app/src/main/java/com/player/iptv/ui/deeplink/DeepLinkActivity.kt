package com.player.iptv.ui.deeplink

import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.TaskStackBuilder
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.player.iptv.IptvApplication
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.di.AppContainer
import com.player.iptv.ui.home.HomeActivity
import com.player.iptv.ui.login.LoginActivity
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.vod.VodDetailActivity
import com.player.iptv.util.EpisodeQueueBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Transparent deep-link router for Android TV Home Screen Channels & Watch Next cards.
 * Supported URIs:
 * - emiptv://home
 * - emiptv://vod/{type}/{streamId}
 * - emiptv://play/{type}/{streamId}
 */
@OptIn(UnstableApi::class)
class DeepLinkActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = (application as IptvApplication).container
        val sessionManager = container.sessionManager

        lifecycleScope.launch {
            sessionManager.ensureLoaded()
            if (!sessionManager.isLoggedIn) {
                val loginIntent =
                    Intent(this@DeepLinkActivity, LoginActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }
                startActivity(loginIntent)
                finish()
                return@launch
            }

            val uri = intent?.data
            if (uri == null || !uri.scheme.equals("emiptv", ignoreCase = true)) {
                openHomeAndFinish()
                return@launch
            }

            val host = uri.host?.lowercase(Locale.US).orEmpty()
            val segments = uri.pathSegments.orEmpty()

            when (host) {
                "home" -> openHomeAndFinish()
                "vod" -> {
                    val type = segments.getOrNull(0)?.trim()?.lowercase(Locale.US)
                    val streamId = segments.getOrNull(1)?.toIntOrNull()
                    if (type.isNullOrBlank() || streamId == null || streamId <= 0) {
                        openHomeAndFinish()
                        return@launch
                    }
                    routeToVodDetail(container, type, streamId)
                }
                "play" -> {
                    val type = segments.getOrNull(0)?.trim()?.lowercase(Locale.US)
                    val streamId = segments.getOrNull(1)?.toIntOrNull()
                    if (type.isNullOrBlank() || streamId == null || streamId <= 0) {
                        openHomeAndFinish()
                        return@launch
                    }
                    routeToPlayer(container, type, streamId)
                }
                else -> openHomeAndFinish()
            }
        }
    }

    private suspend fun routeToVodDetail(
        container: AppContainer,
        requestedType: String,
        streamId: Int,
    ) {
        val stream =
            withContext(Dispatchers.IO) {
                container.database.streamDao().getStreamById(streamId, requestedType)
            }
        if (stream == null) {
            openHomeAndFinish()
            return
        }
        launchVodDetailWithBackStack(stream, requestedType)
        finish()
    }

    private suspend fun routeToPlayer(
        container: AppContainer,
        requestedType: String,
        streamId: Int,
    ) {
        val sessionManager = container.sessionManager
        val stream =
            withContext(Dispatchers.IO) {
                container.database.streamDao().getStreamById(streamId, requestedType)
            }
        if (stream == null) {
            openHomeAndFinish()
            return
        }

        val resolvedType = stream.streamType.ifBlank { requestedType }
        val watchProgressManager = container.watchProgressManager

        when (resolvedType) {
            AppConstants.TYPE_SERIES -> {
                val lastEp = watchProgressManager.getLastEpisodeAsync(stream.streamId)
                if (lastEp != null) {
                    val epUrl =
                        sessionManager.buildSeriesStreamUrl(
                            lastEp.episodeId,
                            lastEp.containerExt,
                        )
                    val details =
                        withTimeoutOrNull(AppConstants.DEEP_LINK_SERIES_TIMEOUT_MS) {
                            container.iptvRepository.fetchSeriesDetails(stream.streamId)
                        }
                    val queue =
                        EpisodeQueueBuilder.buildQueueFromEpisodeId(
                            seriesName = stream.name,
                            startEpisodeId = lastEp.episodeId,
                            seriesDetails = details,
                            sessionManager = sessionManager,
                            context = this@DeepLinkActivity,
                        )
                    val playerIntent =
                        Intent(this@DeepLinkActivity, PlayerActivity::class.java).apply {
                            putExtra(AppConstants.EXTRA_STREAM_ID, lastEp.episodeId)
                            putExtra(
                                AppConstants.EXTRA_STREAM_NAME,
                                lastEp.title.ifBlank { stream.name },
                            )
                            putExtra(AppConstants.EXTRA_STREAM_URL, epUrl)
                            putExtra(AppConstants.EXTRA_STREAM_TYPE, AppConstants.TYPE_SERIES)
                            putExtra(AppConstants.EXTRA_START_FROM_ZERO, false)
                            EpisodeQueueBuilder.applyToIntent(this, stream.streamId, queue)
                        }
                    launchWithHomeBackStack(playerIntent)
                } else {
                    launchVodDetailWithBackStack(stream, resolvedType)
                }
            }
            AppConstants.TYPE_LIVE -> {
                val liveUrl = sessionManager.buildLiveStreamUrl(stream.streamId)
                val playerIntent =
                    Intent(this@DeepLinkActivity, PlayerActivity::class.java).apply {
                        putExtra(AppConstants.EXTRA_STREAM_ID, stream.streamId)
                        putExtra(AppConstants.EXTRA_STREAM_NAME, stream.name)
                        putExtra(AppConstants.EXTRA_STREAM_URL, liveUrl)
                        putExtra(AppConstants.EXTRA_STREAM_TYPE, AppConstants.TYPE_LIVE)
                        putExtra(AppConstants.EXTRA_CATEGORY_ID, stream.categoryId)
                        putExtra(AppConstants.EXTRA_START_FROM_ZERO, false)
                    }
                launchWithHomeBackStack(playerIntent)
            }
            AppConstants.TYPE_MOVIE -> {
                val ext = stream.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4"
                val vodUrl = sessionManager.buildVodStreamUrl(stream.streamId, ext)
                val playerIntent =
                    Intent(this@DeepLinkActivity, PlayerActivity::class.java).apply {
                        putExtra(AppConstants.EXTRA_STREAM_ID, stream.streamId)
                        putExtra(AppConstants.EXTRA_STREAM_NAME, stream.name)
                        putExtra(AppConstants.EXTRA_STREAM_URL, vodUrl)
                        putExtra(AppConstants.EXTRA_STREAM_TYPE, AppConstants.TYPE_MOVIE)
                        putExtra(AppConstants.EXTRA_START_FROM_ZERO, false)
                    }
                launchWithHomeBackStack(playerIntent)
            }
            else -> {
                openHomeAndFinish()
                return
            }
        }
        finish()
    }

    private fun launchWithHomeBackStack(targetIntent: Intent) {
        val homeIntent =
            Intent(this, HomeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        TaskStackBuilder
            .create(this)
            .addNextIntent(homeIntent)
            .addNextIntent(targetIntent)
            .startActivities()
    }

    private fun launchVodDetailWithBackStack(
        stream: StreamEntity,
        fallbackType: String,
    ) {
        val detailIntent =
            Intent(this, VodDetailActivity::class.java).apply {
                putExtra(AppConstants.EXTRA_STREAM_ID, stream.streamId)
                putExtra(AppConstants.EXTRA_STREAM_NAME, stream.name)
                putExtra(AppConstants.EXTRA_STREAM_ICON, stream.streamIcon)
                putExtra(
                    AppConstants.EXTRA_STREAM_TYPE,
                    stream.streamType.ifBlank { fallbackType },
                )
                putExtra(
                    AppConstants.EXTRA_CONTAINER,
                    stream.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4",
                )
            }
        launchWithHomeBackStack(detailIntent)
    }

    private fun openHomeAndFinish() {
        val homeIntent =
            Intent(this, HomeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        startActivity(homeIntent)
        finish()
    }
}
