package com.player.iptv.core.session

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import com.player.iptv.data.model.LoginResponse
import java.security.MessageDigest
import java.util.Locale

class SessionManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("iptv_session_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value).apply()

    var streamServerUrl: String
        get() {
            val s = serverUrl.trim().trimEnd('/')
            if (s.isNotEmpty()) return s
            return prefs.getString(KEY_STREAM_SERVER_URL, "") ?: ""
        }
        set(value) = prefs.edit().putString(KEY_STREAM_SERVER_URL, value).apply()

    var username: String
        get() = prefs.getString(KEY_USERNAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_USERNAME, value).apply()

    var password: String
        get() = prefs.getString(KEY_PASSWORD, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PASSWORD, value).apply()

    var isLoggedIn: Boolean
        get() = prefs.getBoolean(KEY_IS_LOGGED_IN, false)
        set(value) = prefs.edit().putBoolean(KEY_IS_LOGGED_IN, value).apply()

    var expirationDate: String
        get() = prefs.getString(KEY_EXP_DATE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_EXP_DATE, value).apply()

    var maxConnections: String
        get() = prefs.getString(KEY_MAX_CONNECTIONS, "1") ?: "1"
        set(value) = prefs.edit().putString(KEY_MAX_CONNECTIONS, value).apply()

    var activeConnections: String
        get() = prefs.getString(KEY_ACTIVE_CONNECTIONS, "0") ?: "0"
        set(value) = prefs.edit().putString(KEY_ACTIVE_CONNECTIONS, value).apply()

    /**
     * Save user session from Xtream LoginResponse.
     */
    fun saveSession(url: String, user: String, pass: String, response: LoginResponse) {
        val userInfo = response.userInfo
        val cleanUrl = url.trim().trimEnd('/')

        prefs.edit()
            .putString(KEY_SERVER_URL, cleanUrl)
            .putString(KEY_STREAM_SERVER_URL, cleanUrl)
            .putString(KEY_USERNAME, user.trim())
            .putString(KEY_PASSWORD, pass.trim())
            .putBoolean(KEY_IS_LOGGED_IN, true)
            .putString(KEY_EXP_DATE, userInfo?.expDate ?: "")
            .putString(KEY_MAX_CONNECTIONS, userInfo?.maxConnections ?: "1")
            .putString(KEY_ACTIVE_CONNECTIONS, userInfo?.activeConnections ?: "0")
            .apply()
    }

    fun clearSession() {
        prefs.edit().clear().apply()
    }

    /**
     * Generate or retrieve a consistent MAC address for Android TV / STB compatibility.
     * Starts with standard MAG prefix "00:1A:79:" followed by deterministic 3 bytes from ANDROID_ID.
     */
    fun getDeviceMacAddress(context: Context): String {
        val cachedMac = prefs.getString(KEY_DEVICE_MAC, null)
        if (!cachedMac.isNullOrEmpty()) {
            return cachedMac
        }

        val androidId = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ANDROID_ID
        ) ?: "ANDROID_TV_DEFAULT_ID"

        val hash = MessageDigest.getInstance("MD5").digest(androidId.toByteArray())
        val generatedMac = String.format(
            Locale.US,
            "00:1A:79:%02X:%02X:%02X",
            hash[0], hash[1], hash[2]
        )

        prefs.edit().putString(KEY_DEVICE_MAC, generatedMac).apply()
        return generatedMac
    }

    /**
     * Constructs a stream URL for Live TV.
     * Format: {streamServerUrl}/live/{username}/{password}/{stream_id}.ts
     */
    fun buildLiveStreamUrl(streamId: Int, extension: String = "ts"): String {
        val base = if (streamServerUrl.endsWith("/")) streamServerUrl else "$streamServerUrl/"
        return "${base}live/$username/$password/$streamId.$extension"
    }

    /**
     * Constructs a stream URL for VOD (Movies).
     * Format: {streamServerUrl}/movie/{username}/{password}/{stream_id}.{extension}
     */
    fun buildVodStreamUrl(streamId: Int, extension: String = "mp4"): String {
        val base = if (streamServerUrl.endsWith("/")) streamServerUrl else "$streamServerUrl/"
        return "${base}movie/$username/$password/$streamId.$extension"
    }

    /**
     * Constructs a stream URL for Series Episode.
     * Format: {streamServerUrl}/series/{username}/{password}/{stream_id}.{extension}
     */
    fun buildSeriesStreamUrl(streamId: Int, extension: String = "mp4"): String {
        val base = if (streamServerUrl.endsWith("/")) streamServerUrl else "$streamServerUrl/"
        return "${base}series/$username/$password/$streamId.$extension"
    }

    companion object {
        private const val KEY_SERVER_URL = "key_server_url"
        private const val KEY_STREAM_SERVER_URL = "key_stream_server_url"
        private const val KEY_USERNAME = "key_username"
        private const val KEY_PASSWORD = "key_password"
        private const val KEY_IS_LOGGED_IN = "key_is_logged_in"
        private const val KEY_EXP_DATE = "key_exp_date"
        private const val KEY_MAX_CONNECTIONS = "key_max_connections"
        private const val KEY_ACTIVE_CONNECTIONS = "key_active_connections"
        private const val KEY_DEVICE_MAC = "key_device_mac"
    }
}
