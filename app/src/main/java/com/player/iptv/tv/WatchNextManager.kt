package com.player.iptv.tv

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import android.util.Log
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import com.player.iptv.BuildConfig
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.dao.StreamDao

/**
 * Syncs in-progress movies and series from WatchProgressManager to Android TV / Google TV
 * Watch Next (Continue Watching) row.
 */
@SuppressLint("RestrictedApi")
object WatchNextManager {

    private const val TAG = "WatchNextManager"
    private const val MAX_WATCH_NEXT_PER_TYPE = 15

    suspend fun syncWatchNext(
        context: Context,
        streamDao: StreamDao,
        progressManager: WatchProgressManager
    ) {
        if (!TvChannelManager.isTvChannelsSupported(context)) return

        try {
            val movieIds = progressManager.getLastSeenIds(AppConstants.TYPE_MOVIE)
                .take(MAX_WATCH_NEXT_PER_TYPE)
            val seriesIds = progressManager.getLastSeenIds(AppConstants.TYPE_SERIES)
                .take(MAX_WATCH_NEXT_PER_TYPE)

            val allIds = (movieIds + seriesIds).distinct()
            val streamsById = if (allIds.isNotEmpty()) {
                streamDao.getStreamsByIds(allIds).associateBy { it.streamId }
            } else {
                emptyMap()
            }

            val existingPrograms = loadExistingWatchNextPrograms(context)
            val desiredProviderIds = mutableSetOf<String>()

            // 1. Movies: CONTINUE if in-progress, remove if completed
            for (movieId in movieIds) {
                val movie = streamsById[movieId] ?: continue
                val status = progressManager.getWatchStatus(movieId)
                if (status.isWatched || !status.isInProgress) {
                    continue
                }

                val providerId = "movie_$movieId"
                desiredProviderIds.add(providerId)

                val posterUri = PosterProxyProvider.cachePosterIfHttp(
                    context,
                    movie.streamId,
                    movie.streamIcon
                )
                val lastEngagement = progressManager
                    .getLastSeenTimestamp(AppConstants.TYPE_MOVIE, movieId)
                    .takeIf { it > 0L } ?: System.currentTimeMillis()

                val builder = WatchNextProgram.Builder()
                    .setType(TvContractCompat.WatchNextPrograms.TYPE_MOVIE)
                    .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                    .setLastEngagementTimeUtcMillis(lastEngagement)
                    .setTitle(movie.name)
                    .setDescription("ادامه تماشای فیلم")
                    .setPosterArtAspectRatio(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_2_3)
                    .setIntentUri(Uri.parse("emiptv://play/${AppConstants.TYPE_MOVIE}/$movieId"))
                    .setInternalProviderId(providerId)

                if (posterUri != null) {
                    builder.setPosterArtUri(posterUri)
                }
                if (status.durationMs > 0L) {
                    builder.setDurationMillis(
                        status.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    )
                    builder.setLastPlaybackPositionMillis(
                        status.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    )
                }

                upsertWatchNextProgram(context, existingPrograms[providerId], builder.build())
            }

            // 2. Series: CONTINUE if last episode in-progress, NEXT if last episode finished
            for (seriesId in seriesIds) {
                val series = streamsById[seriesId] ?: continue
                val lastEp = progressManager.getLastEpisode(seriesId) ?: continue
                val epStatus = progressManager.getWatchStatus(lastEp.episodeId)

                if (!epStatus.isInProgress && !epStatus.isWatched) {
                    continue
                }

                val providerId = "series_$seriesId"
                desiredProviderIds.add(providerId)

                val posterUri = PosterProxyProvider.cachePosterIfHttp(
                    context,
                    series.streamId,
                    series.streamIcon
                )
                val lastEngagement = progressManager
                    .getLastSeenTimestamp(AppConstants.TYPE_SERIES, seriesId)
                    .takeIf { it > 0L } ?: System.currentTimeMillis()

                val builder = WatchNextProgram.Builder()
                    .setType(TvContractCompat.WatchNextPrograms.TYPE_TV_EPISODE)
                    .setLastEngagementTimeUtcMillis(lastEngagement)
                    .setTitle(series.name)
                    .setPosterArtAspectRatio(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_2_3)
                    .setInternalProviderId(providerId)

                if (posterUri != null) {
                    builder.setPosterArtUri(posterUri)
                }

                if (epStatus.isInProgress) {
                    builder
                        .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                        .setDescription(lastEp.title.ifBlank { "ادامه تماشای سریال" })
                        .setIntentUri(Uri.parse("emiptv://play/${AppConstants.TYPE_SERIES}/$seriesId"))
                    if (epStatus.durationMs > 0L) {
                        builder.setDurationMillis(
                            epStatus.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        )
                        builder.setLastPlaybackPositionMillis(
                            epStatus.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        )
                    }
                } else {
                    // Finished last episode -> prompt next episode via VodDetailActivity
                    builder
                        .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT)
                        .setDescription("قسمت بعدی سریال")
                        .setIntentUri(Uri.parse("emiptv://vod/${AppConstants.TYPE_SERIES}/$seriesId"))
                }

                upsertWatchNextProgram(context, existingPrograms[providerId], builder.build())
            }

            // 3. Remove completed or stale Watch Next entries
            for ((providerId, rowId) in existingPrograms) {
                if (providerId !in desiredProviderIds) {
                    context.contentResolver.delete(
                        TvContractCompat.buildWatchNextProgramUri(rowId),
                        null,
                        null
                    )
                }
            }
        } catch (e: SecurityException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Watch Next permission/security error: ${e.message}")
        } catch (e: IllegalArgumentException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Watch Next provider unavailable: ${e.message}")
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to sync Watch Next: ${e.message}")
        }
    }

    fun clearAll(context: Context) {
        if (!TvChannelManager.isTvChannelsSupported(context)) return

        try {
            val projection = arrayOf(BaseColumns._ID)
            val rowIds = mutableListOf<Long>()
            context.contentResolver.query(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(BaseColumns._ID)
                if (idIdx >= 0) {
                    while (cursor.moveToNext()) {
                        rowIds.add(cursor.getLong(idIdx))
                    }
                }
            }

            for (rowId in rowIds) {
                context.contentResolver.delete(
                    TvContractCompat.buildWatchNextProgramUri(rowId),
                    null,
                    null
                )
            }
        } catch (e: SecurityException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Security error clearing Watch Next: ${e.message}")
        } catch (e: IllegalArgumentException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Watch Next provider unavailable on clear: ${e.message}")
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Error clearing Watch Next: ${e.message}")
        }
    }

    private fun loadExistingWatchNextPrograms(context: Context): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        val projection = arrayOf(
            BaseColumns._ID,
            TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID
        )
        context.contentResolver.query(
            TvContractCompat.WatchNextPrograms.CONTENT_URI,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(BaseColumns._ID)
            val providerIdx = cursor.getColumnIndex(
                TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID
            )
            if (idIdx >= 0 && providerIdx >= 0) {
                while (cursor.moveToNext()) {
                    val providerId = cursor.getString(providerIdx)
                    if (!providerId.isNullOrEmpty()) {
                        result[providerId] = cursor.getLong(idIdx)
                    }
                }
            }
        }
        return result
    }

    private fun upsertWatchNextProgram(
        context: Context,
        existingRowId: Long?,
        program: WatchNextProgram
    ) {
        val values = program.toContentValues()
        if (existingRowId != null) {
            context.contentResolver.update(
                TvContractCompat.buildWatchNextProgramUri(existingRowId),
                values,
                null,
                null
            )
        } else {
            context.contentResolver.insert(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                values
            )
        }
    }
}
