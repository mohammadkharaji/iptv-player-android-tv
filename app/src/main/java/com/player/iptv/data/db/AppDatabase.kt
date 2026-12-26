package com.player.iptv.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.player.iptv.data.db.dao.CategoryDao
import com.player.iptv.data.db.dao.EpgDao
import com.player.iptv.data.db.dao.StreamDao
import com.player.iptv.data.db.dao.WatchProgressDao
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.EpgEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.db.entity.StreamFtsEntity
import com.player.iptv.data.db.entity.WatchProgressEntity

@Database(
    entities = [
        CategoryEntity::class,
        StreamEntity::class,
        EpgEntity::class,
        StreamFtsEntity::class,
        WatchProgressEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao

    abstract fun streamDao(): StreamDao

    abstract fun epgDao(): EpgDao

    abstract fun watchProgressDao(): WatchProgressDao

    companion object {
        private const val PREFS_DB_MIGRATION = "iptv_db_migration_prefs"
        private const val KEY_NEEDS_RESYNC_V2 = "needs_resync_v2"

        @Volatile
        private var instance: AppDatabase? = null

        fun needsResyncV2(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_DB_MIGRATION, Context.MODE_PRIVATE)
                .getBoolean(KEY_NEEDS_RESYNC_V2, false)

        fun setNeedsResyncV2(context: Context) {
            context.applicationContext
                .getSharedPreferences(PREFS_DB_MIGRATION, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_NEEDS_RESYNC_V2, true)
                .apply()
        }

        fun clearNeedsResyncV2(context: Context) {
            context.applicationContext
                .getSharedPreferences(PREFS_DB_MIGRATION, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_NEEDS_RESYNC_V2)
                .apply()
        }

        val MIGRATION_1_2: Migration = createMigration1To2(null)

        fun createMigration1To2(appContext: Context?): Migration =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // 1. Recreate streams with composite PK (streamId, streamType)
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `streams_new` (
                            `streamId` INTEGER NOT NULL,
                            `num` INTEGER NOT NULL,
                            `name` TEXT NOT NULL,
                            `streamType` TEXT NOT NULL,
                            `streamIcon` TEXT,
                            `epgChannelId` TEXT,
                            `categoryId` TEXT NOT NULL,
                            `customSid` TEXT,
                            `containerExtension` TEXT,
                            `rating` TEXT,
                            `addedTime` INTEGER NOT NULL,
                            `isFavorite` INTEGER NOT NULL,
                            `streamUrl` TEXT,
                            PRIMARY KEY(`streamId`, `streamType`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO `streams_new` (
                            `streamId`, `num`, `name`, `streamType`, `streamIcon`, `epgChannelId`,
                            `categoryId`, `customSid`, `containerExtension`, `rating`, `addedTime`,
                            `isFavorite`, `streamUrl`
                        )
                        SELECT
                            `streamId`, `num`, `name`, `streamType`, `streamIcon`, `epgChannelId`,
                            `categoryId`, `customSid`, `containerExtension`, `rating`, `addedTime`,
                            `isFavorite`, `streamUrl`
                        FROM `streams`
                        """.trimIndent(),
                    )
                    db.execSQL("DROP TABLE `streams`")
                    db.execSQL("ALTER TABLE `streams_new` RENAME TO `streams`")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_streams_streamType_categoryId` " +
                            "ON `streams` (`streamType`, `categoryId`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_streams_streamType_isFavorite` " +
                            "ON `streams` (`streamType`, `isFavorite`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_streams_streamType_addedTime_streamId` " +
                            "ON `streams` (`streamType`, `addedTime`, `streamId`)",
                    )

                    // 2. Recreate categories with composite PK (categoryId, type)
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `categories_new` (
                            `categoryId` TEXT NOT NULL,
                            `categoryName` TEXT NOT NULL,
                            `type` TEXT NOT NULL,
                            `parentId` INTEGER NOT NULL,
                            PRIMARY KEY(`categoryId`, `type`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO `categories_new` (`categoryId`, `categoryName`, `type`, `parentId`)
                        SELECT `categoryId`, `categoryName`, `type`, `parentId` FROM `categories`
                        """.trimIndent(),
                    )
                    db.execSQL("DROP TABLE `categories`")
                    db.execSQL("ALTER TABLE `categories_new` RENAME TO `categories`")

                    // 3. Clear stale EPG duplicates and add unique composite index
                    db.execSQL("DELETE FROM `epg_events`")
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_epg_events_channelId_startTime_endTime` " +
                            "ON `epg_events` (`channelId`, `startTime`, `endTime`)",
                    )

                    // 4. Mark one-time resync needed so collided v1 rows are recovered on HomeActivity
                    appContext
                        ?.applicationContext
                        ?.getSharedPreferences(PREFS_DB_MIGRATION, Context.MODE_PRIVATE)
                        ?.edit()
                        ?.putBoolean(KEY_NEEDS_RESYNC_V2, true)
                        ?.commit()
                }
            }

        val MIGRATION_2_3: Migration =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // 1. Add F12/F14 columns to categories and backfill priority
                    db.execSQL("ALTER TABLE `categories` ADD COLUMN `syncGeneration` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `categories` ADD COLUMN `isIranianPriority` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL(
                        """
                        UPDATE `categories`
                        SET `isIranianPriority` = CASE
                            WHEN UPPER(`categoryName`) LIKE '%IRAN%'
                                OR `categoryName` LIKE '%ایران%'
                                OR UPPER(`categoryName`) LIKE '%PERSIAN%'
                            THEN 1 ELSE 0
                        END
                        """.trimIndent(),
                    )

                    // 2. Add F12/F14 columns & rating index to streams and backfill priority/ratingScore
                    db.execSQL("ALTER TABLE `streams` ADD COLUMN `syncGeneration` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `streams` ADD COLUMN `ratingScore` REAL NOT NULL DEFAULT 0.0")
                    db.execSQL("ALTER TABLE `streams` ADD COLUMN `isIranianPriority` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_streams_streamType_ratingScore_streamId` " +
                            "ON `streams` (`streamType`, `ratingScore`, `streamId`)",
                    )
                    db.execSQL(
                        """
                        UPDATE `streams`
                        SET `isIranianPriority` = CASE
                            WHEN UPPER(`name`) LIKE 'IR:%'
                                OR UPPER(`name`) LIKE '%IRAN%'
                                OR `name` LIKE '%ایران%'
                                OR UPPER(`name`) LIKE '%IRIB%'
                                OR UPPER(`name`) LIKE '%PERSIAN%'
                            THEN 1 ELSE 0
                        END,
                        `ratingScore` = CASE
                            WHEN `rating` IS NOT NULL AND TRIM(`rating`) != ''
                            THEN MAX(0.0, CAST(REPLACE(TRIM(`rating`), ',', '.') AS REAL))
                            ELSE 0.0
                        END
                        """.trimIndent(),
                    )

                    // 3. Create FTS4 external-content virtual table, Room sync triggers, and rebuild index
                    db.execSQL(
                        "CREATE VIRTUAL TABLE IF NOT EXISTS `streams_fts` " +
                            "USING FTS4(`name` TEXT NOT NULL, content=`streams`)",
                    )
                    db.execSQL(
                        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_streams_fts_BEFORE_UPDATE " +
                            "BEFORE UPDATE ON `streams` BEGIN " +
                            "DELETE FROM `streams_fts` WHERE `docid`=OLD.`rowid`; END",
                    )
                    db.execSQL(
                        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_streams_fts_BEFORE_DELETE " +
                            "BEFORE DELETE ON `streams` BEGIN " +
                            "DELETE FROM `streams_fts` WHERE `docid`=OLD.`rowid`; END",
                    )
                    db.execSQL(
                        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_streams_fts_AFTER_UPDATE " +
                            "AFTER UPDATE ON `streams` BEGIN " +
                            "INSERT INTO `streams_fts`(`docid`, `name`) VALUES (NEW.`rowid`, NEW.`name`); END",
                    )
                    db.execSQL(
                        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_streams_fts_AFTER_INSERT " +
                            "AFTER INSERT ON `streams` BEGIN " +
                            "INSERT INTO `streams_fts`(`docid`, `name`) VALUES (NEW.`rowid`, NEW.`name`); END",
                    )
                    db.execSQL("INSERT INTO `streams_fts`(`streams_fts`) VALUES('rebuild')")

                    // 4. Create watch_progress table & indices (F15)
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `watch_progress` (
                            `streamId` INTEGER NOT NULL,
                            `streamType` TEXT NOT NULL,
                            `positionMs` INTEGER NOT NULL,
                            `durationMs` INTEGER NOT NULL,
                            `watched` INTEGER NOT NULL,
                            `updatedAt` INTEGER NOT NULL,
                            `lastSeenAt` INTEGER NOT NULL,
                            `lastEpisodeId` INTEGER,
                            `lastEpisodeTitle` TEXT,
                            `lastEpisodeExt` TEXT,
                            `seriesCompleted` INTEGER NOT NULL,
                            PRIMARY KEY(`streamId`, `streamType`)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_watch_progress_streamType_lastSeenAt` " +
                            "ON `watch_progress` (`streamType`, `lastSeenAt`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_watch_progress_updatedAt` " +
                            "ON `watch_progress` (`updatedAt`)",
                    )
                }
            }

        fun getDatabase(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                val appContext = context.applicationContext
                val built =
                    Room
                        .databaseBuilder(
                            appContext,
                            AppDatabase::class.java,
                            "iptv_database",
                        ).addMigrations(createMigration1To2(appContext), MIGRATION_2_3)
                        .build()
                instance = built
                built
            }

        internal fun clearInstanceForTests() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }
    }
}
