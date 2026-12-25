package com.player.iptv.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.player.iptv.data.db.entity.WatchProgressEntity

@Dao
interface WatchProgressDao {
    @Query("SELECT * FROM watch_progress")
    suspend fun getAll(): List<WatchProgressEntity>

    @Query("SELECT * FROM watch_progress WHERE streamId = :streamId AND streamType = :streamType LIMIT 1")
    suspend fun getProgress(
        streamId: Int,
        streamType: String,
    ): WatchProgressEntity?

    @Query("SELECT * FROM watch_progress WHERE streamId IN (:streamIds) AND streamType = :streamType")
    suspend fun getProgressForIds(
        streamIds: List<Int>,
        streamType: String,
    ): List<WatchProgressEntity>

    @Query("SELECT streamId FROM watch_progress WHERE streamType = :streamType AND lastSeenAt > 0 ORDER BY lastSeenAt DESC")
    suspend fun getLastSeenIds(streamType: String): List<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: WatchProgressEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<WatchProgressEntity>)

    @Query(
        "UPDATE watch_progress SET positionMs = :positionMs, durationMs = :durationMs, watched = :watched, updatedAt = :updatedAt " +
            "WHERE streamId = :streamId AND streamType = :streamType",
    )
    suspend fun updatePlaybackColumns(
        streamId: Int,
        streamType: String,
        positionMs: Long,
        durationMs: Long,
        watched: Boolean,
        updatedAt: Long,
    )

    @Transaction
    suspend fun upsertPlaybackProgress(
        streamId: Int,
        streamType: String,
        positionMs: Long,
        durationMs: Long,
        watched: Boolean,
        updatedAt: Long,
    ) {
        val inserted =
            insertIgnore(
                WatchProgressEntity(
                    streamId = streamId,
                    streamType = streamType,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    watched = watched,
                    updatedAt = updatedAt,
                ),
            )
        if (inserted == -1L) {
            updatePlaybackColumns(streamId, streamType, positionMs, durationMs, watched, updatedAt)
        }
    }

    @Query(
        "UPDATE watch_progress SET watched = 1, positionMs = 0, updatedAt = :updatedAt " +
            "WHERE streamId = :streamId AND streamType = :streamType",
    )
    suspend fun updateCompletedColumns(
        streamId: Int,
        streamType: String,
        updatedAt: Long,
    )

    @Transaction
    suspend fun markCompleted(
        streamId: Int,
        streamType: String,
        updatedAt: Long,
    ) {
        val inserted =
            insertIgnore(
                WatchProgressEntity(
                    streamId = streamId,
                    streamType = streamType,
                    positionMs = 0L,
                    watched = true,
                    updatedAt = updatedAt,
                ),
            )
        if (inserted == -1L) {
            updateCompletedColumns(streamId, streamType, updatedAt)
        }
    }

    @Query("UPDATE watch_progress SET positionMs = 0, updatedAt = :updatedAt WHERE streamId = :streamId AND streamType = :streamType")
    suspend fun resetResumePosition(
        streamId: Int,
        streamType: String,
        updatedAt: Long,
    )

    @Query("UPDATE watch_progress SET lastSeenAt = :lastSeenAt WHERE streamId = :streamId AND streamType = :streamType")
    suspend fun updateLastSeenAt(
        streamId: Int,
        streamType: String,
        lastSeenAt: Long,
    )

    @Transaction
    suspend fun recordLastSeen(
        streamId: Int,
        streamType: String,
        lastSeenAt: Long,
    ) {
        val inserted =
            insertIgnore(
                WatchProgressEntity(
                    streamId = streamId,
                    streamType = streamType,
                    lastSeenAt = lastSeenAt,
                ),
            )
        if (inserted == -1L) {
            updateLastSeenAt(streamId, streamType, lastSeenAt)
        }
    }

    @Query("UPDATE watch_progress SET lastSeenAt = 0 WHERE streamId = :streamId AND streamType = :streamType")
    suspend fun removeFromLastSeen(
        streamId: Int,
        streamType: String,
    )

    @Query(
        "UPDATE watch_progress SET lastEpisodeId = :episodeId, lastEpisodeTitle = :title, lastEpisodeExt = :ext, seriesCompleted = 0 " +
            "WHERE streamId = :seriesId AND streamType = :streamType",
    )
    suspend fun updateLastEpisodeColumns(
        seriesId: Int,
        streamType: String,
        episodeId: Int,
        title: String,
        ext: String,
    )

    @Transaction
    suspend fun recordLastEpisode(
        seriesId: Int,
        streamType: String,
        episodeId: Int,
        title: String,
        ext: String,
    ) {
        val inserted =
            insertIgnore(
                WatchProgressEntity(
                    streamId = seriesId,
                    streamType = streamType,
                    lastEpisodeId = episodeId,
                    lastEpisodeTitle = title,
                    lastEpisodeExt = ext,
                    seriesCompleted = false,
                ),
            )
        if (inserted == -1L) {
            updateLastEpisodeColumns(seriesId, streamType, episodeId, title, ext)
        }
    }

    @Query("UPDATE watch_progress SET seriesCompleted = :completed WHERE streamId = :seriesId AND streamType = :streamType")
    suspend fun updateSeriesCompletedColumn(
        seriesId: Int,
        streamType: String,
        completed: Boolean,
    )

    @Transaction
    suspend fun setSeriesCompleted(
        seriesId: Int,
        streamType: String,
        completed: Boolean,
    ) {
        val inserted =
            insertIgnore(
                WatchProgressEntity(
                    streamId = seriesId,
                    streamType = streamType,
                    seriesCompleted = completed,
                ),
            )
        if (inserted == -1L) {
            updateSeriesCompletedColumn(seriesId, streamType, completed)
        }
    }

    @Query("DELETE FROM watch_progress")
    suspend fun clearAll()
}
