package com.player.iptv.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "streams",
    indices = [
        Index(value = ["categoryId"]),
        Index(value = ["streamType"]),
        Index(value = ["name"])
    ]
)
data class StreamEntity(
    @PrimaryKey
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
    val streamUrl: String? = null
)
