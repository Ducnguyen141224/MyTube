package com.mytube.tv.util

import java.util.Locale
import kotlin.math.abs

/** Locale-aware formatting utilities for duration, compact counts, bitrates, and playback timestamps. */
object TvFormat {
    fun duration(totalSec: Long): String {
        val s = totalSec.coerceAtLeast(0L)
        val hours = s / 3600
        val minutes = (s % 3600) / 60
        val seconds = s % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun position(positionMs: Long): String = duration(positionMs.coerceAtLeast(0L) / 1000L)

    fun compactCount(count: Long, vietnamese: Boolean): String {
        if (count < 0L) return ""
        return if (vietnamese) {
            when {
                count >= 1_000_000_000L -> formatDecimal(count / 1_000_000_000.0, comma = true) + " T"
                count >= 1_000_000L -> formatDecimal(count / 1_000_000.0, comma = true) + " Tr"
                count >= 1_000L -> formatDecimal(count / 1_000.0, comma = true) + " N"
                else -> count.toString()
            }
        } else {
            when {
                count >= 1_000_000_000L -> formatDecimal(count / 1_000_000_000.0, comma = false) + "B"
                count >= 1_000_000L -> formatDecimal(count / 1_000_000.0, comma = false) + "M"
                count >= 1_000L -> formatDecimal(count / 1_000.0, comma = false) + "K"
                else -> count.toString()
            }
        }
    }

    private fun formatDecimal(value: Double, comma: Boolean): String {
        val raw = if (abs(value) >= 100.0) {
            String.format(Locale.US, "%.0f", value)
        } else {
            String.format(Locale.US, "%.1f", value).removeSuffix(".0")
        }
        return if (comma) raw.replace('.', ',') else raw
    }

    fun speedLabel(speed: Float): String {
        val rounded = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
        return "${rounded}×"
    }

    fun bitrateMbps(bps: Long): String {
        if (bps <= 0L) return "0 kbps"
        return if (bps >= 1_000_000L) {
            String.format(Locale.US, "%.2f Mbps", bps / 1_000_000.0)
        } else {
            "${bps / 1_000L} kbps"
        }
    }

    fun bytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun joinMeta(vararg parts: String?): String =
        parts.filter { !it.isNullOrBlank() }.joinToString(" • ")

    fun relativeBytes(bytes: Long): String = bytes(bytes)
}
