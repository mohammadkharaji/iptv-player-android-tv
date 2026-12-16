package com.player.iptv.data.api

import com.player.iptv.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object ApiClient {

    private var currentBaseUrl: String = "http://localhost/"
    private var retrofit: Retrofit? = null
    private var apiService: XtreamCodesApi? = null

    private val credentialRegex = Regex("(?i)(password|username)=[^&\\s]+")

    private val okHttpClient: OkHttpClient by lazy {
        val logging = HttpLoggingInterceptor(HttpLoggingInterceptor.Logger { message ->
            val sanitized = message.replace(credentialRegex, "$1=***")
            HttpLoggingInterceptor.Logger.DEFAULT.log(sanitized)
        }).apply {
            level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.HEADERS else HttpLoggingInterceptor.Level.NONE
        }
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(logging)
            .retryOnConnectionFailure(true)
            .build()
    }

    @Synchronized
    fun getApiService(baseUrl: String): XtreamCodesApi {
        val trimmed = baseUrl.trim()
        val urlWithScheme = if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            "http://$trimmed"
        } else {
            trimmed
        }
        val formattedUrl = if (urlWithScheme.endsWith("/")) urlWithScheme else "$urlWithScheme/"
        if (retrofit == null || currentBaseUrl != formattedUrl) {
            currentBaseUrl = formattedUrl
            retrofit = Retrofit.Builder()
                .baseUrl(currentBaseUrl)
                .client(okHttpClient)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
            apiService = retrofit!!.create(XtreamCodesApi::class.java)
        }
        return apiService!!
    }

    fun getClient(): OkHttpClient = okHttpClient
}
