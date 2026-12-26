package com.player.iptv.data.db.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.entity.StreamEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StreamDao {
    @Query(
        """
        SELECT * FROM streams 
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY isIranianPriority DESC, num ASC, name ASC
    """,
    )
    fun getStreamsByCategory(
        categoryId: String,
        streamType: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY isIranianPriority DESC, num ASC, name ASC
    """,
    )
    fun getStreamsByType(type: String): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT streamId, num, name, streamType, streamIcon, epgChannelId, categoryId, isFavorite
        FROM streams
        WHERE streamType = :type
        ORDER BY isIranianPriority DESC, num ASC, name ASC
    """,
    )
    fun getChannelListByType(type: String = AppConstants.TYPE_LIVE): Flow<List<ChannelListItem>>

    @Query(
        """
        SELECT streamId, num, name, streamType, streamIcon, epgChannelId, categoryId, isFavorite
        FROM streams
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY isIranianPriority DESC, num ASC, name ASC
    """,
    )
    fun getChannelListByCategory(
        categoryId: String,
        streamType: String = AppConstants.TYPE_LIVE,
    ): Flow<List<ChannelListItem>>

    @Query(
        """
        SELECT streamId, num, name, streamType, streamIcon, epgChannelId, categoryId, isFavorite
        FROM streams
        WHERE streamType = 'live' AND isFavorite = 1
        ORDER BY name ASC
    """,
    )
    fun getFavoriteChannelList(): Flow<List<ChannelListItem>>

    @Query("SELECT * FROM streams WHERE streamId = :streamId AND streamType = :streamType LIMIT 1")
    suspend fun getStreamById(
        streamId: Int,
        streamType: String,
    ): StreamEntity?

    @Query("SELECT * FROM streams WHERE streamType = 'live' AND isFavorite = 1 ORDER BY name ASC")
    fun getFavoriteStreams(): Flow<List<StreamEntity>>

    @Query("SELECT streamId, streamType FROM streams WHERE isFavorite = 1")
    suspend fun getAllFavoriteStreamIds(): List<StreamFavoriteKey>

    @Query("SELECT * FROM streams WHERE streamId IN (:ids) AND streamType = :streamType")
    suspend fun getStreamsByIds(
        ids: List<Int>,
        streamType: String,
    ): List<StreamEntity>

    @Query("SELECT * FROM streams WHERE streamType = :streamType AND name LIKE '%' || :query || '%' ORDER BY name ASC")
    fun searchStreams(
        query: String,
        streamType: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT streams.* FROM streams
        INNER JOIN streams_fts ON streams.rowid = streams_fts.docid
        WHERE streams.streamType = :type AND streams_fts MATCH :ftsQuery
        ORDER BY streams.streamId DESC
    """,
    )
    fun searchStreamsFts(
        type: String,
        ftsQuery: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT streams.* FROM streams
        INNER JOIN streams_fts ON streams.rowid = streams_fts.docid
        WHERE streams.categoryId = :categoryId AND streams.streamType = :streamType AND streams_fts MATCH :ftsQuery
        ORDER BY streams.streamId DESC
    """,
    )
    fun searchStreamsFtsByCategory(
        categoryId: String,
        streamType: String,
        ftsQuery: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT streams.* FROM streams
        INNER JOIN streams_fts ON streams.rowid = streams_fts.docid
        WHERE streams.streamType = :type AND streams_fts MATCH :ftsQuery
        ORDER BY streams.streamId DESC
    """,
    )
    fun searchStreamsFtsPaged(
        type: String,
        ftsQuery: String,
    ): PagingSource<Int, StreamEntity>

    @Query(
        """
        SELECT streams.* FROM streams
        INNER JOIN streams_fts ON streams.rowid = streams_fts.docid
        WHERE streams.categoryId = :categoryId AND streams.streamType = :streamType AND streams_fts MATCH :ftsQuery
        ORDER BY streams.streamId DESC
    """,
    )
    fun searchStreamsFtsByCategoryPaged(
        categoryId: String,
        streamType: String,
        ftsQuery: String,
    ): PagingSource<Int, StreamEntity>

    // 1. Recently Added (Newest First)
    @Query(
        """
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY addedTime DESC, streamId DESC 
        LIMIT :limit
    """,
    )
    fun getRecentlyAddedStreams(
        type: String,
        limit: Int = 300,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE streamType = :type
        ORDER BY addedTime DESC, streamId DESC
        LIMIT :limit
    """,
    )
    fun getRecentlyAddedStreamsPaged(
        type: String,
        limit: Int = 300,
    ): PagingSource<Int, StreamEntity>

    // 2. Sort by Date Added (Newest First)
    @Query(
        """
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY addedTime DESC, streamId DESC
    """,
    )
    fun getStreamsByTypeByDate(type: String): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE streamType = :type
        ORDER BY addedTime DESC, streamId DESC
    """,
    )
    fun getStreamsByTypeByDatePaged(type: String): PagingSource<Int, StreamEntity>

    @Query(
        """
        SELECT * FROM streams 
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY addedTime DESC, streamId DESC
    """,
    )
    fun getStreamsByCategoryByDate(
        categoryId: String,
        streamType: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY addedTime DESC, streamId DESC
    """,
    )
    fun getStreamsByCategoryByDatePaged(
        categoryId: String,
        streamType: String,
    ): PagingSource<Int, StreamEntity>

    @Query(
        """
        SELECT * FROM streams 
        WHERE streamType = :type AND isFavorite = 1 
        ORDER BY addedTime DESC, streamId DESC
    """,
    )
    fun getFavoriteStreamsByType(type: String): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE streamType = :type AND isFavorite = 1
        ORDER BY addedTime DESC, streamId DESC
    """,
    )
    fun getFavoriteStreamsByTypePaged(type: String): PagingSource<Int, StreamEntity>

    // 3. Sort by Name (A to Z)
    @Query(
        """
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY name COLLATE NOCASE ASC
    """,
    )
    fun getStreamsByTypeByName(type: String): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE streamType = :type
        ORDER BY name COLLATE NOCASE ASC
    """,
    )
    fun getStreamsByTypeByNamePaged(type: String): PagingSource<Int, StreamEntity>

    @Query(
        """
        SELECT * FROM streams 
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY name COLLATE NOCASE ASC
    """,
    )
    fun getStreamsByCategoryByName(
        categoryId: String,
        streamType: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY name COLLATE NOCASE ASC
    """,
    )
    fun getStreamsByCategoryByNamePaged(
        categoryId: String,
        streamType: String,
    ): PagingSource<Int, StreamEntity>

    // 4. Sort by Rating (Top Rated)
    @Query(
        """
        SELECT * FROM streams 
        WHERE streamType = :type 
        ORDER BY ratingScore DESC, streamId DESC
    """,
    )
    fun getStreamsByTypeByRating(type: String): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE streamType = :type
        ORDER BY ratingScore DESC, streamId DESC
    """,
    )
    fun getStreamsByTypeByRatingPaged(type: String): PagingSource<Int, StreamEntity>

    @Query(
        """
        SELECT * FROM streams 
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY ratingScore DESC, streamId DESC
    """,
    )
    fun getStreamsByCategoryByRating(
        categoryId: String,
        streamType: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams
        WHERE categoryId = :categoryId AND streamType = :streamType
        ORDER BY ratingScore DESC, streamId DESC
    """,
    )
    fun getStreamsByCategoryByRatingPaged(
        categoryId: String,
        streamType: String,
    ): PagingSource<Int, StreamEntity>

    // 5. Search Streams by Query (legacy LIKE fallback kept for compatibility)
    @Query(
        """
        SELECT * FROM streams 
        WHERE streamType = :type AND name LIKE '%' || :query || '%' 
        ORDER BY streamId DESC
    """,
    )
    fun searchStreamsByType(
        type: String,
        query: String,
    ): Flow<List<StreamEntity>>

    @Query(
        """
        SELECT * FROM streams 
        WHERE categoryId = :categoryId AND streamType = :streamType AND name LIKE '%' || :query || '%' 
        ORDER BY streamId DESC
    """,
    )
    fun searchStreamsByCategory(
        categoryId: String,
        streamType: String,
        query: String,
    ): Flow<List<StreamEntity>>

    @Query("SELECT * FROM streams WHERE streamType = :type AND streamIcon IS NOT NULL AND streamIcon != '' ORDER BY streamId DESC LIMIT 1")
    fun getLatestStreamByType(type: String): Flow<StreamEntity?>

    @Query(
        "SELECT * FROM streams " +
            "WHERE streamType = 'live' AND isIranianPriority = 1 AND streamIcon IS NOT NULL AND streamIcon != '' LIMIT 1",
    )
    fun getFeaturedLiveStream(): Flow<StreamEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStreams(streams: List<StreamEntity>)

    @Upsert
    suspend fun upsertStreams(streams: List<StreamEntity>)

    @Query("SELECT streamId FROM streams WHERE streamType = :streamType AND streamId IN (:ids) AND isFavorite = 1")
    suspend fun getFavoriteIdsInBatch(
        streamType: String,
        ids: List<Int>,
    ): List<Int>

    @Transaction
    suspend fun upsertStreamBatch(
        streamType: String,
        batch: List<StreamEntity>,
    ) {
        if (batch.isEmpty()) return
        for (chunk in batch.chunked(500)) {
            val favIds = getFavoriteIdsInBatch(streamType, chunk.map { it.streamId }).toHashSet()
            val resolved =
                if (favIds.isEmpty()) {
                    chunk
                } else {
                    chunk.map { if (it.streamId in favIds) it.copy(isFavorite = true) else it }
                }
            upsertStreams(resolved)
        }
    }

    @Query("SELECT MAX(syncGeneration) FROM streams")
    suspend fun getMaxSyncGeneration(): Long?

    @Query("DELETE FROM streams WHERE syncGeneration < :currentGen")
    suspend fun deleteStaleStreams(currentGen: Long)

    @Query("DELETE FROM streams WHERE streamType = :streamType AND syncGeneration < :currentGen")
    suspend fun deleteStaleStreamsByType(
        streamType: String,
        currentGen: Long,
    )

    @Update
    suspend fun updateStream(stream: StreamEntity)

    @Query("UPDATE streams SET isFavorite = :isFav WHERE streamId = :streamId AND streamType = :streamType")
    suspend fun setFavorite(
        streamId: Int,
        streamType: String,
        isFav: Boolean,
    )

    @Query("DELETE FROM streams WHERE streamType = :type")
    suspend fun clearStreamsByType(type: String)

    @Query("DELETE FROM streams")
    suspend fun clearAll()

    @Query("SELECT count(*) FROM streams WHERE streamType = :type")
    suspend fun getStreamCountByType(type: String): Int

    @Query("SELECT COUNT(*) FROM streams WHERE streamType = :type")
    fun observeStreamCountByType(type: String): Flow<Int>

    @Query(
        "SELECT * FROM streams " +
            "WHERE streamType = :type AND streamIcon IS NOT NULL AND streamIcon != '' " +
            "ORDER BY addedTime DESC, streamId DESC LIMIT :limit",
    )
    suspend fun getRecentStreamsWithPoster(
        type: String,
        limit: Int,
    ): List<StreamEntity>

    @Query("SELECT categoryId, count(*) as count FROM streams WHERE streamType = :type GROUP BY categoryId")
    suspend fun getCategoryCounts(type: String): List<CategoryCountResult>
}

data class ChannelListItem(
    val streamId: Int,
    val num: Int,
    val name: String,
    val streamType: String,
    val streamIcon: String?,
    val epgChannelId: String?,
    val categoryId: String,
    val isFavorite: Boolean,
)

data class CategoryCountResult(
    val categoryId: String,
    val count: Int,
)

data class StreamFavoriteKey(
    val streamId: Int,
    val streamType: String,
)
