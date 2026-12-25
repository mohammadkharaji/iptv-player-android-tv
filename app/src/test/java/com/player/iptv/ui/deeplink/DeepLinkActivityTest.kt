package com.player.iptv.ui.deeplink

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.IptvApplication
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.db.entity.StreamEntity
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.data.model.UserInfo
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import com.player.iptv.ui.home.HomeActivity
import com.player.iptv.ui.login.LoginActivity
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.vod.VodDetailActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(AndroidJUnit4::class)
@Config(application = IptvApplication::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class DeepLinkActivityTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var app: IptvApplication
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        AppDatabase.clearInstanceForTests()
        app = ApplicationProvider.getApplicationContext()
        SessionManager.clearStoreForTests(app)
        WatchProgressManager.clearStoreForTests(app.container.database.watchProgressDao())
        server = MockWebServer()
        server.start()
        val httpBase = server.url("").toString().trimEnd('/')
        assertTrue(httpBase.startsWith("http://"))

        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.clearAllTables()
            }
            app.container.sessionManager.saveSession(
                url = httpBase,
                user = "alice",
                pass = "secret",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            app.container.sessionManager.awaitPendingWrites()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            withTimeout(5_000L) {
                app.container.watchProgressManager.awaitPendingWrites()
                app.container.sessionManager.awaitPendingWrites()
            }
            withContext(Dispatchers.IO) {
                app.container.database.clearAllTables()
            }
        }
        WatchProgressManager.clearStoreForTests(app.container.database.watchProgressDao())
        SessionManager.clearStoreForTests(app)
        AppDatabase.clearInstanceForTests()
        runCatching { server.shutdown() }
    }

    private fun launchDeepLinkAndAwaitFinish(uriString: String): Pair<DeepLinkActivity, List<Intent>> {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString))
        val controller =
            Robolectric
                .buildActivity(DeepLinkActivity::class.java, intent)
                .create()
                .start()
                .resume()
        val activity = controller.get()

        val deadline = System.currentTimeMillis() + 5_000L
        while (!activity.isFinishing && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!activity.isFinishing) {
                Thread.sleep(20)
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Expected DeepLinkActivity to finish for $uriString", activity.isFinishing)

        val shadowActivity = Shadows.shadowOf(activity)
        val launched = mutableListOf<Intent>()
        while (true) {
            val next = shadowActivity.nextStartedActivity ?: break
            launched.add(next)
        }
        return activity to launched
    }

    @Test
    fun playMovieDeepLink_buildsColdStartHomeToPlayerBackStack_andPreservesHttpStreamUrl() =
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.streamDao().insertStreams(
                    listOf(
                        StreamEntity(
                            streamId = 100,
                            num = 1,
                            name = "Movie 100",
                            streamType = AppConstants.TYPE_MOVIE,
                            categoryId = "1",
                            containerExtension = "mkv",
                        ),
                    ),
                )
            }

            val (_, launched) = launchDeepLinkAndAwaitFinish("emiptv://play/movie/100")
            assertEquals(2, launched.size)
            val playerIntent = launched[0]
            val homeIntent = launched[1]
            assertEquals(HomeActivity::class.java.name, homeIntent.component?.className)
            assertTrue((homeIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0)
            assertTrue((homeIntent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)

            assertEquals(PlayerActivity::class.java.name, playerIntent.component?.className)
            assertEquals(100, playerIntent.getIntExtra(AppConstants.EXTRA_STREAM_ID, -1))
            assertEquals("Movie 100", playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_NAME))
            assertEquals(AppConstants.TYPE_MOVIE, playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_TYPE))
            val streamUrl = playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_URL).orEmpty()
            assertTrue("Expected http:// stream URL, got $streamUrl", streamUrl.startsWith("http://"))
            assertTrue(streamUrl.endsWith("/movie/alice/secret/100.mkv"))
        }

    @Test
    fun vodDeepLink_buildsColdStartHomeToVodDetailBackStack() =
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.streamDao().insertStreams(
                    listOf(
                        StreamEntity(
                            streamId = 200,
                            num = 1,
                            name = "Movie 200",
                            streamType = AppConstants.TYPE_MOVIE,
                            categoryId = "1",
                            containerExtension = "mp4",
                        ),
                    ),
                )
            }

            val (_, launched) = launchDeepLinkAndAwaitFinish("emiptv://vod/movie/200")
            assertEquals(2, launched.size)
            assertEquals(HomeActivity::class.java.name, launched[1].component?.className)

            val detailIntent = launched[0]
            assertEquals(VodDetailActivity::class.java.name, detailIntent.component?.className)
            assertEquals(200, detailIntent.getIntExtra(AppConstants.EXTRA_STREAM_ID, -1))
            assertEquals(AppConstants.TYPE_MOVIE, detailIntent.getStringExtra(AppConstants.EXTRA_STREAM_TYPE))
            assertEquals("Movie 200", detailIntent.getStringExtra(AppConstants.EXTRA_STREAM_NAME))
        }

    @Test
    fun collidingNumericStreamId_disambiguatesByRequestedType_forLiveMovieAndSeries() =
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.streamDao().insertStreams(
                    listOf(
                        StreamEntity(
                            streamId = 777,
                            num = 1,
                            name = "Live 777",
                            streamType = AppConstants.TYPE_LIVE,
                            categoryId = "10",
                            containerExtension = "ts",
                        ),
                        StreamEntity(
                            streamId = 777,
                            num = 2,
                            name = "Movie 777",
                            streamType = AppConstants.TYPE_MOVIE,
                            categoryId = "20",
                            containerExtension = "mkv",
                        ),
                        StreamEntity(
                            streamId = 777,
                            num = 3,
                            name = "Series 777",
                            streamType = AppConstants.TYPE_SERIES,
                            categoryId = "30",
                            containerExtension = "mp4",
                        ),
                    ),
                )
            }

            val (_, liveDetail) = launchDeepLinkAndAwaitFinish("emiptv://vod/live/777")
            assertEquals(2, liveDetail.size)
            assertEquals(HomeActivity::class.java.name, liveDetail[1].component?.className)
            assertEquals(VodDetailActivity::class.java.name, liveDetail[0].component?.className)
            assertEquals("Live 777", liveDetail[0].getStringExtra(AppConstants.EXTRA_STREAM_NAME))
            assertEquals(AppConstants.TYPE_LIVE, liveDetail[0].getStringExtra(AppConstants.EXTRA_STREAM_TYPE))

            val (_, movieDetail) = launchDeepLinkAndAwaitFinish("emiptv://vod/movie/777")
            assertEquals(2, movieDetail.size)
            assertEquals(HomeActivity::class.java.name, movieDetail[1].component?.className)
            assertEquals(VodDetailActivity::class.java.name, movieDetail[0].component?.className)
            assertEquals("Movie 777", movieDetail[0].getStringExtra(AppConstants.EXTRA_STREAM_NAME))
            assertEquals(AppConstants.TYPE_MOVIE, movieDetail[0].getStringExtra(AppConstants.EXTRA_STREAM_TYPE))

            val (_, seriesDetail) = launchDeepLinkAndAwaitFinish("emiptv://vod/series/777")
            assertEquals(2, seriesDetail.size)
            assertEquals(HomeActivity::class.java.name, seriesDetail[1].component?.className)
            assertEquals(VodDetailActivity::class.java.name, seriesDetail[0].component?.className)
            assertEquals("Series 777", seriesDetail[0].getStringExtra(AppConstants.EXTRA_STREAM_NAME))
            assertEquals(AppConstants.TYPE_SERIES, seriesDetail[0].getStringExtra(AppConstants.EXTRA_STREAM_TYPE))

            val (_, moviePlay) = launchDeepLinkAndAwaitFinish("emiptv://play/movie/777")
            assertEquals(2, moviePlay.size)
            assertEquals(HomeActivity::class.java.name, moviePlay[1].component?.className)
            assertEquals(PlayerActivity::class.java.name, moviePlay[0].component?.className)
            assertEquals("Movie 777", moviePlay[0].getStringExtra(AppConstants.EXTRA_STREAM_NAME))
            assertEquals(AppConstants.TYPE_MOVIE, moviePlay[0].getStringExtra(AppConstants.EXTRA_STREAM_TYPE))
            val url = moviePlay[0].getStringExtra(AppConstants.EXTRA_STREAM_URL).orEmpty()
            assertTrue(url.startsWith("http://"))
            assertTrue(url.endsWith("/movie/alice/secret/777.mkv"))
        }

    @Test
    fun playSeriesDeepLink_withLastEpisode_populatesSeriesIdAndEpisodeQueueExtras() =
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.streamDao().insertStreams(
                    listOf(
                        StreamEntity(
                            streamId = 300,
                            num = 1,
                            name = "Series 300",
                            streamType = AppConstants.TYPE_SERIES,
                            categoryId = "3",
                        ),
                    ),
                )
            }
            app.container.watchProgressManager.recordLastEpisodeAsync(
                seriesId = 300,
                episodeId = 501,
                title = "Series 300 - Ep 1",
                containerExt = "mkv",
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "seasons": [{"season_number": 1, "name": "Season 1", "episode_count": 3}],
                      "info": {"name": "Series 300"},
                      "episodes": {
                        "1": [
                          {"id": "501", "episode_num": 1, "title": "Ep 1", "container_extension": "mkv", "season": 1},
                          {"id": "502", "episode_num": 2, "title": "Ep 2", "container_extension": "mp4", "season": 1},
                          {"id": "503", "episode_num": 3, "title": "Ep 3", "container_extension": "mp4", "season": 1}
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val (_, launched) = launchDeepLinkAndAwaitFinish("emiptv://play/series/300")
            assertEquals(2, launched.size)
            assertEquals(HomeActivity::class.java.name, launched[1].component?.className)

            val playerIntent = launched[0]
            assertEquals(PlayerActivity::class.java.name, playerIntent.component?.className)
            assertEquals(501, playerIntent.getIntExtra(AppConstants.EXTRA_STREAM_ID, -1))
            assertEquals(AppConstants.TYPE_SERIES, playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_TYPE))
            val streamUrl = playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_URL).orEmpty()
            assertTrue(streamUrl.startsWith("http://"))
            assertTrue(streamUrl.endsWith("/series/alice/secret/501.mkv"))
            assertEquals(300, playerIntent.getIntExtra(AppConstants.EXTRA_SERIES_ID, -1))

            val queueIds = playerIntent.getIntArrayExtra(AppConstants.EXTRA_EPISODE_QUEUE_IDS)
            assertNotNull(queueIds)
            assertArrayEquals(intArrayOf(501, 502, 503), queueIds)

            val queueTitles = playerIntent.getStringArrayListExtra(AppConstants.EXTRA_EPISODE_QUEUE_TITLES)
            assertNotNull(queueTitles)
            assertEquals(3, queueTitles!!.size)

            val queueUrls = playerIntent.getStringArrayListExtra(AppConstants.EXTRA_EPISODE_QUEUE_URLS)
            assertNotNull(queueUrls)
            assertEquals(3, queueUrls!!.size)
            assertTrue(queueUrls.all { it.startsWith("http://") })

            val queueExts = playerIntent.getStringArrayListExtra(AppConstants.EXTRA_EPISODE_QUEUE_EXTS)
            assertEquals(arrayListOf("mkv", "mp4", "mp4"), queueExts)
            assertEquals(0, playerIntent.getIntExtra(AppConstants.EXTRA_EPISODE_QUEUE_INDEX, -1))
        }

    @Test
    fun playSeriesDeepLink_withoutLastEpisode_routesToVodDetailWithHomeBackStack() =
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.streamDao().insertStreams(
                    listOf(
                        StreamEntity(
                            streamId = 301,
                            num = 1,
                            name = "Series 301",
                            streamType = AppConstants.TYPE_SERIES,
                            categoryId = "3",
                        ),
                    ),
                )
            }

            val (_, launched) = launchDeepLinkAndAwaitFinish("emiptv://play/series/301")
            assertEquals(2, launched.size)
            assertEquals(HomeActivity::class.java.name, launched[1].component?.className)

            val detailIntent = launched[0]
            assertEquals(VodDetailActivity::class.java.name, detailIntent.component?.className)
            assertEquals(301, detailIntent.getIntExtra(AppConstants.EXTRA_STREAM_ID, -1))
            assertEquals(AppConstants.TYPE_SERIES, detailIntent.getStringExtra(AppConstants.EXTRA_STREAM_TYPE))
        }

    @Test
    fun loggedOutOrMissingStream_routesSafelyToLoginOrHome() =
        runBlocking {
            val (_, missingLaunched) = launchDeepLinkAndAwaitFinish("emiptv://play/movie/999999")
            assertEquals(1, missingLaunched.size)
            assertEquals(HomeActivity::class.java.name, missingLaunched[0].component?.className)

            app.container.sessionManager.clearSession()
            app.container.sessionManager.awaitPendingWrites()

            val (_, loggedOutLaunched) = launchDeepLinkAndAwaitFinish("emiptv://play/movie/100")
            assertEquals(1, loggedOutLaunched.size)
            assertEquals(LoginActivity::class.java.name, loggedOutLaunched[0].component?.className)
        }

    @Test
    fun playLiveDeepLink_routesToPlayerInLiveModeWithHttpStreamUrlAndCategory() =
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.streamDao().insertStreams(
                    listOf(
                        StreamEntity(
                            streamId = 777,
                            num = 1,
                            name = "Live 777",
                            streamType = AppConstants.TYPE_LIVE,
                            categoryId = "10",
                            containerExtension = "ts",
                        ),
                        StreamEntity(
                            streamId = 777,
                            num = 2,
                            name = "Movie 777",
                            streamType = AppConstants.TYPE_MOVIE,
                            categoryId = "20",
                            containerExtension = "mkv",
                        ),
                        StreamEntity(
                            streamId = 777,
                            num = 3,
                            name = "Series 777",
                            streamType = AppConstants.TYPE_SERIES,
                            categoryId = "30",
                            containerExtension = "mp4",
                        ),
                    ),
                )
            }

            val (_, launched) = launchDeepLinkAndAwaitFinish("emiptv://play/live/777")
            assertEquals(2, launched.size)
            assertEquals(HomeActivity::class.java.name, launched[1].component?.className)

            val playerIntent = launched[0]
            assertEquals(PlayerActivity::class.java.name, playerIntent.component?.className)
            assertEquals(777, playerIntent.getIntExtra(AppConstants.EXTRA_STREAM_ID, -1))
            assertEquals("Live 777", playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_NAME))
            assertEquals(AppConstants.TYPE_LIVE, playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_TYPE))
            assertEquals("10", playerIntent.getStringExtra(AppConstants.EXTRA_CATEGORY_ID))
            assertEquals(false, playerIntent.getBooleanExtra(AppConstants.EXTRA_START_FROM_ZERO, true))
            val streamUrl = playerIntent.getStringExtra(AppConstants.EXTRA_STREAM_URL).orEmpty()
            assertTrue("Expected http:// live URL, got $streamUrl", streamUrl.startsWith("http://"))
            assertTrue("Expected /live/alice/secret/777.ts, got $streamUrl", streamUrl.endsWith("/live/alice/secret/777.ts"))
        }

    @Test
    fun malformedAndNonPositiveDeepLinks_routeSafelyToHome() =
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.streamDao().insertStreams(
                    listOf(
                        StreamEntity(
                            streamId = 100,
                            num = 1,
                            name = "Unknown 100",
                            streamType = "unknown",
                            categoryId = "99",
                        ),
                    ),
                )
            }

            val uris =
                listOf(
                    "emiptv://play/unknown/100",
                    "emiptv://play/movie/0",
                    "emiptv://play/movie/-1",
                    "emiptv://vod/movie/abc",
                    "emiptv://other/movie/100",
                    "https://evil.com/play/movie/100",
                )

            for (uri in uris) {
                val (_, launched) = launchDeepLinkAndAwaitFinish(uri)
                assertEquals("Expected single HomeActivity launch for $uri", 1, launched.size)
                assertEquals(HomeActivity::class.java.name, launched[0].component?.className)
            }

            // Null URI intent also routes cleanly to HomeActivity
            val nullController =
                Robolectric
                    .buildActivity(DeepLinkActivity::class.java, Intent(Intent.ACTION_VIEW))
                    .create()
                    .start()
                    .resume()
            val nullActivity = nullController.get()
            val deadline = System.currentTimeMillis() + 5_000L
            while (!nullActivity.isFinishing && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (!nullActivity.isFinishing) Thread.sleep(20)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(nullActivity.isFinishing)
            val next = Shadows.shadowOf(nullActivity).nextStartedActivity
            assertEquals(HomeActivity::class.java.name, next?.component?.className)
        }
}
