package com.player.iptv.data.model

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.player.iptv.data.api.BackdropPathTypeAdapter

data class VodInfoResponse(
    @SerializedName("info")
    val info: VodDetailInfo? = null,
    @SerializedName("movie_data")
    val movieData: VodMovieData? = null,
)

data class VodDetailInfo(
    @SerializedName("name")
    val name: String? = null,
    @SerializedName("o_name")
    val originalName: String? = null,
    @SerializedName("cover_big")
    val coverBig: String? = null,
    @SerializedName("movie_image")
    val movieImage: String? = null,
    @SerializedName("releasedate")
    val releaseDate: String? = null,
    @SerializedName("episode_run_time")
    val episodeRunTime: String? = null,
    @SerializedName("duration")
    val duration: String? = null,
    @SerializedName("youtube_trailer")
    val youtubeTrailer: String? = null,
    @SerializedName("director")
    val director: String? = null,
    @SerializedName("actors")
    val actors: String? = null,
    @SerializedName("cast")
    val cast: String? = null,
    @SerializedName("description")
    val description: String? = null,
    @SerializedName("plot")
    val plot: String? = null,
    @SerializedName("genre")
    val genre: String? = null,
    @SerializedName("rating")
    val rating: String? = null,
    @SerializedName("backdrop_path")
    @JsonAdapter(BackdropPathTypeAdapter::class)
    val backdropPath: List<String>? = null,
)

data class VodMovieData(
    @SerializedName("stream_id")
    val streamId: Int? = null,
    @SerializedName("name")
    val name: String? = null,
    @SerializedName("added")
    val added: String? = null,
    @SerializedName("category_id")
    val categoryId: String? = null,
    @SerializedName("container_extension")
    val containerExtension: String? = null,
)
