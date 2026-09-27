package com.ecosort.app.data.remote

import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Guards [LeaderboardTimeWindows]' core promise: the Daily/Weekly boundaries are
 * absolute UTC instants, so the same [now] yields the same epoch millis no matter
 * which timezone the device (and therefore the JVM default) is set to.
 */
class LeaderboardTimeWindowsTest {

    private val originalDefault = TimeZone.getDefault()

    @After
    fun restoreDefaultTimezone() {
        TimeZone.setDefault(originalDefault)
    }

    // Wed 2026-09-23T14:37:05.123Z -- mid-week, mid-day, non-zero millis, so a
    // boundary that silently truncated to the wrong day would be caught.
    private val now = Instant.parse("2026-09-23T14:37:05.123Z").toEpochMilli()

    private fun utcMillis(year: Int, month: Int, day: Int) =
        ZonedDateTime.of(year, month, day, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun dailyStart_isMidnightUtcOfTheSameUtcDay() {
        assertEquals(utcMillis(2026, 9, 23), LeaderboardTimeWindows.dailyStartMs(now))
    }

    @Test
    fun weeklyStart_isMondayMidnightUtcOfTheIsoWeek() {
        // 2026-09-23 is a Wednesday, so its ISO week's Monday is 2026-09-21.
        assertEquals(utcMillis(2026, 9, 21), LeaderboardTimeWindows.weeklyStartMs(now))
    }

    @Test
    fun weeklyStart_onAMonday_isThatSameMonday() {
        val monday = Instant.parse("2026-09-21T03:00:00Z").toEpochMilli()
        assertEquals(utcMillis(2026, 9, 21), LeaderboardTimeWindows.weeklyStartMs(monday))
    }

    @Test
    fun dailyStart_isTheSameUtcInstantRegardlessOfTheSystemDefaultTimezone() {
        val results = acrossDefaultTimezones { LeaderboardTimeWindows.dailyStartMs(now) }
        assertEquals(1, results.distinct().size)
        assertEquals(utcMillis(2026, 9, 23), results.first())
    }

    @Test
    fun weeklyStart_isTheSameUtcInstantRegardlessOfTheSystemDefaultTimezone() {
        val results = acrossDefaultTimezones { LeaderboardTimeWindows.weeklyStartMs(now) }
        assertEquals(1, results.distinct().size)
        assertEquals(utcMillis(2026, 9, 21), results.first())
    }

    @Test
    fun dailyEndIsExclusiveNextUtcMidnightAcrossLeapDay() {
        val window = LeaderboardTimeWindows.daily(Instant.parse("2024-02-29T23:59:59Z").toEpochMilli())
        assertEquals(utcMillis(2024, 2, 29), window.startInclusiveMs)
        assertEquals(utcMillis(2024, 3, 1), window.endExclusiveMs)
    }

    @Test
    fun weeklyWindowCrossesYearBoundaryAtMondayUtc() {
        val window = LeaderboardTimeWindows.weekly(Instant.parse("2027-01-01T02:00:00Z").toEpochMilli())
        assertEquals(utcMillis(2026, 12, 28), window.startInclusiveMs)
        assertEquals(utcMillis(2027, 1, 4), window.endExclusiveMs)
    }

    /**
     * Runs [block] once per fixed-offset default timezone (UTC+8, UTC-5, UTC+0),
     * returning each result. Fixed offsets rather than named zones so no DST rule
     * can muddy what is purely a "does the default zone leak in?" check.
     */
    private fun acrossDefaultTimezones(block: () -> Long): List<Long> =
        listOf(ZoneOffset.ofHours(8), ZoneOffset.ofHours(-5), ZoneOffset.UTC).map { offset ->
            TimeZone.setDefault(TimeZone.getTimeZone(offset))
            block()
        }
}
