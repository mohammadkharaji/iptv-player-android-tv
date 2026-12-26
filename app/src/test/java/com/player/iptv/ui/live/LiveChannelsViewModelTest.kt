package com.player.iptv.ui.live

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.data.model.UserInfo
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class LiveChannelsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var application: Application
    private lateinit var database: AppDatabase
    private lateinit var sessionManager: SessionManager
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
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runBlocking {
            withTimeout(5_000L) {
                sessionManager.awaitPendingWrites()
            }
        }
        SessionManager.clearStoreForTests(application)
        database.close()
        runCatching { server.shutdown() }
    }

    private fun createViewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
        epgDebounceMs: Long = 10L,
    ): LiveChannelsViewModel =
        LiveChannelsViewModel(
            savedStateHandle = savedStateHandle,
            database = database,
            sessionManager = sessionManager,
            iptvRepository = IptvRepository(database, sessionManager),
            epgDebounceMs = epgDebounceMs,
            ioDispatcher = Dispatchers.IO,
        )

    @Test
    fun toggleFavorite_retainsSelectedStreamIdWithoutJumpingToFirstChannel() =
        runBlocking {
            val httpBase = server.url("").toString().trimEnd('/')
            sessionManager.saveSession(
                url = httpBase,
                user = "u",
                pass = "p",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            sessionManager.awaitPendingWrites()

            database.categoryDao().insertCategories(
                listOf(CategoryEntity("10", "News", AppConstants.TYPE_LIVE)),
            )
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(101, 1, "Channel 1", AppConstants.TYPE_LIVE, categoryId = "10", isFavorite = false),
                    StreamEntity(102, 2, "Channel 2", AppConstants.TYPE_LIVE, categoryId = "10", isFavorite = false),
                    StreamEntity(103, 3, "Channel 3", AppConstants.TYPE_LIVE, categoryId = "10", isFavorite = false),
                ),
            )

            val ssh = SavedStateHandle()
            val vm = createViewModel(savedStateHandle = ssh)
            withTimeout(5_000L) {
                vm.uiState.first { it.channels.size == 3 && !it.isLoadingChannels }
            }

            val ch2 =
                vm.uiState.value.channels
                    .first { it.streamId == 102 }
            vm.onChannelFocused(ch2)
            assertEquals(
                102,
                vm.uiState.value.selectedChannel
                    ?.streamId,
            )

            // Toggling favorite causes Room Flow re-emission; selection must stay on 102 (not jump to 101!)
            vm.toggleFavorite(ch2)
            val afterToggle =
                withTimeout(5_000L) {
                    vm.uiState.first { state ->
                        state.channels.firstOrNull { it.streamId == 102 }?.isFavorite == true
                    }
                }
            assertEquals(102, afterToggle.selectedChannel?.streamId)
            assertTrue(afterToggle.selectedChannel?.isFavorite == true)
            assertEquals(102, ssh.get<Int>(LiveChannelsViewModel.KEY_SELECTED_STREAM_ID))
        }

    @Test
    fun savedStateHandle_restoresCategorySelectedAndPlayingChannelAcrossRecreation() =
        runBlocking {
            database.categoryDao().insertCategories(
                listOf(
                    CategoryEntity("10", "Sports", AppConstants.TYPE_LIVE),
                    CategoryEntity("20", "Movies", AppConstants.TYPE_LIVE),
                ),
            )
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(101, 1, "Ch 1", AppConstants.TYPE_LIVE, categoryId = "10"),
                    StreamEntity(201, 2, "Sport 1", AppConstants.TYPE_LIVE, categoryId = "20"),
                    StreamEntity(202, 3, "Sport 2", AppConstants.TYPE_LIVE, categoryId = "20"),
                ),
            )

            val ssh = SavedStateHandle()
            val vm1 = createViewModel(savedStateHandle = ssh)
            withTimeout(5_000L) {
                vm1.uiState.first { it.categories.size >= 4 && !it.isLoadingChannels }
            }

            vm1.selectCategory(CategoryEntity("20", "Movies", AppConstants.TYPE_LIVE))
            withTimeout(5_000L) {
                vm1.uiState.first { it.currentCategoryId == "20" && it.channels.size == 2 && !it.isLoadingChannels }
            }
            val secondChannel =
                vm1.uiState.value.channels
                    .first { it.streamId == 202 }
            vm1.onChannelFocused(secondChannel)
            vm1.playInMiniPlayer(secondChannel)

            val restoredSsh =
                SavedStateHandle(
                    mapOf(
                        LiveChannelsViewModel.KEY_CATEGORY_ID to ssh.get<String>(LiveChannelsViewModel.KEY_CATEGORY_ID),
                        LiveChannelsViewModel.KEY_SELECTED_STREAM_ID to ssh.get<Int>(LiveChannelsViewModel.KEY_SELECTED_STREAM_ID),
                        LiveChannelsViewModel.KEY_PLAYING_STREAM_ID to ssh.get<Int>(LiveChannelsViewModel.KEY_PLAYING_STREAM_ID),
                    ),
                )
            val vm2 = createViewModel(savedStateHandle = restoredSsh)
            val restored =
                withTimeout(5_000L) {
                    vm2.uiState.first { !it.isLoadingChannels && it.channels.size == 2 }
                }
            assertEquals("20", restored.currentCategoryId)
            assertEquals(202, restored.selectedChannel?.streamId)
            assertEquals(202, restored.playingChannel?.streamId)
        }

    @Test
    fun extraFilterFavorites_startsInFavoritesCategory() =
        runBlocking {
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(101, 1, "Regular", AppConstants.TYPE_LIVE, categoryId = "10", isFavorite = false),
                    StreamEntity(102, 2, "Fav Channel", AppConstants.TYPE_LIVE, categoryId = "10", isFavorite = true),
                ),
            )

            val vm =
                createViewModel(
                    savedStateHandle = SavedStateHandle(mapOf(AppConstants.EXTRA_FILTER_FAVORITES to true)),
                )
            val state =
                withTimeout(5_000L) {
                    vm.uiState.first { !it.isLoadingChannels && it.channels.isNotEmpty() }
                }
            assertEquals(AppConstants.CATEGORY_FAVORITE_CHANNELS, state.currentCategoryId)
            assertEquals(1, state.channels.size)
            assertEquals(102, state.channels[0].streamId)
        }

    @Test
    fun epgFetch_populatesEpgStateFromHttpServer() =
        runBlocking {
            val httpBase = server.url("").toString().trimEnd('/')
            sessionManager.saveSession(
                url = httpBase,
                user = "u",
                pass = "p",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            sessionManager.awaitPendingWrites()

            val nowSec = System.currentTimeMillis() / 1000L
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "epg_listings": [
                        {
                          "title": "Live News",
                          "description": "Evening bulletin",
                          "start_timestamp": ${nowSec - 300},
                          "stop_timestamp": ${nowSec + 1800}
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )

            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(
                        streamId = 505,
                        num = 1,
                        name = "News TV",
                        streamType = AppConstants.TYPE_LIVE,
                        epgChannelId = "news.ir",
                        categoryId = "10",
                    ),
                ),
            )

            val vm = createViewModel(epgDebounceMs = 50L)
            withTimeout(5_000L) {
                vm.uiState.first { !it.isLoadingChannels && it.channels.isNotEmpty() }
                vm.epgState.first { it.title.isNotEmpty() }
                while (vm.epgState.value.title != "Live News") {
                    mainDispatcherRule.dispatcher.scheduler.advanceTimeBy(60L)
                    mainDispatcherRule.dispatcher.scheduler.runCurrent()
                    delay(10L)
                }
            }
            val epg = vm.epgState.value
            assertNotNull(epg)
            assertEquals("Live News", epg.title)
            assertEquals("Evening bulletin", epg.description)
        }
}
