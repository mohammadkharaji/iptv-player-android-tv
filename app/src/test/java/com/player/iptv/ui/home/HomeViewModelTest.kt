package com.player.iptv.ui.home

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.LoginResponse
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
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
class HomeViewModelTest {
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
        application
            .getSharedPreferences("iptv_update_prefs", Application.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        application
            .getSharedPreferences("iptv_db_migration_prefs", Application.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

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

    private fun createViewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
        isSelfUpdateEnabled: Boolean = false,
    ): HomeViewModel {
        val updateManager =
            AppUpdateManager(
                context = application,
                selfUpdateEnabled = isSelfUpdateEnabled,
                urlValidator = { true },
                releaseApiUrl = server.url("/releases/latest").toString(),
            )
        return HomeViewModel(
            savedStateHandle = savedStateHandle,
            database = database,
            sessionManager = sessionManager,
            iptvRepository = IptvRepository(database, sessionManager),
            watchProgressManager = watchProgressManager,
            appUpdateManager = updateManager,
            isSelfUpdateEnabled = isSelfUpdateEnabled,
            ioDispatcher = Dispatchers.IO,
        )
    }

    @Test
    fun savedStateHandle_persistsAndRestoresHeroIndexAcrossRecreation() =
        runBlocking {
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(1, 1, "Movie A", AppConstants.TYPE_MOVIE, "http://img/1.jpg", categoryId = "1", addedTime = 10),
                    StreamEntity(2, 2, "Movie B", AppConstants.TYPE_MOVIE, "http://img/2.jpg", categoryId = "1", addedTime = 20),
                    StreamEntity(3, 3, "Series A", AppConstants.TYPE_SERIES, "http://img/3.jpg", categoryId = "2", addedTime = 30),
                ),
            )

            val ssh = SavedStateHandle()
            val firstVm = createViewModel(savedStateHandle = ssh)
            withTimeout(5_000L) {
                firstVm.uiState.first { it.heroItems.size == 3 }
            }

            firstVm.nextHero()
            assertEquals(1, firstVm.uiState.value.currentHeroIndex)
            assertEquals(1, ssh.get<Int>(HomeViewModel.KEY_HERO_INDEX))

            val restoredVm =
                createViewModel(
                    savedStateHandle =
                        SavedStateHandle(
                            mapOf(
                                HomeViewModel.KEY_HERO_INDEX to ssh.get<Int>(HomeViewModel.KEY_HERO_INDEX),
                            ),
                        ),
                )
            val restoredState =
                withTimeout(5_000L) {
                    restoredVm.uiState.first { it.heroItems.size == 3 }
                }
            assertEquals(1, restoredState.currentHeroIndex)
        }

    @Test
    fun checkForAppUpdate_respectsEnableSelfUpdateFlag() =
        runBlocking {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "tag_name": "v99.0.0",
                      "name": "v99.0.0",
                      "body": "Update notes",
                      "html_url": "https://github.com/test/repo/releases/tag/v99.0.0",
                      "assets": [
                        {
                          "name": "app-github-release.apk",
                          "browser_download_url": "${server.url("/download/app-github-release.apk")}",
                          "size": 12345
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )

            val playVm = createViewModel(isSelfUpdateEnabled = false)
            playVm.checkForAppUpdate(force = true)
            assertEquals(0, server.requestCount)

            val githubVm = createViewModel(isSelfUpdateEnabled = true)
            val eventDeferred =
                async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5_000L) {
                        githubVm.events.first { it is HomeEvent.AvailableUpdate }
                    }
                }
            githubVm.checkForAppUpdate(force = true)
            val event = eventDeferred.await() as HomeEvent.AvailableUpdate
            assertEquals(1, server.requestCount)
            assertEquals("v99.0.0", event.info.versionName)
        }

    @Test
    fun openContinueWatchingItem_series_emitsLaunchPlayerWithHttpUrlAndEpisodeQueue() =
        runBlocking {
            val httpBase = server.url("").toString().trimEnd('/')
            assertTrue(httpBase.startsWith("http://"))

            sessionManager.saveSession(
                url = httpBase,
                user = "alice",
                pass = "secret",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            sessionManager.awaitPendingWrites()

            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "seasons": [{"season_number": 1, "name": "Season 1", "episode_count": 2}],
                              "info": {"name": "My Series"},
                              "episodes": {
                                "1": [
                                  {"id": "501", "episode_num": 1, "title": "Ep 1", "container_extension": "mkv", "season": 1},
                                  {"id": "502", "episode_num": 2, "title": "Ep 2", "container_extension": "mp4", "season": 1}
                                ]
                              }
                            }
                            """.trimIndent(),
                        )
                }

            val seriesStream =
                StreamEntity(
                    streamId = 300,
                    num = 1,
                    name = "My Series",
                    streamType = AppConstants.TYPE_SERIES,
                    categoryId = "3",
                )
            watchProgressManager.recordLastEpisodeAsync(300, 501, "My Series - فصل 1 قسمت 1", "mkv")

            val vm = createViewModel()
            val eventDeferred =
                async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5_000L) {
                        vm.events.first { it is HomeEvent.LaunchPlayer }
                    }
                }
            vm.openContinueWatchingItem(seriesStream)

            val event = eventDeferred.await() as HomeEvent.LaunchPlayer
            assertEquals(501, event.streamId)
            assertEquals(300, event.seriesId)
            assertEquals(AppConstants.TYPE_SERIES, event.streamType)
            assertTrue(event.streamUrl.startsWith("http://"))
            assertTrue(event.streamUrl.endsWith("/series/alice/secret/501.mkv"))
            assertNotNull(event.queue)
            assertEquals(2, event.queue!!.ids.size)
            assertEquals(501, event.queue!!.ids[0])
            assertEquals(502, event.queue!!.ids[1])
        }
}
