package com.player.iptv.data.model

import com.google.gson.annotations.SerializedName

data class CatchUpEpgResponse(
    @SerializedName("epg_listings")
    val epgListings: List<EpgListing>? = null,
)

data class EpgListing(
    @SerializedName("id")
    val id: String? = null,
    @SerializedName("epg_id")
    val epgId: String? = null,
    @SerializedName("title")
    val title: String? = null,
    @SerializedName("lang")
    val lang: String? = null,
    @SerializedName("start")
    val start: String? = null,
    @SerializedName("end")
    val end: String? = null,
    @SerializedName("description")
    val description: String? = null,
    @SerializedName("channel_id")
    val channelId: String? = null,
    @SerializedName("start_timestamp")
    val startTimestamp: Long = 0,
    @SerializedName("stop_timestamp")
    val stopTimestamp: Long = 0,
)
