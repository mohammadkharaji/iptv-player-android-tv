package com.player.iptv.tv

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.core.constants.AppConstants
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class PosterProxyFilenameTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PosterProxyProvider.clearCache(context)
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        PosterProxyProvider.clearCache(context)
        server.shutdown()
    }

    @Test
    fun buildPosterFileName_isolatesStreamTypeAndUrlHash_andIsSafe() {
        val urlA = "http://provider.example.com/posters/100.jpg"
        val urlB = "http://provider.example.com/posters/100_v2.jpg"

        val movieFileA = PosterProxyProvider.buildPosterFileName(AppConstants.TYPE_MOVIE, 100, urlA)
        val seriesFileA = PosterProxyProvider.buildPosterFileName(AppConstants.TYPE_SERIES, 100, urlA)
        val movieFileB = PosterProxyProvider.buildPosterFileName(AppConstants.TYPE_MOVIE, 100, urlB)

        assertTrue(movieFileA.startsWith("movie_100_"))
        assertTrue(seriesFileA.startsWith("series_100_"))
        assertTrue(movieFileA.endsWith(".jpg"))

        assertNotEquals(movieFileA, seriesFileA)
        assertNotEquals(movieFileA, movieFileB)

        assertTrue(PosterProxyProvider.isSafeFileName(movieFileA))
        assertTrue(PosterProxyProvider.isSafeFileName(seriesFileA))
        assertTrue(PosterProxyProvider.isSafeFileName(movieFileB))
    }

    @Test
    fun cachePosterIfHttp_preservesHttpsDirectUri_andRejectsBlankOrInvalid() {
        val httpsUrl = "https://cdn.example.com/poster.jpg"
        val uri = PosterProxyProvider.cachePosterIfHttp(context, AppConstants.TYPE_MOVIE, 42, httpsUrl)
        assertEquals(httpsUrl, uri?.toString())

        assertNull(PosterProxyProvider.cachePosterIfHttp(context, AppConstants.TYPE_MOVIE, 42, ""))
        assertNull(PosterProxyProvider.cachePosterIfHttp(context, AppConstants.TYPE_MOVIE, -1, "http://a.com/x.jpg"))
        assertNull(PosterProxyProvider.cachePosterIfHttp(context, AppConstants.TYPE_MOVIE, 42, "ftp://a.com/x.jpg"))
    }

    @Test
    fun cachePosterIfHttp_storesInCacheDir_andDeletesLegacyFilesDir() {
        val legacyDir = File(context.filesDir, PosterProxyProvider.POSTERS_DIR).apply { mkdirs() }
        val legacyFile = File(legacyDir, "old_poster.jpg").apply { writeText("legacy") }
        assertTrue(legacyFile.exists())

        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, baos)
        bitmap.recycle()
        val imageBytes = baos.toByteArray()

        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(imageBytes)))
        val httpPosterUrl = server.url("/posters/10.jpg").toString()
        assertTrue(httpPosterUrl.startsWith("http://"))

        val contentUri =
            PosterProxyProvider.cachePosterIfHttp(
                context,
                AppConstants.TYPE_MOVIE,
                10,
                httpPosterUrl,
            )

        assertNotNull(contentUri)
        assertFalse(legacyDir.exists())
        val expectedName = PosterProxyProvider.buildPosterFileName(AppConstants.TYPE_MOVIE, 10, httpPosterUrl)
        val cachedFile = File(File(context.cacheDir, PosterProxyProvider.POSTERS_DIR), expectedName)
        assertTrue(cachedFile.exists())
        assertTrue(cachedFile.length() > 0L)
    }

    @Test
    fun cachePosterIfHttp_chunkedOverMaxBytes_abortsWithoutTempLeak() {
        val oversized = ByteArray(PosterProxyProvider.MAX_DOWNLOAD_BYTES + 16_384) { 0x5A }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setChunkedBody(Buffer().write(oversized), 8192),
        )
        val httpPosterUrl = server.url("/posters/huge.jpg").toString()

        val uri = PosterProxyProvider.cachePosterIfHttp(context, AppConstants.TYPE_MOVIE, 77, httpPosterUrl)
        assertNull(uri)

        val cacheDir = File(context.cacheDir, PosterProxyProvider.POSTERS_DIR)
        val leftoverTmps = cacheDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue(leftoverTmps.isEmpty())
    }

    @Test
    fun pruneCache_removesOrphansAndEnforcesMaxFiles() {
        val dir = File(context.cacheDir, PosterProxyProvider.POSTERS_DIR).apply { mkdirs() }
        val active1 =
            File(dir, "movie_1_abc.jpg").apply {
                writeBytes(ByteArray(100))
                setLastModified(1000L)
            }
        val active2 =
            File(dir, "movie_2_def.jpg").apply {
                writeBytes(ByteArray(100))
                setLastModified(2000L)
            }
        val orphan =
            File(dir, "movie_99_old.jpg").apply {
                writeBytes(ByteArray(100))
                setLastModified(3000L)
            }
        val temp = File(dir, "poster_123.tmp").apply { writeBytes(ByteArray(50)) }

        PosterProxyProvider.pruneCache(
            context = context,
            activeFileNames = setOf(active1.name, active2.name),
            maxBytes = 1024L * 1024L,
            maxFiles = 1,
        )

        assertFalse(temp.exists())
        assertFalse(orphan.exists())
        // maxFiles = 1 keeps the newest active file (active2) and evicts oldest (active1)
        assertFalse(active1.exists())
        assertTrue(active2.exists())
    }

    @Test
    fun openFile_blocksTraversalAndNonReadModes_andNonImageDownloadReturnsNull() {
        val provider =
            Robolectric.setupContentProvider(
                PosterProxyProvider::class.java,
                "${context.packageName}.tvposters",
            )

        val dir = File(context.cacheDir, PosterProxyProvider.POSTERS_DIR).apply { mkdirs() }
        File(dir, "valid.jpg").writeBytes(byteArrayOf(1, 2, 3, 4))

        val traversalUri =
            Uri
                .Builder()
                .scheme("content")
                .authority("${context.packageName}.tvposters")
                .appendPath("../secret.txt")
                .build()
        var traversalBlocked = false
        try {
            provider.openFile(traversalUri, "r")
        } catch (_: SecurityException) {
            traversalBlocked = true
        }
        assertTrue("Expected SecurityException for path traversal", traversalBlocked)

        val nestedUri =
            Uri
                .Builder()
                .scheme("content")
                .authority("${context.packageName}.tvposters")
                .appendPath("sub/a.jpg")
                .build()
        var nestedBlocked = false
        try {
            provider.openFile(nestedUri, "r")
        } catch (_: SecurityException) {
            nestedBlocked = true
        }
        assertTrue("Expected SecurityException for nested path segment", nestedBlocked)

        val validUri = PosterProxyProvider.buildContentUri(context, "valid.jpg")
        for (badMode in listOf("rw", "w", "wt", "wa")) {
            var modeBlocked = false
            try {
                provider.openFile(validUri, badMode)
            } catch (_: SecurityException) {
                modeBlocked = true
            }
            assertTrue("Expected SecurityException for mode '$badMode'", modeBlocked)
        }

        // Valid read mode works
        provider.openFile(validUri, "r").close()

        // Non-image HTML HTTP 200 payload returns null with zero .tmp or .jpg leftovers
        PosterProxyProvider.clearCache(context)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("<html>not an image</html>"),
        )
        val htmlUrl = server.url("/posters/error.html").toString()
        val resultUri = PosterProxyProvider.cachePosterIfHttp(context, AppConstants.TYPE_MOVIE, 99, htmlUrl)
        assertNull(resultUri)
        val leftoverFiles = File(context.cacheDir, PosterProxyProvider.POSTERS_DIR).listFiles().orEmpty()
        assertTrue("Expected zero cached/temp files after HTML payload, got ${leftoverFiles.map { it.name }}", leftoverFiles.isEmpty())
    }
}
