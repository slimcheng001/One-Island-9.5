package com.oneisland.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeFormatTest {
    private val now = 1_700_000_000_000L

    @Test
    fun recentEventsShowJustNow() {
        assertEquals("刚刚", TimeFormat.relative(now, now))
        assertEquals("刚刚", TimeFormat.relative(now, now - 30_000L))
    }

    @Test
    fun minutesAndHoursAreRoundedDown() {
        assertEquals("1 分钟前", TimeFormat.relative(now, now - 60_000L))
        assertEquals("59 分钟前", TimeFormat.relative(now, now - 59 * 60_000L - 1))
        assertEquals("1 小时前", TimeFormat.relative(now, now - 60 * 60_000L))
        assertEquals("23 小时前", TimeFormat.relative(now, now - 23 * 60 * 60_000L - 1))
    }

    @Test
    fun daysAgoIsShownForRecentDays() {
        assertEquals("1 天前", TimeFormat.relative(now, now - 24 * 60 * 60_000L))
        assertEquals("6 天前", TimeFormat.relative(now, now - 6 * 24 * 60 * 60_000L - 1))
    }

    @Test
    fun olderDatesUseCalendarFormat() {
        val formatted = TimeFormat.relative(now, now - 10 * 24 * 60 * 60_000L)
        assertTrue(formatted.contains("月"))
        assertTrue(formatted.contains(":"))
    }

    @Test
    fun futureOrUnknownTimestampsAreHandled() {
        assertEquals("刚刚", TimeFormat.relative(now, now + 10_000L))
        assertEquals("未知时间", TimeFormat.relative(now, 0L))
    }

    @Test
    fun clockAndDateTimeContainExpectedFields() {
        assertTrue(Regex("\\d{2}:\\d{2}:\\d{2}").matches(TimeFormat.clock(now)))
        assertTrue(Regex("\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}").matches(TimeFormat.dateTime(now)))
        assertTrue(TimeFormat.orderTime(now).contains("月"))
    }
}
