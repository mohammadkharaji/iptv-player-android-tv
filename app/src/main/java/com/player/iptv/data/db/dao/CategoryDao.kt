package com.player.iptv.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.player.iptv.data.db.entity.CategoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoryDao {
    @Query(
        """
        SELECT * FROM categories 
        WHERE type = :type 
        ORDER BY isIranianPriority DESC, categoryName ASC
    """,
    )
    fun getCategoriesByType(type: String): Flow<List<CategoryEntity>>

    @Query("SELECT count(*) FROM categories")
    suspend fun getCategoriesCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<CategoryEntity>)

    @Upsert
    suspend fun upsertCategories(categories: List<CategoryEntity>)

    @Query("SELECT MAX(syncGeneration) FROM categories")
    suspend fun getMaxSyncGeneration(): Long?

    @Query("DELETE FROM categories WHERE syncGeneration < :currentGen")
    suspend fun deleteStaleCategories(currentGen: Long)

    @Query("DELETE FROM categories WHERE type = :type AND syncGeneration < :currentGen")
    suspend fun deleteStaleCategoriesByType(
        type: String,
        currentGen: Long,
    )

    @Query("DELETE FROM categories WHERE type = :type")
    suspend fun clearCategoriesByType(type: String)

    @Query("DELETE FROM categories")
    suspend fun clearAll()
}
