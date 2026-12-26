package com.player.iptv.ui.login

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.data.model.UserInfo
import com.player.iptv.data.repository.AuthRepository
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class LoginViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var application: Application
    private lateinit var database: AppDatabase
    private lateinit var sessionManager: SessionManager
    private lateinit var watchProgressManager: WatchProgressManager
    private lateinit var server: MockWebServer
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var syncCompletedCount: AtomicInteger
    private lateinit var clearLauncherCount: AtomicInteger
    private var createdViewModel: LoginViewModel? = null

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        application = ApplicationProvider.getApplicationContext()
        SessionManager.clearStoreForTests(application)
        clearAllPrefs()

        database =
            Room
                .inMemoryDatabaseBuilder(application, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        sessionManager = SessionManager(application)
        runBlocking {
            withTimeout(5_000L) {
                sessionManager.ensureLoaded()
            }
        }
        watchProgressManager =
            WatchProgressManager(
                context = application,
                dao = database.watchProgressDao(),
                ioDispatcher = Dispatchers.IO,
            )
        server = MockWebServer()
        server.start()

        viewModelStore = ViewModelStore()
        syncCompletedCount = AtomicInteger(0)
        clearLauncherCount = AtomicInteger(0)
        createdViewModel = null
    }

    @After
    fun tearDown() {
        runBlocking {
            withTimeout(5_000L) {
                createdViewModel?.deviceMacAddress?.first { it.isNotEmpty() }
                sessionManager.awaitPendingWrites()
                watchProgressManager.awaitPendingWrites()
            }
        }
        createdViewModel = null
        viewModelStore.clear()
        WatchProgressManager.clearStoreForTests(database.watchProgressDao())
        SessionManager.clearStoreForTests(application)
        database.close()
        runCatching { server.shutdown() }
        clearAllPrefs()
    }

    private fun clearAllPrefs() {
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

    private fun createViewModel(): LoginViewModel {
        val factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    LoginViewModel(
                        application = application,
                        sessionManager = sessionManager,
                        database = database,
                        authRepository = AuthRepository(sessionManager),
                        iptvRepository = IptvRepository(database, sessionManager),
                        watchProgressManager = watchProgressManager,
                        onSyncCompleted = { syncCompletedCount.incrementAndGet() },
                        onClearLauncherState = { clearLauncherCount.incrementAndGet() },
                        ioDispatcher = mainDispatcherRule.dispatcher,
                    ) as T
            }
        return ViewModelProvider(viewModelStore, factory)[LoginViewModel::class.java].also {
            createdViewModel = it
        }
    }

    private fun installHappyXtreamDispatcher(failVodStreams: Boolean = false) {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val action = request.requestUrl?.queryParameter("action")
                    if (action == null) {
                        return MockResponse().setResponseCode(200).setBody(
                            """{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["ts"]}}""",
                        )
                    }
                    if (failVodStreams && action == "get_vod_streams") {
                        return MockResponse().setResponseCode(500).setBody("Internal Server Error")
                    }
                    val body =
                        when (action) {
                            "get_live_categories" -> """[{"category_id":"1","category_name":"News","parent_id":0}]"""
                            "get_live_streams" ->
                                """[{"num":1,"name":"Channel 1","stream_type":"live","stream_id":101,"category_id":"1"}]"""
                            "get_vod_categories" -> """[{"category_id":"2","category_name":"Action","parent_id":0}]"""
                            "get_vod_streams" ->
                                """[{"num":1,"name":"Movie 1","stream_type":"movie","stream_id":201,""" +
                                    """"category_id":"2","container_extension":"mp4"}]"""
                            "get_series_categories" -> """[{"category_id":"3","category_name":"Drama","parent_id":0}]"""
                            "get_series" -> """[{"num":1,"name":"Series 1","series_id":301,"category_id":"3"}]"""
                            else -> "[]"
                        }
                    return MockResponse().setResponseCode(200).setBody(body)
                }
            }
    }

    @Test
    fun oneArgApplicationConstructor_isAvailableForAndroidViewModelFactory() {
        val ctor = LoginViewModel::class.java.getConstructor(Application::class.java)
        assertNotNull(ctor)
    }

    @Test
    fun loginAndSync_blankFields_emitsErrorWithoutNetworkCall() {
        val viewModel = createViewModel()

        viewModel.loginAndSync("  ", "user", "pass")
        assertTrue(viewModel.uiState.value is LoginUiState.Error)

        viewModel.loginAndSync("127.0.0.1:8080", "", "pass")
        assertTrue(viewModel.uiState.value is LoginUiState.Error)

        viewModel.loginAndSync("127.0.0.1:8080", "user", "   ")
        assertTrue(viewModel.uiState.value is LoginUiState.Error)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun loginAndSync_invalidSchemes_emitErrorWithoutNetworkCall() {
        val viewModel = createViewModel()

        viewModel.loginAndSync("ftp://bad.host:21", "user", "pass")
        assertTrue(viewModel.uiState.value is LoginUiState.Error)

        viewModel.loginAndSync("javascript:alert(1)", "user", "pass")
        assertTrue(viewModel.uiState.value is LoginUiState.Error)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun loginAndSync_schemelessHost_defaultsToHttp_authenticatesAndSyncsIntoRoom() =
        runBlocking {
            installHappyXtreamDispatcher()
            val viewModel = createViewModel()
            val observedStates = mutableListOf<LoginUiState>()
            val collectorJob =
                launch {
                    viewModel.uiState.collect { observedStates.add(it) }
                }

            val schemelessHost = "127.0.0.1:${server.port}"
            viewModel.loginAndSync(schemelessHost, "alice", "secret")

            val terminal =
                withTimeout(10_000L) {
                    viewModel.uiState.first { it is LoginUiState.Success || it is LoginUiState.Error }
                }
            collectorJob.cancel()

            assertEquals(LoginUiState.Success, terminal)
            assertTrue(observedStates.any { it is LoginUiState.Authenticating })
            assertTrue(observedStates.any { it is LoginUiState.Syncing })
            assertEquals(1, syncCompletedCount.get())
            assertEquals(0, clearLauncherCount.get())

            val expectedHttpUrl = "http://127.0.0.1:${server.port}"
            assertEquals(expectedHttpUrl, sessionManager.serverUrl)
            assertTrue(sessionManager.isLoggedIn)

            assertEquals(1, database.streamDao().getStreamCountByType(AppConstants.TYPE_LIVE))
            assertEquals(1, database.streamDao().getStreamCountByType(AppConstants.TYPE_MOVIE))
            assertEquals(1, database.streamDao().getStreamCountByType(AppConstants.TYPE_SERIES))
            assertNotNull(database.streamDao().getStreamById(101, AppConstants.TYPE_LIVE))
            assertNotNull(database.streamDao().getStreamById(201, AppConstants.TYPE_MOVIE))
            assertNotNull(database.streamDao().getStreamById(301, AppConstants.TYPE_SERIES))
        }

    @Test
    fun loginAndSync_http401AuthFailure_emitsErrorWithoutSyncRequests() =
        runBlocking {
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse().setResponseCode(401).setBody("Unauthorized")
                }
            val viewModel = createViewModel()
            viewModel.loginAndSync("http://127.0.0.1:${server.port}", "alice", "wrong")

            val terminal =
                withTimeout(10_000L) {
                    viewModel.uiState.first { it is LoginUiState.Success || it is LoginUiState.Error }
                }

            assertTrue(terminal is LoginUiState.Error)
            assertTrue((terminal as LoginUiState.Error).message.contains("401"))
            assertEquals(1, server.requestCount)
            assertEquals(0, syncCompletedCount.get())
        }

    @Test
    fun loginAndSync_http500MidSync_emitsError() =
        runBlocking {
            installHappyXtreamDispatcher(failVodStreams = true)
            val viewModel = createViewModel()
            viewModel.loginAndSync("http://127.0.0.1:${server.port}", "alice", "secret")

            val terminal =
                withTimeout(10_000L) {
                    viewModel.uiState.first { it is LoginUiState.Success || it is LoginUiState.Error }
                }

            assertTrue(terminal is LoginUiState.Error)
            assertTrue((terminal as LoginUiState.Error).message.contains("500"))
            assertEquals(0, syncCompletedCount.get())
        }

    @Test
    fun loginAndSync_accountChange_clearsPriorWatchProgressAndDatabaseTablesBeforeSync() =
        runBlocking {
            // Seed prior account session, Room rows, and watch progress
            sessionManager.saveSession(
                url = "http://old-provider.local:8080",
                user = "old_user",
                pass = "old_pass",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            database.categoryDao().insertCategories(
                listOf(CategoryEntity(categoryId = "99", categoryName = "Old Cat", type = AppConstants.TYPE_MOVIE)),
            )
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(
                        streamId = 999,
                        name = "Old Movie 999",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "99",
                        isFavorite = true,
                    ),
                ),
            )
            watchProgressManager.saveProgressAsync(
                streamId = 999,
                streamType = AppConstants.TYPE_MOVIE,
                positionMs = 60_000L,
                durationMs = 120_000L,
            )
            assertEquals(60_000L, watchProgressManager.getResumePosition(999, AppConstants.TYPE_MOVIE))

            installHappyXtreamDispatcher()
            val viewModel = createViewModel()
            viewModel.loginAndSync("127.0.0.1:${server.port}", "new_user", "new_pass")

            val terminal =
                withTimeout(10_000L) {
                    viewModel.uiState.first { it is LoginUiState.Success || it is LoginUiState.Error }
                }

            assertEquals(LoginUiState.Success, terminal)
            assertEquals(1, clearLauncherCount.get())
            assertEquals(1, syncCompletedCount.get())
            // Old stream & watch progress must be cleared; new synced stream must be present
            assertNull(database.streamDao().getStreamById(999, AppConstants.TYPE_MOVIE))
            assertEquals(0L, watchProgressManager.getResumePosition(999, AppConstants.TYPE_MOVIE))
            assertNotNull(database.streamDao().getStreamById(201, AppConstants.TYPE_MOVIE))
        }
}
