package com.player.iptv.data.repository

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AuthRepositoryTest {
    private lateinit var context: Context
    private lateinit var sessionManager: SessionManager
    private lateinit var repository: AuthRepository
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context
            .getSharedPreferences("iptv_session_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        sessionManager = SessionManager(context)
        repository = AuthRepository(sessionManager)
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        context
            .getSharedPreferences("iptv_session_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun login_overHttp_activeAccount_savesSessionAndAllowedOutputFormats() =
        runTest {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "user_info": {
                            "username": "alice",
                            "password": "secret",
                            "auth": 1,
                            "status": "Active",
                            "exp_date": "1893456000",
                            "max_connections": "2",
                            "active_cons": "0",
                            "allowed_output_formats": ["m3u8"]
                          },
                          "server_info": {
                            "url": "127.0.0.1",
                            "server_protocol": "http"
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            val httpUrl = server.url("/").toString().trimEnd('/')
            assertTrue(httpUrl.startsWith("http://"))

            val result = repository.login(httpUrl, "alice", "secret")
            assertTrue(result is AuthResult.Success)
            assertTrue(repository.isUserLoggedIn())
            assertEquals(httpUrl, sessionManager.serverUrl)
            assertEquals("alice", sessionManager.username)
            assertEquals("secret", sessionManager.password)
            assertEquals(listOf("m3u8"), sessionManager.getAllowedOutputFormats())
            assertEquals("m3u8", sessionManager.getPreferredLiveExtension())

            val recorded = server.takeRequest()
            assertEquals("/player_api.php", recorded.requestUrl?.encodedPath)
            assertEquals("alice", recorded.requestUrl?.queryParameter("username"))
            assertEquals("secret", recorded.requestUrl?.queryParameter("password"))
        }

    @Test
    fun login_authZeroOrExpiredStatus_returnsErrorAndKeepsLoggedOut() =
        runTest {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "user_info": {
                            "auth": 0,
                            "status": "Expired",
                            "message": "Account expired"
                          }
                        }
                        """.trimIndent(),
                    ),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "user_info": {
                            "auth": 1,
                            "status": "Expired"
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            val httpUrl = server.url("/").toString().trimEnd('/')
            val first = repository.login(httpUrl, "alice", "wrong")
            assertTrue(first is AuthResult.Error)
            assertEquals("Account expired", (first as AuthResult.Error).message)
            assertFalse(repository.isUserLoggedIn())

            val second = repository.login(httpUrl, "alice", "expired")
            assertTrue(second is AuthResult.Error)
            assertTrue((second as AuthResult.Error).message.isNotBlank())
            assertFalse(repository.isUserLoggedIn())
        }

    @Test
    fun login_http401And404And500_returnSpecificErrorMessages() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
            server.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
            server.enqueue(MockResponse().setResponseCode(500).setBody("Server Error"))

            val httpUrl = server.url("/").toString().trimEnd('/')

            val r401 = repository.login(httpUrl, "alice", "bad")
            assertTrue(r401 is AuthResult.Error)
            assertTrue((r401 as AuthResult.Error).message.contains("401"))

            val r404 = repository.login(httpUrl, "alice", "bad")
            assertTrue(r404 is AuthResult.Error)
            assertTrue((r404 as AuthResult.Error).message.contains("404"))

            val r500 = repository.login(httpUrl, "alice", "bad")
            assertTrue(r500 is AuthResult.Error)
            assertTrue((r500 as AuthResult.Error).message.contains("500"))
            assertFalse(repository.isUserLoggedIn())
        }

    @Test
    fun login_malformedJson_returnsError() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setBody("{not-valid-json"))
            val httpUrl = server.url("/").toString().trimEnd('/')

            val result = repository.login(httpUrl, "alice", "secret")
            assertTrue(result is AuthResult.Error)
            assertFalse(repository.isUserLoggedIn())
        }

    @Test
    fun login_networkFailure_returnsError() =
        runTest {
            val httpUrl = server.url("/").toString().trimEnd('/')
            server.shutdown()

            val result = repository.login(httpUrl, "alice", "secret")
            assertTrue(result is AuthResult.Error)
            assertFalse(repository.isUserLoggedIn())
        }

    @Test
    fun logout_clearsSavedSession() =
        runTest {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"user_info":{"auth":1,"status":"Active"}}"""),
            )
            val httpUrl = server.url("/").toString().trimEnd('/')

            val result = repository.login(httpUrl, "alice", "secret")
            assertTrue(result is AuthResult.Success)
            assertTrue(repository.isUserLoggedIn())

            repository.logout()
            assertFalse(repository.isUserLoggedIn())
            assertEquals("", sessionManager.username)
            assertEquals("", sessionManager.serverUrl)
        }

    @Test
    fun login_whenCoroutineCancelled_rethrowsCancellationException() =
        runBlocking {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeadersDelay(5, TimeUnit.SECONDS)
                    .setBody("""{"user_info":{"auth":1,"status":"Active"}}"""),
            )
            val httpUrl = server.url("/").toString().trimEnd('/')
            var result: AuthResult? = null
            var caughtCancellation = false

            val job =
                launch(Dispatchers.Default) {
                    try {
                        result = repository.login(httpUrl, "alice", "secret")
                    } catch (e: CancellationException) {
                        caughtCancellation = true
                        throw e
                    }
                }
            delay(80L)
            job.cancel()
            job.join()

            assertTrue(job.isCancelled)
            assertTrue("Expected CancellationException to be rethrown", caughtCancellation)
            assertNull("CancellationException must not be converted to AuthResult.Error", result)
            assertFalse(repository.isUserLoggedIn())
        }

    @Test
    fun login_jsonNullBody_returnsAuthErrorWithoutNpe() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setBody("null"))
            val httpUrl = server.url("/").toString().trimEnd('/')

            val result = repository.login(httpUrl, "alice", "secret")
            assertTrue("Expected AuthResult.Error on JSON null body, got $result", result is AuthResult.Error)
            assertTrue((result as AuthResult.Error).message.isNotBlank())
            assertFalse(repository.isUserLoggedIn())
        }
}
