package com.player.iptv.data.model

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.player.iptv.data.api.BackdropPathTypeAdapter
import com.player.iptv.data.api.EpisodesMapTypeAdapter
import com.player.iptv.data.api.SeasonsListTypeAdapter

data class SeriesInfoResponse(
    @SerializedName("seasons")
    @JsonAdapter(SeasonsListTypeAdapter::class)
    val seasons: List<SeasonModel>? = null,
    @SerializedName("info")
    val info: SeriesDetailInfo? = null,
    @SerializedName("episodes")
    @JsonAdapter(EpisodesMapTypeAdapter::class)
    val episodes: Map<String, List<EpisodeModel>>? = null,
)

data class SeasonModel(
    @SerializedName("id")
    val id: Int? = null,
    @SerializedName("name")
    val name: String? = null,
    @SerializedName("season_number")
    val seasonNumber: Int = 1,
    @SerializedName("episode_count")
    val episodeCount: Int = 0,
    @SerializedName("air_date")
    val airDate: String? = null,
    @SerializedName("overview")
    val overview: String? = null,
    @SerializedName("cover")
    val cover: String? = null,
    @SerializedName("cover_big")
    val coverBig: String? = null,
    @SerializedName("vote_average")
    val voteAverage: Double? = null,
)

data class SeriesDetailInfo(
    @SerializedName("name")
    val name: String? = null,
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
    @SerializedName("rating")
    val rating: String? = null,
    @SerializedName("rating_5based")
    val rating5Based: Double? = null,
    @SerializedName("backdrop_path")
    @JsonAdapter(BackdropPathTypeAdapter::class)
    val backdropPath: List<String>? = null,
    @SerializedName("youtube_trailer")
    val youtubeTrailer: String? = null,
    @SerializedName("episode_run_time")
    val episodeRunTime: String? = null,
)

data class EpisodeModel(
    @SerializedName("id")
    val id: String? = null,
    @SerializedName("episode_num")
    val episodeNum: Int = 1,
    @SerializedName("title")
    val title: String? = null,
    @SerializedName("container_extension")
    val containerExtension: String? = "mp4",
    @SerializedName("season")
    val season: Int = 1,
    @SerializedName("info")
    val info: EpisodeInfo? = null,
)

data class EpisodeInfo(
    @SerializedName("releasedate")
    val releaseDate: String? = null,
    @SerializedName("plot")
    val plot: String? = null,
    @SerializedName("duration_secs")
    val durationSecs: Long? = null,
    @SerializedName("duration")
    val duration: String? = null,
    @SerializedName("movie_image")
    val movieImage: String? = null,
    @SerializedName("rating")
    val rating: String? = null,
)
