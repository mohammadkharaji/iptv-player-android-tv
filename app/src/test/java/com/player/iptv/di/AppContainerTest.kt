package com.player.iptv.di

import android.graphics.Bitmap
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.ImageLoaderFactory
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.player.iptv.IptvApplication
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.api.ApiClient
import com.player.iptv.player.IptvPlayerManager
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import com.player.iptv.tv.PosterProxyProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
@Config(application = IptvApplication::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AppContainerTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var app: IptvApplication
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        app = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        runBlocking {
            withTimeout(5_000L) {
                app.container.sessionManager.awaitPendingWrites()
            }
        }
        SessionManager.clearStoreForTests(app)
    }

    @Test
    fun appContainer_sharesSingleDispatcherAndConnectionPoolAcrossAllClients() {
        val container = AppContainer(app)
        val rootDispatcher = container.rootOkHttpClient.dispatcher
        val rootPool = container.rootOkHttpClient.connectionPool

        val derivedClients =
            listOf(
                container.apiOkHttpClient,
                container.liveStreamOkHttpClient,
                container.vodStreamOkHttpClient,
                container.posterHttpClient,
                container.updateApiOkHttpClient,
                container.updateDownloadOkHttpClient,
                container.coilOkHttpClient,
            )

        derivedClients.forEach { client ->
            assertSame("Expected shared Dispatcher on $client", rootDispatcher, client.dispatcher)
            assertSame("Expected shared ConnectionPool on $client", rootPool, client.connectionPool)
        }

        assertSame(container.apiOkHttpClient, ApiClient.getClient())
        assertSame(container.liveStreamOkHttpClient, ApiClient.getLiveStreamClient())

        assertEquals(15_000, container.liveStreamOkHttpClient.readTimeoutMillis)
        assertEquals(60_000, container.vodStreamOkHttpClient.readTimeoutMillis)
        assertTrue(container.posterHttpClient.followRedirects)
        assertTrue(container.posterHttpClient.followSslRedirects)
        assertTrue(container.updateApiOkHttpClient.followRedirects)
        assertTrue(container.updateApiOkHttpClient.followSslRedirects)
        assertFalse(
            "updateDownloadOkHttpClient must keep followRedirects=false for manual host validation",
            container.updateDownloadOkHttpClient.followRedirects,
        )
        assertFalse(
            "updateDownloadOkHttpClient must keep followSslRedirects=false for manual host validation",
            container.updateDownloadOkHttpClient.followSslRedirects,
        )
    }

    @Test
    fun iptvApplication_implementsImageLoaderFactory_andExposesContainer() {
        assertTrue(ImageLoaderFactory::class.java.isAssignableFrom(IptvApplication::class.java))
        val factory: ImageLoaderFactory = app
        assertSame(app.container.imageLoader, factory.newImageLoader())
        assertSame(app.container.database, app.database)
        assertTrue(PosterProxyProvider().onCreate())
    }

    @Test
    @androidx.annotation.OptIn(UnstableApi::class)
    fun iptvPlayerManager_supportsOkHttpOverrideAndMediaSessionFlag() {
        val manager =
            IptvPlayerManager(
                context = app,
                isLiveStream = false,
                okHttpClientOverride = app.container.vodStreamOkHttpClient,
                enableMediaSession = true,
            )
        assertNull(manager.player)
        assertNull(manager.mediaSession)
        manager.release()
    }

    @Test
    fun httpCleartextRequests_remainPermittedAcrossClientsAndCoilImageLoader() =
        runBlocking {
            withTimeout(10_000L) {
                val container = app.container
                val httpUrl = server.url("/stream/test").toString()
                assertTrue(httpUrl.startsWith("http://"))

                val clients =
                    listOf(
                        container.rootOkHttpClient,
                        container.apiOkHttpClient,
                        container.liveStreamOkHttpClient,
                        container.vodStreamOkHttpClient,
                        container.posterHttpClient,
                    )

                withContext(Dispatchers.IO) {
                    clients.forEach { client ->
                        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
                        client
                            .newCall(
                                Request
                                    .Builder()
                                    .url(httpUrl)
                                    .get()
                                    .build(),
                            ).execute()
                            .use { response ->
                                assertEquals(200, response.code)
                                assertEquals("ok", response.body?.string())
                            }
                    }
                }

                val pngBytes =
                    ByteArrayOutputStream().use { baos ->
                        val bmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
                        bmp.recycle()
                        baos.toByteArray()
                    }
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(pngBytes)),
                )

                val posterUrl = server.url("/poster/cover.png").toString()
                val request =
                    ImageRequest
                        .Builder(app)
                        .data(posterUrl)
                        .allowHardware(false)
                        .build()
                val result = container.imageLoader.execute(request)
                assertTrue("Expected Coil ImageLoader to load http:// poster cleanly, got $result", result is SuccessResult)
                assertEquals(clients.size + 1, server.requestCount)
                assertTrue(container.rootOkHttpClient.connectionPool.connectionCount() >= 1)
            }
        }
}
