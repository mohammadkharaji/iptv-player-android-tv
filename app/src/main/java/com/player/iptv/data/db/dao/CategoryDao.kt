package com.player.iptv.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.player.iptv.data.db.entity.CategoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoryDao {

    @Query("""
        SELECT * FROM categories 
        WHERE type = :type 
        ORDER BY 
            CASE 
                WHEN categoryName LIKE '%IRAN%' OR categoryName LIKE '%ایران%' OR categoryName LIKE '%PERSIAN%' THEN 0 
                ELSE 1 
            END ASC, 
            categoryName ASC
    """)
    fun getCategoriesByType(type: String): Flow<List<CategoryEntity>>

    @Query("SELECT count(*) FROM categories")
    suspend fun getCategoriesCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<CategoryEntity>)

    @Query("DELETE FROM categories WHERE type = :type")
    suspend fun clearCategoriesByType(type: String)

    @Query("DELETE FROM categories")
    suspend fun clearAll()
}
