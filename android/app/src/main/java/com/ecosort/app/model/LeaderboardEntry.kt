package com.ecosort.app.model

/**
 * One row of the Multi-Sort Challenge leaderboard (WBS 2.4.4/2.5, SCRUM-60/99).
 *
 * Global scope only -- there is no per-group or per-class leaderboard, so a
 * row is keyed purely by [userId]. [bestScore] is always the *personal best*
 * for whatever period the entry was fetched under: the leaderboard has no
 * concept of "today's attempts", only "the best run whose personal-best
 * moment falls in today/this week/ever". See
 * [com.ecosort.app.data.LeaderboardRepository] for why that is the schema.
 */
data class LeaderboardEntry(
    val userId: String,
    val displayName: String,
    val bestScore: Int,
    val achievedAtMs: Long,
)

/** Which slice of personal-best rows a leaderboard query or screen shows. */
enum class LeaderboardPeriod { DAILY, WEEKLY, ALL_TIME }
