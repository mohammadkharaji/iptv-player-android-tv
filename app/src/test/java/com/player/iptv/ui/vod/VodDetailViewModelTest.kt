package com.player.iptv.ui.vod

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
import com.player.iptv.data.model.SeasonModel
import com.player.iptv.data.model.UserInfo
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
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
class VodDetailViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var application: Application
    private lateinit var database: AppDatabase
    private lateinit var sessionManager: SessionManager
    private lateinit var watchProgressManager: WatchProgressManager
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        application = ApplicationProvider.getApplicationContext()
        SessionManager.clearStoreForTests(application)

        database =
            Room
                .inMemoryDatabaseBuilder(application, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        sessionManager = SessionManager(application)
        watchProgressManager =
            WatchProgressManager(
                context = application,
                dao = database.watchProgressDao(),
                ioDispatcher = Dispatchers.IO,
            )
        server = MockWebServer()
        server.start()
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
        runCatching { server.shutdown() }
    }

    private fun seriesJsonResponse(): String =
        """
        {
          "seasons": [
            {"season_number": 1, "name": "Season 1", "episode_count": 1},
            {"season_number": 2, "name": "Season 2", "episode_count": 2}
          ],
          "info": {
            "name": "Dark Matter",
            "rating": "8.7",
            "plot": "Sci-fi thriller",
            "cover": "http://img.local/cover.jpg"
          },
          "episodes": {
            "1": [
              {"id": "1001", "episode_num": 1, "title": "S1E1", "container_extension": "mp4", "season": 1}
            ],
            "2": [
              {"id": "2001", "episode_num": 1, "title": "S2E1", "container_extension": "mkv", "season": 2},
              {"id": "2002", "episode_num": 2, "title": "S2E2", "container_extension": "mp4", "season": 2}
            ]
          }
        }
        """.trimIndent()

    private fun createViewModel(savedStateHandle: SavedStateHandle): VodDetailViewModel =
        VodDetailViewModel(
            savedStateHandle = savedStateHandle,
            database = database,
            sessionManager = sessionManager,
            iptvRepository = IptvRepository(database, sessionManager),
            watchProgressManager = watchProgressManager,
            ioDispatcher = Dispatchers.IO,
        )

    @Test
    fun savedStateHandle_persistsAndRestoresSelectedSeasonAcrossRecreation() =
        runBlocking {
            val httpBase = server.url("").toString().trimEnd('/')
            sessionManager.saveSession(
                url = httpBase,
                user = "u",
                pass = "p",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            sessionManager.awaitPendingWrites()

            server.enqueue(MockResponse().setResponseCode(200).setBody(seriesJsonResponse()))
            server.enqueue(MockResponse().setResponseCode(200).setBody(seriesJsonResponse()))

            val ssh =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 90,
                        AppConstants.EXTRA_STREAM_NAME to "Dark Matter",
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_SERIES,
                    ),
                )
            val vm1 = createViewModel(ssh)
            withTimeout(5_000L) {
                vm1.uiState.first { !it.isSeriesLoading && it.seasons.size == 2 }
            }
            assertEquals(1, vm1.uiState.value.selectedSeasonNumber)

            vm1.selectSeason(SeasonModel(seasonNumber = 2, name = "Season 2", episodeCount = 2))
            assertEquals(2, vm1.uiState.value.selectedSeasonNumber)
            assertEquals(2, vm1.uiState.value.episodes.size)
            assertEquals(2, ssh.get<Int>(VodDetailViewModel.KEY_SELECTED_SEASON))

            // Simulate process death/recreation with SavedStateHandle preserving KEY_SELECTED_SEASON = 2
            val restoredSsh =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_STREAM_ID to 90,
                        AppConstants.EXTRA_STREAM_NAME to "Dark Matter",
                        AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_SERIES,
                        VodDetailViewModel.KEY_SELECTED_SEASON to ssh.get<Int>(VodDetailViewModel.KEY_SELECTED_SEASON),
                    ),
                )
            val vm2 = createViewModel(restoredSsh)
            val restored =
                withTimeout(5_000L) {
                    vm2.uiState.first { !it.isSeriesLoading && it.seasons.size == 2 }
                }
            assertEquals(2, restored.selectedSeasonNumber)
            assertEquals(2, restored.episodes.size)
            assertEquals("2001", restored.episodes[0].episode.id)
        }

    @Test
    fun playEpisode_usesEpisodeQueueBuilderAndEmitsQueueExtras() =
        runBlocking {
            val httpBase = server.url("").toString().trimEnd('/')
            sessionManager.saveSession(
                url = httpBase,
                user = "alice",
                pass = "secret",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            sessionManager.awaitPendingWrites()
            server.enqueue(MockResponse().setResponseCode(200).setBody(seriesJsonResponse()))

            val vm =
                createViewModel(
                    SavedStateHandle(
                        mapOf(
                            AppConstants.EXTRA_STREAM_ID to 90,
                            AppConstants.EXTRA_STREAM_NAME to "Dark Matter",
                            AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_SERIES,
                        ),
                    ),
                )
            withTimeout(5_000L) {
                vm.uiState.first { !it.isSeriesLoading && it.seasons.size == 2 }
            }
            vm.selectSeason(SeasonModel(seasonNumber = 2, name = "Season 2", episodeCount = 2))
            val firstSeason2Ep =
                vm.uiState.value.episodes
                    .first()
                    .episode

            val eventDeferred =
                async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5_000L) {
                        vm.events.first { it is VodDetailEvent.LaunchPlayer }
                    }
                }
            vm.playEpisode(firstSeason2Ep)

            val event = eventDeferred.await() as VodDetailEvent.LaunchPlayer
            assertEquals(2001, event.streamId)
            assertEquals(90, event.seriesId)
            assertTrue(event.streamUrl.startsWith("http://"))
            assertTrue(event.streamUrl.endsWith("/series/alice/secret/2001.mkv"))
            assertNotNull(event.queue)
            assertEquals(listOf(2001, 2002), event.queue!!.ids.toList())
        }

    @Test
    fun onResume_refreshesEpisodeWatchStatusAndToggleFavoriteUpdatesDb() =
        runBlocking {
            val httpBase = server.url("").toString().trimEnd('/')
            sessionManager.saveSession(
                url = httpBase,
                user = "u",
                pass = "p",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            sessionManager.awaitPendingWrites()
            database.streamDao().insertStreams(
                listOf(StreamEntity(90, 1, "Dark Matter", AppConstants.TYPE_SERIES, categoryId = "1", isFavorite = false)),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(seriesJsonResponse()))

            val vm =
                createViewModel(
                    SavedStateHandle(
                        mapOf(
                            AppConstants.EXTRA_STREAM_ID to 90,
                            AppConstants.EXTRA_STREAM_NAME to "Dark Matter",
                            AppConstants.EXTRA_STREAM_TYPE to AppConstants.TYPE_SERIES,
                        ),
                    ),
                )
            withTimeout(5_000L) {
                vm.uiState.first { !it.isSeriesLoading && it.episodes.isNotEmpty() }
            }

            // Mark episode 1001 watched and simulate returning to VodDetailActivity
            watchProgressManager.markCompletedAsync(1001, AppConstants.TYPE_SERIES)
            vm.onResume()
            val refreshed =
                withTimeout(5_000L) {
                    vm.uiState.first { it.episodes.firstOrNull()?.isWatched == true }
                }
            assertTrue(refreshed.episodes.first().isWatched)

            vm.toggleFavorite()
            val favState =
                withTimeout(5_000L) {
                    vm.uiState.first { it.isFavorite }
                }
            assertTrue(favState.isFavorite)
            assertTrue(database.streamDao().getStreamById(90, AppConstants.TYPE_SERIES)?.isFavorite == true)
        }
}
