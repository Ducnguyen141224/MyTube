package com.mytube.tv.ui.components

import kotlin.math.abs

/** Normalized segment [0f..1f] projected onto the seekbar width. */
data class ProjectedBand(
    val startFraction: Float,
    val endFraction: Float,
    val colorArgb: Long,
    val isPoint: Boolean,
    val categoryId: String,
)

/** Clean 1D interval [startFraction..endFraction] after carving chapter gaps. */
data class BarSlice(
    val startFraction: Float,
    val endFraction: Float,
)

/** Point in normalized heatmap coordinates (x in 0..1, intensity in 0..1). */
data class NormalizedHeatPoint(
    val x: Float,
    val intensity: Float,
)

/**
 * Pure seekbar geometry & D-pad acceleration math matching YouTube on TV 2025/2026:
 * - All 11 SponsorBlock category colors
 * - Chapter gap slicing
 * - Most Replayed heatmap curve sampling
 * - Hold-to-accelerate seeking (-10s/+10s up to 120s step on sustained hold)
 */
object SeekbarMath {
    val SPONSOR_COLORS: Map<String, Long> = mapOf(
        "sponsor" to 0xFF00D400L,
        "selfpromo" to 0xFFFFFF00L,
        "interaction" to 0xFFCC00FFL,
        "intro" to 0xFF00FFFFL,
        "outro" to 0xFF0202EDL,
        "preview" to 0xFF008FD6L,
        "hook" to 0xFF395699L,
        "music_offtopic" to 0xFFFF9900L,
        "filler" to 0xFF7300FFL,
        "poi_highlight" to 0xFFFF1684L,
        "exclusive_access" to 0xFF008A5CL,
    )

    fun colorForCategory(categoryId: String): Long =
        SPONSOR_COLORS[categoryId.lowercase()] ?: 0xFF00D400L

    fun projectSponsorBands(
        segments: List<Triple<Long, Long, String>>,
        durationMs: Long,
        highlightCategories: Set<String> = setOf("poi_highlight"),
    ): List<ProjectedBand> {
        if (durationMs <= 0L) return emptyList()
        val dur = durationMs.toFloat()
        return segments.mapNotNull { (startMs, endMs, category) ->
            val isHighlight = category.lowercase() in highlightCategories
            val s = (startMs.toFloat() / dur).coerceIn(0f, 1f)
            val e = if (isHighlight) s else (endMs.toFloat() / dur).coerceIn(s, 1f)
            if (!isHighlight && e <= s) return@mapNotNull null
            ProjectedBand(
                startFraction = s,
                endFraction = e,
                colorArgb = colorForCategory(category),
                isPoint = isHighlight,
                categoryId = category,
            )
        }
    }

    fun sliceAroundChapters(
        fromFraction: Float,
        toFraction: Float,
        chapterStartFractions: List<Float>,
        gapFraction: Float,
    ): List<BarSlice> {
        val clampedFrom = fromFraction.coerceIn(0f, 1f)
        val clampedTo = toFraction.coerceIn(0f, 1f)
        if (clampedTo <= clampedFrom) return emptyList()
        val cuts = chapterStartFractions
            .filter { it > clampedFrom && it < clampedTo && it > 0.002f && it < 0.998f }
            .sorted()
        if (cuts.isEmpty()) return listOf(BarSlice(clampedFrom, clampedTo))
        val out = mutableListOf<BarSlice>()
        var cursor = clampedFrom
        val halfGap = gapFraction.coerceAtLeast(0f) / 2f
        for (c in cuts) {
            val end = (c - halfGap).coerceAtLeast(cursor)
            if (end > cursor) out += BarSlice(cursor, end)
            cursor = (c + halfGap).coerceAtMost(clampedTo)
        }
        if (clampedTo > cursor) out += BarSlice(cursor, clampedTo)
        return out
    }

    fun normalizeHeatmap(
        rawPoints: List<Pair<Long, Double>>,
        durationMs: Long,
        maxSamples: Int = 100,
    ): List<NormalizedHeatPoint> {
        if (rawPoints.isEmpty() || durationMs <= 0L) return emptyList()
        val maxIntensity = rawPoints.maxOf { it.second }.takeIf { it > 0.0 } ?: return emptyList()
        val dur = durationMs.toDouble()
        val normalized = rawPoints.map { (startMs, intensity) ->
            NormalizedHeatPoint(
                x = (startMs.toDouble() / dur).coerceIn(0.0, 1.0).toFloat(),
                intensity = (intensity / maxIntensity).coerceIn(0.0, 1.0).toFloat(),
            )
        }.sortedBy { it.x }
        if (normalized.size <= maxSamples) return normalized
        val step = normalized.size.toFloat() / maxSamples.toFloat()
        return (0 until maxSamples).map { i ->
            normalized[(i * step).toInt().coerceIn(0, normalized.lastIndex)]
        }
    }

    /** Accelerating D-pad seek step: tap = 10s, hold 1-2s = 20s, 2-4s = 30s, >4s = 60s. */
    fun seekStepMs(repeatCount: Int, baseStepMs: Long = 10_000L): Long = when {
        repeatCount < 3 -> baseStepMs
        repeatCount < 8 -> baseStepMs * 2
        repeatCount < 16 -> baseStepMs * 3
        else -> baseStepMs * 6
    }

    /** Finds the closest storyboard frame index for a playback position. */
    fun storyboardFrameIndex(positionMs: Long, frameDurationMs: Long, totalCount: Int): Int {
        if (totalCount <= 0 || frameDurationMs <= 0L) return 0
        return (positionMs.coerceAtLeast(0L) / frameDurationMs).toInt().coerceIn(0, totalCount - 1)
    }

    fun nearestChapterIndex(chaptersStartMs: List<Long>, positionMs: Long): Int {
        if (chaptersStartMs.isEmpty()) return -1
        var idx = -1
        for (i in chaptersStartMs.indices) {
            if (chaptersStartMs[i] <= positionMs + 500L) idx = i else break
        }
        return idx
    }

    fun pickStoryboardIndex(widths: List<Int>, targetWidth: Int = 240): Int {
        if (widths.isEmpty()) return -1
        return widths.indices.filter { widths[it] > 0 }.minByOrNull { abs(widths[it] - targetWidth) } ?: -1
    }
}
