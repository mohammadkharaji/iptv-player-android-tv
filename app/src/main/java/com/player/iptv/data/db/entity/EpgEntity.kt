package com.player.iptv.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "epg_events",
    indices = [
        Index(value = ["channelId"]),
        Index(value = ["startTime"]),
        Index(value = ["endTime"]),
        Index(value = ["channelId", "startTime", "endTime"], unique = true),
    ],
)
data class EpgEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val channelId: String,
    val title: String,
    val description: String? = null,
    val startTime: Long, // epoch seconds or millis
    val endTime: Long,
    val startFormatted: String? = null,
    val endFormatted: String? = null,
)
