package com.player.iptv.data.model

import com.google.gson.annotations.SerializedName

data class VodModel(
    @SerializedName("num")
    val num: Int = 0,
    @SerializedName("name")
    val name: String? = null,
    @SerializedName("stream_type")
    val streamType: String? = "movie",
    @SerializedName("stream_id")
    val streamId: Int = 0,
    @SerializedName("stream_icon")
    val streamIcon: String? = null,
    @SerializedName("rating")
    val rating: String? = null,
    @SerializedName("rating_5based")
    val rating5Based: Double = 0.0,
    @SerializedName("added")
    val added: String? = null,
    @SerializedName("category_id")
    val categoryId: String? = null,
    @SerializedName("container_extension")
    val containerExtension: String? = "mp4",
)
