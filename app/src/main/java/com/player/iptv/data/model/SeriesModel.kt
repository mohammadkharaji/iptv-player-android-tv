package com.player.iptv.data.model

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.player.iptv.data.api.BackdropPathTypeAdapter

data class SeriesModel(
    @SerializedName("num")
    val num: Int = 0,
    @SerializedName("name")
    val name: String? = null,
    @SerializedName("series_id")
    val seriesId: Int = 0,
    @SerializedName("cover")
    val cover: String? = null,
    @SerializedName("plot")
    val plot: String? = null,
    @SerializedName("cast")
    val cast: String? = null,
    @SerializedName("director")
    val director: String? = null,
    @SerializedName("genre")
    val genre: String? = null,
    @SerializedName("releaseDate")
    val releaseDate: String? = null,
    @SerializedName("last_modified")
    val lastModified: String? = null,
    @SerializedName("rating")
    val rating: String? = null,
    @SerializedName("rating_5based")
    val rating5Based: Double = 0.0,
    @SerializedName("backdrop_path")
    @JsonAdapter(BackdropPathTypeAdapter::class)
    val backdropPath: List<String>? = null,
    @SerializedName("youtube_trailer")
    val youtubeTrailer: String? = null,
    @SerializedName("episode_run_time")
    val episodeRunTime: String? = null,
    @SerializedName("category_id")
    val categoryId: String? = null,
)
