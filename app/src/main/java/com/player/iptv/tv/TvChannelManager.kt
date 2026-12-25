package com.player.iptv.tv

import android.annotation.SuppressLint
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns
import android.util.Log
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.ChannelLogoUtils
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import com.player.iptv.BuildConfig
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.entity.StreamEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale

/**
 * Manages Android TV Home Screen Preview Channels (API 26+ / Leanback).
 * Publishes a default browsable featured VOD channel plus optional Movies and Series channels.
 */
@SuppressLint("RestrictedApi")
object TvChannelManager {
    private const val TAG = "TvChannelManager"

    private const val CHANNEL_ID_FEATURED = "channel_featured_vod"
    private const val CHANNEL_ID_MOVIES = "channel_movies"
    private const val CHANNEL_ID_SERIES = "channel_series"

    private const val APP_LINK_HOME = "emiptv://home"
    private const val MAX_FEATURED_ITEMS = 24
    private const val MAX_SECONDARY_ITEMS = 20
    private const val POSTER_CONCURRENCY = 4

    fun isTvChannelsSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    suspend fun syncChannels(
        context: Context,
        recentMovies: List<StreamEntity>,
        recentSeries: List<StreamEntity>,
    ): Set<String> {
        if (!isTvChannelsSupported(context)) return emptySet()

        val usedPosterFileNames = mutableSetOf<String>()
        try {
            currentCoroutineContext().ensureActive()

            val featuredItems = interleaveStreams(recentMovies, recentSeries, MAX_FEATURED_ITEMS)
            val moviesItems = recentMovies.take(MAX_SECONDARY_ITEMS)
            val seriesItems = recentSeries.take(MAX_SECONDARY_ITEMS)

            val uniqueStreams =
                (featuredItems + moviesItems + seriesItems)
                    .distinctBy { it.streamType to it.streamId }

            if (uniqueStreams.isEmpty()) return emptySet()

            // Download & cache posters in parallel (bounded concurrency), deduped across channels
            val semaphore = Semaphore(POSTER_CONCURRENCY)
            val posterUriMap =
                coroutineScope {
                    uniqueStreams
                        .map { stream ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    currentCoroutineContext().ensureActive()
                                    val cached =
                                        PosterProxyProvider.cachePosterIfHttp(
                                            context,
                                            stream.streamType,
                                            stream.streamId,
                                            stream.streamIcon,
                                        )
                                    val resolved = cached ?: fallbackPosterUri(context, stream.streamType)
                                    (stream.streamType to stream.streamId) to (cached to resolved)
                                }
                            }
                        }.awaitAll()
                        .toMap()
                }

            posterUriMap.values.forEach { (cachedUri, _) ->
                PosterProxyProvider.extractCachedFileName(context, cachedUri)?.let {
                    usedPosterFileNames.add(it)
                }
            }

            currentCoroutineContext().ensureActive()

            if (featuredItems.isNotEmpty()) {
                val featuredChannelId =
                    getOrCreateChannel(
                        context = context,
                        internalId = CHANNEL_ID_FEATURED,
                        displayName = context.getString(R.string.tv_channel_featured),
                        makeBrowsable = true,
                    )
                if (featuredChannelId != null) {
                    replaceChannelPrograms(context, featuredChannelId, featuredItems, posterUriMap)
                }
            }

            currentCoroutineContext().ensureActive()

            if (moviesItems.isNotEmpty()) {
                val moviesChannelId =
                    getOrCreateChannel(
                        context = context,
                        internalId = CHANNEL_ID_MOVIES,
                        displayName = context.getString(R.string.tv_channel_movies),
                        makeBrowsable = false,
                    )
                if (moviesChannelId != null) {
                    replaceChannelPrograms(context, moviesChannelId, moviesItems, posterUriMap)
                }
            }

            currentCoroutineContext().ensureActive()

