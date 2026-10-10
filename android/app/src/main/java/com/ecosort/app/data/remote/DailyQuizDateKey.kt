package com.ecosort.app.data.remote

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * The UTC calendar-day key a Daily Quiz document/leaderboard row is filed
 * under (`yyyy-MM-dd`), e.g. `daily_quiz/2026-09-29`.
 *
 * Anchored to [ZoneOffset.UTC] and nothing else, for the same reason the
 * retired `LeaderboardTimeWindows` anchored its Daily/Weekly windows there:
 * the quiz has to refresh at the same absolute instant for every player, not
 * at midnight in whichever zone their device happens to be set to.
 */
internal fun dailyQuizDateKey(nowEpochMs: Long): String =
    DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(nowEpochMs).atZone(ZoneOffset.UTC))

/**
 * The seven [dailyQuizDateKey] values (Monday first) of the ISO-8601 week,
 * UTC, containing [nowEpochMs] -- what the Weekly Daily Quiz leaderboard
 * aggregates `daily_quiz_leaderboard` rows across.
 *
 * A list of exact day keys rather than a single "week key" plus a range
 * query keeps the same no-composite-index shape
 * [FirestoreDailyQuizRepository][com.ecosort.app.data.remote.FirestoreDailyQuizRepository]
 * already relies on for the Daily ranking: `whereIn(date_key, ...)` only
 * needs Firestore's automatic single-field index, where a range filter on an
 * `achieved_at_ms` timestamp combined with `orderBy(score)` would not.
 */
internal fun dailyQuizWeekDateKeys(nowEpochMs: Long): List<String> {
    val monday = Instant.ofEpochMilli(nowEpochMs)
        .atZone(ZoneOffset.UTC)
        .toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return (0..6L).map { offset -> DateTimeFormatter.ISO_LOCAL_DATE.format(monday.plusDays(offset)) }
}
