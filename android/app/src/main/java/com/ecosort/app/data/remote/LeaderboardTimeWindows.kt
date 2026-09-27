package com.ecosort.app.data.remote

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/**
 * The UTC-anchored start boundaries of the leaderboard's Daily/Weekly windows.
 *
 * Every boundary is computed against [ZoneOffset.UTC] and nothing else -- never
 * [java.time.ZoneId.systemDefault], never a caller-supplied zone. That is the
 * whole point: a leaderboard row's [com.ecosort.app.model.LeaderboardEntry.achievedAtMs]
 * is an absolute instant, so the window it is compared against has to be an
 * absolute instant too. Anchoring "today" and "this week" to the device's local
 * zone (the old behaviour) made the same score land inside the window on one
 * phone and outside it on another whenever the two disagreed about where midnight
 * or Monday fell, and -- because the range boundary fed straight into the
 * Firestore query -- produced query/cache mismatches across timezones.
 *
 * Both functions take and return epoch milliseconds so they are pure: identical
 * input always yields identical output regardless of the JVM's default timezone.
 */
object LeaderboardTimeWindows {

    data class Window(val startInclusiveMs: Long, val endExclusiveMs: Long)

    fun daily(nowEpochMs: Long): Window {
        val start = dailyStartMs(nowEpochMs)
        return Window(start, start + 24 * 60 * 60 * 1_000L)
    }

    fun weekly(nowEpochMs: Long): Window {
        val start = weeklyStartMs(nowEpochMs)
        return Window(start, start + 7 * 24 * 60 * 60 * 1_000L)
    }

    /**
     * Epoch millis of `00:00:00.000 UTC` on the UTC day containing [nowEpochMs].
     * The inclusive lower bound of the Daily window.
     */
    fun dailyStartMs(nowEpochMs: Long): Long =
        Instant.ofEpochMilli(nowEpochMs)
            .atZone(ZoneOffset.UTC)
            .toLocalDate()
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()

    /**
     * Epoch millis of Monday `00:00:00.000 UTC` of the ISO-8601 week containing
     * [nowEpochMs]. The inclusive lower bound of the Weekly window.
     */
    fun weeklyStartMs(nowEpochMs: Long): Long =
        Instant.ofEpochMilli(nowEpochMs)
            .atZone(ZoneOffset.UTC)
            .toLocalDate()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
}
