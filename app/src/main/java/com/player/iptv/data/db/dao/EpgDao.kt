package com.player.iptv.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.player.iptv.data.db.entity.EpgEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface EpgDao {
    @Query("SELECT * FROM epg_events WHERE channelId = :channelId AND endTime >= :currentTime ORDER BY startTime ASC")
    fun getUpcomingEpg(
        channelId: String,
        currentTime: Long,
    ): Flow<List<EpgEntity>>

    @Query("SELECT * FROM epg_events WHERE channelId = :channelId AND startTime <= :currentTime AND endTime >= :currentTime LIMIT 1")
    suspend fun getCurrentProgram(
        channelId: String,
        currentTime: Long,
    ): EpgEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpgList(epgList: List<EpgEntity>)

    @Query("DELETE FROM epg_events WHERE endTime < :cutoffTime")
    suspend fun pruneOldEpg(cutoffTime: Long)

    @Query("DELETE FROM epg_events")
    suspend fun clearAll()
}
