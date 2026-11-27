package com.player.iptv.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.player.iptv.data.db.dao.CategoryDao
import com.player.iptv.data.db.dao.EpgDao
import com.player.iptv.data.db.dao.StreamDao
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.EpgEntity
import com.player.iptv.data.db.entity.StreamEntity

@Database(
    entities = [
        CategoryEntity::class,
        StreamEntity::class,
        EpgEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun categoryDao(): CategoryDao
    abstract fun streamDao(): StreamDao
    abstract fun epgDao(): EpgDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "iptv_database"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
