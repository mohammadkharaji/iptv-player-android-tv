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
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
class VodListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var application: Application
    private lateinit var database: AppDatabase
    private lateinit var sessionManager: SessionManager
    private lateinit var watchProgressManager: WatchProgressManager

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
    }

    private fun createViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()): VodListViewModel =
        VodListViewModel(
            savedStateHandle = savedStateHandle,
            database = database,
            iptvRepository = IptvRepository(database, sessionManager),
            watchProgressManager = watchProgressManager,
            searchDebounceMs = 5L,
            defaultDispatcher = Dispatchers.Default,
            ioDispatcher = Dispatchers.IO,
        )

    @Test
    fun savedStateHandle_persistsAndRestoresCategorySortOrderAndSearchQuery() =
        runBlocking {
            database.categoryDao().insertCategories(
                listOf(CategoryEntity("2025", "Action 2025", AppConstants.TYPE_MOVIE)),
            )
            database.streamDao().insertStreams(
                listOf(StreamEntity(10, 1, "Alpha Movie", AppConstants.TYPE_MOVIE, categoryId = "2025")),
            )

            val ssh = SavedStateHandle(mapOf(AppConstants.EXTRA_CONTENT_TYPE to AppConstants.TYPE_MOVIE))
            val vm1 = createViewModel(savedStateHandle = ssh)
            withTimeout(5_000L) {
                vm1.uiState.first { it.categories.size == 5 }
            }

            vm1.selectCategory(CategoryEntity("2025", "Action 2025", AppConstants.TYPE_MOVIE))
            vm1.setSortOrder(VodSortOrder.RATING)
            vm1.setSearchQueryImmediate("Alpha")

            assertEquals("2025", ssh.get<String>(VodListViewModel.KEY_CATEGORY_ID))
            assertEquals(VodSortOrder.RATING.name, ssh.get<String>(VodListViewModel.KEY_SORT_ORDER))
            assertEquals("Alpha", ssh.get<String>(VodListViewModel.KEY_SEARCH_QUERY))

            val restoredSsh =
                SavedStateHandle(
                    mapOf(
                        AppConstants.EXTRA_CONTENT_TYPE to AppConstants.TYPE_MOVIE,
                        VodListViewModel.KEY_CATEGORY_ID to ssh.get<String>(VodListViewModel.KEY_CATEGORY_ID),
                        VodListViewModel.KEY_SORT_ORDER to ssh.get<String>(VodListViewModel.KEY_SORT_ORDER),
                        VodListViewModel.KEY_SEARCH_QUERY to ssh.get<String>(VodListViewModel.KEY_SEARCH_QUERY),
                    ),
                )
            val vm2 = createViewModel(savedStateHandle = restoredSsh)
            val restoredState =
                withTimeout(5_000L) {
                    vm2.uiState.first { it.categories.size == 5 }
                }
            assertEquals("2025", restoredState.currentCategoryId)
            assertEquals(VodSortOrder.RATING, restoredState.currentSortOrder)
            assertEquals("Alpha", restoredState.searchQuery)
            assertEquals("Action 2025", restoredState.currentCategoryTitle)
        }

    @Test
    fun categories_prependVirtualCategoriesAndSortSyncedCategories() =
        runBlocking {
            database.categoryDao().insertCategories(
                listOf(
                    CategoryEntity("c2", "Foreign 2022", AppConstants.TYPE_SERIES),
                    CategoryEntity("c1", "Iranian New", AppConstants.TYPE_SERIES),
                ),
            )

            val vm =
                createViewModel(
                    SavedStateHandle(mapOf(AppConstants.EXTRA_CONTENT_TYPE to AppConstants.TYPE_SERIES)),
                )
            val state =
                withTimeout(5_000L) {
                    vm.uiState.first { it.categories.size == 6 }
                }

            assertEquals(AppConstants.CATEGORY_RECENT_VOD, state.categories[0].categoryId)
            assertEquals(AppConstants.CATEGORY_ALL_VOD, state.categories[1].categoryId)
            assertEquals(AppConstants.CATEGORY_LAST_SEEN_VOD, state.categories[2].categoryId)
            assertEquals(AppConstants.CATEGORY_FAV_VOD, state.categories[3].categoryId)
            assertEquals("c1", state.categories[4].categoryId)
            assertEquals("c2", state.categories[5].categoryId)
        }

    @Test
    fun catalogPagingSources_coverAllCategoriesAndSortOrders() =
        runBlocking {
            val vm =
                createViewModel(
                    SavedStateHandle(mapOf(AppConstants.EXTRA_CONTENT_TYPE to AppConstants.TYPE_MOVIE)),
                )
            val categories =
                listOf(
                    AppConstants.CATEGORY_RECENT_VOD,
                    AppConstants.CATEGORY_ALL_VOD,
                    AppConstants.CATEGORY_FAV_VOD,
                    "100",
                )
            for (cat in categories) {
                for (sort in VodSortOrder.entries) {
                    assertNotNull(vm.createCatalogPagingSource(cat, sort))
                }
            }
        }

    @Test
    fun removeItemFromLastSeen_clearsLastSeenAndEmitsWatchNextSync() =
        runBlocking {
            val item = StreamEntity(77, 1, "Watched Film", AppConstants.TYPE_MOVIE, categoryId = "1")
            database.streamDao().insertStreams(listOf(item))
            watchProgressManager.recordLastSeenAsync(AppConstants.TYPE_MOVIE, 77)
            assertTrue(77 in watchProgressManager.getLastSeenIdsAsync(AppConstants.TYPE_MOVIE))

            val vm =
                createViewModel(
                    SavedStateHandle(
                        mapOf(
                            AppConstants.EXTRA_CONTENT_TYPE to AppConstants.TYPE_MOVIE,
                            VodListViewModel.KEY_CATEGORY_ID to AppConstants.CATEGORY_LAST_SEEN_VOD,
                        ),
                    ),
                )
            val syncEventDeferred =
                async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5_000L) {
                        vm.events.first { it is VodListEvent.EnqueueWatchNextSync }
                    }
                }
            vm.removeItemFromLastSeen(item, removedPosition = 0)
            val syncEvent = syncEventDeferred.await()
            assertEquals(VodListEvent.EnqueueWatchNextSync, syncEvent)
            assertTrue(watchProgressManager.getLastSeenIdsAsync(AppConstants.TYPE_MOVIE).isEmpty())
        }
}
