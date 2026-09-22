package com.ecosort.app.data

import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.ZoneId

/**
 * In-memory [LeaderboardRepository] for ViewModel unit tests.
 *
 * Mirrors [com.ecosort.app.data.remote.FirestoreLeaderboardRepository]'s one
 * personal-best-row-per-user shape without touching Firestore: [submitScore]
 * only overwrites a row when the new score beats the stored one, and
 * [fetchLeaderboard] filters by [LeaderboardEntry.userId]'s stored period keys
 * the same way the real implementation filters by `date_key`/`week_key`.
 */
class FakeLeaderboardRepository : LeaderboardRepository {

    private data class StoredEntry(
        val entry: LeaderboardEntry,
        val dateKey: String,
        val weekKey: String,
    )

    private val entriesByUser = mutableMapOf<String, StoredEntry>()

    /** When set, the next call to either method throws this instead of succeeding. */
    var nextError: Exception? = null

    /** Every score this fake was asked to submit, win or lose -- for call-count assertions. */
    val submitCalls = mutableListOf<Int>()

    /** The display name passed on each [submitScore] call, in order -- pairs 1:1 with [submitCalls]. */
    val submittedDisplayNames = mutableListOf<String>()

    override suspend fun submitScore(
        userId: String,
        displayName: String,
        score: Int,
        nowEpochMs: Long,
        zone: ZoneId,
    ): Boolean {
        nextError?.let { error -> nextError = null; throw error }
        submitCalls += score
        submittedDisplayNames += displayName

        val existingBest = entriesByUser[userId]?.entry?.bestScore ?: Int.MIN_VALUE
        if (score <= existingBest) return false

        val zonedDate = java.time.Instant.ofEpochMilli(nowEpochMs).atZone(zone).toLocalDate()
        entriesByUser[userId] = StoredEntry(
            entry = LeaderboardEntry(
                userId = userId,
                displayName = displayName,
                bestScore = score,
                achievedAtMs = nowEpochMs,
            ),
            dateKey = zonedDate.toString(),
            weekKey = "${zonedDate.year}-W${zonedDate.dayOfYear / 7}",
        )
        return true
    }

    override suspend fun fetchLeaderboard(
        period: LeaderboardPeriod,
        nowEpochMs: Long,
        zone: ZoneId,
        limit: Int,
    ): List<LeaderboardEntry> {
        nextError?.let { error -> nextError = null; throw error }

        val zonedDate = java.time.Instant.ofEpochMilli(nowEpochMs).atZone(zone).toLocalDate()
        val todayKey = zonedDate.toString()
        val weekKey = "${zonedDate.year}-W${zonedDate.dayOfYear / 7}"

        return entriesByUser.values
            .filter { stored ->
                when (period) {
                    LeaderboardPeriod.DAILY -> stored.dateKey == todayKey
                    LeaderboardPeriod.WEEKLY -> stored.weekKey == weekKey
                    LeaderboardPeriod.ALL_TIME -> true
                }
            }
            .map { it.entry }
            .sortedByDescending { it.bestScore }
            .take(limit)
    }

    /** Seeds a row directly, bypassing the personal-best comparison -- for test setup. */
    fun seed(entry: LeaderboardEntry, nowEpochMs: Long, zone: ZoneId) {
        val zonedDate = java.time.Instant.ofEpochMilli(nowEpochMs).atZone(zone).toLocalDate()
        entriesByUser[entry.userId] = StoredEntry(
            entry = entry,
            dateKey = zonedDate.toString(),
            weekKey = "${zonedDate.year}-W${zonedDate.dayOfYear / 7}",
        )
    }
}
