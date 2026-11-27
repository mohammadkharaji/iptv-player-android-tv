package com.player.iptv.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer

data class MediaTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val trackGroup: TrackGroup,
    val format: Format,
    val name: String,
    val language: String,
    val isSelected: Boolean
)

object TrackHelper {

    /**
     * Get available audio tracks.
     */
    fun getAudioTracks(player: ExoPlayer): List<MediaTrackInfo> {
        return getTracksByType(player, C.TRACK_TYPE_AUDIO)
    }

    /**
     * Get available subtitle tracks.
     */
    fun getSubtitleTracks(player: ExoPlayer): List<MediaTrackInfo> {
        return getTracksByType(player, C.TRACK_TYPE_TEXT)
    }

    private fun getTracksByType(player: ExoPlayer, trackType: Int): List<MediaTrackInfo> {
        val trackList = mutableListOf<MediaTrackInfo>()
        val currentTracks = player.currentTracks

        for (groupIndex in 0 until currentTracks.groups.size) {
            val group = currentTracks.groups[groupIndex]
            if (group.type == trackType) {
                val mediaTrackGroup = group.mediaTrackGroup
                for (trackIndex in 0 until mediaTrackGroup.length) {
                    val format = mediaTrackGroup.getFormat(trackIndex)
                    val isSelected = group.isTrackSelected(trackIndex)
                    val lang = format.language ?: "und"
                    val label = format.label ?: if (trackType == C.TRACK_TYPE_AUDIO) {
                        "صدا ${trackList.size + 1} ($lang)"
                    } else {
                        "زیرنویس ${trackList.size + 1} ($lang)"
                    }

                    trackList.add(
                        MediaTrackInfo(
                            groupIndex = groupIndex,
                            trackIndex = trackIndex,
                            trackGroup = mediaTrackGroup,
                            format = format,
                            name = label,
                            language = lang,
                            isSelected = isSelected
                        )
                    )
                }
            }
        }
        return trackList
    }

    /**
     * Select a specific audio or subtitle track.
     */
    fun selectTrack(player: ExoPlayer, trackInfo: MediaTrackInfo) {
        val parameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(
                TrackSelectionOverride(trackInfo.trackGroup, trackInfo.trackIndex)
            )
            .build()
        player.trackSelectionParameters = parameters
    }

    /**
     * Disable subtitle tracks.
     */
    fun disableSubtitles(player: ExoPlayer) {
        val parameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        player.trackSelectionParameters = parameters
    }
}
