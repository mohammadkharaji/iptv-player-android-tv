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
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.ui.home.HomeActivity
import com.player.iptv.ui.login.LoginActivity
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.vod.VodDetailActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

        val sessionManager = SessionManager(this)
        if (!sessionManager.isLoggedIn) {
            val loginIntent = Intent(this, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(loginIntent)
            finish()
            return
        }

        val uri = intent?.data
        if (uri == null || !uri.scheme.equals("emiptv", ignoreCase = true)) {
            openHomeAndFinish()
            return
        }

        val host = uri.host?.lowercase().orEmpty()
        val segments = uri.pathSegments.orEmpty()

        when (host) {
            "home" -> openHomeAndFinish()
            "vod" -> {
                val type = segments.getOrNull(0)
                val streamId = segments.getOrNull(1)?.toIntOrNull()
                if (type.isNullOrBlank() || streamId == null || streamId <= 0) {
                    openHomeAndFinish()
                    return
                }
                routeToVodDetail(type, streamId)
            }
            "play" -> {
                val type = segments.getOrNull(0)
                val streamId = segments.getOrNull(1)?.toIntOrNull()
                if (type.isNullOrBlank() || streamId == null || streamId <= 0) {
                    openHomeAndFinish()
                    return
                }
                routeToPlayer(sessionManager, type, streamId)
            }
            else -> openHomeAndFinish()
        }
    }

    private fun routeToVodDetail(requestedType: String, streamId: Int) {
        lifecycleScope.launch {
            val stream = withContext(Dispatchers.IO) {
                (application as IptvApplication).database.streamDao().getStreamById(streamId)
            }
            if (stream == null) {
                openHomeAndFinish()
                return@launch
            }
            launchVodDetailWithBackStack(stream, requestedType)
            finish()
        }
    }

    private fun routeToPlayer(
        sessionManager: SessionManager,
        requestedType: String,
        streamId: Int
    ) {
        lifecycleScope.launch {
            val stream = withContext(Dispatchers.IO) {
                (application as IptvApplication).database.streamDao().getStreamById(streamId)
            }
            if (stream == null) {
                openHomeAndFinish()
                return@launch
            }

            val resolvedType = stream.streamType.ifBlank { requestedType }
            val watchProgressManager = WatchProgressManager(this@DeepLinkActivity)

            if (resolvedType == AppConstants.TYPE_SERIES) {
                val lastEp = watchProgressManager.getLastEpisode(stream.streamId)
                if (lastEp != null) {
                    val epUrl = sessionManager.buildSeriesStreamUrl(
                        lastEp.episodeId,
                        lastEp.containerExt
                    )
                    val playerIntent = Intent(this@DeepLinkActivity, PlayerActivity::class.java).apply {
                        putExtra(PlayerActivity.EXTRA_STREAM_ID, lastEp.episodeId)
                        putExtra(
                            PlayerActivity.EXTRA_STREAM_NAME,
                            lastEp.title.ifBlank { stream.name }
                        )
                        putExtra(PlayerActivity.EXTRA_STREAM_URL, epUrl)
                        putExtra(PlayerActivity.EXTRA_STREAM_TYPE, AppConstants.TYPE_SERIES)
                        putExtra(PlayerActivity.EXTRA_START_FROM_ZERO, false)
                    }
                    startActivity(playerIntent)
                } else {
                    launchVodDetailWithBackStack(stream, resolvedType)
                }
            } else {
                val ext = stream.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4"
                val vodUrl = sessionManager.buildVodStreamUrl(stream.streamId, ext)
                val playerIntent = Intent(this@DeepLinkActivity, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_STREAM_ID, stream.streamId)
                    putExtra(PlayerActivity.EXTRA_STREAM_NAME, stream.name)
                    putExtra(PlayerActivity.EXTRA_STREAM_URL, vodUrl)
                    putExtra(PlayerActivity.EXTRA_STREAM_TYPE, AppConstants.TYPE_MOVIE)
                    putExtra(PlayerActivity.EXTRA_START_FROM_ZERO, false)
                }
                startActivity(playerIntent)
            }
            finish()
        }
    }

    private fun launchVodDetailWithBackStack(stream: StreamEntity, fallbackType: String) {
        val homeIntent = Intent(this, HomeActivity::class.java)
        val detailIntent = Intent(this, VodDetailActivity::class.java).apply {
            putExtra(VodDetailActivity.EXTRA_STREAM_ID, stream.streamId)
            putExtra(VodDetailActivity.EXTRA_STREAM_NAME, stream.name)
            putExtra(VodDetailActivity.EXTRA_STREAM_ICON, stream.streamIcon)
            putExtra(
                VodDetailActivity.EXTRA_STREAM_TYPE,
                stream.streamType.ifBlank { fallbackType }
            )
            putExtra(
                VodDetailActivity.EXTRA_CONTAINER,
                stream.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4"
            )
        }
        TaskStackBuilder.create(this)
            .addNextIntent(homeIntent)
            .addNextIntent(detailIntent)
            .startActivities()
    }

    private fun openHomeAndFinish() {
        val homeIntent = Intent(this, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        startActivity(homeIntent)
        finish()
    }
}
