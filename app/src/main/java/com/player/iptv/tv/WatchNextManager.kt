package com.player.iptv.tv

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import android.util.Log
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import com.player.iptv.BuildConfig
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.dao.StreamDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Syncs in-progress movies and series from WatchProgressManager to Android TV / Google TV
 * Watch Next (Continue Watching) row.
 */
@SuppressLint("RestrictedApi")
object WatchNextManager {
    private const val TAG = "WatchNextManager"
    private const val MAX_WATCH_NEXT_PER_TYPE = 15

    internal data class ExistingWatchNextProgram(
        val rowId: Long,
        val browsable: Int,
        val lastEngagementMs: Long,
    )

    suspend fun syncWatchNext(
        context: Context,
        streamDao: StreamDao,
        progressManager: WatchProgressManager,
    ): Set<String> =
        withContext(Dispatchers.IO) {
            if (!TvChannelManager.isTvChannelsSupported(context)) return@withContext emptySet()

            val usedPosterFileNames = mutableSetOf<String>()
            try {
                currentCoroutineContext().ensureActive()
                progressManager.ensureMigratedAndLoaded()

                val movieIds =
                    progressManager
                        .getLastSeenIdsAsync(AppConstants.TYPE_MOVIE)
                        .take(MAX_WATCH_NEXT_PER_TYPE)
                val seriesIds =
                    progressManager
                        .getLastSeenIdsAsync(AppConstants.TYPE_SERIES)
                        .take(MAX_WATCH_NEXT_PER_TYPE)

                val moviesById =
                    if (movieIds.isNotEmpty()) {
                        streamDao.getStreamsByIds(movieIds, AppConstants.TYPE_MOVIE).associateBy { it.streamId }
                    } else {
                        emptyMap()
                    }
                val seriesById =
                    if (seriesIds.isNotEmpty()) {
                        streamDao.getStreamsByIds(seriesIds, AppConstants.TYPE_SERIES).associateBy { it.streamId }
                    } else {
                        emptyMap()
                    }

                currentCoroutineContext().ensureActive()
                val existingPrograms = loadExistingWatchNextPrograms(context)
                val desiredProviderIds = mutableSetOf<String>()

                // 1. Movies: CONTINUE if in-progress, remove if completed
                for (movieId in movieIds) {
                    currentCoroutineContext().ensureActive()
                    val movie = moviesById[movieId] ?: continue
                    val status = progressManager.getWatchStatusAsync(movieId, AppConstants.TYPE_MOVIE)
                    if (status.isWatched || !status.isInProgress) {
                        continue
                    }

                    val providerId = "movie_$movieId"
                    desiredProviderIds.add(providerId)

                    val lastEngagement =
                        progressManager
                            .getLastSeenTimestampAsync(AppConstants.TYPE_MOVIE, movieId)
                            .takeIf { it > 0L } ?: System.currentTimeMillis()

                    val existing = existingPrograms[providerId]
                    if (existing != null && existing.browsable == 0 && lastEngagement <= existing.lastEngagementMs) {
                        // Retain user-dismissed tombstone without resurrecting the card
                        continue
                    }

                    val posterUri =
                        PosterProxyProvider.cachePosterIfHttp(
                            context,
                            AppConstants.TYPE_MOVIE,
                            movie.streamId,
                            movie.streamIcon,
                        )
                    PosterProxyProvider.extractCachedFileName(context, posterUri)?.let {
                        usedPosterFileNames.add(it)
                    }

                    val builder =
                        WatchNextProgram
                            .Builder()
                            .setType(TvContractCompat.WatchNextPrograms.TYPE_MOVIE)
                            .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                            .setLastEngagementTimeUtcMillis(lastEngagement)
                            .setTitle(movie.name)
                            .setDescription(context.getString(R.string.watch_next_continue_movie))
                            .setPosterArtAspectRatio(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_2_3)
                            .setIntentUri(Uri.parse("emiptv://play/${AppConstants.TYPE_MOVIE}/$movieId"))
                            .setInternalProviderId(providerId)

                    if (posterUri != null) {
                        builder.setPosterArtUri(posterUri)
                    }
                    if (status.durationMs > 0L) {
                        builder.setDurationMillis(
                            status.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        )
                        builder.setLastPlaybackPositionMillis(
                            status.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        )
                    }

                    upsertWatchNextProgram(context, existing, builder.build())
                }

                // 2. Series: CONTINUE if last episode in-progress, NEXT if last episode finished & series not completed
                for (seriesId in seriesIds) {
                    currentCoroutineContext().ensureActive()
                    val series = seriesById[seriesId] ?: continue
                    val lastEp = progressManager.getLastEpisodeAsync(seriesId) ?: continue
                    val epStatus = progressManager.getWatchStatusAsync(lastEp.episodeId, AppConstants.TYPE_SERIES)

                    if (!epStatus.isInProgress && !epStatus.isWatched) {
                        continue
                    }

                    if (!epStatus.isInProgress &&
                        epStatus.isWatched &&
                        progressManager.isSeriesCompletedAsync(seriesId)
                    ) {
                        // Final episode finished -> omit from desiredProviderIds so Watch Next removes NEXT card
                        continue
                    }

                    val providerId = "series_$seriesId"
                    desiredProviderIds.add(providerId)

                    val lastEngagement =
                        progressManager
                            .getLastSeenTimestampAsync(AppConstants.TYPE_SERIES, seriesId)
                            .takeIf { it > 0L } ?: System.currentTimeMillis()

                    val existing = existingPrograms[providerId]
                    if (existing != null && existing.browsable == 0 && lastEngagement <= existing.lastEngagementMs) {
                        // Retain user-dismissed tombstone without resurrecting the card
                        continue
                    }

                    val posterUri =
                        PosterProxyProvider.cachePosterIfHttp(
                            context,
                            AppConstants.TYPE_SERIES,
                            series.streamId,
                            series.streamIcon,
                        )
                    PosterProxyProvider.extractCachedFileName(context, posterUri)?.let {
                        usedPosterFileNames.add(it)
                    }

                    val builder =
                        WatchNextProgram
                            .Builder()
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
                            .setDescription(
                                lastEp.title.ifBlank {
                                    context.getString(R.string.watch_next_continue_series)
                                },
                            ).setIntentUri(Uri.parse("emiptv://play/${AppConstants.TYPE_SERIES}/$seriesId"))
                        if (epStatus.durationMs > 0L) {
                            builder.setDurationMillis(
                                epStatus.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                            )
                            builder.setLastPlaybackPositionMillis(
                                epStatus.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                            )
                        }
                    } else {
                        // Finished non-final episode -> prompt next episode via VodDetailActivity
                        builder
                            .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT)
                            .setDescription(context.getString(R.string.watch_next_next_episode))
                            .setIntentUri(Uri.parse("emiptv://vod/${AppConstants.TYPE_SERIES}/$seriesId"))
                    }

                    upsertWatchNextProgram(context, existing, builder.build())
                }

