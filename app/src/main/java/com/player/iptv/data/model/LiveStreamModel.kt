package com.player.iptv.data.model

import com.google.gson.annotations.SerializedName

data class LiveStreamModel(
    @SerializedName("num")
    val num: Int = 0,

    @SerializedName("name")
    val name: String,

    @SerializedName("stream_type")
    val streamType: String? = "live",

    @SerializedName("stream_id")
    val streamId: Int,

    @SerializedName("stream_icon")
    val streamIcon: String? = null,

    @SerializedName("epg_channel_id")
    val epgChannelId: String? = null,

    @SerializedName("added")
    val added: String? = null,

    @SerializedName("category_id")
    val categoryId: String,

    @SerializedName("custom_sid")
    val customSid: String? = null,

    @SerializedName("tv_archive")
    val tvArchive: Int = 0,

    @SerializedName("direct_source")
    val directSource: String? = null
)
