package com.mytube.tv.core.innertube

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Multi-language parser for YouTube durations, view/subscriber counts, and relative timestamps.
 * Supports Vietnamese (`"1,2 Tr lượt xem"`, `"108 N lượt xem"`, `"3 ngày trước"`, `"2 giờ trước"`),
 * English, European, CJK, Arabic, Hindi, and Thai formats ported from Stream-Tube-Desktop `src/api/json.rs`.
 */
object LocaleParser {
    private const val MIN = 60L
    private const val HOUR = 3600L
    private const val DAY = 86400L

    private val VIEW_COUNT_MARKERS = listOf(
        "view", "lượt xem", "người đang xem", "vue", "aufruf", "visualiz", "vista", "weergave",
        "watching", "spectat", "zuschau", "subscri", "đăng ký", "abonn", "visning",
        "просмотр", "перегляд", "vizion", "ditonton", "視聴", "观看", "조회", "katselu",
        "avspilling", "zhlédnutí", "megtekintés", "προβολές", "مشاهدة", "व्यू", "ครั้ง",
    )

    private val UNIT_RULES: List<Pair<List<String>, Long>> = listOf(
        listOf("minggu") to 7 * DAY,
        listOf("hari", "ngày", "gün", "päiv", "nap", "døgn", "zi", "ден", "дн", "д", "dzie", "ημέρ", "يوم", "أيام", "दिन", "วัน", "日", "天", "일") to DAY,
        listOf("jam", "giờ", "saat", "tunt", "tim", "hod", "ór", "час", "ч", "годин", "ώρ", "ساع", "घंट", "ชั", "時間", "小时", "小時", "시간") to HOUR,
        listOf("mo", "mois", "mes", "mês", "monat", "maand", "mies", "mån", "kuuk", "bulan", "tháng", "hónap", "lun", "měs", "месяц", "мес", "міс", "μήν", "شهر", "أشهر", "महीन", "माह", "เดือน", "か月", "ヶ月", "カ月", "个月", "個月", "개월") to 30 * DAY,
        listOf("min", "menit", "dak", "perc", "phút", "мин", "хвил", "λεπτ", "دق", "मिनट", "นาที", "分", "분") to MIN,
        listOf("sem", "settiman", "woche", "week", "wk", "w", "tydz", "tyg", "veck", "uge", "uke", "viik", "hafta", "tuần", "hét", "týd", "săpt", "недел", "нед", "тиж", "εβδ", "أسبوع", "أسابيع", "सप्ताह", "हफ", "สัปดา", "週", "周", "주") to 7 * DAY,
        listOf("sec", "seg", "sek", "seconde", "secondo", "detik", "san", "giây", "másod", "сек", "δευτ", "ثان", "ثوان", "सेकंड", "วินาที", "秒", "초", "s") to 1L,
        listOf("h", "heure", "stund", "ora", "ore", "uur", "godz") to HOUR,
        listOf("y", "an", "añ", "jahr", "jaar", "jaren", "ann", "rok", "lat", "år", "vuo", "év", "yıl", "tahun", "năm", "let", "год", "г", "лет", "л", "рік", "рок", "έτ", "سن", "वर", "साल", "ปี", "年", "년", "a") to 365 * DAY,
        listOf("d", "jour", "j", "tag", "giorn", "dag", "dzie") to DAY,
    )

    private val EXACT_SINGLE_UNITS = setOf("s", "a", "г", "д", "л", "ч")

    /** `"1:02:03"` -> `3723L`. */
    fun parseDuration(s: String?): Long? {
        val trimmed = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        var total = 0L
        for (part in trimmed.split(':')) {
            val n = part.trim().toLongOrNull() ?: return null
            if (n < 0) return null
            total = total * 60L + n
        }
        return total
    }

