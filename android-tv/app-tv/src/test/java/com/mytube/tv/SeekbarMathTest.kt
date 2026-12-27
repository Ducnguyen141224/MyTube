package com.mytube.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekbarMathTest {
    @Test
    fun `all 11 sponsorblock categories have distinct non-zero argb colors`() {
        val expected = listOf(
            "sponsor", "selfpromo", "interaction", "intro", "outro",
            "preview", "hook", "music_offtopic", "filler",
            "poi_highlight", "exclusive_access",
        )
        assertEquals(11, SeekbarMath.SPONSOR_COLORS.size)
        val colors = expected.map { SeekbarMath.colorForCategory(it) }.toSet()
        assertEquals(11, colors.size)
        assertTrue(colors.all { (it ushr 24) == 0xFFL })
    }

    @Test
    fun `projectSponsorBands clamps ranges and marks highlights as points`() {
        val bands = SeekbarMath.projectSponsorBands(
            segments = listOf(
                Triple(-500L, 10_000L, "sponsor"),
                Triple(50_000L, 50_000L, "poi_highlight"),
                Triple(80_000L, 120_000L, "outro"),
            ),
            durationMs = 100_000L,
        )
        assertEquals(3, bands.size)
        assertEquals(0f, bands[0].startFraction, 0.0001f)
        assertEquals(0.1f, bands[0].endFraction, 0.0001f)
        assertEquals(false, bands[0].isPoint)
        assertEquals(true, bands[1].isPoint)
        assertEquals(0.5f, bands[1].startFraction, 0.0001f)
        assertEquals(1.0f, bands[2].endFraction, 0.0001f)
    }

    @Test
    fun `sliceAroundChapters creates clean gaps at chapter boundaries`() {
        val slices = SeekbarMath.sliceAroundChapters(
            fromFraction = 0f,
            toFraction = 1f,
            chapterStartFractions = listOf(0.5f, 0.25f),
            gapFraction = 0.02f,
        )
        assertEquals(3, slices.size)
        assertEquals(0f, slices[0].startFraction, 0.0001f)
        assertEquals(0.24f, slices[0].endFraction, 0.0001f)
        assertEquals(0.26f, slices[1].startFraction, 0.0001f)
        assertEquals(0.49f, slices[1].endFraction, 0.0001f)
        assertEquals(0.51f, slices[2].startFraction, 0.0001f)
        assertEquals(1f, slices[2].endFraction, 0.0001f)
    }

    @Test
    fun `normalizeHeatmap scales intensity relative to max and downsamples`() {
        val raw = (0 until 200).map { i -> (i * 1000L) to (if (i == 100) 50.0 else 10.0) }
        val points = SeekbarMath.normalizeHeatmap(raw, durationMs = 200_000L, maxSamples = 50)
        assertEquals(50, points.size)
        assertTrue(points.all { it.x in 0f..1f && it.intensity in 0f..1f })
        assertTrue(points.any { it.intensity == 1f })
    }

    @Test
    fun `seekStepMs accelerates smoothly while holding dpad`() {
        assertEquals(10_000L, SeekbarMath.seekStepMs(0))
        assertEquals(10_000L, SeekbarMath.seekStepMs(2))
        assertEquals(20_000L, SeekbarMath.seekStepMs(4))
        assertEquals(30_000L, SeekbarMath.seekStepMs(10))
        assertEquals(60_000L, SeekbarMath.seekStepMs(20))
    }

    @Test
    fun `storyboardFrameIndex clamps to valid sheet bounds`() {
        assertEquals(0, SeekbarMath.storyboardFrameIndex(-100L, 5_000L, 20))
        assertEquals(3, SeekbarMath.storyboardFrameIndex(16_000L, 5_000L, 20))
        assertEquals(19, SeekbarMath.storyboardFrameIndex(500_000L, 5_000L, 20))
    }
}
