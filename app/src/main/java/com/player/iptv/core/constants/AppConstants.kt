package com.player.iptv.core.constants

object AppConstants {
    // Stream Types
    const val TYPE_LIVE = "live"
    const val TYPE_MOVIE = "movie"
    const val TYPE_SERIES = "series"

    // Virtual Category IDs
    const val CATEGORY_ALL_CHANNELS = "all_channels"
    const val CATEGORY_FAVORITE_CHANNELS = "favorite_channels"
    const val CATEGORY_RECENT_VOD = "recent_vod"
    const val CATEGORY_ALL_VOD = "all_vod"
    const val CATEGORY_LAST_SEEN_VOD = "last_seen_vod"
    const val CATEGORY_FAV_VOD = "fav_vod"

    // Intent Extra Keys
    const val EXTRA_STREAM_ID = "extra_stream_id"
    const val EXTRA_STREAM_NAME = "extra_stream_name"
    const val EXTRA_STREAM_URL = "extra_stream_url"
    const val EXTRA_STREAM_TYPE = "extra_stream_type"
    const val EXTRA_CATEGORY_ID = "extra_category_id"
    const val EXTRA_START_FROM_ZERO = "extra_start_from_zero"
    const val EXTRA_SERIES_ID = "extra_series_id"
    const val EXTRA_EPISODE_QUEUE_IDS = "extra_episode_queue_ids"
    const val EXTRA_EPISODE_QUEUE_TITLES = "extra_episode_queue_titles"
    const val EXTRA_EPISODE_QUEUE_URLS = "extra_episode_queue_urls"
    const val EXTRA_EPISODE_QUEUE_EXTS = "extra_episode_queue_exts"
    const val EXTRA_EPISODE_QUEUE_INDEX = "extra_episode_queue_index"
    const val EXTRA_CONTENT_TYPE = "extra_content_type"
    const val EXTRA_STREAM_ICON = "extra_stream_icon"
    const val EXTRA_CONTAINER = "extra_container"
    const val EXTRA_FILTER_FAVORITES = "extra_filter_favorites"
    const val EXTRA_SHOW_EPG = "extra_show_epg"

    // Network & Cache Configuration
    const val CONNECT_TIMEOUT_SEC = 30L
    const val API_READ_TIMEOUT_SEC = 60L
    const val API_WRITE_TIMEOUT_SEC = 30L
    const val LIVE_READ_TIMEOUT_SEC = 15L
    const val POSTER_CONNECT_TIMEOUT_SEC = 8L
    const val POSTER_READ_TIMEOUT_SEC = 10L
    const val UPDATE_API_CONNECT_TIMEOUT_SEC = 15L
    const val UPDATE_API_READ_TIMEOUT_SEC = 30L
    const val UPDATE_DL_CONNECT_TIMEOUT_SEC = 20L
    const val UPDATE_DL_READ_TIMEOUT_SEC = 120L
    const val COIL_CONNECT_TIMEOUT_SEC = 15L
    const val COIL_READ_TIMEOUT_SEC = 20L
    const val COIL_CACHE_DIR = "image_cache"
    const val COIL_DISK_CACHE_MAX_BYTES = 64L * 1024L * 1024L
    const val COIL_MEMORY_CACHE_PERCENT = 0.18

    // UI / Player / Sync / Paging Constants
    const val OSD_HIDE_DELAY_MS = 5_000L
    const val HERO_ROTATE_INTERVAL_MS = 8_000L
    const val SEARCH_DEBOUNCE_MS = 300L
    const val EPG_DEBOUNCE_MS = 350L
    const val SEASON_FOCUS_DEBOUNCE_MS = 120L
    const val DEEP_LINK_SERIES_TIMEOUT_MS = 3_000L
    const val MAX_EPISODE_QUEUE_SIZE = 50
    const val VOD_PAGE_SIZE = 60
    const val VOD_PREFETCH_DISTANCE = 40
    const val SYNC_BATCH_SIZE = 500
    const val EPG_TTL_MS = 30L * 60L * 1000L

    // User Agents
    const val PLAYER_USER_AGENT = "IPTVSmartersPlayer/3.0.0 (Linux; Android TV)"
    const val UPDATER_USER_AGENT = "E&M-IPTV-Player-Pro"
}
