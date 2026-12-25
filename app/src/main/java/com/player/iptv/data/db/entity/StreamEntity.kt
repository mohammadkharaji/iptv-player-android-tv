package com.player.iptv.data.db.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "streams",
    primaryKeys = ["streamId", "streamType"],
    indices = [
        Index(value = ["streamType", "categoryId"]),
        Index(value = ["streamType", "isFavorite"]),
        Index(value = ["streamType", "addedTime", "streamId"]),
        Index(value = ["streamType", "ratingScore", "streamId"]),
    ],
)
data class StreamEntity(
    val streamId: Int,
    val num: Int = 0,
    val name: String,
    val streamType: String, // "live", "movie", "series"
    val streamIcon: String? = null,
    val epgChannelId: String? = null,
    val categoryId: String,
    val customSid: String? = null,
    val containerExtension: String? = "ts",
    val rating: String? = null,
    val addedTime: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val streamUrl: String? = null,
    val syncGeneration: Long = 0L,
    val ratingScore: Double = 0.0,
    val isIranianPriority: Boolean = false,
)
