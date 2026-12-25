package com.player.iptv.core.session

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.crypto.tink.Aead
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.data.model.UserInfo
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.security.GeneralSecurityException

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SessionManagerSecurityTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SessionManager.clearStoreForTests(context)
    }

    @After
    fun tearDown() {
        runBlocking {
            SessionManager(context).apply {
                clearSession()
                awaitPendingWrites()
            }
        }
        SessionManager.clearStoreForTests(context)
    }

    @Test
    fun saveSession_encryptsWithTinkDataStore_andNeverWritesPlaintextToDisk() =
        runTest {
            val manager = SessionManager(context)
            manager.saveSession(
                url = "http://provider.local:8080",
                user = "secret_user_42",
                pass = "super_secret_pw_99",
                response =
                    LoginResponse(
                        userInfo =
                            UserInfo(
                                username = "secret_user_42",
                                password = "super_secret_pw_99",
                                auth = 1,
                                status = "Active",
                                allowedOutputFormats = listOf("m3u8"),
                            ),
                    ),
            )
            manager.awaitPendingWrites()

            val dsFile = File(File(context.filesDir, "datastore"), SessionManager.DATASTORE_FILE_NAME)
            assertTrue("DataStore file should exist on disk", dsFile.exists() && dsFile.length() > 0L)

            val rawText = dsFile.readBytes().toString(Charsets.UTF_8)
            assertFalse("Username must not appear in plaintext on disk", rawText.contains("secret_user_42"))
            assertFalse("Password must not appear in plaintext on disk", rawText.contains("super_secret_pw_99"))
            assertFalse("Server URL must not appear in plaintext on disk", rawText.contains("http://provider.local:8080"))

            val legacyPrefs = context.getSharedPreferences("iptv_session_prefs", Context.MODE_PRIVATE)
            assertTrue("Legacy SharedPreferences must remain empty", legacyPrefs.all.isEmpty())

            // Simulate cold reload into a second SessionManager instance
            val reloaded = SessionManager(context)
            reloaded.reloadFromDiskForTests()

            assertTrue(reloaded.isLoggedIn)
            assertEquals("http://provider.local:8080", reloaded.serverUrl)
            assertEquals("secret_user_42", reloaded.username)
            assertEquals("super_secret_pw_99", reloaded.password)
            assertEquals(listOf("m3u8"), reloaded.getAllowedOutputFormats())
            assertEquals(
                "http://provider.local:8080/live/secret_user_42/super_secret_pw_99/7.m3u8",
                reloaded.buildLiveStreamUrl(7),
            )
        }

    @Test
    fun legacySharedPreferences_migratesOnceToDataStoreAndWipesLegacyPrefs() =
        runTest {
            val legacyPrefs = context.getSharedPreferences("iptv_session_prefs", Context.MODE_PRIVATE)
            legacyPrefs
                .edit()
                .putString("key_server_url", "http://legacy.iptv:8080")
                .putString("key_stream_server_url", "http://legacy.iptv:8080")
                .putString("key_username", "legacyUser")
                .putString("key_password", "legacyPass")
                .putBoolean("key_is_logged_in", true)
                .putString("key_allowed_output_formats", "ts,m3u8")
                .putString("key_preferred_audio_lang", "fa")
                .putBoolean("key_subtitles_disabled", true)
                .commit()

            val manager = SessionManager(context)
            manager.ensureLoaded()
            manager.awaitPendingWrites()

            assertTrue(manager.isLoggedIn)
            assertEquals("http://legacy.iptv:8080", manager.serverUrl)
            assertEquals("legacyUser", manager.username)
            assertEquals("legacyPass", manager.password)
            assertEquals(listOf("ts", "m3u8"), manager.getAllowedOutputFormats())
            assertEquals("fa", manager.preferredAudioLanguage)
            assertTrue(manager.subtitlesDisabled)

            assertTrue("Legacy prefs must be wiped after migration", legacyPrefs.all.isEmpty())

            val dsFile = File(File(context.filesDir, "datastore"), SessionManager.DATASTORE_FILE_NAME)
            assertTrue(dsFile.exists())
            assertFalse(dsFile.readBytes().toString(Charsets.UTF_8).contains("legacyPass"))
        }

    @Test
    fun generalSecurityException_onDecrypt_recoversCleanlyWithoutCrashingAndWipesCorruptStore() =
        runTest {
            val writer = SessionManager(context)
            writer.saveSession(
                url = "http://iptv.local:8080",
                user = "alice",
                pass = "pass123",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            writer.awaitPendingWrites()

            val failingAead =
                object : Aead {
                    override fun encrypt(
                        plaintext: ByteArray,
                        associatedData: ByteArray?,
                    ): ByteArray = throw GeneralSecurityException("Simulated Keystore failure")

                    override fun decrypt(
                        ciphertext: ByteArray,
                        associatedData: ByteArray?,
                    ): ByteArray = throw GeneralSecurityException("Simulated Keystore key invalidation")
                }

            val brokenReader = SessionManager(context, aeadFactory = { failingAead })
            brokenReader.reloadFromDiskForTests()

            assertFalse("Corrupted session must recover to logged-out state", brokenReader.isLoggedIn)
            assertEquals("", brokenReader.username)
            assertEquals("", brokenReader.password)
            assertEquals("", brokenReader.serverUrl)

            // Subsequent normal SessionManager must be able to save a new session cleanly
            val recoveredWriter = SessionManager(context)
            recoveredWriter.saveSession(
                url = "http://iptv2.local:8080",
                user = "bob",
                pass = "newpass",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            recoveredWriter.awaitPendingWrites()

            val verifier = SessionManager(context)
            verifier.reloadFromDiskForTests()
            assertTrue(verifier.isLoggedIn)
            assertEquals("bob", verifier.username)
            assertEquals("http://iptv2.local:8080", verifier.serverUrl)
        }

    @Test
    fun corruptDataStoreFile_recoversCleanlyViaCorruptionHandler() =
        runTest {
            val dsDir = File(context.filesDir, "datastore").apply { mkdirs() }
            val dsFile = File(dsDir, SessionManager.DATASTORE_FILE_NAME)
            dsFile.writeBytes(byteArrayOf(0x01, 0x02, 0x7F, -1, 0x42, 0x00, -55))

            val manager = SessionManager(context)
            manager.ensureLoaded()

            assertFalse(manager.isLoggedIn)
            assertEquals("", manager.username)

            manager.saveSession(
                url = "http://recovered.iptv:8080",
                user = "carol",
                pass = "pass",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            manager.awaitPendingWrites()
            assertTrue(manager.isLoggedIn)
            assertEquals("carol", manager.username)
        }

    @Test
    fun rapidSaveClearSave_persistsFinalSessionAndPreservesHttpsUrls() =
        runTest {
            val manager = SessionManager(context)
            manager.saveSession(
                url = "http://first.iptv:8080",
                user = "u1",
                pass = "p1",
                response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
            )
            manager.clearSession()
            manager.saveSession(
                url = "https://secure.iptv:8443/portal/",
                user = "u2",
                pass = "p2",
                response =
                    LoginResponse(
                        userInfo =
                            UserInfo(
                                username = "u2",
                                password = "p2",
                                auth = 1,
                                status = "Active",
                                allowedOutputFormats = listOf("m3u8"),
                            ),
                    ),
            )
            manager.awaitPendingWrites()

            val reloaded = SessionManager(context)
            reloaded.reloadFromDiskForTests()
            assertTrue(reloaded.isLoggedIn)
            assertEquals("https://secure.iptv:8443/portal", reloaded.serverUrl)
            assertEquals("https://secure.iptv:8443/portal", reloaded.streamServerUrl)
            assertEquals("u2", reloaded.username)
            assertEquals("p2", reloaded.password)
            assertEquals(
                "https://secure.iptv:8443/portal/live/u2/p2/9.m3u8",
                reloaded.buildLiveStreamUrl(9),
            )
        }

    @Test
    fun corruptBase64OrNonObjectCiphertext_recoversCleanlyToLoggedOut() =
        runTest {
            // 1. Corrupt Base64 triggers IllegalArgumentException in Base64.decode -> clean recovery
            val writer = SessionManager(context)
            writer.writeRawCiphertextForTests("!!!not-valid-base64!!!")
            val base64Reader = SessionManager(context)
            base64Reader.reloadFromDiskForTests()
            assertFalse(base64Reader.isLoggedIn)
            assertEquals("", base64Reader.username)

            // 2. Non-JSON / primitive JSON decrypted payload -> JsonSyntaxException / safe recovery
            for (payload in listOf("not-json", "123")) {
                val fixedPayloadAead =
                    object : Aead {
                        override fun encrypt(
                            plaintext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray = payload.toByteArray(Charsets.UTF_8)

                        override fun decrypt(
                            ciphertext: ByteArray,
                            associatedData: ByteArray?,
                        ): ByteArray = ciphertext
                    }
                val customWriter = SessionManager(context, aeadFactory = { fixedPayloadAead })
                customWriter.saveSession(
                    url = "http://iptv.local:8080",
                    user = "alice",
                    pass = "pass",
                    response = LoginResponse(userInfo = UserInfo(auth = 1, status = "Active")),
                )
                customWriter.awaitPendingWrites()

                val customReader = SessionManager(context, aeadFactory = { fixedPayloadAead })
                customReader.reloadFromDiskForTests()
                assertFalse("Expected logged-out recovery for payload '$payload'", customReader.isLoggedIn)
                assertEquals("", customReader.username)
                assertEquals("", customReader.serverUrl)
            }
        }
}
