package com.player.iptv.util

import android.content.Context
import android.content.Intent
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.model.SeriesInfoResponse

object EpisodeQueueBuilder {
    data class QueueExtras(
        val ids: IntArray,
        val titles: ArrayList<String>,
        val urls: ArrayList<String>,
        val exts: ArrayList<String>,
    )

    fun buildQueueFromEpisodeId(
        seriesName: String,
        startEpisodeId: Int,
        seriesDetails: SeriesInfoResponse?,
        sessionManager: SessionManager,
        context: Context? = null,
    ): QueueExtras? {
        val episodesMap = seriesDetails?.episodes ?: return null
        val allOrdered =
            episodesMap.keys
                .sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
                .flatMap { key -> episodesMap[key].orEmpty() }
        if (allOrdered.isEmpty()) return null

        val startIndex = allOrdered.indexOfFirst { it.id?.toIntOrNull() == startEpisodeId }
        if (startIndex < 0) return null

        val endIndex = minOf(allOrdered.size, startIndex + AppConstants.MAX_EPISODE_QUEUE_SIZE)
        val remaining = allOrdered.subList(startIndex, endIndex)
        val valid =
            remaining.mapNotNull { ep ->
                val qId = ep.id?.toIntOrNull() ?: return@mapNotNull null
                val qExt = ep.containerExtension?.takeIf { it.isNotBlank() } ?: "mp4"
                val qTitle =
                    context?.getString(
                        R.string.episode_full_title,
                        seriesName,
                        ep.season,
                        ep.episodeNum,
                    ) ?: "$seriesName - فصل ${ep.season} قسمت ${ep.episodeNum}"
                val qUrl = sessionManager.buildSeriesStreamUrl(qId, qExt)
                Quad(qId, qTitle, qUrl, qExt)
            }
        if (valid.isEmpty()) return null

        return QueueExtras(
            ids = IntArray(valid.size) { valid[it].id },
            titles = ArrayList<String>(valid.size).apply { valid.forEach { add(it.title) } },
            urls = ArrayList<String>(valid.size).apply { valid.forEach { add(it.url) } },
            exts = ArrayList<String>(valid.size).apply { valid.forEach { add(it.ext) } },
        )
    }

    fun applyToIntent(
        intent: Intent,
        seriesId: Int,
        queue: QueueExtras?,
    ) {
        intent.putExtra(AppConstants.EXTRA_SERIES_ID, seriesId)
        if (queue != null && queue.ids.isNotEmpty()) {
            intent.putExtra(AppConstants.EXTRA_EPISODE_QUEUE_IDS, queue.ids)
            intent.putStringArrayListExtra(AppConstants.EXTRA_EPISODE_QUEUE_TITLES, queue.titles)
            intent.putStringArrayListExtra(AppConstants.EXTRA_EPISODE_QUEUE_URLS, queue.urls)
            intent.putStringArrayListExtra(AppConstants.EXTRA_EPISODE_QUEUE_EXTS, queue.exts)
            intent.putExtra(AppConstants.EXTRA_EPISODE_QUEUE_INDEX, 0)
        }
    }

    private data class Quad(
        val id: Int,
        val title: String,
        val url: String,
        val ext: String,
    )
}
