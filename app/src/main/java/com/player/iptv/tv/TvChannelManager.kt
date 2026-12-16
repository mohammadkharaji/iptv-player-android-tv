package com.player.iptv.tv

import android.annotation.SuppressLint
import android.content.ContentUris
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

    private const val CHANNEL_NAME_FEATURED = "فیلم‌ها و سریال‌های پیشنهادی"
    private const val CHANNEL_NAME_MOVIES = "فیلم‌های سینمایی"
    private const val CHANNEL_NAME_SERIES = "سریال‌ها"

    private const val APP_LINK_HOME = "emiptv://home"
    private const val MAX_FEATURED_ITEMS = 24
    private const val MAX_SECONDARY_ITEMS = 20

    fun isTvChannelsSupported(context: Context): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    fun syncChannels(
        context: Context,
        recentMovies: List<StreamEntity>,
        recentSeries: List<StreamEntity>
    ) {
        if (!isTvChannelsSupported(context)) return

        try {
            val featuredItems = interleaveStreams(recentMovies, recentSeries, MAX_FEATURED_ITEMS)
            if (featuredItems.isNotEmpty()) {
                val featuredChannelId = getOrCreateChannel(
                    context = context,
                    internalId = CHANNEL_ID_FEATURED,
                    displayName = CHANNEL_NAME_FEATURED,
                    makeBrowsable = true
                )
                if (featuredChannelId != null) {
                    replaceChannelPrograms(context, featuredChannelId, featuredItems)
                }
            }

            if (recentMovies.isNotEmpty()) {
                val moviesChannelId = getOrCreateChannel(
                    context = context,
                    internalId = CHANNEL_ID_MOVIES,
                    displayName = CHANNEL_NAME_MOVIES,
                    makeBrowsable = false
                )
                if (moviesChannelId != null) {
                    replaceChannelPrograms(
                        context,
                        moviesChannelId,
                        recentMovies.take(MAX_SECONDARY_ITEMS)
                    )
                }
            }

            if (recentSeries.isNotEmpty()) {
                val seriesChannelId = getOrCreateChannel(
                    context = context,
                    internalId = CHANNEL_ID_SERIES,
                    displayName = CHANNEL_NAME_SERIES,
                    makeBrowsable = false
                )
                if (seriesChannelId != null) {
                    replaceChannelPrograms(
                        context,
                        seriesChannelId,
                        recentSeries.take(MAX_SECONDARY_ITEMS)
                    )
                }
            }
        } catch (e: SecurityException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "TV channel permission/security error: ${e.message}")
        } catch (e: IllegalArgumentException) {
            if (BuildConfig.DEBUG) Log.w(TAG, "TV provider unavailable: ${e.message}")
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to sync TV channels: ${e.message}")
        }
    }

    fun clearAllChannels(context: Context) {
        if (!isTvChannelsSupported(context)) {
            PosterProxyProvider.clearCache(context)
            return
        }

        try {
            val projection = arrayOf(BaseColumns._ID)
            val channelIds = mutableListOf<Long>()
            context.contentResolver.query(
                TvContractCompat.Channels.CONTENT_URI,
                projection,
                null,
                null,
                null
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
                    null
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

    private fun getOrCreateChannel(
        context: Context,
        internalId: String,
        displayName: String,
        makeBrowsable: Boolean
    ): Long? {
        val existingId = findChannelId(context, internalId)
        if (existingId != null) {
            val updatedChannel = Channel.Builder()
                .setType(TvContractCompat.Channels.TYPE_PREVIEW)
                .setDisplayName(displayName)
                .setAppLinkIntentUri(Uri.parse(APP_LINK_HOME))
                .setInternalProviderId(internalId)
                .build()
            context.contentResolver.update(
                TvContractCompat.buildChannelUri(existingId),
                updatedChannel.toContentValues(),
                null,
                null
            )
            if (makeBrowsable) {
                TvContractCompat.requestChannelBrowsable(context, existingId)
            }
            return existingId
        }

        val channel = Channel.Builder()
            .setType(TvContractCompat.Channels.TYPE_PREVIEW)
            .setDisplayName(displayName)
            .setAppLinkIntentUri(Uri.parse(APP_LINK_HOME))
            .setInternalProviderId(internalId)
            .build()

        val channelUri = context.contentResolver.insert(
            TvContractCompat.Channels.CONTENT_URI,
            channel.toContentValues()
        ) ?: return null

        val channelId = ContentUris.parseId(channelUri)
        if (channelId <= 0L) return null

        storeChannelLogoSafe(context, channelId)
        if (makeBrowsable) {
            TvContractCompat.requestChannelBrowsable(context, channelId)
        }
        return channelId
    }

    private fun findChannelId(context: Context, internalId: String): Long? {
        val projection = arrayOf(
            BaseColumns._ID,
            TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID
        )
        context.contentResolver.query(
            TvContractCompat.Channels.CONTENT_URI,
            projection,
            null,
            null,
            null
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

    private fun storeChannelLogoSafe(context: Context, channelId: Long) {
        val bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.ic_launcher)
            ?: return
        try {
            ChannelLogoUtils.storeChannelLogo(context, channelId, bitmap)
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "Failed to store channel logo: ${e.message}")
        } finally {
            bitmap.recycle()
        }
    }

    private fun replaceChannelPrograms(
        context: Context,
        channelId: Long,
        streams: List<StreamEntity>
    ) {
        context.contentResolver.delete(
            TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
            null,
            null
        )

        val total = streams.size
        streams.forEachIndexed { index, stream ->
            val posterUri = PosterProxyProvider.cachePosterIfHttp(
                context,
                stream.streamId,
                stream.streamIcon
            ) ?: return@forEachIndexed

            val isSeries = stream.streamType == AppConstants.TYPE_SERIES
            val programType = if (isSeries) {
                TvContractCompat.PreviewPrograms.TYPE_TV_SERIES
            } else {
                TvContractCompat.PreviewPrograms.TYPE_MOVIE
            }
            val description = if (isSeries) "سریال" else "فیلم سینمایی"
            val deepLinkUri = Uri.parse("emiptv://vod/${stream.streamType}/${stream.streamId}")

            val builder = PreviewProgram.Builder()
                .setChannelId(channelId)
                .setType(programType)
                .setTitle(stream.name)
                .setDescription(description)
                .setPosterArtUri(posterUri)
                .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3)
                .setIntentUri(deepLinkUri)
                .setInternalProviderId("${stream.streamType}_${stream.streamId}")
                .setWeight(total - index)

            val ratingDouble = stream.rating?.trim()?.toDoubleOrNull()
            if (ratingDouble != null && ratingDouble > 0.0) {
                val starScore = (ratingDouble / 2.0).coerceIn(0.5, 5.0)
                builder
                    .setReviewRatingStyle(TvContractCompat.PreviewPrograms.REVIEW_RATING_STYLE_STARS)
                    .setReviewRating(String.format(Locale.US, "%.1f", starScore))
            }

            context.contentResolver.insert(
                TvContractCompat.PreviewPrograms.CONTENT_URI,
                builder.build().toContentValues()
            )
        }
    }

    private fun interleaveStreams(
        movies: List<StreamEntity>,
        series: List<StreamEntity>,
        limit: Int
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
