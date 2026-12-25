package com.player.iptv.data.db.entity

import androidx.room.Entity

@Entity(
    tableName = "categories",
    primaryKeys = ["categoryId", "type"],
)
data class CategoryEntity(
    val categoryId: String,
    val categoryName: String,
    val type: String, // "live", "movie", "series"
    val parentId: Int = 0,
    val syncGeneration: Long = 0L,
    val isIranianPriority: Boolean = false,
)
