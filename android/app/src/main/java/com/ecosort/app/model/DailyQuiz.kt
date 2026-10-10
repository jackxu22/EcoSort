package com.ecosort.app.model

/**
 * One question in a day's Daily Quiz (WBS 2.4.4, SCRUM-60): a pre-curated
 * photo with exactly one annotated item, synced from the cloud rather than
 * detected on-device.
 *
 * [imageUrl] is loaded with Coil, not bundled with the app -- the question set
 * is meant to be refreshed without a release. [boundingBox] is normalized to
 * `[0, 1]` of the image, the same convention [NormalizedBox] already uses for
 * live camera detections, so the same overlay renderer can draw both a real
 * detection and a curated quiz annotation.
 */
data class DailyQuizQuestion(
    val id: String,
    val imageUrl: String,
    val category: WasteCategory,
    val boundingBox: NormalizedBox,
)

/**
 * One UTC calendar day's whole quiz, as synced from `daily_quiz/{dateKey}`.
 *
 * [dateKey] is an ISO-8601 date (`yyyy-MM-dd`) anchored to UTC, matching the
 * anchoring [com.ecosort.app.data.remote.LeaderboardTimeWindows] already uses
 * for the retired Challenge leaderboard: the same instant must resolve to the
 * same quiz on every device regardless of the caller's local timezone, or two
 * players in different timezones could be shown different question sets while
 * both believe it is "today".
 */
data class DailyQuizPayload(
    val dateKey: String,
    val questions: List<DailyQuizQuestion>,
)

/**
 * Which window a Daily Quiz leaderboard ranking covers.
 *
 * Unlike the retired [LeaderboardPeriod] this has no ALL_TIME option: the
 * Daily Quiz only exists as of its own launch, and an all-time ranking over
 * that would just restate WEEKLY for most of this feature's life.
 */
enum class DailyQuizPeriod { DAILY, WEEKLY }

/**
 * One row of a Daily Quiz leaderboard.
 *
 * For [DailyQuizPeriod.DAILY] this is exactly one UTC day's score, matching
 * the one-row-per-player-per-day document it is read from. For
 * [DailyQuizPeriod.WEEKLY] [score], [correctCount] and [totalQuestions] are
 * each summed across every day the player completed within the current
 * ISO-8601 week (UTC, Monday-Sunday), and [achievedAtMs] is their most recent
 * contributing attempt -- rewarding playing every day, not just playing well
 * once.
 */
data class DailyQuizLeaderboardEntry(
    val userId: String,
    val displayName: String,
    val score: Int,
    val correctCount: Int,
    val totalQuestions: Int,
    val achievedAtMs: Long,
)
