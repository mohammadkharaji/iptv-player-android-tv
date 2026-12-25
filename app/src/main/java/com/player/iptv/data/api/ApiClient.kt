package com.player.iptv.data.api

import android.content.Context
import com.player.iptv.BuildConfig
import com.player.iptv.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.Locale
import java.util.concurrent.TimeUnit

object ApiClient {
    private var currentBaseUrl: String = "http://localhost/"
    private var retrofit: Retrofit? = null
    private var apiService: XtreamCodesApi? = null

    private val credentialQueryRegex = Regex("(?i)(password|username)=[^&\\s]+")
    private val streamPathCredentialRegex =
        Regex("(?i)(/(?:live|movie|series)/)([^/\\s]+)/([^/\\s]+)(/[^\\s?]*)")
    private val nonHttpColonSchemeRegex = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d+(/|$))")

    @Volatile
    private var configuredApiClient: OkHttpClient? = null

    @Volatile
    private var configuredLiveClient: OkHttpClient? = null

    private val defaultOkHttpClient: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(createLoggingInterceptor())
            .retryOnConnectionFailure(true)
            .build()
    }

    private val defaultLiveClient: OkHttpClient by lazy {
        defaultOkHttpClient
            .newBuilder()
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun redactSensitiveUrl(message: String): String =
        message
            .replace(credentialQueryRegex, "$1=***")
            .replace(streamPathCredentialRegex, "$1***/***$4")

    fun createLoggingInterceptor(): HttpLoggingInterceptor =
        HttpLoggingInterceptor(
            HttpLoggingInterceptor.Logger { message ->
                HttpLoggingInterceptor.Logger.DEFAULT.log(redactSensitiveUrl(message))
            },
        ).apply {
            level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.HEADERS else HttpLoggingInterceptor.Level.NONE
        }

    @Synchronized
    fun configureClients(
        apiClient: OkHttpClient,
        liveClient: OkHttpClient,
    ) {
        configuredApiClient = apiClient
        configuredLiveClient = liveClient
        retrofit = null
        apiService = null
    }

    /**
     * Validates and normalizes IPTV server URLs.
     * Allows both http:// (default when scheme omitted) and https:// per IPTV cleartext requirements.
     */
    fun normalizeAndValidateBaseUrl(
        rawUrl: String,
        context: Context? = null,
    ): String {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) {
            context?.getString(R.string.api_error_empty_server_url)
                ?: "آدرس سرور نمی‌تواند خالی باشد"
        }

        val invalidSchemeMsg =
            context?.getString(R.string.api_error_invalid_scheme)
                ?: "پروتکل آدرس سرور باید http:// یا https:// باشد"

        val candidate =
            if (trimmed.contains("://")) {
                val scheme = trimmed.substringBefore("://").lowercase(Locale.US)
                if (scheme != "http" && scheme != "https") {
                    throw IllegalArgumentException(invalidSchemeMsg)
                }
                val rest = trimmed.substringAfter("://")
                "$scheme://$rest"
            } else {
                if (nonHttpColonSchemeRegex.containsMatchIn(trimmed)) {
                    throw IllegalArgumentException(invalidSchemeMsg)
                }
                "http://$trimmed"
            }

        val parsed =
            candidate.toHttpUrlOrNull()
                ?: throw IllegalArgumentException(
                    context?.getString(R.string.login_error_invalid_server) ?: "آدرس سرور نامعتبر است",
                )
        require(parsed.scheme == "http" || parsed.scheme == "https") { invalidSchemeMsg }
        require(parsed.host.isNotBlank()) {
            context?.getString(R.string.api_error_invalid_host)
                ?: "نام میزبان (Host) در آدرس سرور نامعتبر است"
        }

        val normalized =
            parsed
                .newBuilder()
                .query(null)
                .fragment(null)
                .build()
                .toString()
        return if (normalized.endsWith("/")) normalized else "$normalized/"
    }

    @Synchronized
    fun getApiService(baseUrl: String): XtreamCodesApi {
        val formattedUrl = normalizeAndValidateBaseUrl(baseUrl)
        val existing = apiService
        if (retrofit != null && existing != null && currentBaseUrl == formattedUrl) {
            return existing
        }
        val builtRetrofit =
            Retrofit
                .Builder()
                .baseUrl(formattedUrl)
                .client(getClient())
                .addConverterFactory(GsonConverterFactory.create(XtreamGson.gson))
                .build()
        val createdApi = builtRetrofit.create(XtreamCodesApi::class.java)
        currentBaseUrl = formattedUrl
        retrofit = builtRetrofit
        apiService = createdApi
        return createdApi
    }

    fun getClient(): OkHttpClient = configuredApiClient ?: defaultOkHttpClient

    fun getLiveStreamClient(): OkHttpClient = configuredLiveClient ?: defaultLiveClient
}
