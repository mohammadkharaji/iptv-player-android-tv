package com.player.iptv.core.session

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Base64
import androidx.annotation.Keep
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import com.player.iptv.data.model.LoginResponse
import com.player.iptv.util.StreamUrlBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.ProviderException
import java.security.Security
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

@Keep
data class SessionSnapshot(
    @SerializedName("server_url") val serverUrl: String = "",
    @SerializedName("stream_server_url") val streamServerUrl: String = "",
    @SerializedName("username") val username: String = "",
    @SerializedName("password") val password: String = "",
    @SerializedName("is_logged_in") val isLoggedIn: Boolean = false,
    @SerializedName("expiration_date") val expirationDate: String = "",
    @SerializedName("max_connections") val maxConnections: String = "1",
    @SerializedName("active_connections") val activeConnections: String = "0",
    @SerializedName("device_mac") val deviceMac: String = "",
    @SerializedName("allowed_output_formats") val allowedOutputFormats: String = "",
    @SerializedName("preferred_audio_lang") val preferredAudioLanguage: String? = null,
    @SerializedName("preferred_subtitle_lang") val preferredSubtitleLanguage: String? = null,
    @SerializedName("subtitles_disabled") val subtitlesDisabled: Boolean = false,
)

class SessionManager
    @JvmOverloads
    constructor(
        context: Context,
        private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        private val aeadFactory: (() -> Aead)? = null,
    ) {
        private class SessionStore(
            val dataStore: DataStore<Preferences>,
        ) {
            val stateLock = Any()
            val aeadLock = Any()
            val migrationMutex = Mutex()
            val writeMutex = Mutex()
            val queueLock = Any()
            var tailWriteJob: Job? = null
            val pendingWrites: MutableSet<Job> = ConcurrentHashMap.newKeySet()
            val lastWriteError = AtomicReference<Throwable?>(null)

            @Volatile
            var snapshot: SessionSnapshot = SessionSnapshot()

            @Volatile
            var isLoaded: Boolean = false

            @Volatile
            var hasPendingPreLoadMutation: Boolean = false

            @Volatile
            var defaultAead: Aead? = null
        }

        private val appContext: Context = context.applicationContext
        private val legacyPrefs: SharedPreferences =
            appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        private val store: SessionStore = storeFor(appContext, ioDispatcher)
        private val gson = Gson()

        private val writeExceptionHandler =
            CoroutineExceptionHandler { _, throwable ->
                if (throwable !is CancellationException) {
                    store.lastWriteError.compareAndSet(null, throwable)
                }
            }
        private val writeScope = CoroutineScope(SupervisorJob() + ioDispatcher + writeExceptionHandler)

        private fun currentSnapshot(): SessionSnapshot {
            ensureLoadedBlockingIfNeeded()
            return synchronized(store.stateLock) { store.snapshot }
        }

        private fun ensureLoadedBlockingIfNeeded() {
            if (store.isLoaded) return
            runBlocking(ioDispatcher) {
                ensureLoaded()
            }
        }

        suspend fun ensureLoaded() {
            if (store.isLoaded) return
            withContext(ioDispatcher) {
                store.migrationMutex.withLock {
                    loadFromStoreLocked(resetBeforeLoad = false)
                }
            }
        }

        internal suspend fun reloadFromDiskForTests() {
            withContext(ioDispatcher) {
                store.migrationMutex.withLock {
                    loadFromStoreLocked(resetBeforeLoad = true)
                }
            }
        }

        internal suspend fun writeRawCiphertextForTests(encodedCiphertext: String) {
            withContext(ioDispatcher) {
                store.writeMutex.withLock {
                    store.dataStore.edit { prefs ->
                        prefs[KEY_SESSION_CIPHERTEXT] = encodedCiphertext
                    }
                }
            }
        }

        private suspend fun loadFromStoreLocked(resetBeforeLoad: Boolean) {
            if (!resetBeforeLoad && store.isLoaded) return
            if (resetBeforeLoad) {
                synchronized(store.stateLock) {
                    store.snapshot = SessionSnapshot()
                    store.hasPendingPreLoadMutation = false
                    store.isLoaded = false
                }
            }

            val prefs =
                try {
                    store.dataStore.data.first()
                } catch (_: CorruptionException) {
                    runCatching { store.dataStore.edit { it.clear() } }
                    emptyPreferences()
                } catch (_: IOException) {
                    emptyPreferences()
                }

            val encodedCiphertext = prefs[KEY_SESSION_CIPHERTEXT]
            if (!encodedCiphertext.isNullOrBlank()) {
                try {
                    val ciphertext = Base64.decode(encodedCiphertext, Base64.DEFAULT)
                    val aead = resolveAead()
                    val plaintext = aead.decrypt(ciphertext, ASSOCIATED_DATA)
                    val decoded =
                        gson.fromJson(
                            String(plaintext, Charsets.UTF_8),
                            SessionSnapshot::class.java,
                        ) ?: SessionSnapshot()
                    synchronized(store.stateLock) {
                        if (!store.hasPendingPreLoadMutation) {
                            store.snapshot = decoded
                        }
                    }
                } catch (_: GeneralSecurityException) {
                    recoverFromCryptoFailure(clearKeyset = aeadFactory == null)
                } catch (_: ProviderException) {
                    // AndroidKeyStore transient provider failure: do NOT wipe valid keyset/data
                    synchronized(store.stateLock) {
                        if (!store.hasPendingPreLoadMutation) {
                            store.snapshot = SessionSnapshot()
                        }
                    }
                } catch (_: IllegalArgumentException) {
                    recoverFromCryptoFailure(clearKeyset = false)
                } catch (_: JsonSyntaxException) {
                    recoverFromCryptoFailure(clearKeyset = false)
                } catch (_: IOException) {
                    // Transient I/O failure: do NOT wipe stored credentials
                    synchronized(store.stateLock) {
                        if (!store.hasPendingPreLoadMutation) {
                            store.snapshot = SessionSnapshot()
                        }
                    }
                }
            } else if (legacyPrefs.all.isNotEmpty()) {
                val migrated = readLegacySnapshot(legacyPrefs)
                var shouldWrite = false
                synchronized(store.stateLock) {
                    if (!store.hasPendingPreLoadMutation) {
                        store.snapshot = migrated
                        shouldWrite = true
                    }
                }
                if (shouldWrite) {
                    var migratedOk = false
                    try {
                        store.writeMutex.withLock {
                            writeEncryptedSnapshotInternal(migrated)
                            migratedOk = true
                        }
                    } catch (_: GeneralSecurityException) {
                        recoverFromCryptoFailure(clearKeyset = aeadFactory == null)
                    } catch (_: ProviderException) {
                        // Keep legacy prefs intact so next cold start can retry migration
                    } catch (_: IOException) {
                        // Keep legacy prefs intact so next cold start can retry migration
                    }
                    if (migratedOk) {
                        legacyPrefs.edit().clear().commit()
                    }
                }
            }

            store.isLoaded = true
        }

        private suspend fun recoverFromCryptoFailure(clearKeyset: Boolean) {
            val shouldClear =
                synchronized(store.stateLock) {
                    !store.hasPendingPreLoadMutation
                }
            if (!shouldClear) return
            runCatching {
                store.writeMutex.withLock {
                    store.dataStore.edit { it.clear() }
                }
            }
            if (clearKeyset) {
                synchronized(store.aeadLock) {
                    store.defaultAead = null
                }
                resetAndroidKeysetStorage(appContext)
            }
            synchronized(store.stateLock) {
                if (!store.hasPendingPreLoadMutation) {
                    store.snapshot = SessionSnapshot()
                }
            }
        }

        private fun resolveAead(): Aead {
            aeadFactory?.let { return it.invoke() }
            synchronized(store.aeadLock) {
                store.defaultAead?.let { return it }
                val created = buildDefaultAead(appContext)
                store.defaultAead = created
                return created
            }
        }

        private suspend fun writeEncryptedSnapshotInternal(snapshot: SessionSnapshot) {
            val jsonBytes = gson.toJson(snapshot).toByteArray(Charsets.UTF_8)
            val aead = resolveAead()
            val ciphertext = aead.encrypt(jsonBytes, ASSOCIATED_DATA)
            val encoded = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
            store.dataStore.edit { prefs ->
                prefs[KEY_SESSION_CIPHERTEXT] = encoded
            }
        }

        private fun enqueueMutation(
            clearLegacy: Boolean = false,
            clearDataStore: Boolean = false,
            transform: (SessionSnapshot) -> SessionSnapshot,
        ) {
            synchronized(store.queueLock) {
                val updatedSnapshot =
                    synchronized(store.stateLock) {
                        val next = transform(store.snapshot)
                        store.snapshot = next
                        store.hasPendingPreLoadMutation = true
                        store.isLoaded = true
                        next
                    }
                val prev = store.tailWriteJob
                lateinit var job: Job
                job =
                    writeScope.launch(start = CoroutineStart.LAZY) {
                        try {
                            try {
                                prev?.join()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                // Ignore prior write failure so subsequent session updates still persist
                            }
                            store.writeMutex.withLock {
                                if (clearLegacy) {
                                    legacyPrefs.edit().clear().commit()
                                }
                                if (clearDataStore) {
                                    store.dataStore.edit { it.clear() }
                                } else {
                                    writeEncryptedSnapshotInternal(updatedSnapshot)
                                }
                            }
                        } finally {
                            store.pendingWrites.remove(job)
                            synchronized(store.queueLock) {
                                if (store.tailWriteJob === job) {
                                    store.tailWriteJob = null
                                }
                            }
                        }
                    }
                store.tailWriteJob = job
                store.pendingWrites.add(job)
                job.start()
            }
        }

        suspend fun awaitPendingWrites() {
            while (true) {
                val snapshot = store.pendingWrites.toList()
                val tail = synchronized(store.queueLock) { store.tailWriteJob }
                if (snapshot.isEmpty() && tail == null) break
                snapshot.forEach { it.join() }
                tail?.join()
            }
            store.lastWriteError.getAndSet(null)?.let { throw it }
        }

        var serverUrl: String
            get() = currentSnapshot().serverUrl
            set(value) {
                enqueueMutation { it.copy(serverUrl = value) }
            }

        var streamServerUrl: String
            get() {
                val snap = currentSnapshot()
                val s = snap.serverUrl.trim().trimEnd('/')
                if (s.isNotEmpty()) return s
                return snap.streamServerUrl
            }
            set(value) {
                enqueueMutation { it.copy(streamServerUrl = value) }
            }

        var username: String
            get() = currentSnapshot().username
            set(value) {
                enqueueMutation { it.copy(username = value) }
            }

        var password: String
            get() = currentSnapshot().password
            set(value) {
                enqueueMutation { it.copy(password = value) }
            }

        var isLoggedIn: Boolean
            get() = currentSnapshot().isLoggedIn
            set(value) {
                enqueueMutation { it.copy(isLoggedIn = value) }
            }

        var expirationDate: String
            get() = currentSnapshot().expirationDate
            set(value) {
                enqueueMutation { it.copy(expirationDate = value) }
            }

        var maxConnections: String
            get() = currentSnapshot().maxConnections
            set(value) {
                enqueueMutation { it.copy(maxConnections = value) }
            }

        var activeConnections: String
            get() = currentSnapshot().activeConnections
            set(value) {
                enqueueMutation { it.copy(activeConnections = value) }
            }

        var preferredAudioLanguage: String?
            get() = currentSnapshot().preferredAudioLanguage?.takeIf { it.isNotBlank() }
            set(value) {
                val normalized = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", ignoreCase = true) }
                enqueueMutation { it.copy(preferredAudioLanguage = normalized) }
            }

        var preferredSubtitleLanguage: String?
            get() = currentSnapshot().preferredSubtitleLanguage?.takeIf { it.isNotBlank() }
            set(value) {
                val normalized = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", ignoreCase = true) }
                enqueueMutation { it.copy(preferredSubtitleLanguage = normalized) }
            }

        var subtitlesDisabled: Boolean
            get() = currentSnapshot().subtitlesDisabled
            set(value) {
                enqueueMutation { it.copy(subtitlesDisabled = value) }
            }

        /**
         * Save user session from Xtream LoginResponse.
         */
        fun saveSession(
            url: String,
            user: String,
            pass: String,
            response: LoginResponse,
        ) {
            ensureLoadedBlockingIfNeeded()
            val userInfo = response.userInfo
            val rawCleanUrl = url.trim().trimEnd('/')
            val cleanUrl =
                if (rawCleanUrl.isNotEmpty() && !rawCleanUrl.contains("://")) {
                    "http://$rawCleanUrl"
                } else {
                    rawCleanUrl
                }
            val formatsRaw =
                userInfo
                    ?.allowedOutputFormats
                    ?.mapNotNull { it.trim().lowercase(Locale.US).takeIf(String::isNotEmpty) }
                    ?.distinct()
                    ?.joinToString(",")
                    ?: ""

            enqueueMutation(clearLegacy = true) { current ->
                current.copy(
                    serverUrl = cleanUrl,
                    streamServerUrl = cleanUrl,
                    username = user.trim(),
                    password = pass.trim(),
                    isLoggedIn = true,
                    expirationDate = userInfo?.expDate ?: "",
                    maxConnections = userInfo?.maxConnections ?: "1",
                    activeConnections = userInfo?.activeConnections ?: "0",
                    allowedOutputFormats = formatsRaw,
                )
            }
        }

        fun clearSession() {
            enqueueMutation(clearLegacy = true, clearDataStore = true) {
                SessionSnapshot()
            }
        }

        /**
         * Generate or retrieve a consistent MAC address for Android TV / STB compatibility.
         * Starts with standard MAG prefix "00:1A:79:" followed by deterministic 3 bytes from ANDROID_ID.
         */
        fun getDeviceMacAddress(context: Context): String {
            val cachedMac = currentSnapshot().deviceMac
            if (cachedMac.isNotEmpty()) {
                return cachedMac
            }

            val androidId =
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ANDROID_ID,
                ) ?: "ANDROID_TV_DEFAULT_ID"

            val hash = MessageDigest.getInstance("MD5").digest(androidId.toByteArray())
            val generatedMac =
                String.format(
                    Locale.US,
                    "00:1A:79:%02X:%02X:%02X",
                    hash[0],
                    hash[1],
                    hash[2],
                )

            enqueueMutation { it.copy(deviceMac = generatedMac) }
            return generatedMac
        }

        fun getAllowedOutputFormats(): List<String> {
            val raw = currentSnapshot().allowedOutputFormats
            return if (raw.isBlank()) emptyList() else raw.split(",").filter { it.isNotBlank() }
        }

        fun getPreferredLiveExtension(): String = resolvePreferredLiveExtension(getAllowedOutputFormats())

        /**
         * Constructs a stream URL for Live TV.
         * Format: {streamServerUrl}/live/{username}/{password}/{stream_id}.{extension}
         */
        fun buildLiveStreamUrl(
            streamId: Int,
            extension: String = getPreferredLiveExtension(),
        ): String {
            val snap = currentSnapshot()
            val effectiveStreamUrl =
                snap.serverUrl
                    .trim()
                    .trimEnd('/')
                    .ifEmpty { snap.streamServerUrl }
            return StreamUrlBuilder.buildLiveUrl(effectiveStreamUrl, snap.username, snap.password, streamId, extension)
        }

        /**
         * Constructs a stream URL for VOD (Movies).
         * Format: {streamServerUrl}/movie/{username}/{password}/{stream_id}.{extension}
         */
        fun buildVodStreamUrl(
            streamId: Int,
            extension: String = "mp4",
        ): String {
            val snap = currentSnapshot()
            val effectiveStreamUrl =
                snap.serverUrl
                    .trim()
                    .trimEnd('/')
                    .ifEmpty { snap.streamServerUrl }
            return StreamUrlBuilder.buildVodUrl(effectiveStreamUrl, snap.username, snap.password, streamId, extension)
        }

        /**
         * Constructs a stream URL for Series Episode.
         * Format: {streamServerUrl}/series/{username}/{password}/{stream_id}.{extension}
         */
        fun buildSeriesStreamUrl(
            streamId: Int,
            extension: String = "mp4",
        ): String {
            val snap = currentSnapshot()
            val effectiveStreamUrl =
                snap.serverUrl
                    .trim()
                    .trimEnd('/')
                    .ifEmpty { snap.streamServerUrl }
            return StreamUrlBuilder.buildSeriesUrl(effectiveStreamUrl, snap.username, snap.password, streamId, extension)
        }

        companion object {
            private const val LEGACY_PREFS_NAME = "iptv_session_prefs"
            private const val DATASTORE_DIR = "datastore"
            internal const val DATASTORE_FILE_NAME = "iptv_session_store.preferences_pb"
            private const val KEYSET_PREFS_NAME = "iptv_session_keyset_prefs"
            private const val KEYSET_NAME = "iptv_session_keyset"
            private const val MASTER_KEY_ALIAS = "iptv_session_master_key"
            private const val MASTER_KEY_URI = "android-keystore://$MASTER_KEY_ALIAS"
            private val ASSOCIATED_DATA = "com.player.iptv.session.v1".toByteArray(Charsets.UTF_8)
            private val KEY_SESSION_CIPHERTEXT = stringPreferencesKey("session_ciphertext_v1")

            private const val KEY_SERVER_URL = "key_server_url"
            private const val KEY_STREAM_SERVER_URL = "key_stream_server_url"
            private const val KEY_USERNAME = "key_username"
            private const val KEY_PASSWORD = "key_password"
            private const val KEY_IS_LOGGED_IN = "key_is_logged_in"
            private const val KEY_EXP_DATE = "key_exp_date"
            private const val KEY_MAX_CONNECTIONS = "key_max_connections"
            private const val KEY_ACTIVE_CONNECTIONS = "key_active_connections"
            private const val KEY_DEVICE_MAC = "key_device_mac"
            private const val KEY_ALLOWED_OUTPUT_FORMATS = "key_allowed_output_formats"
            private const val KEY_PREFERRED_AUDIO_LANG = "key_preferred_audio_lang"
            private const val KEY_PREFERRED_SUBTITLE_LANG = "key_preferred_subtitle_lang"
            private const val KEY_SUBTITLES_DISABLED = "key_subtitles_disabled"

            private val storesLock = Any()
            private val storesByPath = HashMap<String, SessionStore>()
            private val tinkLock = Any()

            @Volatile
            private var tinkRegistered = false

            private fun ensureTinkRegistered() {
                if (tinkRegistered) return
                synchronized(tinkLock) {
                    if (!tinkRegistered) {
                        AeadConfig.register()
                        tinkRegistered = true
                    }
                }
            }

            private fun targetFile(context: Context): File =
                File(File(context.applicationContext.filesDir, DATASTORE_DIR), DATASTORE_FILE_NAME)

            private fun storeFor(
                context: Context,
                ioDispatcher: CoroutineDispatcher,
            ): SessionStore {
                val file = targetFile(context)
                file.parentFile?.mkdirs()
                val canonicalPath = file.canonicalPath
                return synchronized(storesLock) {
                    storesByPath.getOrPut(canonicalPath) {
                        val dataStore =
                            PreferenceDataStoreFactory.create(
                                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                                scope = CoroutineScope(SupervisorJob() + ioDispatcher),
                                produceFile = { file },
                            )
                        SessionStore(dataStore)
                    }
                }
            }

            private fun buildDefaultAead(context: Context): Aead {
                ensureTinkRegistered()
                if (Security.getProvider("AndroidKeyStore") == null) {
                    return KeysetHandle
                        .generateNew(KeyTemplates.get("AES256_GCM"))
                        .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
                }
                return try {
                    createAndroidKeysetAead(context)
                } catch (_: GeneralSecurityException) {
                    resetAndroidKeysetStorage(context)
                    createAndroidKeysetAead(context)
                }
            }

            private fun createAndroidKeysetAead(context: Context): Aead {
                val keysetHandle =
                    AndroidKeysetManager
                        .Builder()
                        .withSharedPref(context, KEYSET_NAME, KEYSET_PREFS_NAME)
                        .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                        .withMasterKeyUri(MASTER_KEY_URI)
                        .build()
                        .keysetHandle
                return keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
            }

            private fun resetAndroidKeysetStorage(context: Context) {
                runCatching {
                    context
                        .getSharedPreferences(KEYSET_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit()
                }
                runCatching {
                    if (Security.getProvider("AndroidKeyStore") != null) {
                        val ks = KeyStore.getInstance("AndroidKeyStore")
                        ks.load(null)
                        if (ks.containsAlias(MASTER_KEY_ALIAS)) {
                            ks.deleteEntry(MASTER_KEY_ALIAS)
                        }
                    }
                }
            }

            private fun readLegacySnapshot(prefs: SharedPreferences): SessionSnapshot =
                SessionSnapshot(
                    serverUrl = prefs.getString(KEY_SERVER_URL, "") ?: "",
                    streamServerUrl = prefs.getString(KEY_STREAM_SERVER_URL, "") ?: "",
                    username = prefs.getString(KEY_USERNAME, "") ?: "",
                    password = prefs.getString(KEY_PASSWORD, "") ?: "",
                    isLoggedIn = prefs.getBoolean(KEY_IS_LOGGED_IN, false),
                    expirationDate = prefs.getString(KEY_EXP_DATE, "") ?: "",
                    maxConnections = prefs.getString(KEY_MAX_CONNECTIONS, "1") ?: "1",
                    activeConnections = prefs.getString(KEY_ACTIVE_CONNECTIONS, "0") ?: "0",
                    deviceMac = prefs.getString(KEY_DEVICE_MAC, "") ?: "",
                    allowedOutputFormats = prefs.getString(KEY_ALLOWED_OUTPUT_FORMATS, "") ?: "",
                    preferredAudioLanguage =
                        prefs
                            .getString(KEY_PREFERRED_AUDIO_LANG, null)
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() && !it.equals("und", ignoreCase = true) },
                    preferredSubtitleLanguage =
                        prefs
                            .getString(KEY_PREFERRED_SUBTITLE_LANG, null)
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() && !it.equals("und", ignoreCase = true) },
                    subtitlesDisabled = prefs.getBoolean(KEY_SUBTITLES_DISABLED, false),
                )

            internal fun clearStoreForTests(context: Context) {
                val canonicalPath = targetFile(context).canonicalPath
                synchronized(storesLock) {
                    storesByPath[canonicalPath]?.let { existing ->
                        synchronized(existing.stateLock) {
                            existing.snapshot = SessionSnapshot()
                            existing.hasPendingPreLoadMutation = false
                            existing.isLoaded = false
                        }
                        synchronized(existing.aeadLock) {
                            existing.defaultAead = null
                        }
                    }
                }
                context.applicationContext
                    .getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit()
                context.applicationContext
                    .getSharedPreferences(KEYSET_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit()
            }

            internal fun resolvePreferredLiveExtension(allowedFormats: List<String>?): String =
                StreamUrlBuilder.resolvePreferredLiveExtension(allowedFormats)
        }
    }