            if (seriesItems.isNotEmpty()) {
                val seriesChannelId =
                    getOrCreateChannel(
                        context = context,
                        internalId = CHANNEL_ID_SERIES,
                        displayName = context.getString(R.string.tv_channel_series),
                        makeBrowsable = false,
                    )
                if (seriesChannelId != null) {
                    replaceChannelPrograms(context, seriesChannelId, seriesItems, posterUriMap)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "TV channel permission/security error: ${e.message}")
        } catch (e: IllegalArgumentException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "TV provider unavailable: ${e.message}")
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to sync TV channels: ${e.message}")
        }
        return usedPosterFileNames
    }

    fun clearAllChannels(context: Context) {
        if (!isTvChannelsSupported(context)) {
            PosterProxyProvider.clearCache(context)
            return
        }

        try {
            val projection = arrayOf(BaseColumns._ID)
            val channelIds = mutableListOf<Long>()
            context.contentResolver
                .query(
                    TvContractCompat.Channels.CONTENT_URI,
                    projection,
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(BaseColumns._ID)
                    if (idIdx >= 0) {
                        while (cursor.moveToNext()) {
                            channelIds.add(cursor.getLong(idIdx))
                        }
                    }
                }

            for (channelId in channelIds) {
                context.contentResolver.delete(
                    TvContractCompat.buildChannelUri(channelId),
                    null,
                    null,
                )
            }
        } catch (e: SecurityException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Security error clearing channels: ${e.message}")
        } catch (e: IllegalArgumentException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "TV provider unavailable on clear: ${e.message}")
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Error clearing TV channels: ${e.message}")
        } finally {
            PosterProxyProvider.clearCache(context)
        }
    }

    internal fun fallbackPosterUri(
        context: Context,
        streamType: String,
    ): Uri {
        val resId =
            if (streamType == AppConstants.TYPE_SERIES) {
                R.drawable.art_apple_series
            } else {
                R.drawable.art_apple_movies
            }
        return Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/$resId")
    }

    private fun getOrCreateChannel(
        context: Context,
        internalId: String,
        displayName: String,
        makeBrowsable: Boolean,
    ): Long? {
        val existingId = findChannelId(context, internalId)
        if (existingId != null) {
            val updatedChannel =
                Channel
                    .Builder()
                    .setType(TvContractCompat.Channels.TYPE_PREVIEW)
                    .setDisplayName(displayName)
                    .setAppLinkIntentUri(Uri.parse(APP_LINK_HOME))
                    .setInternalProviderId(internalId)
                    .build()
            context.contentResolver.update(
                TvContractCompat.buildChannelUri(existingId),
                updatedChannel.toContentValues(),
                null,
                null,
            )
            // Do not call requestChannelBrowsable on existing channels so user visibility choice is preserved
            return existingId
        }

        val channel =
            Channel
                .Builder()
                .setType(TvContractCompat.Channels.TYPE_PREVIEW)
                .setDisplayName(displayName)
                .setAppLinkIntentUri(Uri.parse(APP_LINK_HOME))
                .setInternalProviderId(internalId)
                .build()

        val channelUri =
            context.contentResolver.insert(
                TvContractCompat.Channels.CONTENT_URI,
                channel.toContentValues(),
            ) ?: return null

        val channelId = ContentUris.parseId(channelUri)
        if (channelId <= 0L) return null

        storeChannelLogoSafe(context, channelId)
        if (makeBrowsable) {
            TvContractCompat.requestChannelBrowsable(context, channelId)
        }
        return channelId
    }

    private fun findChannelId(
        context: Context,
        internalId: String,
    ): Long? {
        val projection =
            arrayOf(
                BaseColumns._ID,
                TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID,
            )
        context.contentResolver
            .query(
                TvContractCompat.Channels.CONTENT_URI,
                projection,
                null,
                null,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(BaseColumns._ID)
                val providerIdx = cursor.getColumnIndex(TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
                if (idIdx >= 0 && providerIdx >= 0) {
                    while (cursor.moveToNext()) {
                        if (cursor.getString(providerIdx) == internalId) {
                            return cursor.getLong(idIdx)
                        }
                    }
                }
            }
        return null
    }

    private fun storeChannelLogoSafe(
        context: Context,
        channelId: Long,
    ) {
        val bitmap =
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_launcher)
                ?: return
        try {
            ChannelLogoUtils.storeChannelLogo(context, channelId, bitmap)
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to store channel logo: ${e.message}")
        } finally {
            bitmap.recycle()
        }
    }

    private fun loadExistingProgramsByProviderId(
        context: Context,
        channelId: Long,
    ): MutableMap<String, Long> {
        val existing = mutableMapOf<String, Long>()
        val projection =
            arrayOf(
                BaseColumns._ID,
                TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            )
        context.contentResolver
            .query(
                TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
                projection,
                null,
                null,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(BaseColumns._ID)
                val providerIdx =
                    cursor.getColumnIndex(
                        TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
                    )
                if (idIdx >= 0 && providerIdx >= 0) {
                    while (cursor.moveToNext()) {
                        val providerId = cursor.getString(providerIdx)
                        if (!providerId.isNullOrEmpty()) {
                            existing[providerId] = cursor.getLong(idIdx)
                        }
                    }
                }
            }
        return existing
    }

    private fun buildProgramValues(
        context: Context,
        channelId: Long,
        stream: StreamEntity,
        weight: Int,
        posterUri: Uri,
    ): ContentValues {
        val isSeries = stream.streamType == AppConstants.TYPE_SERIES
        val programType =
            if (isSeries) {
                TvContractCompat.PreviewPrograms.TYPE_TV_SERIES
            } else {
                TvContractCompat.PreviewPrograms.TYPE_MOVIE
            }
        val description =
            context.getString(
                if (isSeries) R.string.tv_program_type_series else R.string.tv_program_type_movie,
            )
        val deepLinkUri = Uri.parse("emiptv://vod/${stream.streamType}/${stream.streamId}")

        val builder =
            PreviewProgram
                .Builder()
                .setChannelId(channelId)
                .setType(programType)
                .setTitle(stream.name)
                .setDescription(description)
                .setPosterArtUri(posterUri)
                .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3)
                .setIntentUri(deepLinkUri)
                .setInternalProviderId("${stream.streamType}_${stream.streamId}")
                .setWeight(weight)

        val ratingDouble =
            stream.ratingScore.takeIf { it > 0.0 }
                ?: stream.rating?.trim()?.toDoubleOrNull()
        if (ratingDouble != null && ratingDouble > 0.0) {
            val starScore = (ratingDouble / 2.0).coerceIn(0.5, 5.0)
            builder
                .setReviewRatingStyle(TvContractCompat.PreviewPrograms.REVIEW_RATING_STYLE_STARS)
                .setReviewRating(String.format(Locale.US, "%.1f", starScore))
        }

        return builder.build().toContentValues()
    }

    private fun replaceChannelPrograms(
        context: Context,
        channelId: Long,
        streams: List<StreamEntity>,
        posterUriMap: Map<Pair<String, Int>, Pair<Uri?, Uri>>,
    ) {
        val total = streams.size
        val preparedPrograms =
            streams.mapIndexed { index, stream ->
                val providerId = "${stream.streamType}_${stream.streamId}"
                val posterUri =
                    posterUriMap[stream.streamType to stream.streamId]?.second
                        ?: fallbackPosterUri(context, stream.streamType)
                val values = buildProgramValues(context, channelId, stream, total - index, posterUri)
                providerId to values
            }

        val existingByProviderId = loadExistingProgramsByProviderId(context, channelId)
        val ops = ArrayList<ContentProviderOperation>(preparedPrograms.size + existingByProviderId.size)

        for ((providerId, values) in preparedPrograms) {
            val existingRowId = existingByProviderId.remove(providerId)
            if (existingRowId != null) {
                ops.add(
                    ContentProviderOperation
                        .newUpdate(
                            TvContractCompat.buildPreviewProgramUri(existingRowId),
                        ).withValues(values)
                        .build(),
                )
            } else {
                ops.add(
                    ContentProviderOperation
                        .newInsert(TvContractCompat.PreviewPrograms.CONTENT_URI)
                        .withValues(values)
                        .build(),
                )
            }
        }

        for (staleRowId in existingByProviderId.values) {
            ops.add(
                ContentProviderOperation
                    .newDelete(
                        TvContractCompat.buildPreviewProgramUri(staleRowId),
                    ).build(),
            )
        }

        if (ops.isEmpty()) return

        try {
            context.contentResolver.applyBatch(TvContractCompat.AUTHORITY, ops)
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "applyBatch failed for channel $channelId, falling back: ${e.message}")
            }
            context.contentResolver.delete(
                TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
                null,
                null,
            )
            for ((_, values) in preparedPrograms) {
                context.contentResolver.insert(
                    TvContractCompat.PreviewPrograms.CONTENT_URI,
                    values,
                )
            }
        }
    }

    private fun interleaveStreams(
        movies: List<StreamEntity>,
        series: List<StreamEntity>,
        limit: Int,
    ): List<StreamEntity> {
        val result = ArrayList<StreamEntity>(limit)
        var mIdx = 0
        var sIdx = 0
        while (result.size < limit && (mIdx < movies.size || sIdx < series.size)) {
            if (mIdx < movies.size) {
                result.add(movies[mIdx++])
            }
            if (result.size < limit && sIdx < series.size) {
                result.add(series[sIdx++])
            }
        }
        return result
    }
}