    fun formatDuration(secs: Long): String {
        val safe = secs.coerceAtLeast(0L)
        val h = safe / 3600L
        val m = (safe % 3600L) / 60L
        val s = safe % 60L
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** Parses relative timestamp text into seconds ago, or null if not a timestamp. */
    fun relativeSeconds(raw: String?): Long? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = s.lowercase(Locale.ROOT)
        if (VIEW_COUNT_MARKERS.any { lower.contains(it) }) return null

        val digitIdx = lower.indexOfFirst { it in '0'..'9' }
        if (digitIdx < 0) {
            return when (s.removePrefix("قبل ").takeIf { s.startsWith("قبل ") }) {
                "دقيقة", "دقيقة واحدة" -> MIN
                "دقيقتين" -> 2 * MIN
                "ساعة", "ساعة واحدة" -> HOUR
                "ساعتين" -> 2 * HOUR
                "يوم", "يوم واحد" -> DAY
                "يومين" -> 2 * DAY
                "أسبوع", "أسبوع واحد" -> 7 * DAY
                "أسبوعين" -> 14 * DAY
                "شهر", "شهر واحد" -> 30 * DAY
                "شهرين" -> 60 * DAY
                "سنة", "سنة واحدة" -> 365 * DAY
                "سنتين" -> 730 * DAY
                else -> null
            }
        }

        val rest = lower.substring(digitIdx)
        val digits = rest.takeWhile { it in '0'..'9' }
        val n = digits.toLongOrNull() ?: return null
        val after = rest.substring(digits.length)
        // "1.2K" / "3,4 M" are counts, not times.
        if (after.startsWith('.') || after.startsWith(',')) return null
        val attached = after.isNotEmpty() && !after[0].isWhitespace()
        val word = after.trimStart().removePrefix("de ")
        val unit = word.takeWhile { it.isLetter() }
        if (unit.isEmpty() || unit == "k") return null
        if (unit == "m") {
            return when {
                attached -> n * MIN
                lower.contains("il y a") -> n * 30 * DAY
                else -> null
            }
        }
        if (unit == "ay") return n * 30 * DAY
        // Reject Vietnamese million/billion/thousand suffixes when standing alone.
        if (unit == "tr" || unit == "tỷ" || unit == "ty") return null

        for ((prefixes, secs) in UNIT_RULES) {
            if (prefixes.any { p -> if (p in EXACT_SINGLE_UNITS) unit == p else unit.startsWith(p) }) {
                return n * secs
            }
        }
        return null
    }

    /** Returns approximate unix epoch milliseconds for a relative timestamp string. */
    fun parseRelativeTimeMs(s: String?, nowMs: Long = System.currentTimeMillis()): Long? =
        relativeSeconds(s)?.let { nowMs - it * 1000L }

    /**
     * Parses multi-language YouTube counts into exact numbers:
     * - `"1.2M views"` -> `1_200_000`
     * - `"1,2 Tr lượt xem"` -> `1_200_000`
     * - `"108 N lượt xem"` -> `108_000`
     * - `"2,5 T lượt xem"` / `"2,5 tỷ"` -> `2_500_000_000`
     * - `"27,124"` -> `27_124`
     * - `"1.234.567 lượt xem"` -> `1_234_567`
     * - `"1,5 Mio. Aufrufe"` -> `1_500_000`
     */
    fun parseCount(raw: String?): Long? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = s.replace('\u00A0', ' ').replace('\u202F', ' ')
        val digitIdx = normalized.indexOfFirst { it in '0'..'9' }
        if (digitIdx < 0) return null

        val afterDigitsStart = normalized.substring(digitIdx)
        val numToken = afterDigitsStart.takeWhile { it in '0'..'9' || it == '.' || it == ',' }
        if (numToken.isEmpty()) return null
        val suffix = afterDigitsStart.substring(numToken.length).trim().lowercase(Locale.ROOT)
        val suffixWord = suffix.takeWhile { it.isLetter() || it == '.' }.trimEnd('.')

        // Determine multiplier from localized unit suffix.
        val mult = when {
            // Vietnamese: "N" (nghìn), "Tr" (triệu), "T" / "tỷ" (tỷ)
            suffixWord == "tr" || suffixWord == "triệu" || suffixWord == "trieu" -> 1_000_000.0
            suffixWord == "tỷ" || suffixWord == "tỉ" || suffixWord == "ty" || (suffixWord == "t" && normalized.lowercase(Locale.ROOT).contains("lượt")) -> 1_000_000_000.0
            suffixWord == "n" || suffixWord == "nghìn" || suffixWord == "ngàn" -> 1_000.0
            // East Asian
            suffix.startsWith("万") || suffix.startsWith("만") -> 10_000.0
            suffix.startsWith("억") || suffix.startsWith("億") || suffix.startsWith("亿") -> 100_000_000.0
            // European long abbreviations
            suffixWord in setOf("mio", "mln", "million", "millions", "mll") -> 1_000_000.0
            suffixWord in setOf("mrd", "md", "bn", "billion", "billions", "mlrd") -> 1_000_000_000.0
            suffixWord in setOf("tsd", "тыс", "тис", "tys", "tis", "rb", "mil", "χιλ", "ألف") -> 1_000.0
            // Standard English / French / Spanish short suffixes
            suffixWord == "b" -> if (normalized.lowercase(Locale.ROOT).contains("görüntü")) 1_000.0 else 1_000_000_000.0
            suffixWord == "m" -> 1_000_000.0
            suffixWord == "k" -> 1_000.0
            else -> 1.0
        }

