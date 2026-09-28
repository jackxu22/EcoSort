package com.ecosort.app.data.remote

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The UTC calendar-day key a Daily Quiz document/leaderboard row is filed
 * under (`yyyy-MM-dd`), e.g. `daily_quiz/2026-09-29`.
 *
 * Anchored to [ZoneOffset.UTC] and nothing else, for the same reason
 * [LeaderboardTimeWindows] anchors its Daily/Weekly windows there: the quiz
 * has to refresh at the same absolute instant for every player, not at
 * midnight in whichever zone their device happens to be set to.
 */
internal fun dailyQuizDateKey(nowEpochMs: Long): String =
    DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(nowEpochMs).atZone(ZoneOffset.UTC))
