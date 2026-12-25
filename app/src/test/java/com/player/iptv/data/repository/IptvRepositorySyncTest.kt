package com.player.iptv.data.repository

import android.app.Application
import android.content.Context
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.data.api.XtreamGson
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.FtsQueryHelper
import com.player.iptv.data.db.dao.StreamFavoriteKey
import com.player.iptv.data.db.entity.CategoryEntity
import com.player.iptv.data.db.entity.EpgEntity
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.LiveStreamModel
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.data.model.SeriesModel
import com.player.iptv.data.model.UserInfo
import com.player.iptv.data.model.VodModel
import com.player.iptv.testutil.TestSqliteLoader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.util.Base64
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class IptvRepositorySyncTest {
    private lateinit var server: MockWebServer
    private lateinit var database: AppDatabase
    private lateinit var sessionManager: SessionManager
    private lateinit var fakeClockMs: AtomicLong
    private lateinit var repository: IptvRepository

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        server = MockWebServer()
        server.start()

        val context = ApplicationProvider.getApplicationContext<Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()

        sessionManager = SessionManager(context)
        sessionManager.clearSession()
        // Explicitly use HTTP cleartext URL matching IPTV provider protocol
        val httpBaseUrl = server.url("/").toString().trimEnd('/')
        assertTrue(httpBaseUrl.startsWith("http://"))
        sessionManager.saveSession(
            url = httpBaseUrl,
            user = "testuser",
            pass = "testpass",
            response =
                LoginResponse(
                    userInfo = UserInfo(auth = 1, status = "Active"),
                ),
        )

        fakeClockMs = AtomicLong(1_700_000_000_000L)
        repository = IptvRepository(database, sessionManager, clockMs = { fakeClockMs.get() })
    }

    @After
    fun tearDown() {
        database.close()
        server.shutdown()
    }

    @Test
    fun syncAll_overHttp_preservesFavoritesPerStreamTypeOnIdCollision() =
        runTest {
            // Pre-populate favorites: streamId=10 is favorite ONLY for movie; streamId=20 ONLY for series
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(
                        streamId = 10,
                        name = "Old Live 10",
                        streamType = AppConstants.TYPE_LIVE,
                        categoryId = "1",
                        isFavorite = false,
                    ),
                    StreamEntity(
                        streamId = 10,
                        name = "Old Movie 10",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                        isFavorite = true,
                    ),
                    StreamEntity(
                        streamId = 10,
                        name = "Old Series 10",
                        streamType = AppConstants.TYPE_SERIES,
                        categoryId = "1",
                        isFavorite = false,
                    ),
                    StreamEntity(
                        streamId = 20,
                        name = "Old Series 20",
                        streamType = AppConstants.TYPE_SERIES,
                        categoryId = "1",
                        isFavorite = true,
                    ),
                ),
            )

            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val action = request.requestUrl?.queryParameter("action")
                        val body =
                            when (action) {
                                "get_live_categories" -> """[{"category_id":"1","category_name":"Live Cat","parent_id":0}]"""
                                "get_live_streams" ->
                                    """[
                        {"num":1,"name":"Live 10","stream_type":"live","stream_id":10,"category_id":"1"},
                        {"num":2,"name":"Live 20","stream_type":"live","stream_id":20,"category_id":"1"}
                    ]"""
                                "get_vod_categories" -> """[{"category_id":"1","category_name":"Movie Cat","parent_id":0}]"""
                                "get_vod_streams" ->
                                    """[
                        {"num":1,"name":"Movie 10","stream_type":"movie","stream_id":10,"category_id":"1","container_extension":"mp4"},
                        {"num":2,"name":"Movie 20","stream_type":"movie","stream_id":20,"category_id":"1","container_extension":"mp4"}
                    ]"""
                                "get_series_categories" -> """[{"category_id":"1","category_name":"Series Cat","parent_id":0}]"""
                                "get_series" ->
                                    """[
                        {"num":1,"name":"Series 10","series_id":10,"category_id":"1"},
                        {"num":2,"name":"Series 20","series_id":20,"category_id":"1"}
                    ]"""
                                else -> "[]"
                            }
                        return MockResponse().setResponseCode(200).setBody(body)
                    }
                }

            val events = repository.syncAll().toList()

            assertTrue(events.any { it is SyncProgress.Completed })

            val favKeys = database.streamDao().getAllFavoriteStreamIds().toSet()
            assertEquals(
                setOf(
                    StreamFavoriteKey(10, AppConstants.TYPE_MOVIE),
                    StreamFavoriteKey(20, AppConstants.TYPE_SERIES),
                ),
                favKeys,
            )
            assertFalse(database.streamDao().getStreamById(10, AppConstants.TYPE_LIVE)!!.isFavorite)
            assertFalse(database.streamDao().getStreamById(10, AppConstants.TYPE_SERIES)!!.isFavorite)
            assertFalse(database.streamDao().getStreamById(20, AppConstants.TYPE_MOVIE)!!.isFavorite)
            assertEquals(2, database.streamDao().getStreamCountByType(AppConstants.TYPE_LIVE))
            assertEquals(2, database.streamDao().getStreamCountByType(AppConstants.TYPE_MOVIE))
            assertEquals(2, database.streamDao().getStreamCountByType(AppConstants.TYPE_SERIES))
        }

    @Test
    fun syncAll_deletesStaleRowsOnConsecutiveSyncs_andPreservesDataOnHttp500() =
        runTest {
            var failVod = false
            var secondSync = false

            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val action = request.requestUrl?.queryParameter("action")
                        if (failVod && action == "get_vod_streams") {
                            return MockResponse().setResponseCode(500).setBody("Server Error")
                        }
                        val body =
                            when (action) {
                                "get_live_categories" -> """[{"category_id":"1","category_name":"IR: News","parent_id":0}]"""
                                "get_live_streams" -> """[{"num":1,"name":"IRIB 1","stream_id":1,"category_id":"1"}]"""
                                "get_vod_categories" -> """[{"category_id":"1","category_name":"Movies","parent_id":0}]"""
                                "get_vod_streams" ->
                                    if (!secondSync) {
                                        """[
                            {"num":1,"name":"Movie A","stream_id":10,"category_id":"1","rating":"8.5"},
                            {"num":2,"name":"Movie B","stream_id":20,"category_id":"1","rating":"7.0"}
                        ]"""
                                    } else {
                                        """[
                            {"num":1,"name":"Movie A Updated","stream_id":10,"category_id":"1","rating":"9.0"},
                            {"num":3,"name":"Movie C","stream_id":30,"category_id":"1","rating":"8.0"}
                        ]"""
                                    }
                                "get_series_categories" -> "null"
                                "get_series" -> "[]"
                                else -> "[]"
                            }
                        return MockResponse().setResponseCode(200).setBody(body)
                    }
                }

            // Sync 1
            assertTrue(repository.syncAll().toList().last() is SyncProgress.Completed)
            assertNotNull(database.streamDao().getStreamById(20, AppConstants.TYPE_MOVIE))

            // Sync 2 within same clock millisecond (monotonic generation guarantees stale deletion!)
            secondSync = true
            assertTrue(repository.syncAll().toList().last() is SyncProgress.Completed)
            assertNull(database.streamDao().getStreamById(20, AppConstants.TYPE_MOVIE))
            assertEquals("Movie A Updated", database.streamDao().getStreamById(10, AppConstants.TYPE_MOVIE)?.name)
            assertNotNull(database.streamDao().getStreamById(30, AppConstants.TYPE_MOVIE))

            // Sync 3 fails mid-way with HTTP 500 -> must emit Failed and preserve existing rows
            failVod = true
            val failedEvents = repository.syncAll().toList()
            assertTrue(failedEvents.last() is SyncProgress.Failed)
            assertNotNull(database.streamDao().getStreamById(10, AppConstants.TYPE_MOVIE))
            assertNotNull(database.streamDao().getStreamById(30, AppConstants.TYPE_MOVIE))
            assertEquals(2, database.streamDao().getStreamCountByType(AppConstants.TYPE_MOVIE))
        }

    @Test
    fun syncAll_streamsLargeArrayOver500Items_andHandlesMalformedRootWithoutWiping() =
        runTest {
            val largeVodJson =
                buildString {
                    append('[')
                    for (i in 1..1250) {
                        if (i > 1) append(',')
                        append("""{"num":$i,"name":"Film $i","stream_id":$i,"category_id":"10","rating":"${(i % 10)}.5"}""")
                    }
                    append(']')
                }

            var returnMalformedSeries = false
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val action = request.requestUrl?.queryParameter("action")
                        if (returnMalformedSeries && action == "get_series") {
                            return MockResponse().setResponseCode(200).setBody("""{"error":"unexpected object"}""")
                        }
                        val body =
                            when (action) {
                                "get_live_categories" -> "[]"
                                "get_live_streams" -> "[]"
                                "get_vod_categories" -> """[{"category_id":"10","category_name":"All","parent_id":0}]"""
                                "get_vod_streams" -> largeVodJson
                                "get_series_categories" -> "[]"
                                "get_series" -> "[]"
                                else -> "[]"
                            }
                        return MockResponse().setResponseCode(200).setBody(body)
                    }
                }

            val events = repository.syncAll().toList()
            assertTrue(events.last() is SyncProgress.Completed)
            assertEquals(1250, database.streamDao().getStreamCountByType(AppConstants.TYPE_MOVIE))

            returnMalformedSeries = true
            val failEvents = repository.syncAll().toList()
            assertTrue(failEvents.last() is SyncProgress.Failed)
            assertEquals(1250, database.streamDao().getStreamCountByType(AppConstants.TYPE_MOVIE))
        }

    @Test
    fun fetchSeriesDetails_handlesXtreamQuirks_backdropFalseAndEpisodesArrayAndObject() =
        runTest {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "seasons": false,
                      "info": {
                        "name": "Test Series",
                        "backdrop_path": false,
                        "rating_5based": ""
                      },
                      "episodes": [
                        {
                          "id": "101",
                          "episode_num": "1",
                          "title": "Pilot",
                          "container_extension": null,
                          "season": 1
                        },
                        {
                          "id": "102",
                          "episode_num": 2,
                          "title": null,
                          "season": 1
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )

            val details = repository.fetchSeriesDetails(99)
            assertNotNull(details)
            assertEquals(emptyList<String>(), details?.info?.backdropPath)
            assertEquals(emptyList<Any>(), details?.seasons)
            val epList = details?.episodes?.get("1").orEmpty()
            assertEquals(2, epList.size)
            assertEquals("101", epList[0].id)
            assertEquals(1, epList[0].episodeNum)
            assertNull(epList[1].title)

            // Also test backdrop_path as single String & episodes as object-of-objects
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "seasons": [{"season_number": 1, "name": "S1", "episode_count": 1}],
                      "info": {
                        "name": "Series Two",
                        "backdrop_path": "http://cdn.example.com/bg.jpg"
                      },
                      "episodes": {
                        "1": {
                          "0": {"id": "201", "episode_num": 1, "title": "First", "season": 1}
                        }
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val details2 = repository.fetchSeriesDetails(100)
            assertEquals(listOf("http://cdn.example.com/bg.jpg"), details2?.info?.backdropPath)
            assertEquals(
                "201",
                details2
                    ?.episodes
                    ?.get("1")
                    ?.firstOrNull()
                    ?.id,
            )
        }

    @Test
    fun apiClient_normalizeAndValidateBaseUrl_allowsHttpAndHttps_rejectsInvalid() {
        assertEquals(
            "http://iptv.example.com:8080/",
            ApiClient.normalizeAndValidateBaseUrl("iptv.example.com:8080"),
        )
        assertEquals(
            "http://iptv.example.com/panel/",
            ApiClient.normalizeAndValidateBaseUrl("HTTP://iptv.example.com/panel?foo=1"),
        )
        assertEquals(
            "https://secure.example.com/",
            ApiClient.normalizeAndValidateBaseUrl("https://secure.example.com"),
        )

        for (bad in listOf("", "   ", "ftp://files.example.com", "javascript:alert(1)", "http://")) {
            var threw = false
            try {
                ApiClient.normalizeAndValidateBaseUrl(bad)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for '$bad'", threw)
        }
    }

    @Test
    fun streamDao_fts4SearchSanitizesSpecialChars_andPagingSourceLoadsPages() =
        runTest {
            val streamDao = database.streamDao()
            streamDao.upsertStreamBatch(
                AppConstants.TYPE_MOVIE,
                listOf(
                    StreamEntity(
                        streamId = 1,
                        name = "Spider-Man: No Way Home",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                        ratingScore = 8.4,
                    ),
                    StreamEntity(
                        streamId = 2,
                        name = "فیلم ایرانی جدید",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                        ratingScore = 9.2,
                        isIranianPriority = true,
                    ),
                    StreamEntity(
                        streamId = 3,
                        name = "Inception",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                        ratingScore = 8.8,
                    ),
                ),
            )

            val ftsSpecial = FtsQueryHelper.toFtsPrefixQuery("""Spider-Man: (OR) "Way" *""")
            assertEquals("spider* man* or* way*", ftsSpecial)
            assertNull(FtsQueryHelper.toFtsPrefixQuery("--- *** \"\""))

            val spiderHits = repository.searchStreams("Spider-Man: Way!", AppConstants.TYPE_MOVIE).first()
            assertEquals(listOf(1), spiderHits.map { it.streamId })

            val persianHits = repository.searchStreams("ایران", AppConstants.TYPE_MOVIE).first()
            assertEquals(listOf(2), persianHits.map { it.streamId })

            val channelList = streamDao.getChannelListByType(AppConstants.TYPE_MOVIE).first()
            assertEquals(3, channelList.size)
            assertEquals(2, channelList.first().streamId) // Iranian priority first

            val pagingSource = streamDao.getStreamsByTypeByRatingPaged(AppConstants.TYPE_MOVIE)
            val loadResult =
                pagingSource.load(
                    PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false),
                )
            assertTrue(loadResult is PagingSource.LoadResult.Page)
            val page = loadResult as PagingSource.LoadResult.Page
            assertEquals(listOf(2, 3), page.data.map { it.streamId })
        }

    @Test
    fun epg_ttlCache_base64Decode_localTimezone_andPruning() =
        runTest {
            val prevTz = TimeZone.getDefault()
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            try {
                val b64Title = "SGVsbG8gV29ybGQ=" // "Hello World"
                val b64Persian = "2K7YqNix2YfYpw==" // "خبرها"
                val epgStartSec = 1_700_000_000L
                val epgStopSec = 1_700_003_600L

                var epgCallCount = 0
                server.dispatcher =
                    object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse {
                            val action = request.requestUrl?.queryParameter("action")
                            return when (action) {
                                "get_simple_data_table" -> {
                                    epgCallCount++
                                    MockResponse().setResponseCode(200).setBody(
                                        """
                                        {
                                          "epg_listings": [
                                            {
                                              "title": "$b64Title",
                                              "description": "$b64Persian",
                                              "start_timestamp": $epgStartSec,
                                              "stop_timestamp": $epgStopSec
                                            },
                                            {
                                              "title": "ESPN",
                                              "description": "Sports",
                                              "start_timestamp": ${epgStartSec + 3600},
                                              "stop_timestamp": ${epgStopSec + 3600}
                                            }
                                          ]
                                        }
                                        """.trimIndent(),
                                    )
                                }
                                else -> MockResponse().setResponseCode(200).setBody("[]")
                            }
                        }
                    }

                // First fetch hits server
                repository.fetchChannelEpg(streamId = 10, epgChannelId = "ch10")
                assertEquals(1, epgCallCount)

                val stored = database.epgDao().getUpcomingEpg("ch10", epgStartSec).first()
                assertEquals(2, stored.size)
                assertEquals("Hello World", stored[0].title)
                assertEquals("خبرها", stored[0].description)
                assertEquals("ESPN", stored[1].title)
                assertEquals(EpgUtils.formatLocalTime(epgStartSec, null, TimeZone.getTimeZone("UTC")), stored[0].startFormatted)

                // Within 30 minutes -> TTL cache skips network hit
                fakeClockMs.addAndGet(29L * 60L * 1000L)
                repository.fetchChannelEpg(streamId = 10, epgChannelId = "ch10")
                assertEquals(1, epgCallCount)

                // After 30 minutes -> fetches again
                fakeClockMs.addAndGet(2L * 60L * 1000L)
                repository.fetchChannelEpg(streamId = 10, epgChannelId = "ch10")
                assertEquals(2, epgCallCount)

                // Insert an expired EPG row and verify syncAll prunes it
                database.epgDao().insertEpgList(
                    listOf(
                        EpgEntity(
                            channelId = "expired",
                            title = "Old Show",
                            startTime = 100L,
                            endTime = 200L,
                        ),
                    ),
                )
                assertTrue(repository.syncAll().toList().last() is SyncProgress.Completed)
                assertTrue(
                    database
                        .epgDao()
                        .getUpcomingEpg("expired", 0L)
                        .first()
                        .isEmpty(),
                )
            } finally {
                TimeZone.setDefault(prevTz)
            }
        }

    @Test
    fun epg_malformedJsonResponse_doesNotSuppressSubsequentRetry() =
        runTest {
            val epgStartSec = 1_700_000_000L
            val epgStopSec = 1_700_003_600L
            var callCount = 0

            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val action = request.requestUrl?.queryParameter("action")
                        if (action == "get_simple_data_table") {
                            callCount++
                            return if (callCount == 1) {
                                // Malformed JSON triggers JsonSyntaxException in gson.fromJson
                                MockResponse().setResponseCode(200).setBody("{not-valid-json")
                            } else {
                                MockResponse().setResponseCode(200).setBody(
                                    """
                                    {
                                      "epg_listings": [
                                        {
                                          "title": "Recovered Show",
                                          "start_timestamp": $epgStartSec,
                                          "stop_timestamp": $epgStopSec
                                        }
                                      ]
                                    }
                                    """.trimIndent(),
                                )
                            }
                        }
                        return MockResponse().setResponseCode(200).setBody("[]")
                    }
                }

            // First call fails to parse -> must NOT record TTL
            repository.fetchChannelEpg(streamId = 20, epgChannelId = "ch20")
            assertEquals(1, callCount)

            // Immediate retry within 30-min TTL must still hit server and persist recovered EPG
            fakeClockMs.addAndGet(1_000L)
            repository.fetchChannelEpg(streamId = 20, epgChannelId = "ch20")
            assertEquals(2, callCount)

            val stored = database.epgDao().getUpcomingEpg("ch20", epgStartSec).first()
            assertEquals(1, stored.size)
            assertEquals("Recovered Show", stored.first().title)
        }

    @Test
    fun syncAll_truncatedJsonAndEmptyBodyAndPrimitiveRoot_emitFailedAndPreservePriorCatalog() =
        runTest {
            // Seed valid DB rows prior to failing sync attempts
            database.categoryDao().upsertCategories(
                listOf(CategoryEntity(categoryId = "c1", categoryName = "Existing Cat", type = AppConstants.TYPE_MOVIE)),
            )
            database.streamDao().insertStreams(
                listOf(
                    StreamEntity(
                        streamId = 9001,
                        name = "Existing Movie",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "c1",
                        syncGeneration = 1L,
                    ),
                ),
            )

            val malformedBodies =
                listOf(
                    """[{"stream_id":1,"name":"A"},{"stream_id":2""",
                    "",
                    """"error"""",
                )

            for (badBody in malformedBodies) {
                server.dispatcher =
                    object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse {
                            val action = request.requestUrl?.queryParameter("action")
                            return if (action == "get_vod_streams") {
                                MockResponse().setResponseCode(200).setBody(badBody)
                            } else {
                                MockResponse().setResponseCode(200).setBody("[]")
                            }
                        }
                    }

                val events = repository.syncAll().toList()
                assertTrue(
                    "Expected SyncProgress.Failed for body='$badBody', got $events",
                    events.last() is SyncProgress.Failed,
                )
                assertNotNull(database.streamDao().getStreamById(9001, AppConstants.TYPE_MOVIE))
                assertEquals(1, database.streamDao().getStreamCountByType(AppConstants.TYPE_MOVIE))
                val categoryCount =
                    database
                        .categoryDao()
                        .getCategoriesByType(AppConstants.TYPE_MOVIE)
                        .first()
                        .size
                assertEquals(1, categoryCount)
            }
        }

    @Test
    fun syncAll_skipsNullAndInvalidIdsAcrossBatchBoundary() =
        runTest {
            val vodJson =
                buildString {
                    append('[')
                    append("null,")
                    append("""{"num":0,"name":"Zero ID","stream_id":0,"category_id":"10"},""")
                    append("""{"num":0,"name":"Negative ID","stream_id":-5,"category_id":"10"},""")
                    for (i in 1..555) {
                        if (i > 1) append(',')
                        if (i == 250) append("null,")
                        append("""{"num":$i,"name":"Valid Movie $i","stream_id":$i,"category_id":"10"}""")
                    }
                    append(",null]")
                }

            val catJson =
                """[
                    null,
                    {"category_id":"","category_name":"Blank ID","parent_id":0},
                    {"category_id":"10","category_name":"   ","parent_id":0},
                    {"category_id":"10","category_name":"Valid Cat","parent_id":0}
                ]"""

            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val action = request.requestUrl?.queryParameter("action")
                        val body =
                            when (action) {
                                "get_vod_categories" -> catJson
                                "get_vod_streams" -> vodJson
                                else -> "[]"
                            }
                        return MockResponse().setResponseCode(200).setBody(body)
                    }
                }

            val events = repository.syncAll().toList()
            assertTrue(events.last() is SyncProgress.Completed)
            assertEquals(555, database.streamDao().getStreamCountByType(AppConstants.TYPE_MOVIE))
            assertNull(database.streamDao().getStreamById(0, AppConstants.TYPE_MOVIE))
            assertNull(database.streamDao().getStreamById(-5, AppConstants.TYPE_MOVIE))
            assertNotNull(database.streamDao().getStreamById(555, AppConstants.TYPE_MOVIE))

            val cats = database.categoryDao().getCategoriesByType(AppConstants.TYPE_MOVIE).first()
            assertEquals(1, cats.size)
            assertEquals("Valid Cat", cats.first().categoryName)
        }

    @Test
    fun fts4Search_handlesBooleanOperatorsPunctuationSqlInjectionAndPersian() =
        runTest {
            val streamDao = database.streamDao()
            streamDao.upsertStreamBatch(
                AppConstants.TYPE_MOVIE,
                listOf(
                    StreamEntity(
                        streamId = 10,
                        name = "فصل 2: اکشن",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                    ),
                    StreamEntity(
                        streamId = 20,
                        name = "Alpha Beta",
                        streamType = AppConstants.TYPE_MOVIE,
                        categoryId = "1",
                    ),
                ),
            )

            val adversarialQueries =
                listOf(
                    "NOT",
                    "OR",
                    "AND",
                    "NEAR",
                    """"; DROP TABLE streams;--""",
                    "",
                    "   ",
                )
            for (query in adversarialQueries) {
                val repoResults = repository.searchStreams(query, AppConstants.TYPE_MOVIE).first()
                assertTrue("Expected empty result without SQLiteException for '$query'", repoResults.isEmpty())

                val ftsQuery = FtsQueryHelper.toFtsPrefixQuery(query)
                if (ftsQuery != null) {
                    val pageResult =
                        streamDao.searchStreamsFtsPaged(AppConstants.TYPE_MOVIE, ftsQuery).load(
                            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false),
                        )
                    assertTrue(pageResult is PagingSource.LoadResult.Page)
                    assertTrue((pageResult as PagingSource.LoadResult.Page).data.isEmpty())
                }
            }

            // Table intact and Persian query works across both repository & paged DAO
            assertEquals(2, streamDao.getStreamCountByType(AppConstants.TYPE_MOVIE))
            val persianHits = repository.searchStreams("فصل 2", AppConstants.TYPE_MOVIE).first()
            assertEquals(listOf(10), persianHits.map { it.streamId })

            val persianFts = FtsQueryHelper.toFtsPrefixQuery("فصل 2")!!
            val pagedPersian =
                streamDao.searchStreamsFtsPaged(AppConstants.TYPE_MOVIE, persianFts).load(
                    PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false),
                ) as PagingSource.LoadResult.Page
            assertEquals(listOf(10), pagedPersian.data.map { it.streamId })
        }

    @Test
    fun epgUtils_andXtreamGson_adversarialInputs() {
        // Plaintext 4-char uppercase tags must NOT be misclassified as Base64
        assertEquals("NEWS", EpgUtils.decodeBase64IfValid("NEWS"))
        assertEquals("ESPN", EpgUtils.decodeBase64IfValid("ESPN"))
        assertEquals("LIVE", EpgUtils.decodeBase64IfValid("LIVE"))

        // Invalid UTF-8 Base64 returns original trimmed string
        val invalidUtf8B64 = Base64.getEncoder().encodeToString(byteArrayOf(-1, -2, -3, -4))
        assertEquals(invalidUtf8B64, EpgUtils.decodeBase64IfValid(invalidUtf8B64))

        // Control-char Base64 returns original trimmed string
        val controlCharB64 = Base64.getEncoder().encodeToString("Hello\u0007".toByteArray(Charsets.UTF_8))
        assertEquals(controlCharB64, EpgUtils.decodeBase64IfValid(controlCharB64))

        // Asia/Tehran formatting & ms vs sec epoch normalization
        assertEquals(1_700_000_000L, EpgUtils.normalizeEpochSeconds(1_700_000_000_000L, null))
        assertEquals(1_700_000_000L, EpgUtils.normalizeEpochSeconds(1_700_000_000L, null))
        val tehranFormatted =
            EpgUtils.formatLocalTime(
                epochSeconds = 1_700_000_000L,
                timeZone = TimeZone.getTimeZone("Asia/Tehran"),
            )
        val utcFormatted =
            EpgUtils.formatLocalTime(
                epochSeconds = 1_700_000_000L,
                timeZone = TimeZone.getTimeZone("UTC"),
            )
        assertEquals("22:13", utcFormatted)
        assertEquals("01:43", tehranFormatted)

        // XtreamGson lenient numeric adapters on malformed inputs
        val vodBad =
            XtreamGson.gson.fromJson(
                """{"stream_id":"","num":"NaN","name":"Bad Vod","rating_5based":"Infinity","rating":"8,5"}""",
                VodModel::class.java,
            )
        assertEquals(0, vodBad.streamId)
        assertEquals(0, vodBad.num)
        assertEquals(0.0, vodBad.rating5Based, 0.0001)
        assertEquals(8.5, IptvRepository.computeRatingScore(vodBad.rating, vodBad.rating5Based), 0.0001)

        val liveBad =
            XtreamGson.gson.fromJson(
                """{"stream_id":true,"num":"Infinity","name":"Bad Live"}""",
                LiveStreamModel::class.java,
            )
        assertEquals(0, liveBad.streamId)
        assertEquals(0, liveBad.num)

        val seriesBad =
            XtreamGson.gson.fromJson(
                """{"series_id":"NaN","num":"","rating_5based":true,"rating":"7,2"}""",
                SeriesModel::class.java,
            )
        assertEquals(0, seriesBad.seriesId)
        assertEquals(0, seriesBad.num)
        assertEquals(0.0, seriesBad.rating5Based, 0.0001)
        assertEquals(7.2, IptvRepository.computeRatingScore(seriesBad.rating, seriesBad.rating5Based), 0.0001)
    }
}
