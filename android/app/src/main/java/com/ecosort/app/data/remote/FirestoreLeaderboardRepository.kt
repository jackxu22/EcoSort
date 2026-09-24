package com.ecosort.app.data.remote

import com.ecosort.app.data.LeaderboardRepository
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import kotlinx.coroutines.tasks.await

/**
 * The Firestore document layout behind [LeaderboardRepository]:
 *
 * ```
 * leaderboard/{uid}   one document -- the user's current personal best
 * ```
 *
 * One document per user, always fully overwritten, rather than one document
 * per run: a per-run collection would need a server-side aggregation (or a
 * Cloud Function) to answer "who has the best score", which this project has
 * no backend for. A single row per user makes "top N" a plain
 * `orderBy(best_score).limit(N)` query the client can run directly, at the
 * cost of only ever remembering each user's best attempt.
 *
 * `achieved_at_ms` is the absolute instant the personal best was set, and it --
 * not a device-local calendar key -- is what [fetchLeaderboard] range-scans for
 * "Daily" and "Weekly": a Daily leaderboard is every row whose personal best
 * landed at or after UTC midnight today, a Weekly one at or after UTC Monday
 * midnight (see [LeaderboardTimeWindows]). Anchoring the window to UTC rather
 * than the caller's zone keeps the same score inside the same window on every
 * device, and keeps the range boundary identical to the one the query cache was
 * populated under.
 *
 * A range filter on `achieved_at_ms` combined with an `orderBy` on a different
 * field (`best_score`) requires a Firestore composite index --
 * `achieved_at_ms ASCENDING, best_score DESCENDING`, COLLECTION scope -- which is
 * declared in `firestore.indexes.json`. Without it the Daily/Weekly tabs fail
 * with `FAILED_PRECONDITION`; the console's own error message links straight to
 * the index-creation form the first time an unindexed query runs.
 */
class FirestoreLeaderboardRepository(
    private val firestore: FirebaseFirestore,
) : LeaderboardRepository {

    override suspend fun submitScore(
        userId: String,
        displayName: String,
        score: Int,
        nowEpochMs: Long,
        zone: ZoneId,
    ): Boolean {
        val document = leaderboardDocument(userId)
        val existingBest = document.get().await().int(FIELD_BEST_SCORE)
        if (score <= existingBest) return false

        val instant = Instant.ofEpochMilli(nowEpochMs)
        document.set(
            mapOf(
                FIELD_USER_ID to userId,
                FIELD_DISPLAY_NAME to displayName,
                FIELD_BEST_SCORE to score,
                FIELD_ACHIEVED_AT_MS to nowEpochMs,
                FIELD_DATE_KEY to DAY_FORMATTER.format(instant.atZone(zone)),
                FIELD_WEEK_KEY to weekKey(instant, zone),
            )
        ).await()
        return true
    }

    override suspend fun fetchLeaderboard(
        period: LeaderboardPeriod,
        nowEpochMs: Long,
        zone: ZoneId,
        limit: Int,
    ): List<LeaderboardEntry> {
        var query: Query = firestore.collection(COLLECTION_LEADERBOARD)
        // [zone] is intentionally not consulted here: the Daily/Weekly windows
        // are absolute UTC instants (LeaderboardTimeWindows), so the range bound
        // is the same for every caller regardless of their device timezone.
        query = when (period) {
            LeaderboardPeriod.DAILY ->
                query.whereGreaterThanOrEqualTo(
                    FIELD_ACHIEVED_AT_MS,
                    LeaderboardTimeWindows.dailyStartMs(nowEpochMs),
                )
            LeaderboardPeriod.WEEKLY ->
                query.whereGreaterThanOrEqualTo(
                    FIELD_ACHIEVED_AT_MS,
                    LeaderboardTimeWindows.weeklyStartMs(nowEpochMs),
                )
            LeaderboardPeriod.ALL_TIME -> query
        }
        val snapshot = query
            .orderBy(FIELD_BEST_SCORE, Query.Direction.DESCENDING)
            .limit(limit.toLong())
            .get()
            .await()
        return snapshot.documents.mapNotNull { it.toLeaderboardEntry() }
    }

    private fun leaderboardDocument(userId: String) =
        firestore.document("$COLLECTION_LEADERBOARD/$userId")

    private fun DocumentSnapshot.toLeaderboardEntry(): LeaderboardEntry? {
        if (!exists()) return null
        val userId = getString(FIELD_USER_ID) ?: id
        val displayName = getString(FIELD_DISPLAY_NAME) ?: return null
        return LeaderboardEntry(
            userId = userId,
            displayName = displayName,
            bestScore = int(FIELD_BEST_SCORE),
            achievedAtMs = long(FIELD_ACHIEVED_AT_MS),
        )
    }

    private fun DocumentSnapshot.int(field: String): Int = (get(field) as? Number)?.toInt() ?: 0

    private fun DocumentSnapshot.long(field: String): Long = (get(field) as? Number)?.toLong() ?: 0L

    /**
     * ISO week-of-year, zero-padded so string comparison sorts the same as
     * chronological order (not that anything here compares week keys, but a
     * stray future query should not have to relearn that "W9" sorts after
     * "W10" lexicographically).
     */
    private fun weekKey(instant: Instant, zone: ZoneId): String {
        val date = instant.atZone(zone).toLocalDate()
        val week = date.get(WeekFields.ISO.weekOfWeekBasedYear())
        val weekYear = date.get(WeekFields.ISO.weekBasedYear())
        return "$weekYear-W${week.toString().padStart(2, '0')}"
    }

    private companion object {
        const val COLLECTION_LEADERBOARD = "leaderboard"

        const val FIELD_USER_ID = "user_id"
        const val FIELD_DISPLAY_NAME = "display_name"
        const val FIELD_BEST_SCORE = "best_score"
        const val FIELD_ACHIEVED_AT_MS = "achieved_at_ms"
        const val FIELD_DATE_KEY = "date_key"
        const val FIELD_WEEK_KEY = "week_key"

        val DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }
}
