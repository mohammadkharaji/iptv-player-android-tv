package com.player.iptv.core.session

import android.app.Application
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.WatchProgressEntity
import com.player.iptv.data.model.EpisodeInfo
import com.player.iptv.data.model.EpisodeModel
import com.player.iptv.testutil.TestSqliteLoader
import com.player.iptv.ui.vod.EpisodeAdapter
import com.player.iptv.ui.vod.EpisodeUiModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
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
class WatchProgressManagerTest {
    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var manager: WatchProgressManager

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        context = ApplicationProvider.getApplicationContext()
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

        manager =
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
                manager.awaitPendingWrites()
            }
        }
        WatchProgressManager.clearStoreForTests(database.watchProgressDao())
        database.close()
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
    }

    @Test
    fun saveProgress_andMarkCompleted_isolateMovieAndSeriesWithSameId() =
        runTest {
            val sharedId = 505

            manager.saveProgress(
                streamId = sharedId,
                streamType = AppConstants.TYPE_MOVIE,
                positionMs = 30_000L,
                durationMs = 100_000L,
                commitSync = true,
            )
            manager.markCompleted(sharedId, AppConstants.TYPE_SERIES)
            manager.awaitPendingWrites()

            val movieStatus = manager.getWatchStatusAsync(sharedId, AppConstants.TYPE_MOVIE)
            val seriesStatus = manager.getWatchStatusAsync(sharedId, AppConstants.TYPE_SERIES)

            assertTrue(movieStatus.isInProgress)
            assertFalse(movieStatus.isWatched)
            assertEquals(30_000L, manager.getResumePositionAsync(sharedId, AppConstants.TYPE_MOVIE))

            assertTrue(seriesStatus.isWatched)
            assertFalse(seriesStatus.isInProgress)
            assertEquals(0L, manager.getResumePositionAsync(sharedId, AppConstants.TYPE_SERIES))

            val movieRow = database.watchProgressDao().getProgress(sharedId, AppConstants.TYPE_MOVIE)
            val seriesRow = database.watchProgressDao().getProgress(sharedId, AppConstants.TYPE_SERIES)
            assertNotNull(movieRow)
            assertEquals(30_000L, movieRow!!.positionMs)
            assertEquals(100_000L, movieRow.durationMs)
            assertFalse(movieRow.watched)
            assertNotNull(seriesRow)
            assertTrue(seriesRow!!.watched)
            assertEquals(0L, seriesRow.positionMs)
        }

    @Test
    fun resetResumePosition_onlyAffectsTargetStreamType() =
        runTest {
            val sharedId = 900

            manager.saveProgress(sharedId, AppConstants.TYPE_MOVIE, 45_000L, 120_000L, commitSync = true)
            manager.saveProgress(sharedId, AppConstants.TYPE_SERIES, 60_000L, 120_000L, commitSync = true)
            manager.awaitPendingWrites()

            manager.resetResumePositionAsync(sharedId, AppConstants.TYPE_MOVIE)

            assertEquals(0L, manager.getResumePositionAsync(sharedId, AppConstants.TYPE_MOVIE))
            assertEquals(60_000L, manager.getResumePositionAsync(sharedId, AppConstants.TYPE_SERIES))

            val movieRow = database.watchProgressDao().getProgress(sharedId, AppConstants.TYPE_MOVIE)
            val seriesRow = database.watchProgressDao().getProgress(sharedId, AppConstants.TYPE_SERIES)
            assertNotNull(movieRow)
            assertEquals(0L, movieRow!!.positionMs)
            assertNotNull(seriesRow)
            assertEquals(60_000L, seriesRow!!.positionMs)
        }

    @Test
    fun legacyUntypedKeys_migrateToRoomSafely_andOverridePerType() =
        runTest {
            val legacyId = 77
            context
                .getSharedPreferences("iptv_watch_progress", Context.MODE_PRIVATE)
                .edit()
                .putLong("pos_$legacyId", 25_000L)
                .putLong("dur_$legacyId", 100_000L)
                .putBoolean("watched_$legacyId", false)
                .commit()

            val freshManager =
                WatchProgressManager(
                    context = context,
                    dao = database.watchProgressDao(),
                    ioDispatcher = Dispatchers.IO,
                )
            freshManager.ensureMigratedAndLoaded()

            assertEquals(25_000L, freshManager.getResumePositionAsync(legacyId, AppConstants.TYPE_MOVIE))
            val fallbackStatus = freshManager.getWatchStatusAsync(legacyId, AppConstants.TYPE_MOVIE)
            assertTrue(fallbackStatus.isInProgress)
            assertEquals(25, fallbackStatus.progressPercent)

            // Resetting movie overrides legacy fallback for movie, leaving series unaffected
            freshManager.resetResumePositionAsync(legacyId, AppConstants.TYPE_MOVIE)
            assertEquals(0L, freshManager.getResumePositionAsync(legacyId, AppConstants.TYPE_MOVIE))
            assertEquals(25_000L, freshManager.getResumePositionAsync(legacyId, AppConstants.TYPE_SERIES))
        }

    @Test
    fun migrateLegacyPrefsToRoom_isIdempotent_andClearsSharedPrefs() =
        runTest {
            val prefs = context.getSharedPreferences("iptv_watch_progress", Context.MODE_PRIVATE)
            prefs
                .edit()
                .putLong("pos_movie_12", 40_000L)
                .putLong("dur_movie_12", 100_000L)
                .putLong("last_seen_MOVIE_12", 9999L)
                .putInt("last_ep_id_88", 8801)
                .putString("last_ep_title_88", "Ep 1")
                .putString("last_ep_ext_88", "mkv")
                .putLong("last_seen_Series_88", 8888L)
                .commit()

            val migratingManager =
                WatchProgressManager(
                    context = context,
                    dao = database.watchProgressDao(),
                    ioDispatcher = Dispatchers.IO,
                )
            migratingManager.ensureMigratedAndLoaded()

            assertTrue(prefs.all.isEmpty())
            assertEquals(40_000L, migratingManager.getResumePositionAsync(12, AppConstants.TYPE_MOVIE))
            assertEquals(listOf(12), migratingManager.getLastSeenIdsAsync(AppConstants.TYPE_MOVIE))
            assertEquals(listOf(88), migratingManager.getLastSeenIdsAsync(AppConstants.TYPE_SERIES))
            assertEquals(8801, migratingManager.getLastEpisodeAsync(88)?.episodeId)
            assertEquals("mkv", migratingManager.getLastEpisodeAsync(88)?.containerExt)

            // Second manager instance does not wipe or duplicate existing Room state
            val secondManager =
                WatchProgressManager(
                    context = context,
                    dao = database.watchProgressDao(),
                    ioDispatcher = Dispatchers.IO,
                )
            secondManager.ensureMigratedAndLoaded()
            assertEquals(40_000L, secondManager.getResumePositionAsync(12, AppConstants.TYPE_MOVIE))
        }

    @Test
    fun lastSeen_normalizesTypeCase_andRemoveFromLastSeenPreservesProgress() =
        runTest {
            manager.saveProgressAsync(33, "Movie", 50_000L, 100_000L)
            manager.recordLastSeenAsync("MOVIE", 33)

            assertEquals(listOf(33), manager.getLastSeenIdsAsync("movie"))

            manager.removeFromLastSeenAsync("Movie", 33)
            assertTrue(manager.getLastSeenIdsAsync(AppConstants.TYPE_MOVIE).isEmpty())
            assertEquals(50_000L, manager.getResumePositionAsync(33, AppConstants.TYPE_MOVIE))
        }

    @Test
    fun seriesCompleted_togglesAndResetsWhenNewEpisodeRecorded() =
        runTest {
            manager.recordLastEpisodeAsync(200, 2001, "S1E1", "mp4")
            assertFalse(manager.isSeriesCompletedAsync(200))

            manager.setSeriesCompletedAsync(200, true)
            assertTrue(manager.isSeriesCompletedAsync(200))

            manager.recordLastEpisodeAsync(200, 2002, "S1E2", "mp4")
            assertFalse(manager.isSeriesCompletedAsync(200))
        }

    @Test
    fun clearAll_clearsProgressAndLastSeenKeys() =
        runTest {
            manager.saveProgress(10, AppConstants.TYPE_MOVIE, 20_000L, 100_000L, commitSync = true)
            manager.recordLastSeen(AppConstants.TYPE_MOVIE, 10)
            manager.recordLastEpisode(10, 101, "Ep 1", "mp4")
            manager.awaitPendingWrites()
            assertTrue(database.watchProgressDao().getAll().isNotEmpty())

            manager.clearAll()

            assertEquals(0L, manager.getResumePositionAsync(10, AppConstants.TYPE_MOVIE))
            assertTrue(manager.getLastSeenIdsAsync(AppConstants.TYPE_MOVIE).isEmpty())
            assertNull(manager.getLastEpisodeAsync(10))
            assertTrue(database.watchProgressDao().getAll().isEmpty())
        }

    @Test
    fun crossInstanceCoherence_updatesPropagateBetweenLoadedManagersAndClearAll() =
        runTest {
            val managerA = manager
            managerA.ensureMigratedAndLoaded()

            val managerB = WatchProgressManager(context, database.watchProgressDao())
            managerB.saveProgress(701, AppConstants.TYPE_MOVIE, 45_000L, 100_000L)
            managerB.recordLastSeen(AppConstants.TYPE_MOVIE, 701)
            managerB.recordLastSeen(AppConstants.TYPE_SERIES, 702)
            managerB.recordLastEpisode(702, 7021, "S1E1", "mkv")
            managerB.markCompleted(7021, AppConstants.TYPE_SERIES)
            managerB.awaitPendingWrites()

            // Loaded managerA must see all updates immediately (sync and async)
            managerA.ensureMigratedAndLoaded()
            val movieStatus = managerA.getWatchStatus(701, AppConstants.TYPE_MOVIE)
            assertTrue(movieStatus.isInProgress)
            assertEquals(45_000L, movieStatus.positionMs)
            assertEquals(45_000L, managerA.getResumePositionAsync(701, AppConstants.TYPE_MOVIE))
            assertEquals(7021, managerA.getLastEpisodeAsync(702)?.episodeId)
            assertEquals(listOf(701), managerA.getLastSeenIdsAsync(AppConstants.TYPE_MOVIE))
            assertEquals(listOf(702), managerA.getLastSeenIdsAsync(AppConstants.TYPE_SERIES))
            assertTrue(managerA.getWatchStatusAsync(7021, AppConstants.TYPE_SERIES).isWatched)

            val movieRow = database.watchProgressDao().getProgress(701, AppConstants.TYPE_MOVIE)
            val epRow = database.watchProgressDao().getProgress(7021, AppConstants.TYPE_SERIES)
            assertEquals(45_000L, movieRow?.positionMs)
            assertEquals(true, epRow?.watched)

            // Clearing via managerB must also clear managerA's cached view and Room
            managerB.clearAll()
            assertEquals(0L, managerA.getResumePosition(701, AppConstants.TYPE_MOVIE))
            assertFalse(managerA.getWatchStatus(7021, AppConstants.TYPE_SERIES).isWatched)
            assertNull(managerA.getLastEpisode(702))
            assertTrue(managerA.getLastSeenIds(AppConstants.TYPE_MOVIE).isEmpty())
            assertTrue(managerA.getLastSeenIdsAsync(AppConstants.TYPE_SERIES).isEmpty())
            assertTrue(database.watchProgressDao().getAll().isEmpty())
        }

    @Test
    @Config(application = Application::class, qualifiers = "fa")
    fun episodeAdapter_reflectsLoadedSharedProgressInViewHolder() =
        runTest {
            val managerA = manager
            managerA.ensureMigratedAndLoaded()

            val managerB = WatchProgressManager(context, database.watchProgressDao())
            managerB.markCompleted(101, AppConstants.TYPE_SERIES)
            managerB.saveProgress(102, AppConstants.TYPE_SERIES, 50_000L, 100_000L)
            managerB.awaitPendingWrites()

            val episodes =
                listOf(
                    EpisodeModel(id = "101", episodeNum = 1, title = "Ep 1", info = EpisodeInfo(movieImage = null)),
                    EpisodeModel(id = "102", episodeNum = 2, title = "Ep 2", info = EpisodeInfo(movieImage = null)),
                    EpisodeModel(id = "103", episodeNum = 3, title = "Ep 3", info = EpisodeInfo(movieImage = null)),
                )

            val uiModels =
                episodes.map { episode ->
                    val epId = episode.id?.toIntOrNull() ?: -1
                    val status = managerA.getWatchStatus(epId, AppConstants.TYPE_SERIES)
                    EpisodeUiModel(
                        episode = episode,
                        resolvedThumbUrl = null,
                        isWatched = status.isWatched,
                        isInProgress = status.isInProgress,
                        progressPercent = status.progressPercent,
                    )
                }

            val adapter = EpisodeAdapter {}
            adapter.submitList(uiModels)

            val parent = FrameLayout(context)

            val vhWatched = adapter.onCreateViewHolder(parent, 0)
            adapter.onBindViewHolder(vhWatched, 0)
            val watchedBadge = vhWatched.itemView.findViewById<TextView>(R.id.tvEpisodeWatchedBadge)
            val watchedBar = vhWatched.itemView.findViewById<ProgressBar>(R.id.pbEpisodeProgress)
            assertEquals(View.VISIBLE, watchedBadge.visibility)
            assertEquals("✓ دیده شده", watchedBadge.text.toString())
            assertEquals(View.VISIBLE, watchedBar.visibility)
            assertEquals(100, watchedBar.progress)

            val vhInProgress = adapter.onCreateViewHolder(parent, 0)
            adapter.onBindViewHolder(vhInProgress, 1)
            val inProgressBadge = vhInProgress.itemView.findViewById<TextView>(R.id.tvEpisodeWatchedBadge)
            val inProgressBar = vhInProgress.itemView.findViewById<ProgressBar>(R.id.pbEpisodeProgress)
            assertEquals(View.VISIBLE, inProgressBadge.visibility)
            assertEquals("ادامه پخش (۵۰%)", inProgressBadge.text.toString())
            assertEquals(View.VISIBLE, inProgressBar.visibility)
            assertEquals(50, inProgressBar.progress)

            val vhUnwatched = adapter.onCreateViewHolder(parent, 0)
            adapter.onBindViewHolder(vhUnwatched, 2)
            val unwatchedBadge = vhUnwatched.itemView.findViewById<TextView>(R.id.tvEpisodeWatchedBadge)
            val unwatchedBar = vhUnwatched.itemView.findViewById<ProgressBar>(R.id.pbEpisodeProgress)
            assertEquals(View.GONE, unwatchedBadge.visibility)
            assertEquals(View.GONE, unwatchedBar.visibility)
        }

    @Test
    fun rapidFireAndForgetWrites_executeInOrderWithoutOutOfOrderOverwrite() =
        runTest {
            val realIoManager = WatchProgressManager(context, database.watchProgressDao())
            realIoManager.ensureMigratedAndLoaded()

            for (i in 1..10) {
                val completeId = 1000 + i
                realIoManager.saveProgress(completeId, AppConstants.TYPE_MOVIE, 50_000L, 100_000L)
                realIoManager.markCompleted(completeId, AppConstants.TYPE_MOVIE)

                val resetId = 2000 + i
                realIoManager.saveProgress(resetId, AppConstants.TYPE_MOVIE, 50_000L, 100_000L)
                realIoManager.resetResumePosition(resetId, AppConstants.TYPE_MOVIE)
            }

            realIoManager.awaitPendingWrites()

            for (i in 1..10) {
                val completeId = 1000 + i
                val completeStatus = realIoManager.getWatchStatus(completeId, AppConstants.TYPE_MOVIE)
                assertTrue(completeStatus.isWatched)
                assertEquals(0L, completeStatus.positionMs)
                val completeRow = database.watchProgressDao().getProgress(completeId, AppConstants.TYPE_MOVIE)
                assertNotNull(completeRow)
                assertTrue(completeRow!!.watched)
                assertEquals(0L, completeRow.positionMs)

                val resetId = 2000 + i
                assertEquals(0L, realIoManager.getResumePosition(resetId, AppConstants.TYPE_MOVIE))
                val resetRow = database.watchProgressDao().getProgress(resetId, AppConstants.TYPE_MOVIE)
                assertNotNull(resetRow)
                assertEquals(0L, resetRow!!.positionMs)
            }

            // Rapid saveProgress immediately followed by clearAll must never resurrect rows in Room
            for (i in 1..5) {
                realIoManager.saveProgress(3000 + i, AppConstants.TYPE_MOVIE, 50_000L, 100_000L)
                realIoManager.clearAll()
                assertEquals(0L, realIoManager.getResumePosition(3000 + i, AppConstants.TYPE_MOVIE))
                assertTrue(database.watchProgressDao().getAll().isEmpty())
            }
        }

    @Test
    fun distinctDatabases_keepProgressStoresIsolated() =
        runTest {
            val db2 =
                Room
                    .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            val manager2 = WatchProgressManager(context, db2.watchProgressDao())
            try {
                manager.saveProgressAsync(404, AppConstants.TYPE_MOVIE, 30_000L, 100_000L)
                manager.awaitPendingWrites()

                manager2.ensureMigratedAndLoaded()
                assertEquals(0L, manager2.getResumePositionAsync(404, AppConstants.TYPE_MOVIE))
                assertTrue(db2.watchProgressDao().getAll().isEmpty())
            } finally {
                withTimeout(5_000L) {
                    manager2.awaitPendingWrites()
                }
                WatchProgressManager.clearStoreForTests(db2.watchProgressDao())
                db2.close()
            }
        }

    @Test
    fun progressThresholds_verifyExact4999ms_5000ms_87999ms_88000ms_andOverDuration() =
        runTest {
            val duration = 100_000L

            // 4,999ms (< 5,000ms) -> not resumable, not in progress
            manager.saveProgressAsync(101, AppConstants.TYPE_MOVIE, 4_999L, duration)
            val s4999 = manager.getWatchStatusAsync(101, AppConstants.TYPE_MOVIE)
            assertFalse(s4999.isInProgress)
            assertFalse(s4999.isWatched)
            assertEquals(0L, manager.getResumePositionAsync(101, AppConstants.TYPE_MOVIE))

            // 5,000ms -> in progress (5%)
            manager.saveProgressAsync(101, AppConstants.TYPE_MOVIE, 5_000L, duration)
            val s5000 = manager.getWatchStatusAsync(101, AppConstants.TYPE_MOVIE)
            assertTrue(s5000.isInProgress)
            assertFalse(s5000.isWatched)
            assertEquals(5_000L, manager.getResumePositionAsync(101, AppConstants.TYPE_MOVIE))
            assertEquals(5, s5000.progressPercent)

            // 87,999ms (< 88% of 100,000ms) -> still in progress
            manager.saveProgressAsync(101, AppConstants.TYPE_MOVIE, 87_999L, duration)
            val s87999 = manager.getWatchStatusAsync(101, AppConstants.TYPE_MOVIE)
            assertTrue(s87999.isInProgress)
            assertFalse(s87999.isWatched)
            assertEquals(87_999L, manager.getResumePositionAsync(101, AppConstants.TYPE_MOVIE))

            // 88,000ms (== 88%) -> completed, position reset to 0
            manager.saveProgressAsync(101, AppConstants.TYPE_MOVIE, 88_000L, duration)
            val s88000 = manager.getWatchStatusAsync(101, AppConstants.TYPE_MOVIE)
            assertFalse(s88000.isInProgress)
            assertTrue(s88000.isWatched)
            assertEquals(100, s88000.progressPercent)
            assertEquals(0L, manager.getResumePositionAsync(101, AppConstants.TYPE_MOVIE))

            // Over-duration (120,000 / 100,000) -> completed cleanly
            manager.saveProgressAsync(102, AppConstants.TYPE_MOVIE, 120_000L, duration)
            val sOver = manager.getWatchStatusAsync(102, AppConstants.TYPE_MOVIE)
            assertTrue(sOver.isWatched)
            assertFalse(sOver.isInProgress)
            assertEquals(0L, manager.getResumePositionAsync(102, AppConstants.TYPE_MOVIE))

            // Invalid durationMs == 0 and streamId <= 0 are ignored
            manager.saveProgressAsync(103, AppConstants.TYPE_MOVIE, 20_000L, 0L)
            assertEquals(0L, manager.getWatchStatusAsync(103, AppConstants.TYPE_MOVIE).durationMs)
            manager.saveProgressAsync(0, AppConstants.TYPE_MOVIE, 20_000L, duration)
            assertEquals(0L, manager.getResumePositionAsync(0, AppConstants.TYPE_MOVIE))
        }

    @Test
    fun preLoadMutation_isPreservedWhenEnsureMigratedAndLoadedCompletes() =
        runTest {
            val db2 =
                Room
                    .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            try {
                // Seed older Room state before WatchProgressManager loads
                db2.watchProgressDao().upsertAll(
                    listOf(
                        WatchProgressEntity(
                            streamId = 555,
                            streamType = AppConstants.TYPE_MOVIE,
                            positionMs = 10_000L,
                            durationMs = 100_000L,
                            watched = false,
                            updatedAt = 1_000L,
                        ),
                    ),
                )

                val freshManager =
                    WatchProgressManager(
                        context = context,
                        dao = db2.watchProgressDao(),
                        ioDispatcher = Dispatchers.IO,
                    )

                // Mutate BEFORE ensureMigratedAndLoaded()
                freshManager.saveProgress(555, AppConstants.TYPE_MOVIE, 65_000L, 100_000L)
                freshManager.ensureMigratedAndLoaded()
                freshManager.awaitPendingWrites()

                assertEquals(65_000L, freshManager.getResumePosition(555, AppConstants.TYPE_MOVIE))
                val persisted = db2.watchProgressDao().getProgress(555, AppConstants.TYPE_MOVIE)
                assertNotNull(persisted)
                assertEquals(65_000L, persisted!!.positionMs)
            } finally {
                withTimeout(5_000L) {
                    WatchProgressManager(context, db2.watchProgressDao(), Dispatchers.IO).awaitPendingWrites()
                }
                WatchProgressManager.clearStoreForTests(db2.watchProgressDao())
                db2.close()
            }
        }
}
