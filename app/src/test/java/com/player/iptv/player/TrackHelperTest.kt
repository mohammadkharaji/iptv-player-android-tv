package com.player.iptv.player

import android.app.Application
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class TrackHelperTest {
    @Test
    fun filterAndMapTracks_filtersUnsupportedTracks_andAvoidsDuplicateLangInLabel() {
        val supportedEng =
            Format
                .Builder()
                .setId("a1")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("eng")
                .build()
        val unsupportedAc3 =
            Format
                .Builder()
                .setId("a2")
                .setSampleMimeType(MimeTypes.AUDIO_AC3)
                .setLanguage("fas")
                .build()
        val labeledFa =
            Format
                .Builder()
                .setId("a3")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("fas")
                .setLabel("فارسی (fas)")
                .build()

        val group = TrackGroup("audio_group", supportedEng, unsupportedAc3, labeledFa)
        val tracksGroup =
            Tracks.Group(
                group,
                false,
                intArrayOf(C.FORMAT_HANDLED, C.FORMAT_UNSUPPORTED_TYPE, C.FORMAT_HANDLED),
                booleanArrayOf(true, false, false),
            )

        val mapped = TrackHelper.filterAndMapTracks(listOf(tracksGroup), C.TRACK_TYPE_AUDIO)
        assertEquals(2, mapped.size)

        assertEquals("صدا 1", mapped[0].name)
        assertEquals("en", mapped[0].language)
        assertTrue(mapped[0].isSelected)
        assertEquals("صدا 1 (en)", TrackHelper.formatDisplayLabel(mapped[0]))

        // Already contains "(fas)" in label -> must NOT become "فارسی (fas) (fas)"
        assertEquals("فارسی (fas)", TrackHelper.formatDisplayLabel(mapped[1]))
    }

    @Test
    fun formatDisplayLabel_omitsUndLanguage() {
        val format =
            Format
                .Builder()
                .setId("s1")
                .setSampleMimeType(MimeTypes.TEXT_VTT)
                .build()
        val group = TrackGroup("sub_group", format)
        val tracksGroup =
            Tracks.Group(
                group,
                false,
                intArrayOf(C.FORMAT_HANDLED),
                booleanArrayOf(false),
            )

        val mapped = TrackHelper.filterAndMapTracks(listOf(tracksGroup), C.TRACK_TYPE_TEXT)
        assertEquals(1, mapped.size)
        assertEquals("زیرنویس 1", TrackHelper.formatDisplayLabel(mapped[0]))
    }

    @Test
    fun findBestTrackForLanguage_matchesCaseInsensitivelyAndIgnoresUnd() {
        val enFormat =
            Format
                .Builder()
                .setId("1")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("eng")
                .build()
        val faFormat =
            Format
                .Builder()
                .setId("2")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("fas")
                .build()
        val group = TrackGroup("g1", enFormat, faFormat)
        val tracks =
            TrackHelper.filterAndMapTracks(
                listOf(
                    Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED), booleanArrayOf(true, false)),
                ),
                C.TRACK_TYPE_AUDIO,
            )

        val matched = TrackHelper.findBestTrackForLanguage(tracks, "FA")
        assertNotNull(matched)
        assertEquals("fa", matched?.language)

        assertNull(TrackHelper.findBestTrackForLanguage(tracks, "und"))
        assertNull(TrackHelper.findBestTrackForLanguage(tracks, "jpn"))
    }

    @Test
    fun findBestTrackForLanguage_matchesIso639_2_fas_to_fa() {
        val enFormat =
            Format
                .Builder()
                .setId("en1")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("en")
                .build()
        val faFormat =
            Format
                .Builder()
                .setId("fa1")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("fa")
                .build()
        val group = TrackGroup("g_iso3", enFormat, faFormat)
        val tracks =
            TrackHelper.filterAndMapTracks(
                listOf(
                    Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED), booleanArrayOf(true, false)),
                ),
                C.TRACK_TYPE_AUDIO,
            )

        val matched = TrackHelper.findBestTrackForLanguage(tracks, "fas")
        assertNotNull(matched)
        assertEquals("fa1", matched?.format?.id)
        assertEquals("fa", matched?.language)
    }

    @Test
    fun findBestTrackForLanguage_prefersExactMatchOverBaseLanguage() {
        val baseEnFormat =
            Format
                .Builder()
                .setId("en_base")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("en")
                .build()
        val usEnFormat =
            Format
                .Builder()
                .setId("en_us")
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("en-US")
                .build()
        val group = TrackGroup("g_exact", baseEnFormat, usEnFormat)
        val tracks =
            TrackHelper.filterAndMapTracks(
                listOf(
                    Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED), booleanArrayOf(true, false)),
                ),
                C.TRACK_TYPE_AUDIO,
            )

        val matched = TrackHelper.findBestTrackForLanguage(tracks, "en-US")
        assertNotNull(matched)
        assertEquals("en_us", matched?.format?.id)
        assertTrue(matched?.language.equals("en-US", ignoreCase = true))
    }

    @Test
    fun selectTrack_clearsDisabledTextTrackFlagOnExoPlayer() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val exo = ExoPlayer.Builder(context).build()
        try {
            val subFormat =
                Format
                    .Builder()
                    .setId("sub1")
                    .setSampleMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage("fas")
                    .build()
            val subGroup = TrackGroup("subs", subFormat)
            val tracksGroup =
                Tracks.Group(
                    subGroup,
                    false,
                    intArrayOf(C.FORMAT_HANDLED),
                    booleanArrayOf(false),
                )
            val trackInfo = TrackHelper.filterAndMapTracks(listOf(tracksGroup), C.TRACK_TYPE_TEXT).single()

            TrackHelper.disableSubtitles(exo)
            assertTrue(C.TRACK_TYPE_TEXT in exo.trackSelectionParameters.disabledTrackTypes)

            TrackHelper.selectTrack(exo, trackInfo)
            assertFalse(C.TRACK_TYPE_TEXT in exo.trackSelectionParameters.disabledTrackTypes)
            assertTrue(exo.trackSelectionParameters.overrides.containsKey(subGroup))
        } finally {
            exo.release()
        }
    }
}
