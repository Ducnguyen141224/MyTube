package com.mytube.tv.util

import org.junit.Assert.assertEquals
import org.junit.Test

class TvFormatTest {
    @Test
    fun `formats durations and positions cleanly`() {
        assertEquals("0:00", TvFormat.duration(0))
        assertEquals("3:07", TvFormat.duration(187))
        assertEquals("1:05:12", TvFormat.duration(3912))
        assertEquals("2:15", TvFormat.position(135_900))
    }

    @Test
    fun `formats compact counts in Vietnamese and English`() {
        assertEquals("1,2 Tr", TvFormat.compactCount(1_240_000, vietnamese = true))
        assertEquals("1.2M", TvFormat.compactCount(1_240_000, vietnamese = false))
        assertEquals("45,2 N", TvFormat.compactCount(45_200, vietnamese = true))
        assertEquals("45.2K", TvFormat.compactCount(45_200, vietnamese = false))
        assertEquals("1,5 T", TvFormat.compactCount(1_500_000_000, vietnamese = true))
    }

    @Test
    fun `formats speed and bitrate`() {
        assertEquals("1×", TvFormat.speedLabel(1f))
        assertEquals("1.25×", TvFormat.speedLabel(1.25f))
        assertEquals("2×", TvFormat.speedLabel(2.0f))
        assertEquals("4.50 Mbps", TvFormat.bitrateMbps(4_500_000))
        assertEquals("128 kbps", TvFormat.bitrateMbps(128_000))
    }
}
