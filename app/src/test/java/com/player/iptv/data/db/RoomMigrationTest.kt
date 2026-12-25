package com.player.iptv.data.db

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.dao.StreamFavoriteKey
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.EpgEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class RoomMigrationTest {
    @get:Rule
    val helper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AppDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory(),
        )

    private var inMemoryDb: AppDatabase? = null

    @Before
    fun setUpSqlite() {
        TestSqliteLoader.ensureLoaded()
    }

    @After
    fun tearDown() {
        inMemoryDb?.close()
        inMemoryDb = null
    }

    @Test
    fun migrate1To2_preservesStreamsCategoriesAndFavorites_clearsEpgDuplicates() {
        val dbName = "migration-test-1-2"
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                """
                INSERT INTO categories (categoryId, categoryName, type, parentId)
                VALUES ('10', 'News', 'live', 0), ('20', 'Action', 'movie', 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO streams (
                    streamId, num, name, streamType, streamIcon, epgChannelId,
                    categoryId, customSid, containerExtension, rating, addedTime, isFavorite, streamUrl
                ) VALUES (
                    101, 1, 'IRIB 1', 'live', 'http://example.com/1.png', 'irib1',
                    '10', NULL, 'ts', NULL, 1000, 1, 'http://example.com/live/101.ts'
                ), (
                    202, 2, 'Inception', 'movie', 'http://example.com/2.png', NULL,
                    '20', NULL, 'mp4', '8.8', 2000, 0, 'http://example.com/movie/202.mp4'
                )
                """.trimIndent(),
            )
            // Duplicate EPG rows that would violate v2 unique index if not cleared
            execSQL(
                """
                INSERT INTO epg_events (channelId, title, description, startTime, endTime, startFormatted, endFormatted)
                VALUES
                    ('irib1', 'News A', 'Desc 1', 1000, 2000, '10:00', '11:00'),
                    ('irib1', 'News A Dup', 'Desc 2', 1000, 2000, '10:00', '11:00')
                """.trimIndent(),
            )
            close()
        }

        val migratedDb =
            helper.runMigrationsAndValidate(
                dbName,
                2,
                true,
                AppDatabase.MIGRATION_1_2,
            )

        try {
            migratedDb.query("SELECT streamId, streamType, isFavorite, name FROM streams ORDER BY streamId ASC").use { cursor ->
                assertEquals(2, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals(101, cursor.getInt(0))
                assertEquals("live", cursor.getString(1))
                assertEquals(1, cursor.getInt(2))
                assertEquals("IRIB 1", cursor.getString(3))

                assertTrue(cursor.moveToNext())
                assertEquals(202, cursor.getInt(0))
                assertEquals("movie", cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
            }

            migratedDb.query("SELECT categoryId, type, categoryName FROM categories ORDER BY categoryId ASC").use { cursor ->
                assertEquals(2, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals("10", cursor.getString(0))
                assertEquals("live", cursor.getString(1))
                assertTrue(cursor.moveToNext())
                assertEquals("20", cursor.getString(0))
                assertEquals("movie", cursor.getString(1))
            }

            migratedDb.query("SELECT COUNT(*) FROM epg_events").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun migrate1To2_setsAndClearsNeedsResyncV2Flag() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.clearNeedsResyncV2(context)
        assertFalse(AppDatabase.needsResyncV2(context))

        val dbName = "migration-test-resync-flag"
        helper.createDatabase(dbName, 1).close()

        val migrated =
            helper.runMigrationsAndValidate(
                dbName,
                2,
                true,
                AppDatabase.createMigration1To2(context),
            )
        try {
            assertTrue(AppDatabase.needsResyncV2(context))
        } finally {
            migrated.close()
            AppDatabase.clearNeedsResyncV2(context)
        }
        assertFalse(AppDatabase.needsResyncV2(context))
    }

    @Test
    fun migrate2To3_addsWatchProgressTable_newColumns_andFts4RebuildAndTriggers() {
        val dbName = "migration-test-2-3"
        helper.createDatabase(dbName, 2).apply {
            execSQL(
                """
                INSERT INTO categories (categoryId, categoryName, type, parentId)
                VALUES ('10', 'Iranian Live', 'live', 0), ('20', 'Action', 'movie', 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO streams (
                    streamId, num, name, streamType, streamIcon, epgChannelId,
                    categoryId, customSid, containerExtension, rating, addedTime, isFavorite, streamUrl
                ) VALUES (
                    101, 1, 'IR: Channel One', 'live', 'http://example.com/1.png', 'ir1',
                    '10', NULL, 'ts', NULL, 1000, 1, 'http://example.com/live/101.ts'
                ), (
                    202, 2, 'Inception', 'movie', 'http://example.com/2.png', NULL,
                    '20', NULL, 'mp4', '8.8', 2000, 0, 'http://example.com/movie/202.mp4'
                )
                """.trimIndent(),
            )
            close()
        }

        val migratedDb =
            helper.runMigrationsAndValidate(
                dbName,
                3,
                true,
                AppDatabase.MIGRATION_2_3,
            )

        try {
            // Verify backfilled columns
            val streamsSql =
                "SELECT streamId, isIranianPriority, ratingScore, syncGeneration " +
                    "FROM streams ORDER BY streamId ASC"
            migratedDb.query(streamsSql).use { cursor ->
                assertEquals(2, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals(101, cursor.getInt(0))
                assertEquals(1, cursor.getInt(1))
                assertEquals(0.0, cursor.getDouble(2), 0.001)
                assertEquals(0L, cursor.getLong(3))

                assertTrue(cursor.moveToNext())
                assertEquals(202, cursor.getInt(0))
                assertEquals(0, cursor.getInt(1))
                assertEquals(8.8, cursor.getDouble(2), 0.001)
            }

            // Verify FTS4 was rebuilt from v2 rows
            val ftsIncepSql =
                "SELECT streams.streamId FROM streams " +
                    "INNER JOIN streams_fts ON streams.rowid = streams_fts.docid " +
                    "WHERE streams_fts MATCH 'incep*'"
            migratedDb
                .query(ftsIncepSql)
                .use { cursor ->
                    assertEquals(1, cursor.count)
                    assertTrue(cursor.moveToFirst())
                    assertEquals(202, cursor.getInt(0))
                }

            // Verify FTS4 AFTER INSERT trigger works on newly inserted rows
            migratedDb.execSQL(
                """
                INSERT INTO streams (
                    streamId, num, name, streamType, categoryId, addedTime, isFavorite,
                    syncGeneration, ratingScore, isIranianPriority
                ) VALUES (
                    303, 3, 'Interstellar', 'movie', '20', 3000, 0, 1, 9.0, 0
                )
                """.trimIndent(),
            )
            val ftsInterSql =
                "SELECT streams.streamId FROM streams " +
                    "INNER JOIN streams_fts ON streams.rowid = streams_fts.docid " +
                    "WHERE streams_fts MATCH 'inter*'"
            migratedDb
                .query(ftsInterSql)
                .use { cursor ->
                    assertEquals(1, cursor.count)
                    assertTrue(cursor.moveToFirst())
                    assertEquals(303, cursor.getInt(0))
                }

            // Verify watch_progress table exists and works
            migratedDb.execSQL(
                """
                INSERT INTO watch_progress (
                    streamId, streamType, positionMs, durationMs, watched, updatedAt,
                    lastSeenAt, lastEpisodeId, lastEpisodeTitle, lastEpisodeExt, seriesCompleted
                ) VALUES (
                    202, 'movie', 45000, 120000, 0, 5000, 5000, NULL, NULL, NULL, 0
                )
                """.trimIndent(),
            )
            val progressSql =
                "SELECT positionMs, durationMs FROM watch_progress " +
                    "WHERE streamId = 202 AND streamType = 'movie'"
            migratedDb.query(progressSql).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(45000L, cursor.getLong(0))
                assertEquals(120000L, cursor.getLong(1))
            }
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun migrate1To3_fullChain_validatesAndPreservesData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration-test-1-3"
        helper.createDatabase(dbName, 1).apply {
            execSQL("INSERT INTO categories (categoryId, categoryName, type, parentId) VALUES ('1', 'Iran Movies', 'movie', 0)")
            execSQL(
                """
                INSERT INTO streams (
                    streamId, num, name, streamType, categoryId, addedTime, isFavorite, rating
                ) VALUES (
                    55, 1, 'Tehran Night', 'movie', '1', 1000, 1, '7.5'
                )
                """.trimIndent(),
            )
            close()
        }

        val migrated =
            helper.runMigrationsAndValidate(
                dbName,
                3,
                true,
                AppDatabase.createMigration1To2(context),
                AppDatabase.MIGRATION_2_3,
            )

        try {
            val ftsTehranSql =
                "SELECT streams.streamId, streams.isFavorite, streams.ratingScore FROM streams " +
                    "INNER JOIN streams_fts ON streams.rowid = streams_fts.docid " +
                    "WHERE streams_fts MATCH 'tehran*'"
            migrated
                .query(ftsTehranSql)
                .use { cursor ->
                    assertEquals(1, cursor.count)
                    assertTrue(cursor.moveToFirst())
                    assertEquals(55, cursor.getInt(0))
                    assertEquals(1, cursor.getInt(1))
                    assertEquals(7.5, cursor.getDouble(2), 0.001)
                }
        } finally {
            migrated.close()
            AppDatabase.clearNeedsResyncV2(context)
        }
    }

    @Test
    fun v3Database_isolatesSameStreamIdAcrossTypes_andWatchProgressDaoIsSafeOnLegacySqlite() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db =
                Room
                    .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            inMemoryDb = db

            val categoryDao = db.categoryDao()
            val streamDao = db.streamDao()
            val epgDao = db.epgDao()
            val watchProgressDao = db.watchProgressDao()

            categoryDao.insertCategories(
                listOf(
                    CategoryEntity("1", "Live News", AppConstants.TYPE_LIVE),
                    CategoryEntity("1", "Action Movies", AppConstants.TYPE_MOVIE),
                    CategoryEntity("1", "Drama Series", AppConstants.TYPE_SERIES),
                ),
            )

            assertEquals(1, categoryDao.getCategoriesByType(AppConstants.TYPE_LIVE).first().size)
            assertEquals(1, categoryDao.getCategoriesByType(AppConstants.TYPE_MOVIE).first().size)
            assertEquals(1, categoryDao.getCategoriesByType(AppConstants.TYPE_SERIES).first().size)

            streamDao.insertStreams(
                listOf(
                    StreamEntity(
                        streamId = 42,
                        name = "Live 42",
                        streamType = AppConstants.TYPE_LIVE,
                        categoryId = "1",
                        isFavorite = false,
                        rating = "5.0",
                        ratingScore = 5.0,
                        addedTime = 100,
                    ),
                    StreamEntity(
                        streamId = 42,
                        name = "Movie 42",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                        isFavorite = true,
                        rating = "8.5",
                        ratingScore = 8.5,
                        addedTime = 200,
                    ),
                    StreamEntity(
                        streamId = 42,
                        name = "Series 42",
                        streamType = AppConstants.TYPE_SERIES,
                        categoryId = "1",
                        isFavorite = false,
                        rating = "9.1",
                        ratingScore = 9.1,
                        addedTime = 300,
                    ),
                ),
            )

            val live = streamDao.getStreamById(42, AppConstants.TYPE_LIVE)
            val movie = streamDao.getStreamById(42, AppConstants.TYPE_MOVIE)
            val series = streamDao.getStreamById(42, AppConstants.TYPE_SERIES)
            assertNotNull(live)
            assertNotNull(movie)
            assertNotNull(series)
            assertEquals("Live 42", live?.name)
            assertEquals("Movie 42", movie?.name)
            assertEquals("Series 42", series?.name)

            // Toggle favorite on series 42 only
            streamDao.setFavorite(42, AppConstants.TYPE_SERIES, true)
            val favKeys = streamDao.getAllFavoriteStreamIds().toSet()
            assertEquals(
                setOf(
                    StreamFavoriteKey(42, AppConstants.TYPE_MOVIE),
                    StreamFavoriteKey(42, AppConstants.TYPE_SERIES),
                ),
                favKeys,
            )
            assertFalse(streamDao.getStreamById(42, AppConstants.TYPE_LIVE)!!.isFavorite)

            // Category queries must return only the requested streamType
            assertEquals(listOf("Live 42"), streamDao.getStreamsByCategory("1", AppConstants.TYPE_LIVE).first().map { it.name })
            assertEquals(listOf("Movie 42"), streamDao.getStreamsByCategoryByDate("1", AppConstants.TYPE_MOVIE).first().map { it.name })
            assertEquals(listOf("Series 42"), streamDao.getStreamsByCategoryByName("1", AppConstants.TYPE_SERIES).first().map { it.name })
            assertEquals(listOf("Movie 42"), streamDao.getStreamsByCategoryByRating("1", AppConstants.TYPE_MOVIE).first().map { it.name })
            assertEquals(
                listOf("Series 42"),
                streamDao.searchStreamsByCategory("1", AppConstants.TYPE_SERIES, "42").first().map { it.name },
            )
            assertEquals(listOf("Movie 42"), streamDao.searchStreams("42", AppConstants.TYPE_MOVIE).first().map { it.name })
            assertEquals(listOf("Live 42"), streamDao.getStreamsByIds(listOf(42), AppConstants.TYPE_LIVE).map { it.name })

            // WatchProgressDao keeps series metadata and episode playback disjoint even when seriesId == episodeId
            watchProgressDao.recordLastSeen(500, AppConstants.TYPE_SERIES, 1000L)
            watchProgressDao.recordLastEpisode(500, AppConstants.TYPE_SERIES, 500, "S1E1", "mp4")
            watchProgressDao.upsertPlaybackProgress(500, AppConstants.TYPE_SERIES, 30_000L, 120_000L, false, 2000L)
            val combined = watchProgressDao.getProgress(500, AppConstants.TYPE_SERIES)!!
            assertEquals(1000L, combined.lastSeenAt)
            assertEquals(500, combined.lastEpisodeId)
            assertEquals("S1E1", combined.lastEpisodeTitle)
            assertEquals(30_000L, combined.positionMs)
            assertEquals(120_000L, combined.durationMs)

            // EPG unique index replaces duplicates cleanly without constraint exception
            epgDao.insertEpgList(
                listOf(
                    EpgEntity(channelId = "ch1", title = "First", startTime = 1000L, endTime = 2000L),
                    EpgEntity(channelId = "ch1", title = "Updated", startTime = 1000L, endTime = 2000L),
                ),
            )
            val upcoming = epgDao.getUpcomingEpg("ch1", 500L).first()
            assertEquals(1, upcoming.size)
            assertEquals("Updated", upcoming.first().title)
        }
}
