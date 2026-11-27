package com.player.iptv.core.constants

object AppConstants {
    // Xtream Codes API Endpoints & Actions
    const val ENDPOINT_PLAYER_API = "player_api.php"
    const val ENDPOINT_GET_M3U = "get.php"

    const val ACTION_GET_LIVE_CATEGORIES = "get_live_categories"
    const val ACTION_GET_LIVE_STREAMS = "get_live_streams"
    const val ACTION_GET_VOD_CATEGORIES = "get_vod_categories"
    const val ACTION_GET_VOD_STREAMS = "get_vod_streams"
    const val ACTION_GET_VOD_INFO = "get_vod_info"
    const val ACTION_GET_SERIES_CATEGORIES = "get_series_categories"
    const val ACTION_GET_SERIES = "get_series"
    const val ACTION_GET_SERIES_INFO = "get_series_info"
    const val ACTION_GET_SIMPLE_DATA_TABLE = "get_simple_data_table"

    // Stream Types
    const val TYPE_LIVE = "live"
    const val TYPE_MOVIE = "movie"
    const val TYPE_SERIES = "series"

    // Stream Formats
    const val FORMAT_TS = "ts"
    const val FORMAT_M3U8 = "m3u8"
    const val FORMAT_MP4 = "mp4"
    const val FORMAT_MKV = "mkv"

    // Preferences Keys
    const val PREF_SERVER_URL = "pref_server_url"
    const val PREF_USERNAME = "pref_username"
    const val PREF_PASSWORD = "pref_password"
    const val PREF_AUTH_STATUS = "pref_auth_status"
    const val PREF_AUTO_PLAY = "pref_auto_play"
    const val PREF_LAST_STREAM_ID = "pref_last_stream_id"
}
