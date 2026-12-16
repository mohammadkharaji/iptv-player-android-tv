package com.player.iptv.core.session

import android.content.Context
import android.content.SharedPreferences

class WatchProgressManager(context: Context) {

    data class WatchStatus(
        val isWatched: Boolean,
        val isInProgress: Boolean,
        val progressPercent: Int,
        val positionMs: Long,
        val durationMs: Long
    )

    private val prefs: SharedPreferences =
        context.getSharedPreferences("iptv_watch_progress", Context.MODE_PRIVATE)

    fun saveProgress(streamId: Int, positionMs: Long, durationMs: Long, commitSync: Boolean = false) {
        if (streamId <= 0 || durationMs <= 0L) return
        val ratio = positionMs.toFloat() / durationMs.toFloat()
        val editor = prefs.edit()
        editor.putLong("dur_$streamId", durationMs)

        if (ratio >= 0.88f) {
            editor.putBoolean("watched_$streamId", true)
            editor.putLong("pos_$streamId", 0L)
        } else if (positionMs >= 5_000L) {
            editor.putLong("pos_$streamId", positionMs)
        }

        if (commitSync) {
            editor.commit()
        } else {
            editor.apply()
        }
    }

    fun markCompleted(streamId: Int) {
        if (streamId <= 0) return
        prefs.edit()
            .putBoolean("watched_$streamId", true)
            .putLong("pos_$streamId", 0L)
            .apply()
    }

    fun getResumePosition(streamId: Int): Long {
        if (streamId <= 0) return 0L
        val pos = prefs.getLong("pos_$streamId", 0L)
        return if (pos >= 5_000L) pos else 0L
    }

    fun resetResumePosition(streamId: Int) {
        if (streamId <= 0) return
        prefs.edit().putLong("pos_$streamId", 0L).commit()
    }

    data class LastEpisodeInfo(
        val episodeId: Int,
        val title: String,
        val containerExt: String
    )

    fun recordLastEpisode(seriesId: Int, episodeId: Int, title: String, containerExt: String) {
        if (seriesId <= 0 || episodeId <= 0) return
        prefs.edit()
            .putInt("last_ep_id_$seriesId", episodeId)
            .putString("last_ep_title_$seriesId", title)
            .putString("last_ep_ext_$seriesId", containerExt)
            .apply()
    }

    fun getLastEpisode(seriesId: Int): LastEpisodeInfo? {
        if (seriesId <= 0) return null
        val epId = prefs.getInt("last_ep_id_$seriesId", -1)
        if (epId <= 0) return null
        val title = prefs.getString("last_ep_title_$seriesId", "") ?: ""
        val ext = prefs.getString("last_ep_ext_$seriesId", "mp4") ?: "mp4"
        return LastEpisodeInfo(epId, title, ext)
    }

    fun getWatchStatus(streamId: Int): WatchStatus {
        if (streamId <= 0) return WatchStatus(false, false, 0, 0L, 0L)
        val watched = prefs.getBoolean("watched_$streamId", false)
        val pos = prefs.getLong("pos_$streamId", 0L)
        val dur = prefs.getLong("dur_$streamId", 0L)

        val percent = when {
            watched -> 100
            dur > 0L && pos > 0L -> ((pos * 100L) / dur).toInt().coerceIn(1, 99)
            else -> 0
        }

        val inProgress = !watched && pos >= 5_000L
        return WatchStatus(
            isWatched = watched,
            isInProgress = inProgress,
            progressPercent = percent,
            positionMs = pos,
            durationMs = dur
        )
    }

    fun recordLastSeen(type: String, streamId: Int) {
        if (streamId <= 0) return
        prefs.edit()
            .putLong("last_seen_${type}_$streamId", System.currentTimeMillis())
            .apply()
    }

    fun removeFromLastSeen(type: String, streamId: Int) {
        if (streamId <= 0) return
        prefs.edit()
            .remove("last_seen_${type}_$streamId")
            .apply()
    }

    fun getLastSeenTimestamp(contentType: String, streamId: Int): Long {
        if (streamId <= 0) return 0L
        return prefs.getLong("last_seen_${contentType}_$streamId", 0L)
    }

    fun getLastSeenIds(type: String): List<Int> {
        val prefix = "last_seen_${type}_"
        return prefs.all.entries
            .mapNotNull { (key, value) ->
                if (key.startsWith(prefix) && value is Long) {
                    val id = key.removePrefix(prefix).toIntOrNull()
                    if (id != null) id to value else null
                } else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }
}
