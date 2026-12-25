package com.player.iptv.data.db.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "watch_progress",
    primaryKeys = ["streamId", "streamType"],
    indices = [
        Index(value = ["streamType", "lastSeenAt"]),
        Index(value = ["updatedAt"]),
    ],
)
data class WatchProgressEntity(
    val streamId: Int,
    val streamType: String,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watched: Boolean = false,
    val updatedAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val lastEpisodeId: Int? = null,
    val lastEpisodeTitle: String? = null,
    val lastEpisodeExt: String? = null,
    val seriesCompleted: Boolean = false,
)