                // 3. Remove completed or stale Watch Next entries
                for ((providerId, existing) in existingPrograms) {
                    if (providerId !in desiredProviderIds) {
                        context.contentResolver.delete(
                            TvContractCompat.buildWatchNextProgramUri(existing.rowId),
                            null,
                            null,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                if (BuildConfig.DEBUG) Log.w(TAG, "Watch Next permission/security error: ${e.message}")
            } catch (e: IllegalArgumentException) {
                if (BuildConfig.DEBUG) Log.w(TAG, "Watch Next provider unavailable: ${e.message}")
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) Log.w(TAG, "Failed to sync Watch Next: ${e.message}")
            }
            usedPosterFileNames
        }

    fun clearAll(context: Context) {
        if (!TvChannelManager.isTvChannelsSupported(context)) return

        try {
            val projection = arrayOf(BaseColumns._ID)
            val rowIds = mutableListOf<Long>()
            context.contentResolver
                .query(
                    TvContractCompat.WatchNextPrograms.CONTENT_URI,
                    projection,
                    null,
                    null,
                    null,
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
                    null,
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

    private fun loadExistingWatchNextPrograms(context: Context): Map<String, ExistingWatchNextProgram> {
        val result = mutableMapOf<String, ExistingWatchNextProgram>()
        val projection =
            arrayOf(
                BaseColumns._ID,
                TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
                TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE,
                TvContractCompat.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            )
        context.contentResolver
            .query(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                projection,
                null,
                null,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(BaseColumns._ID)
                val providerIdx =
                    cursor.getColumnIndex(
                        TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
                    )
                val browsableIdx =
                    cursor.getColumnIndex(
                        TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE,
                    )
                val engagementIdx =
                    cursor.getColumnIndex(
                        TvContractCompat.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
                    )
                if (idIdx >= 0 && providerIdx >= 0) {
                    while (cursor.moveToNext()) {
                        val providerId = cursor.getString(providerIdx)
                        if (!providerId.isNullOrEmpty()) {
                            val browsable =
                                if (browsableIdx >= 0 && !cursor.isNull(browsableIdx)) {
                                    cursor.getInt(browsableIdx)
                                } else {
                                    1
                                }
                            val lastEngagement =
                                if (engagementIdx >= 0 && !cursor.isNull(engagementIdx)) {
                                    cursor.getLong(engagementIdx)
                                } else {
                                    0L
                                }
                            result[providerId] =
                                ExistingWatchNextProgram(
                                    rowId = cursor.getLong(idIdx),
                                    browsable = browsable,
                                    lastEngagementMs = lastEngagement,
                                )
                        }
                    }
                }
            }
        return result
    }

    private fun upsertWatchNextProgram(
        context: Context,
        existing: ExistingWatchNextProgram?,
        program: WatchNextProgram,
    ) {
        val values = program.toContentValues()
        if (existing != null) {
            if (existing.browsable == 0) {
                context.contentResolver.delete(
                    TvContractCompat.buildWatchNextProgramUri(existing.rowId),
                    null,
                    null,
                )
                context.contentResolver.insert(
                    TvContractCompat.WatchNextPrograms.CONTENT_URI,
                    values,
                )
            } else {
                context.contentResolver.update(
                    TvContractCompat.buildWatchNextProgramUri(existing.rowId),
                    values,
                    null,
                    null,
                )
            }
        } else {
            context.contentResolver.insert(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                values,
            )
        }
    }
}
