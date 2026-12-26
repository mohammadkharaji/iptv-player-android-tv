package com.player.iptv.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {
    @Test
    fun normalize_trimsWhitespaceAndLeadingVPrefixes() {
        assertEquals("1.2.0", VersionComparator.normalize(" v1.2.0 "))
        assertEquals("2.0.0", VersionComparator.normalize("V2.0.0"))
        assertEquals("3.4.5", VersionComparator.normalize("3.4.5"))
        assertEquals("", VersionComparator.normalize("   "))
    }

    @Test
    fun isRemoteVersionNewer_comparesSegmentsNumerically() {
        assertTrue(VersionComparator.isRemoteVersionNewer("1.10.0", "1.2.0"))
        assertTrue(VersionComparator.isRemoteVersionNewer("v1.10.0", "1.9.9"))
        assertFalse(VersionComparator.isRemoteVersionNewer("1.2.0", "1.10.0"))
    }

    @Test
    fun isRemoteVersionNewer_handlesLengthMismatchesAndZeroPadding() {
        assertTrue(VersionComparator.isRemoteVersionNewer("1.2", "1.1.9"))
        assertFalse(VersionComparator.isRemoteVersionNewer("1.2.0", "1.2"))
        assertFalse(VersionComparator.isRemoteVersionNewer("1.2", "1.2.0"))
        assertTrue(VersionComparator.isRemoteVersionNewer("1.2.1", "1.2"))
    }

    @Test
    fun parseSegments_andComparison_handleSemVerPreReleaseAndBuildMetadata() {
        assertEquals(listOf(1, 2, 0), VersionComparator.parseSegments("v1.2.0-beta.1"))
        assertEquals(listOf(1, 2, 0), VersionComparator.parseSegments("V1.2.0+build5"))

        // Per SemVer, a stable release is newer than a pre-release with the same core version
        assertTrue(VersionComparator.isRemoteVersionNewer("1.2.0", "1.2.0-beta.1"))
        assertTrue(VersionComparator.isRemoteVersionNewer("1.2.0-beta.2", "1.2.0-beta.1"))
        assertFalse(VersionComparator.isRemoteVersionNewer("1.2.0-beta.2", "1.2.0"))
        assertTrue(VersionComparator.isRemoteVersionNewer("1.2.1-rc1", "1.2.0"))
        assertTrue(VersionComparator.isRemoteVersionNewer("1.2.1+build5", "1.2.0"))
    }

    @Test
    fun parseSegments_handlesNonNumericAndEmptyInputsSafely() {
        assertEquals(listOf(0), VersionComparator.parseSegments(""))
        assertEquals(listOf(0), VersionComparator.parseSegments("invalid"))
        assertEquals(listOf(1, 0, 3), VersionComparator.parseSegments("1.a.3"))

        assertFalse(VersionComparator.isRemoteVersionNewer("invalid", "0.0.0"))
        assertTrue(VersionComparator.isRemoteVersionNewer("0.0.1", "invalid"))
    }

    @Test
    fun isRemoteVersionNewer_returnsFalseForEqualOrDowngrade() {
        assertFalse(VersionComparator.isRemoteVersionNewer("1.2.0", "1.2.0"))
        assertFalse(VersionComparator.isRemoteVersionNewer("v1.2.0", "1.2.0"))
        assertFalse(VersionComparator.isRemoteVersionNewer("1.1.9", "1.2.0"))
        assertFalse(VersionComparator.isRemoteVersionNewer("0.9.9", "1.0.0"))
    }
}
