package com.player.iptv.ui.player

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.data.model.UserInfo
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class PlayerViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var application: Application
    private lateinit var database: AppDatabase
    private lateinit var sessionManager: SessionManager
    private lateinit var watchProgressManager: WatchProgressManager
    private lateinit var iptvRepository: IptvRepository
    private lateinit var watchNextSyncCount: AtomicInteger

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        application = ApplicationProvider.getApplicationContext()
        clearPrefs()

        database =
            Room
                .inMemoryDatabaseBuilder(application, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        sessionManager = SessionManager(application, ioDispatcher = Dispatchers.IO)
        watchProgressManager =
            WatchProgressManager(
                context = application,
                dao = database.watchProgressDao(),
                ioDispatcher = Dispatchers.IO,
            )
        iptvRepository = IptvRepository(database, sessionManager)
        watchNextSyncCount = AtomicInteger(0)

        sessionManager.saveSession(
            url = "http://provider.local:8080",
            user = "demo",
            pass = "secret",
            response =
                LoginResponse(
                    userInfo =
                        UserInfo(
                            username = "demo",
                            password = "secret",
                            allowedOutputFormats = listOf("ts"),
                        ),
                ),
        )
        runBlocking {
            sessionManager.awaitPendingWrites()
            watchProgressManager.ensureMigratedAndLoaded()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            withTimeout(5_000L) {
                watchProgressManager.awaitPendingWrites()
                sessionManager.awaitPendingWrites()
            }
        }
        WatchProgressManager.clearStoreForTests(database.watchProgressDao())
        SessionManager.clearStoreForTests(application)
        database.close()
        clearPrefs()
    }

    private fun clearPrefs() {
        application
            .getSharedPreferences("iptv_session_prefs", Application.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        application
            .getSharedPreferences("iptv_watch_progress", Application.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        application
            .getSharedPreferences("iptv_db_migration_prefs", Application.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun createViewModel(handle: SavedStateHandle): PlayerViewModel =
        PlayerViewModel(
            savedStateHandle = handle,
            database = database,
            sessionManager = sessionManager,
            iptvRepository = iptvRepository,
            watchProgressManager = watchProgressManager,
            enqueueWatchNextSync = { watchNextSyncCount.incrementAndGet() },
        )

    @Test
    fun extraStartFromZero_isConsumedOnce_andRestoredViewModelResumesSavedPosition() =
        runBlocking {
            watchProgressManager.saveProgressAsync(
                streamId = 201,
                streamType = AppConstants.TYPE_MOVIE,
                positionMs = 45_000L,
                durationMs = 120_000L,
            )
            assertEquals(45_000L, watchProgressManager.getResumePosition(201, AppConstants.TYPE_MOVIE))

            val handle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 201,
                        AppConstants.EXTRA_STREAM_NAME to "Movie 201",
                        AppConstants.EXTRA_STREAM_URL to "http://provider.local:8080/movie/demo/secret/201.mp4",
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_MOVIE,
                        AppConstants.EXTRA_START_FROM_ZERO to true,
                    ),
                )

            val vm1 = createViewModel(handle)
            assertEquals(false, handle.get<Boolean>(AppConstants.EXTRA_START_FROM_ZERO))

            vm1.startPlayback()
            val firstEvent =
                withTimeout(5_000L) {
                    vm1.events.first() as PlayerEvent.PlayStream
                }
            assertEquals(0L, firstEvent.startPositionMs)
            assertFalse(firstEvent.showResumeToast)
            assertEquals("http://provider.local:8080/movie/demo/secret/201.mp4", firstEvent.url)

            // Simulate user watching to 60s before process death
            vm1.saveCurrentProgress(positionMs = 60_000L, durationMs = 120_000L, triggerWatchNextSync = true)
            vm1.setPausedByUser(true)
            watchProgressManager.awaitPendingWrites()

            // Recreate ViewModel with the same SavedStateHandle (simulating process death restoration)
            val vm2 = createViewModel(handle)
            assertTrue(vm2.wasPausedByUser)
            assertEquals(60_000L, vm2.resumePositionMs)

            vm2.startPlayback()
            val secondEvent =
                withTimeout(5_000L) {
                    vm2.events.first() as PlayerEvent.PlayStream
                }
            assertEquals(60_000L, secondEvent.startPositionMs)
            assertTrue(secondEvent.showResumeToast)
        }

    @Test
    fun switchChannelNextAndPrev_updatesSavedStateHandle_andWrapsAroundWithHttpUrl() =
        runBlocking {
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(streamId = 10, num = 1, name = "Channel 1", streamType = AppConstants.TYPE_LIVE, categoryId = "cat1"),
                    StreamEntity(streamId = 20, num = 2, name = "Channel 2", streamType = AppConstants.TYPE_LIVE, categoryId = "cat1"),
                    StreamEntity(streamId = 30, num = 3, name = "Channel 3", streamType = AppConstants.TYPE_LIVE, categoryId = "cat1"),
                ),
            )

            val handle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 10,
                        AppConstants.EXTRA_STREAM_NAME to "Channel 1",
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_LIVE,
                        AppConstants.EXTRA_CATEGORY_ID to "cat1",
                    ),
                )
            val vm = createViewModel(handle)

            val loaded =
                withTimeout(5_000L) {
                    vm.uiState.first { it.channels.size == 3 }
                }
            assertEquals(0, loaded.currentChannelIndex)

            vm.switchChannelNext()
            assertEquals(20, handle.get<Int>(AppConstants.EXTRA_STREAM_ID))
            assertEquals("Channel 2", handle.get<String>(AppConstants.EXTRA_STREAM_NAME))
            val nextEvent = withTimeout(5_000L) { vm.events.first() as PlayerEvent.PlayStream }
            assertEquals("http://provider.local:8080/live/demo/secret/20.ts", nextEvent.url)

            vm.switchChannelPrev()
            assertEquals(10, handle.get<Int>(AppConstants.EXTRA_STREAM_ID))
            val backToFirst = withTimeout(5_000L) { vm.events.first() as PlayerEvent.PlayStream }
            assertEquals("http://provider.local:8080/live/demo/secret/10.ts", backToFirst.url)

            // Wrap around backwards from index 0 -> index 2 (Channel 3)
            vm.switchChannelPrev()
            assertEquals(30, handle.get<Int>(AppConstants.EXTRA_STREAM_ID))
            assertEquals("Channel 3", handle.get<String>(AppConstants.EXTRA_STREAM_NAME))
            val wrappedEvent = withTimeout(5_000L) { vm.events.first() as PlayerEvent.PlayStream }
            assertEquals("http://provider.local:8080/live/demo/secret/30.ts", wrappedEvent.url)
        }

    @Test
    fun playNextQueuedEpisode_updatesSavedStateHandle_andSetsSeriesCompletedWhenQueueEnds() =
        runBlocking {
            val handle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 501,
                        AppConstants.EXTRA_STREAM_NAME to "Series - S1E1",
                        AppConstants.EXTRA_STREAM_URL to "http://provider.local:8080/series/demo/secret/501.mp4",
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_SERIES,
                        AppConstants.EXTRA_SERIES_ID to 900,
                        AppConstants.EXTRA_EPISODE_QUEUE_IDS to intArrayOf(501, 502),
                        AppConstants.EXTRA_EPISODE_QUEUE_TITLES to arrayListOf("Series - S1E1", "Series - S1E2"),
                        AppConstants.EXTRA_EPISODE_QUEUE_URLS to
                            arrayListOf(
                                "http://provider.local:8080/series/demo/secret/501.mp4",
                                "http://provider.local:8080/series/demo/secret/502.mp4",
                            ),
                        AppConstants.EXTRA_EPISODE_QUEUE_EXTS to arrayListOf("mp4", "mkv"),
                        AppConstants.EXTRA_EPISODE_QUEUE_INDEX to 0,
                    ),
                )

            val vm = createViewModel(handle)
            assertTrue(vm.hasNextQueuedEpisode())

            // Ending episode 1 (not last in queue) marks episode 1 watched and series NOT completed yet
            vm.onPlaybackEnded()
            watchProgressManager.awaitPendingWrites()
            assertTrue(watchProgressManager.getWatchStatus(501, AppConstants.TYPE_SERIES).isWatched)
            assertFalse(watchProgressManager.isSeriesCompleted(900))

            // Advance to episode 2
            assertTrue(vm.playNextQueuedEpisode())
            assertEquals(1, handle.get<Int>(AppConstants.EXTRA_EPISODE_QUEUE_INDEX))
            assertEquals(502, handle.get<Int>(AppConstants.EXTRA_STREAM_ID))
            assertEquals("Series - S1E2", handle.get<String>(AppConstants.EXTRA_STREAM_NAME))
            assertFalse(vm.hasNextQueuedEpisode())

            val ep2Event = withTimeout(5_000L) { vm.events.first() as PlayerEvent.PlayStream }
            assertEquals("http://provider.local:8080/series/demo/secret/502.mp4", ep2Event.url)
            assertEquals("Series - S1E2", ep2Event.title)

            // Recreate ViewModel with same SavedStateHandle -> restores episode 2
            val restoredVm = createViewModel(handle)
            assertEquals(1, restoredVm.currentQueueIndex)
            assertEquals(502, restoredVm.currentStreamId)

            // Ending final episode in queue marks series completed
            restoredVm.onPlaybackEnded()
            watchProgressManager.awaitPendingWrites()
            assertTrue(watchProgressManager.getWatchStatus(502, AppConstants.TYPE_SERIES).isWatched)
            assertTrue(watchProgressManager.isSeriesCompleted(900))
            assertTrue(watchNextSyncCount.get() >= 2)
        }

    @Test
    fun audioAndSubtitlePreferences_persistViaSessionManager() =
        runBlocking {
            val handle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 300,
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_MOVIE,
                    ),
                )
            val vm = createViewModel(handle)

            vm.saveAudioPreference("fas")
            vm.saveSubtitlePreference("eng")
            sessionManager.awaitPendingWrites()
            assertEquals("fas", vm.getPreferredAudioLanguage())
            assertEquals("eng", vm.getPreferredSubtitleLanguage())
            assertFalse(vm.isSubtitlesDisabled())

            vm.saveSubtitlePreference(null)
            sessionManager.awaitPendingWrites()
            assertTrue(vm.isSubtitlesDisabled())
            assertEquals(null, vm.getPreferredSubtitleLanguage())
        }

    @Test
    fun saveSubtitlePreference_undOrBlank_clearsStalePreferredLanguageAndEnablesSubtitles() =
        runBlocking {
            val handle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 301,
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_MOVIE,
                    ),
                )
            val vm = createViewModel(handle)

            vm.saveSubtitlePreference("eng")
            sessionManager.awaitPendingWrites()
            assertEquals("eng", vm.getPreferredSubtitleLanguage())
            assertFalse(vm.isSubtitlesDisabled())

            vm.saveSubtitlePreference("und")
            sessionManager.awaitPendingWrites()
            assertFalse(vm.isSubtitlesDisabled())
            assertEquals(null, vm.getPreferredSubtitleLanguage())

            vm.saveSubtitlePreference("fas")
            sessionManager.awaitPendingWrites()
            assertEquals("fas", vm.getPreferredSubtitleLanguage())

            vm.saveSubtitlePreference("   ")
            sessionManager.awaitPendingWrites()
            assertFalse(vm.isSubtitlesDisabled())
            assertEquals(null, vm.getPreferredSubtitleLanguage())
        }

    @Test
    fun saveCurrentProgress_ignoresLiveInvalidDurationAndThrottlesWatchNextSync() =
        runBlocking {
            // Live stream ignores saveCurrentProgress completely
            val liveHandle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 401,
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_LIVE,
                    ),
                )
            val liveVm = createViewModel(liveHandle)
            liveVm.saveCurrentProgress(positionMs = 20_000L, durationMs = 60_000L, triggerWatchNextSync = true)
            watchProgressManager.awaitPendingWrites()
            assertEquals(0, watchNextSyncCount.get())
            assertEquals(0L, liveVm.resumePositionMs)

            // VOD with invalid duration (<= 0) or negative position is ignored
            val vodHandle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 402,
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_MOVIE,
                    ),
                )
            val vodVm = createViewModel(vodHandle)
            vodVm.saveCurrentProgress(positionMs = 15_000L, durationMs = 0L, triggerWatchNextSync = true)
            vodVm.saveCurrentProgress(positionMs = -1L, durationMs = 100_000L, triggerWatchNextSync = true)
            watchProgressManager.awaitPendingWrites()
            assertEquals(0, watchNextSyncCount.get())

            // Valid VOD progress throttles WatchNext sync until resetWatchNextSynced()
            vodVm.saveCurrentProgress(positionMs = 15_000L, durationMs = 120_000L, triggerWatchNextSync = true)
            vodVm.saveCurrentProgress(positionMs = 25_000L, durationMs = 120_000L, triggerWatchNextSync = true)
            watchProgressManager.awaitPendingWrites()
            assertEquals(1, watchNextSyncCount.get())
            assertEquals(25_000L, vodVm.resumePositionMs)

            vodVm.resetWatchNextSynced()
            vodVm.saveCurrentProgress(positionMs = 35_000L, durationMs = 120_000L, triggerWatchNextSync = true)
            watchProgressManager.awaitPendingWrites()
            assertEquals(2, watchNextSyncCount.get())

            // Truncated EXTRA_EPISODE_QUEUE_URLS disables next episode queue safely
            val truncatedQueueHandle =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 601,
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_SERIES,
                        AppConstants.EXTRA_EPISODE_QUEUE_IDS to intArrayOf(601, 602),
                        AppConstants.EXTRA_EPISODE_QUEUE_TITLES to arrayListOf("Ep 1", "Ep 2"),
                        AppConstants.EXTRA_EPISODE_QUEUE_URLS to arrayListOf("http://provider.local:8080/series/demo/secret/601.mp4"),
                        AppConstants.EXTRA_EPISODE_QUEUE_INDEX to 0,
                    ),
                )
            val truncatedVm = createViewModel(truncatedQueueHandle)
            assertFalse(truncatedVm.hasNextQueuedEpisode())
            assertFalse(truncatedVm.playNextQueuedEpisode())
        }
}
