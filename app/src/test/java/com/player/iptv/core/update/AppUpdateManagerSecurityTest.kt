package com.player.iptv.core.update

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.BuildConfig
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AppUpdateManagerSecurityTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context
            .getSharedPreferences("iptv_update_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(context.cacheDir, "updates").deleteRecursively()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        File(context.cacheDir, "updates").deleteRecursively()
        context
            .getSharedPreferences("iptv_update_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun isTrustedGitHubUrl_allowsHttpsGithubAndRejectsHttpAndLookalikes() {
        assertTrue(AppUpdateManager.isTrustedGitHubUrl("https://github.com/user/repo/releases/download/v1.0/app.apk"))
        assertTrue(AppUpdateManager.isTrustedGitHubUrl("https://api.github.com/repos/user/repo/releases/latest"))
        assertTrue(AppUpdateManager.isTrustedGitHubUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(AppUpdateManager.isTrustedGitHubUrl("https://release-assets.githubusercontent.com/app.apk"))

        assertFalse(AppUpdateManager.isTrustedGitHubUrl("http://github.com/user/repo/app.apk"))
        assertFalse(AppUpdateManager.isTrustedGitHubUrl("http://api.github.com/repos/user/repo/releases/latest"))
        assertFalse(AppUpdateManager.isTrustedGitHubUrl("http://objects.githubusercontent.com/app.apk"))
        assertFalse(AppUpdateManager.isTrustedGitHubUrl("https://evilgithub.com/app.apk"))
        assertFalse(AppUpdateManager.isTrustedGitHubUrl("https://github.com.evil.com/app.apk"))
        assertFalse(AppUpdateManager.isTrustedGitHubUrl("https://example.com/app.apk"))
        assertFalse(AppUpdateManager.isTrustedGitHubUrl(""))
        assertFalse(AppUpdateManager.isTrustedGitHubUrl("not a url"))
    }

    @Test
    fun selfUpdateDisabled_skipsCheckAndRejectsDownload() =
        runBlocking {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val manager =
                AppUpdateManager(
                    context = context,
                    selfUpdateEnabled = false,
                    urlValidator = { it.startsWith(baseUrl) },
                    releaseApiUrl = "$baseUrl/releases/latest",
                )

            val checkResult = manager.checkForUpdate(force = true)
            assertTrue(checkResult is UpdateCheckResult.UpToDate)
            assertEquals(0, server.requestCount)

            val dlResult =
                manager.downloadApk(
                    UpdateInfo(
                        versionName = "v99.0.0",
                        title = "v99.0.0",
                        releaseNotes = "",
                        apkUrl = "$baseUrl/app.apk",
                        apkSizeBytes = 10L,
                        htmlUrl = "$baseUrl/html",
                    ),
                ) { _, _, _ -> }

            assertTrue(dlResult.isFailure)
            assertTrue(dlResult.exceptionOrNull() is SecurityException)
        }

    @Test
    fun checkForUpdate_discoversSha256Asset_andRejectsUntrustedApkUrl() =
        runBlocking {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val manager =
                AppUpdateManager(
                    context = context,
                    selfUpdateEnabled = true,
                    urlValidator = { it.startsWith(baseUrl) },
                    releaseApiUrl = "$baseUrl/releases/latest",
                )

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "tag_name": "v99.1.0",
                      "name": "Release 99.1.0",
                      "body": "Security fixes",
                      "html_url": "$baseUrl/releases/tag/v99.1.0",
                      "assets": [
                        {
                          "name": "app-github-release.apk",
                          "browser_download_url": "$baseUrl/download/app-github-release.apk",
                          "size": 1234
                        },
                        {
                          "name": "app-github-release.apk.sha256",
                          "browser_download_url": "$baseUrl/download/app-github-release.apk.sha256",
                          "size": 90
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )

            val result = manager.checkForUpdate(force = true)
            assertTrue(result is UpdateCheckResult.Available)
            val info = (result as UpdateCheckResult.Available).info
            assertEquals("$baseUrl/download/app-github-release.apk", info.apkUrl)
            assertEquals("$baseUrl/download/app-github-release.apk.sha256", info.sha256Url)

            // Untrusted APK URL in release JSON must fail
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "tag_name": "v99.2.0",
                      "assets": [
                        {
                          "name": "app-github-release.apk",
                          "browser_download_url": "http://evil.attacker.com/app.apk",
                          "size": 1234
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )

            val badResult = manager.checkForUpdate(force = true)
            assertTrue(badResult is UpdateCheckResult.Error)
        }

    @Test
    fun downloadApk_rejectsUntrustedRedirectHop() =
        runBlocking {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val manager =
                AppUpdateManager(
                    context = context,
                    selfUpdateEnabled = true,
                    urlValidator = { it.startsWith(baseUrl) },
                    releaseApiUrl = "$baseUrl/releases/latest",
                )

            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "https://untrusted.evil.com/evil.apk"),
            )

            val result =
                manager.downloadApk(
                    UpdateInfo(
                        versionName = "v99.0.0",
                        title = "v99.0.0",
                        releaseNotes = "",
                        apkUrl = "$baseUrl/redirect-apk",
                        apkSizeBytes = 10L,
                        htmlUrl = "$baseUrl/html",
                    ),
                ) { _, _, _ -> }

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is SecurityException)
            assertEquals(0, File(context.cacheDir, "updates").listFiles()?.size ?: 0)
        }

    @Test
    fun downloadApk_rejectsByteSizeMismatch() =
        runBlocking {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val manager =
                AppUpdateManager(
                    context = context,
                    selfUpdateEnabled = true,
                    urlValidator = { it.startsWith(baseUrl) },
                    releaseApiUrl = "$baseUrl/releases/latest",
                )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("short-body"),
            )

            val result =
                manager.downloadApk(
                    UpdateInfo(
                        versionName = "v99.0.0",
                        title = "v99.0.0",
                        releaseNotes = "",
                        apkUrl = "$baseUrl/app.apk",
                        apkSizeBytes = 999L,
                        htmlUrl = "$baseUrl/html",
                    ),
                ) { _, _, _ -> }

            assertTrue(result.isFailure)
            assertEquals(0, File(context.cacheDir, "updates").listFiles()?.size ?: 0)
        }

    @Test
    fun downloadApk_verifiesSha256SuccessAndRejectsSha256Mismatch() =
        runBlocking {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val manager =
                AppUpdateManager(
                    context = context,
                    selfUpdateEnabled = true,
                    urlValidator = { it.startsWith(baseUrl) },
                    releaseApiUrl = "$baseUrl/releases/latest",
                )

            val payload = "simulated-apk-binary-payload-v2".toByteArray(Charsets.UTF_8)
            val validSha =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(payload)
                    .joinToString("") { "%02x".format(it) }
            val wrongSha = "0".repeat(64)

            var serveWrongSha = false
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when (request.path) {
                            "/download/app-github-release.apk" ->
                                MockResponse()
                                    .setResponseCode(200)
                                    .setBody(Buffer().write(payload))
                            "/download/app-github-release.apk.sha256" ->
                                MockResponse()
                                    .setResponseCode(200)
                                    .setBody(
                                        if (serveWrongSha) {
                                            "$wrongSha  app-github-release.apk\n"
                                        } else {
                                            "$validSha  app-github-release.apk\n"
                                        },
                                    )
                            else -> MockResponse().setResponseCode(404)
                        }
                }

            val info =
                UpdateInfo(
                    versionName = "v99.0.0",
                    title = "v99.0.0",
                    releaseNotes = "",
                    apkUrl = "$baseUrl/download/app-github-release.apk",
                    apkSizeBytes = payload.size.toLong(),
                    htmlUrl = "$baseUrl/html",
                    sha256Url = "$baseUrl/download/app-github-release.apk.sha256",
                )

            // Ensure debug build permits unsigned simulated payload after SHA-256 passes
            assertTrue(BuildConfig.DEBUG)
            val okResult = manager.downloadApk(info) { _, _, _ -> }
            assertTrue("Valid SHA-256 download should succeed: ${okResult.exceptionOrNull()}", okResult.isSuccess)
            val downloaded = okResult.getOrThrow()
            assertTrue(downloaded.exists())
            assertEquals(payload.size.toLong(), downloaded.length())

            // Wrong SHA-256 must fail with SecurityException and clean up files
            serveWrongSha = true
            val badResult = manager.downloadApk(info) { _, _, _ -> }
            assertTrue(badResult.isFailure)
            assertTrue(badResult.exceptionOrNull() is SecurityException)
            assertEquals(0, File(context.cacheDir, "updates").listFiles()?.size ?: 0)
        }

    @Test
    fun parseExpectedSha256_handlesSingleHashAndMultiLineSha256Sums() {
        val hashA = "a".repeat(64)
        val hashB = "b".repeat(64)

        assertEquals(hashA, AppUpdateManager.parseExpectedSha256("$hashA\n"))
        assertEquals(hashA, AppUpdateManager.parseExpectedSha256("$hashA  app-github-release.apk", "app-github-release.apk"))
        assertNull(AppUpdateManager.parseExpectedSha256("$hashA  other.apk", "app-github-release.apk"))

        val sums =
            """
            $hashA *app-play-release.apk
            $hashB  ./app-github-release.apk
            """.trimIndent()
        assertEquals(hashB, AppUpdateManager.parseExpectedSha256(sums, "app-github-release.apk"))
        assertNull(AppUpdateManager.parseExpectedSha256("not-a-valid-sha256"))
    }

    @Test
    @Suppress("DEPRECATION")
    fun verifyApkSigningCertificates_rejectsInvalidArchiveWhenNotDebuggable() {
        val fakeApk =
            File(context.cacheDir, "fake.apk").apply {
                writeBytes("not-a-real-apk".toByteArray())
            }
        val pkgInfo =
            PackageInfo().apply {
                packageName = context.packageName
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    signatures = arrayOf(Signature(byteArrayOf(1, 2, 3, 4)))
                } else {
                    signatures = arrayOf(Signature(byteArrayOf(1, 2, 3, 4)))
                }
            }
        Shadows.shadowOf(context.packageManager).installPackage(pkgInfo)

        val result =
            AppUpdateManager.verifyApkSigningCertificates(
                context = context,
                apkFile = fakeApk,
                isDebugBuild = false,
            )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
    }

    @Test
    @Suppress("DEPRECATION")
    fun extractSigningDigests_computesDeterministicSha256Set() {
        val info =
            PackageInfo().apply {
                packageName = context.packageName
                signatures = arrayOf(Signature(byteArrayOf(10, 20, 30, 40)))
            }
        val digests = AppUpdateManager.extractSigningDigests(info)
        assertEquals(1, digests.size)
        assertNotNull(digests.singleOrNull())
        assertEquals(64, digests.single().length)
    }

    @Test
    fun downloadApk_rejectsExceedingMaxRedirectsAndHttpsToHttpDowngrade() =
        runBlocking {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val redirectLimitManager =
                AppUpdateManager(
                    context = context,
                    selfUpdateEnabled = true,
                    urlValidator = { it.startsWith(baseUrl) },
                    releaseApiUrl = "$baseUrl/releases/latest",
                )

            for (hop in 1..6) {
                server.enqueue(
                    MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", "$baseUrl/hop/$hop"),
                )
            }

            val tooManyResult =
                redirectLimitManager.downloadApk(
                    UpdateInfo(
                        versionName = "v99.3.0",
                        title = "v99.3.0",
                        releaseNotes = "",
                        apkUrl = "$baseUrl/hop/0",
                        apkSizeBytes = 10L,
                        htmlUrl = "$baseUrl/html",
                    ),
                ) { _, _, _ -> }

            assertTrue(tooManyResult.isFailure)
            assertTrue(tooManyResult.exceptionOrNull() is SecurityException)
            assertEquals(0, File(context.cacheDir, "updates").listFiles()?.size ?: 0)

            // HTTPS -> HTTP downgrade on GitHub host rejected by default AppUpdateManager::isTrustedGitHubUrl
            val downgradeDownloadClient =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", "http://github.com/user/repo/releases/download/v1.0/app.apk")
                            .body("".toResponseBody())
                            .build()
                    }.build()

            val defaultValidatorManager =
                AppUpdateManager(
                    context = context,
                    downloadClient = downgradeDownloadClient,
                    selfUpdateEnabled = true,
                )

            val downgradeResult =
                defaultValidatorManager.downloadApk(
                    UpdateInfo(
                        versionName = "v99.4.0",
                        title = "v99.4.0",
                        releaseNotes = "",
                        apkUrl = "https://github.com/user/repo/releases/download/v99.4.0/app.apk",
                        apkSizeBytes = 10L,
                        htmlUrl = "https://github.com/user/repo/releases/tag/v99.4.0",
                    ),
                ) { _, _, _ -> }

            assertTrue(downgradeResult.isFailure)
            assertTrue(downgradeResult.exceptionOrNull() is SecurityException)
            assertEquals(0, File(context.cacheDir, "updates").listFiles()?.size ?: 0)
        }

    @Test
    fun downloadApk_rejectsSha256HttpErrorAndContentLengthMismatch() =
        runBlocking {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val manager =
                AppUpdateManager(
                    context = context,
                    selfUpdateEnabled = true,
                    urlValidator = { it.startsWith(baseUrl) },
                    releaseApiUrl = "$baseUrl/releases/latest",
                )

            val payload = "valid-payload-bytes".toByteArray(Charsets.UTF_8)
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when (request.path) {
                            "/download/app.apk" ->
                                MockResponse()
                                    .setResponseCode(200)
                                    .setBody(Buffer().write(payload))
                            "/download/app.apk.sha256" ->
                                MockResponse()
                                    .setResponseCode(500)
                                    .setBody("Server Error")
                            "/download/truncated.apk" ->
                                MockResponse()
                                    .setResponseCode(200)
                                    .setBody("short")
                                    .setHeader("Content-Length", "500")
                            else -> MockResponse().setResponseCode(404)
                        }
                }

            val shaErrorResult =
                manager.downloadApk(
                    UpdateInfo(
                        versionName = "v99.5.0",
                        title = "v99.5.0",
                        releaseNotes = "",
                        apkUrl = "$baseUrl/download/app.apk",
                        apkSizeBytes = payload.size.toLong(),
                        htmlUrl = "$baseUrl/html",
                        sha256Url = "$baseUrl/download/app.apk.sha256",
                    ),
                ) { _, _, _ -> }

            assertTrue(shaErrorResult.isFailure)
            assertTrue(shaErrorResult.exceptionOrNull() is SecurityException)
            assertEquals(0, File(context.cacheDir, "updates").listFiles()?.size ?: 0)

            val truncatedResult =
                manager.downloadApk(
                    UpdateInfo(
                        versionName = "v99.6.0",
                        title = "v99.6.0",
                        releaseNotes = "",
                        apkUrl = "$baseUrl/download/truncated.apk",
                        apkSizeBytes = 0L,
                        htmlUrl = "$baseUrl/html",
                    ),
                ) { _, _, _ -> }

            assertTrue(truncatedResult.isFailure)
            assertEquals(0, File(context.cacheDir, "updates").listFiles()?.size ?: 0)
        }
}