        // Parse numeric token accounting for decimal vs thousands separators.
        val parsedNumber = parseLocalizedNumber(numToken, hasMultiplier = mult > 1.0) ?: return null
        return (parsedNumber * mult).roundToLong()
    }

    private fun parseLocalizedNumber(token: String, hasMultiplier: Boolean): Double? {
        val clean = token.trimEnd('.', ',')
        if (clean.isEmpty()) return null
        val dotCount = clean.count { it == '.' }
        val commaCount = clean.count { it == ',' }

        return when {
            dotCount == 0 && commaCount == 0 -> clean.toDoubleOrNull()
            // Both separators present: the last one is the decimal mark.
            dotCount > 0 && commaCount > 0 -> {
                val lastDot = clean.lastIndexOf('.')
                val lastComma = clean.lastIndexOf(',')
                if (lastComma > lastDot) {
                    clean.replace(".", "").replace(',', '.').toDoubleOrNull()
                } else {
                    clean.replace(",", "").toDoubleOrNull()
                }
            }
            // Multiple dots or multiple commas => thousands separators.
            dotCount > 1 -> clean.replace(".", "").toDoubleOrNull()
            commaCount > 1 -> clean.replace(",", "").toDoubleOrNull()
            // Single comma
            commaCount == 1 -> {
                val after = clean.substringAfter(',')
                if (!hasMultiplier && after.length == 3) clean.replace(",", "").toDoubleOrNull()
                else clean.replace(',', '.').toDoubleOrNull()
            }
            // Single dot
            else -> {
                val after = clean.substringAfter('.')
                if (!hasMultiplier && after.length == 3) clean.replace(".", "").toDoubleOrNull()
                else clean.toDoubleOrNull()
            }
        }
    }

    fun compactNumber(n: Long, vietnamese: Boolean = false): String {
        if (n < 0) return ""
        return if (vietnamese) {
            when {
                n < 1_000L -> n.toString()
                n < 1_000_000L -> trimDecVi(n / 1_000.0, "N")
                n < 1_000_000_000L -> trimDecVi(n / 1_000_000.0, "Tr")
                else -> trimDecVi(n / 1_000_000_000.0, "T")
            }
        } else {
            when {
                n < 1_000L -> n.toString()
                n < 1_000_000L -> trimDecEn(n / 1_000.0, "K")
                n < 1_000_000_000L -> trimDecEn(n / 1_000_000.0, "M")
                else -> trimDecEn(n / 1_000_000_000.0, "B")
            }
        }
    }

    private fun trimDecEn(v: Double, suffix: String): String {
        val raw = if (v >= 100.0) String.format(Locale.US, "%.0f%s", v, suffix)
        else String.format(Locale.US, "%.1f%s", v, suffix).replace(".0$suffix", suffix)
        return raw
    }

    private fun trimDecVi(v: Double, suffix: String): String {
        val raw = if (v >= 100.0) String.format(Locale.US, "%.0f %s", v, suffix)
        else String.format(Locale.US, "%.1f %s", v, suffix).replace(".0 $suffix", " $suffix").replace('.', ',')
        return raw
    }

    fun relativeFromTs(tsMs: Long, vietnamese: Boolean = false, nowMs: Long = System.currentTimeMillis()): String {
        val d = abs(nowMs - tsMs).coerceAtLeast(0L) / 1000L
        return when {
            d < 60L -> if (vietnamese) "Vừa xong" else "just now"
            d < 3600L -> unitText(d / 60L, "phút", "minute", vietnamese)
            d < 86400L -> unitText(d / 3600L, "giờ", "hour", vietnamese)
            d < 7 * 86400L -> unitText(d / 86400L, "ngày", "day", vietnamese)
            d < 30 * 86400L -> unitText(d / (7 * 86400L), "tuần", "week", vietnamese)
            d < 365 * 86400L -> unitText(d / (30 * 86400L), "tháng", "month", vietnamese)
            else -> unitText(d / (365 * 86400L), "năm", "year", vietnamese)
        }
    }

    private fun unitText(n: Long, viUnit: String, enUnit: String, vietnamese: Boolean): String =
        if (vietnamese) "$n $viUnit trước"
        else if (n == 1L) "1 $enUnit ago" else "$n ${enUnit}s ago"
}
