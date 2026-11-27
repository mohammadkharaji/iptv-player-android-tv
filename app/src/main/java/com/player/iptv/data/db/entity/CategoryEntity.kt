package com.player.iptv.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey
    val categoryId: String,
    val categoryName: String,
    val type: String, // "live", "movie", "series"
    val parentId: Int = 0
)
