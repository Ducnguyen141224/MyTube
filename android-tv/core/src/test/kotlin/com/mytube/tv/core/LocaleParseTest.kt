package com.mytube.tv.core

import com.mytube.tv.core.innertube.LocaleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocaleParseTest {
    @Test
    fun parsesVietnameseAndEnglishCounts() {
        assertEquals(1_200_000L, LocaleParser.parseCount("1,2 Tr lượt xem"))
        assertEquals(108_000L, LocaleParser.parseCount("108 N lượt xem"))
        assertEquals(2_500_000_000L, LocaleParser.parseCount("2,5 T lượt xem"))
        assertEquals(3_400_000L, LocaleParser.parseCount("3,4 triệu người đăng ký"))
        assertEquals(1_234_567L, LocaleParser.parseCount("1.234.567 lượt xem"))
        assertEquals(27_000L, LocaleParser.parseCount("27K"))
        assertEquals(1_200_000L, LocaleParser.parseCount("1.2M views"))
        assertEquals(27_124L, LocaleParser.parseCount("27,124"))
        assertEquals(1_500_000L, LocaleParser.parseCount("1,5 Mio. Aufrufe"))
        assertEquals(100_000L, LocaleParser.parseCount("10万回視聴"))
        assertNull(LocaleParser.parseCount("Like"))
    }

    @Test
    fun parsesMultiLanguageRelativeTimesAndRejectsCounts() {
        val day = 86_400L
        assertEquals(3 * day, LocaleParser.relativeSeconds("3 ngày trước"))
        assertEquals(2 * 3600L, LocaleParser.relativeSeconds("2 giờ trước"))
        assertEquals(5 * 60L, LocaleParser.relativeSeconds("5 phút trước"))
        assertEquals(2 * 7 * day, LocaleParser.relativeSeconds("2 tuần trước"))
        assertEquals(3 * 30 * day, LocaleParser.relativeSeconds("3 tháng trước"))
        assertEquals(2 * 365 * day, LocaleParser.relativeSeconds("2 năm trước"))
        assertEquals(3 * day, LocaleParser.relativeSeconds("3 days ago"))
        assertEquals(14 * day, LocaleParser.relativeSeconds("Streamed 2 weeks ago"))
        assertEquals(300L, LocaleParser.relativeSeconds("5m"))
        assertEquals(4 * 365 * day, LocaleParser.relativeSeconds("il y a 4 ans"))
        assertEquals(3 * day, LocaleParser.relativeSeconds("vor 3 Tagen"))
        assertEquals(4 * day, LocaleParser.relativeSeconds("4 日前"))
        assertEquals(4 * day, LocaleParser.relativeSeconds("4일 전"))

        assertNull(LocaleParser.relativeSeconds("1,2 Tr lượt xem"))
        assertNull(LocaleParser.relativeSeconds("108 N lượt xem"))
        assertNull(LocaleParser.relativeSeconds("1.2M views"))
        assertNull(LocaleParser.relativeSeconds("450 watching"))
    }

    @Test
    fun parsesAndFormatsDurations() {
        assertEquals(3723L, LocaleParser.parseDuration("1:02:03"))
        assertEquals(125L, LocaleParser.parseDuration("2:05"))
        assertEquals("1:02:03", LocaleParser.formatDuration(3723L))
        assertEquals("2:05", LocaleParser.formatDuration(125L))
        assertNull(LocaleParser.parseDuration("LIVE"))
    }

    @Test
    fun formatsCompactNumbersViAndEn() {
        assertEquals("1.2M", LocaleParser.compactNumber(1_234_567L, vietnamese = false))
        assertEquals("1,2 Tr", LocaleParser.compactNumber(1_234_567L, vietnamese = true))
        assertEquals("108 N", LocaleParser.compactNumber(108_000L, vietnamese = true))
    }
}
