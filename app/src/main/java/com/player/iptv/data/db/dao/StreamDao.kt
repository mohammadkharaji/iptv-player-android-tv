package com.player.iptv.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.player.iptv.data.db.entity.StreamEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StreamDao {

    @Query("""
        SELECT * FROM streams 
        WHERE categoryId = :categoryId 
        ORDER BY 
            CASE 
                WHEN name LIKE 'IR:%' OR name LIKE '%IRAN%' OR name LIKE '%ایران%' OR name LIKE '%IRIB%' OR name LIKE '%PERSIAN%' THEN 0 
                ELSE 1 
            END ASC, 
            num ASC, 
            name ASC
    """)
    fun getStreamsByCategory(categoryId: String): Flow<List<StreamEntity>>

    @Query("""
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY 
            CASE 
                WHEN name LIKE 'IR:%' OR name LIKE '%IRAN%' OR name LIKE '%ایران%' OR name LIKE '%IRIB%' OR name LIKE '%PERSIAN%' THEN 0 
                ELSE 1 
            END ASC, 
            num ASC, 
            name ASC
    """)
    fun getStreamsByType(type: String): Flow<List<StreamEntity>>

    @Query("SELECT * FROM streams WHERE streamId = :streamId LIMIT 1")
    suspend fun getStreamById(streamId: Int): StreamEntity?

    @Query("SELECT * FROM streams WHERE streamType = 'live' AND isFavorite = 1 ORDER BY name ASC")
    fun getFavoriteStreams(): Flow<List<StreamEntity>>

    @Query("SELECT streamId FROM streams WHERE isFavorite = 1")
    suspend fun getAllFavoriteStreamIds(): List<Int>

    @Query("SELECT * FROM streams WHERE streamId IN (:ids)")
    suspend fun getStreamsByIds(ids: List<Int>): List<StreamEntity>

    @Query("SELECT * FROM streams WHERE name LIKE '%' || :query || '%' ORDER BY name ASC")
    fun searchStreams(query: String): Flow<List<StreamEntity>>

    // 1. Recently Added (Newest First)
    @Query("""
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY addedTime DESC, streamId DESC 
        LIMIT :limit
    """)
    fun getRecentlyAddedStreams(type: String, limit: Int = 300): Flow<List<StreamEntity>>

    // 2. Sort by Date Added (Newest First)
    @Query("""
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY addedTime DESC, streamId DESC
    """)
    fun getStreamsByTypeByDate(type: String): Flow<List<StreamEntity>>

    @Query("""
        SELECT * FROM streams 
        WHERE categoryId = :categoryId 
        ORDER BY addedTime DESC, streamId DESC
    """)
    fun getStreamsByCategoryByDate(categoryId: String): Flow<List<StreamEntity>>

    @Query("""
        SELECT * FROM streams 
        WHERE streamType = :type AND isFavorite = 1 
        ORDER BY addedTime DESC, streamId DESC
    """)
    fun getFavoriteStreamsByType(type: String): Flow<List<StreamEntity>>

    // 3. Sort by Name (A to Z)
    @Query("""
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY name COLLATE NOCASE ASC
    """)
    fun getStreamsByTypeByName(type: String): Flow<List<StreamEntity>>

    @Query("""
        SELECT * FROM streams 
        WHERE categoryId = :categoryId 
        ORDER BY name COLLATE NOCASE ASC
    """)
    fun getStreamsByCategoryByName(categoryId: String): Flow<List<StreamEntity>>

    // 4. Sort by Rating (Top Rated)
    @Query("""
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY CAST(rating AS REAL) DESC, streamId DESC
    """)
    fun getStreamsByTypeByRating(type: String): Flow<List<StreamEntity>>

    @Query("""
        SELECT * FROM streams 
        WHERE categoryId = :categoryId 
        ORDER BY CAST(rating AS REAL) DESC, streamId DESC
    """)
    fun getStreamsByCategoryByRating(categoryId: String): Flow<List<StreamEntity>>

    // 5. Search Streams by Query
    @Query("""
        SELECT * FROM streams 
        WHERE streamType = :type AND name LIKE '%' || :query || '%' 
        ORDER BY streamId DESC
    """)
    fun searchStreamsByType(type: String, query: String): Flow<List<StreamEntity>>

    @Query("""
        SELECT * FROM streams 
        WHERE categoryId = :categoryId AND name LIKE '%' || :query || '%' 
        ORDER BY streamId DESC
    """)
    fun searchStreamsByCategory(categoryId: String, query: String): Flow<List<StreamEntity>>

    @Query("SELECT * FROM streams WHERE streamType = :type AND streamIcon IS NOT NULL AND streamIcon != '' ORDER BY streamId DESC LIMIT 1")
    fun getLatestStreamByType(type: String): Flow<StreamEntity?>

    @Query("SELECT * FROM streams WHERE streamType = 'live' AND (name LIKE 'IR:%' OR name LIKE '%IRAN%' OR name LIKE '%IRIB%') AND streamIcon IS NOT NULL AND streamIcon != '' LIMIT 1")
    fun getFeaturedLiveStream(): Flow<StreamEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStreams(streams: List<StreamEntity>)

    @Update
    suspend fun updateStream(stream: StreamEntity)

    @Query("UPDATE streams SET isFavorite = :isFav WHERE streamId = :streamId")
    suspend fun setFavorite(streamId: Int, isFav: Boolean)

    @Query("DELETE FROM streams WHERE streamType = :type")
    suspend fun clearStreamsByType(type: String)

    @Query("DELETE FROM streams")
    suspend fun clearAll()

    @Query("SELECT count(*) FROM streams WHERE streamType = :type")
    suspend fun getStreamCountByType(type: String): Int

    @Query("SELECT COUNT(*) FROM streams WHERE streamType = :type")
    fun observeStreamCountByType(type: String): Flow<Int>

    @Query("SELECT * FROM streams WHERE streamType = :type AND streamIcon IS NOT NULL AND streamIcon != '' ORDER BY addedTime DESC, streamId DESC LIMIT :limit")
    suspend fun getRecentStreamsWithPoster(type: String, limit: Int): List<StreamEntity>

    @Query("SELECT categoryId, count(*) as count FROM streams WHERE streamType = :type GROUP BY categoryId")
    suspend fun getCategoryCounts(type: String): List<CategoryCountResult>
}

data class CategoryCountResult(
    val categoryId: String,
    val count: Int
)
