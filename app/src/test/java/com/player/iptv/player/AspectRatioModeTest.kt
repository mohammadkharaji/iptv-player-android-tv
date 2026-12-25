package com.player.iptv.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class AspectRatioModeTest {
    @Test
    fun allModes_haveNonBlankDisplayNames_andExpectedResizeModes() {
        assertEquals(5, AspectRatioMode.entries.size)
        AspectRatioMode.entries.forEach { mode ->
            assertTrue("Display name should not be blank for $mode", mode.displayName.isNotBlank())
        }

        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioMode.FIT.resizeMode)
        assertNull(AspectRatioMode.FIT.forcedAspectRatio)

        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, AspectRatioMode.FILL.resizeMode)
        assertNull(AspectRatioMode.FILL.forcedAspectRatio)

        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioMode.ZOOM.resizeMode)
        assertNull(AspectRatioMode.ZOOM.forcedAspectRatio)
    }

    @Test
    fun fixedModes_useFitWithForcedAspectRatios_notFixedWidthOrHeight() {
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioMode.FIXED_4_3.resizeMode)
        assertNotEquals(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH, AspectRatioMode.FIXED_4_3.resizeMode)
        assertEquals(4f / 3f, AspectRatioMode.FIXED_4_3.forcedAspectRatio!!, 0.0001f)

        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioMode.FIXED_16_9.resizeMode)
        assertNotEquals(AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT, AspectRatioMode.FIXED_16_9.resizeMode)
        assertEquals(16f / 9f, AspectRatioMode.FIXED_16_9.forcedAspectRatio!!, 0.0001f)
    }

    @Test
    fun next_cyclesThroughAllModesAndWrapsToFit() {
        var current = AspectRatioMode.FIT
        val visited = mutableListOf(current)
        repeat(AspectRatioMode.entries.size - 1) {
            current = current.next()
            visited.add(current)
        }
        assertEquals(AspectRatioMode.entries, visited)
        assertEquals(AspectRatioMode.FIT, current.next())
    }
}
