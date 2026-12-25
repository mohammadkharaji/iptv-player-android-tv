package com.player.iptv.data.db.entity

import androidx.room.Entity
import androidx.room.Fts4

@Fts4(contentEntity = StreamEntity::class)
@Entity(tableName = "streams_fts")
data class StreamFtsEntity(
    val name: String,
)
