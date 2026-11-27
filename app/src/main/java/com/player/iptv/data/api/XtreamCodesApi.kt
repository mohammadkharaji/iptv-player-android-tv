package com.player.iptv.data.api

import com.google.gson.JsonElement
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query

interface XtreamCodesApi {

    /**
     * Authenticate user and retrieve account info & server settings.
     * URL: player_api.php?username={user}&password={pass}
     */
    @GET("player_api.php")
    suspend fun authenticate(
        @Query("username") username: String,
        @Query("password") password: String
    ): Response<JsonElement>

    /**
     * Get Live TV Categories.
     * URL: player_api.php?username={user}&password={pass}&action=get_live_categories
     */
    @GET("player_api.php?action=get_live_categories")
    suspend fun getLiveCategories(
        @Query("username") username: String,
        @Query("password") password: String
    ): Response<JsonElement>

    /**
     * Get Live Streams (Channels), optionally filtered by category.
     * URL: player_api.php?username={user}&password={pass}&action=get_live_streams
     */
    @GET("player_api.php?action=get_live_streams")
    suspend fun getLiveStreams(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("category_id") categoryId: String? = null
    ): Response<JsonElement>

    /**
     * Get VOD (Movies) Categories.
     */
    @GET("player_api.php?action=get_vod_categories")
    suspend fun getVodCategories(
        @Query("username") username: String,
        @Query("password") password: String
    ): Response<JsonElement>

    /**
     * Get VOD Streams (Movies list), optionally filtered by category.
     */
    @GET("player_api.php?action=get_vod_streams")
    suspend fun getVodStreams(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("category_id") categoryId: String? = null
    ): Response<JsonElement>

    /**
     * Get VOD Movie details & metadata.
     */
    @GET("player_api.php?action=get_vod_info")
    suspend fun getVodInfo(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("vod_id") vodId: Int
    ): Response<JsonElement>

    /**
     * Get TV Series Categories.
     */
    @GET("player_api.php?action=get_series_categories")
    suspend fun getSeriesCategories(
        @Query("username") username: String,
        @Query("password") password: String
    ): Response<JsonElement>

    /**
     * Get TV Series list.
     */
    @GET("player_api.php?action=get_series")
    suspend fun getSeries(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("category_id") categoryId: String? = null
    ): Response<JsonElement>

    /**
     * Get Series details (seasons & episodes).
     */
    @GET("player_api.php?action=get_series_info")
    suspend fun getSeriesInfo(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("series_id") seriesId: Int
    ): Response<JsonElement>

    /**
     * Get EPG short table for a channel.
     */
    @GET("player_api.php?action=get_simple_data_table")
    suspend fun getShortEpg(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("stream_id") streamId: Int
    ): Response<JsonElement>

    /**
     * Download M3U / M3U_PLUS playlist.
     * URL: get.php?username={user}&password={pass}&type=m3u_plus&output=ts
     */
    @GET("get.php")
    suspend fun downloadM3uPlaylist(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("type") type: String = "m3u_plus",
        @Query("output") output: String = "ts"
    ): Response<ResponseBody>
}
