package com.player.iptv.tv

import android.annotation.SuppressLint
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.BaseColumns
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tvprovider.media.tv.TvContractCompat
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [33])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@SuppressLint("RestrictedApi")
class WatchNextManagerTest {
    class FakeTvContractProvider : ContentProvider() {
        private var nextId = 1L
        val rows = linkedMapOf<Long, ContentValues>()

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cols =
                projection
                    ?.toList()
                    ?.toTypedArray()
                    ?: arrayOf(
                        BaseColumns._ID,
                        TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID,
                        TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE,
                        TvContractCompat.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
                        TvContractCompat.WatchNextPrograms.COLUMN_INTENT_URI,
                        TvContractCompat.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
                    )
            val cursor = MatrixCursor(cols)
            for ((id, values) in rows) {
                val rowValues =
                    cols
                        .map { col ->
                            when (col) {
                                BaseColumns._ID -> id
                                else -> values.get(col)
                            }
                        }.toTypedArray()
                cursor.addRow(rowValues)
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri {
            val id = nextId++
            val stored =
                ContentValues(values ?: ContentValues()).apply {
                    put(BaseColumns._ID, id)
                    if (!containsKey(TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE)) {
                        put(TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE, 1)
                    }
                }
            rows[id] = stored
            return ContentUris.withAppendedId(uri, id)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val id = uri.lastPathSegment?.toLongOrNull() ?: return 0
            val existing = rows[id] ?: return 0
            if (values != null) {
                existing.putAll(values)
            }
            return 1
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val id = uri.lastPathSegment?.toLongOrNull()
            return if (id != null) {
                if (rows.remove(id) != null) 1 else 0
            } else {
                val count = rows.size
                rows.clear()
                count
            }
        }

        fun findByProviderId(providerId: String): ContentValues? =
            rows.values.firstOrNull {
                it.getAsString(TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID) == providerId
            }

        fun dismissByProviderId(
            providerId: String,
            engagementMs: Long,
        ) {
            val row = findByProviderId(providerId) ?: return
            row.put(TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE, 0)
            row.put(TvContractCompat.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, engagementMs)
        }
    }

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var progressManager: WatchProgressManager
    private lateinit var provider: FakeTvContractProvider

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        provider =
            Robolectric.setupContentProvider(
                FakeTvContractProvider::class.java,
                TvContractCompat.AUTHORITY,
            )

        context
            .getSharedPreferences("iptv_watch_progress", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context
            .getSharedPreferences("iptv_db_migration_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        database =
            Room
                .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        progressManager =
            WatchProgressManager(
                context = context,
                dao = database.watchProgressDao(),
                ioDispatcher = Dispatchers.IO,
            )
    }

    @After
    fun tearDown() {
        runBlocking {
            withTimeout(5_000L) {
                progressManager.awaitPendingWrites()
            }
        }
        WatchProgressManager.clearStoreForTests(database.watchProgressDao())
        database.close()
        PosterProxyProvider.clearCache(context)
    }

    @Test
    fun watchNextManager_enforcesTombstoneAndFinalEpisodeRemoval() =
        runBlocking {
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(
                        streamId = 101,
                        name = "Movie 101",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                    ),
                    StreamEntity(
                        streamId = 201,
                        name = "Series 201",
                        streamType = AppConstants.TYPE_SERIES,
                        categoryId = "2",
                    ),
                    StreamEntity(
                        streamId = 202,
                        name = "Series 202",
                        streamType = AppConstants.TYPE_SERIES,
                        categoryId = "2",
                    ),
                ),
            )

            // 1. In-progress movie
            progressManager.saveProgressAsync(101, AppConstants.TYPE_MOVIE, 30_000L, 120_000L)
            progressManager.recordLastSeenAsync(AppConstants.TYPE_MOVIE, 101)

            // 2. In-progress series (episode 2001)
            progressManager.recordLastSeenAsync(AppConstants.TYPE_SERIES, 201)
            progressManager.recordLastEpisodeAsync(201, 2001, "S1E1", "mp4")
            progressManager.saveProgressAsync(2001, AppConstants.TYPE_SERIES, 20_000L, 60_000L)

            // 3. Finished non-final episode series (episode 2002)
            progressManager.recordLastSeenAsync(AppConstants.TYPE_SERIES, 202)
            progressManager.recordLastEpisodeAsync(202, 2002, "S1E1", "mp4")
            progressManager.markCompletedAsync(2002, AppConstants.TYPE_SERIES)
            progressManager.setSeriesCompletedAsync(202, false)

            WatchNextManager.syncWatchNext(context, database.streamDao(), progressManager)

            val movieRow = provider.findByProviderId("movie_101")
            assertNotNull(movieRow)
            assertEquals(
                "emiptv://play/movie/101",
                movieRow!!.getAsString(TvContractCompat.WatchNextPrograms.COLUMN_INTENT_URI),
            )
            assertEquals(
                TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
                movieRow.getAsInteger(TvContractCompat.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE),
            )

            val series201Row = provider.findByProviderId("series_201")
            assertNotNull(series201Row)
            assertEquals(
                "emiptv://play/series/201",
                series201Row!!.getAsString(TvContractCompat.WatchNextPrograms.COLUMN_INTENT_URI),
            )
            assertEquals(
                TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
                series201Row.getAsInteger(TvContractCompat.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE),
            )

            val series202Row = provider.findByProviderId("series_202")
            assertNotNull(series202Row)
            assertEquals(
                "emiptv://vod/series/202",
                series202Row!!.getAsString(TvContractCompat.WatchNextPrograms.COLUMN_INTENT_URI),
            )
            assertEquals(
                TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT,
                series202Row.getAsInteger(TvContractCompat.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE),
            )

            // 4. Dismiss movie_101 (browsable=0 tombstone) with engagement >= lastSeen -> stays dismissed
            val currentMovieTs =
                progressManager.getLastSeenTimestampAsync(AppConstants.TYPE_MOVIE, 101)
            provider.dismissByProviderId("movie_101", currentMovieTs + 10_000L)

            WatchNextManager.syncWatchNext(context, database.streamDao(), progressManager)
            val tombstoned = provider.findByProviderId("movie_101")
            assertNotNull(tombstoned)
            assertEquals(0, tombstoned!!.getAsInteger(TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE))

            // Newer engagement re-creates movie_101 as browsable=1
            database.watchProgressDao().recordLastSeen(
                streamId = 101,
                streamType = AppConstants.TYPE_MOVIE,
                lastSeenAt = currentMovieTs + 50_000L,
            )
            WatchProgressManager.clearStoreForTests(database.watchProgressDao())
            progressManager = WatchProgressManager(context, database.watchProgressDao(), Dispatchers.IO)
            WatchNextManager.syncWatchNext(context, database.streamDao(), progressManager)

            val resurrected = provider.findByProviderId("movie_101")
            assertNotNull(resurrected)
            assertEquals(1, resurrected!!.getAsInteger(TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE))

            // 5. Final episode finished -> series_202 removed from Watch Next
            progressManager.setSeriesCompletedAsync(202, true)
            WatchNextManager.syncWatchNext(context, database.streamDao(), progressManager)
            assertNull(provider.findByProviderId("series_202"))

            // 6. Removing movie_101 from Last Seen removes it from Watch Next
            progressManager.removeFromLastSeenAsync(AppConstants.TYPE_MOVIE, 101)
            WatchNextManager.syncWatchNext(context, database.streamDao(), progressManager)
            assertNull(provider.findByProviderId("movie_101"))
            assertTrue(provider.findByProviderId("series_201") != null)
        }
}
