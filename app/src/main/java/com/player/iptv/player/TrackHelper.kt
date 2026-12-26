package com.player.iptv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.player.iptv.R
import java.util.Locale

data class MediaTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val trackGroup: TrackGroup,
    val format: Format,
    val name: String,
    val language: String,
    val isSelected: Boolean,
)

@OptIn(UnstableApi::class)
object TrackHelper {
    /**
     * Get available audio tracks.
     */
    fun getAudioTracks(
        player: ExoPlayer,
        context: Context? = null,
    ): List<MediaTrackInfo> = getTracksByType(player, C.TRACK_TYPE_AUDIO, context)

    /**
     * Get available subtitle tracks.
     */
    fun getSubtitleTracks(
        player: ExoPlayer,
        context: Context? = null,
    ): List<MediaTrackInfo> = getTracksByType(player, C.TRACK_TYPE_TEXT, context)

    private fun getTracksByType(
        player: ExoPlayer,
        trackType: Int,
        context: Context? = null,
    ): List<MediaTrackInfo> =
        filterAndMapTracks(
            groups = player.currentTracks.groups,
            trackType = trackType,
            audioLabelProvider = { idx ->
                context?.getString(R.string.player_track_audio_fallback, idx) ?: "صدا $idx"
            },
            subtitleLabelProvider = { idx ->
                context?.getString(R.string.player_track_subtitle_fallback, idx) ?: "زیرنویس $idx"
            },
        )

    internal fun filterAndMapTracks(
        groups: List<Tracks.Group>,
        trackType: Int,
        audioLabelProvider: (Int) -> String = { idx -> "صدا $idx" },
        subtitleLabelProvider: (Int) -> String = { idx -> "زیرنویس $idx" },
    ): List<MediaTrackInfo> {
        val trackList = mutableListOf<MediaTrackInfo>()
        for (groupIndex in groups.indices) {
            val group = groups[groupIndex]
            if (group.type == trackType) {
                val mediaTrackGroup = group.mediaTrackGroup
                for (trackIndex in 0 until mediaTrackGroup.length) {
                    if (!group.isTrackSupported(trackIndex)) continue
                    val format = mediaTrackGroup.getFormat(trackIndex)
                    val isSelected = group.isTrackSelected(trackIndex)
                    val lang = format.language?.trim()?.takeIf { it.isNotEmpty() } ?: "und"
                    val nextNum = trackList.size + 1
                    val label =
                        format.label?.trim()?.takeIf { it.isNotEmpty() }
                            ?: if (trackType == C.TRACK_TYPE_AUDIO) {
                                audioLabelProvider(nextNum)
                            } else {
                                subtitleLabelProvider(nextNum)
                            }

                    trackList.add(
                        MediaTrackInfo(
                            groupIndex = groupIndex,
                            trackIndex = trackIndex,
                            trackGroup = mediaTrackGroup,
                            format = format,
                            name = label,
                            language = lang,
                            isSelected = isSelected,
                        ),
                    )
                }
            }
        }
        return trackList
    }

    internal fun formatDisplayLabel(track: MediaTrackInfo): String {
        val lang = track.language.trim()
        if (lang.isBlank() || lang.equals("und", ignoreCase = true)) {
            return track.name
        }
        val iso3 = runCatching { Locale.forLanguageTag(lang).isO3Language }.getOrNull().orEmpty()
        val hasLangTag =
            track.name.contains("($lang)", ignoreCase = true) ||
                track.name.equals(lang, ignoreCase = true) ||
                (iso3.isNotBlank() && (track.name.contains("($iso3)", ignoreCase = true) || track.name.equals(iso3, ignoreCase = true)))
        return if (hasLangTag) track.name else "${track.name} ($lang)"
    }

    internal fun findBestTrackForLanguage(
        tracks: List<MediaTrackInfo>,
        preferredLanguage: String?,
    ): MediaTrackInfo? {
        val pref = preferredLanguage?.trim()
        if (pref.isNullOrBlank() || pref.equals("und", ignoreCase = true)) return null

        val exactMatches = tracks.filter { it.language.equals(pref, ignoreCase = true) }
        if (exactMatches.isNotEmpty()) {
            return exactMatches.firstOrNull { it.isSelected } ?: exactMatches.first()
        }

        val prefLocale = Locale.forLanguageTag(pref)
        val normalizedPref =
            prefLocale.language
                .takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                ?: pref
        val prefIso3 = runCatching { prefLocale.isO3Language }.getOrNull().orEmpty()

        val fallbackMatches =
            tracks.filter { track ->
                val lang = track.language.trim()
                if (lang.isBlank() || lang.equals("und", ignoreCase = true)) {
                    return@filter false
                }
                val trackLocale = Locale.forLanguageTag(lang)
                val trackBase =
                    trackLocale.language
                        .takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                        ?: lang
                val trackIso3 = runCatching { trackLocale.isO3Language }.getOrNull().orEmpty()

                lang.equals(normalizedPref, ignoreCase = true) ||
                    trackBase.equals(normalizedPref, ignoreCase = true) ||
                    (trackIso3.isNotBlank() && trackIso3.equals(pref, ignoreCase = true)) ||
                    (
                        prefIso3.isNotBlank() &&
                            (
                                lang.equals(prefIso3, ignoreCase = true) ||
                                    trackIso3.equals(prefIso3, ignoreCase = true)
                            )
                    )
            }
        return fallbackMatches.firstOrNull { it.isSelected } ?: fallbackMatches.firstOrNull()
    }

    internal fun buildSelectTrackParameters(
        currentParams: TrackSelectionParameters,
        trackInfo: MediaTrackInfo,
    ): TrackSelectionParameters =
        currentParams
            .buildUpon()
            .setTrackTypeDisabled(trackInfo.trackGroup.type, false)
            .setOverrideForType(
                TrackSelectionOverride(trackInfo.trackGroup, trackInfo.trackIndex),
            ).build()

    internal fun buildDisableSubtitlesParameters(currentParams: TrackSelectionParameters): TrackSelectionParameters =
        currentParams
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()

    /**
     * Select a specific audio or subtitle track.
     */
    fun selectTrack(
        player: ExoPlayer,
        trackInfo: MediaTrackInfo,
    ) {
        player.trackSelectionParameters =
            buildSelectTrackParameters(
                player.trackSelectionParameters,
                trackInfo,
            )
    }

    /**
     * Disable subtitle tracks.
     */
    fun disableSubtitles(player: ExoPlayer) {
        player.trackSelectionParameters =
            buildDisableSubtitlesParameters(
                player.trackSelectionParameters,
            )
    }
}
