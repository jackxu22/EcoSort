package com.ecosort.app.data

import com.ecosort.app.data.remote.LeaderboardTimeWindows
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred

/**
 * In-memory [LeaderboardRepository] for ViewModel unit tests.
 *
 * Mirrors [com.ecosort.app.data.remote.FirestoreLeaderboardRepository]'s one
 * personal-best-row-per-user shape without touching Firestore: [submitScore]
 * only overwrites a row when the new score beats the stored one, and
 * [fetchLeaderboard] slices Daily/Weekly by the same UTC-anchored
 * [LeaderboardTimeWindows] range bound on [LeaderboardEntry.achievedAtMs] the
 * real implementation feeds into its Firestore range query -- never by a
 * device-local calendar key.
 */
class FakeLeaderboardRepository : LeaderboardRepository {

    private val entriesByUser = mutableMapOf<String, LeaderboardEntry>()

    /** When set, the next call to either method throws this once, then clears it. */
    var nextError: Exception? = null

    /**
     * When set, *every* [fetchLeaderboard] call throws this and it is never
     * cleared -- the persistent-failure case [LeaderboardViewModel]'s retry loop
     * has to exhaust before surfacing an error. Takes precedence over [nextError].
     */
    var persistentError: Exception? = null

    /** How many times [fetchLeaderboard] has been invoked -- for retry-count assertions. */
    var fetchAttempts: Int = 0

    /**
     * When set, [fetchLeaderboard] suspends on this before doing any work -- the
     * hook tests use to hold a load in flight so they can prove switching tabs
     * cancels it. Cancelled waiters resume with a [kotlinx.coroutines.CancellationException].
     */
    var fetchGate: CompletableDeferred<Unit>? = null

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
        throwIfErrored()
        submitCalls += score
        submittedDisplayNames += displayName

        val existingBest = entriesByUser[userId]?.bestScore ?: Int.MIN_VALUE
        if (score <= existingBest) return false

        entriesByUser[userId] = LeaderboardEntry(
            userId = userId,
            displayName = displayName,
            bestScore = score,
            achievedAtMs = nowEpochMs,
        )
        return true
    }

    override suspend fun fetchLeaderboard(
        period: LeaderboardPeriod,
        nowEpochMs: Long,
        zone: ZoneId,
        limit: Int,
    ): List<LeaderboardEntry> {
        fetchAttempts++
        fetchGate?.await()
        throwIfErrored()

        val window = when (period) {
            LeaderboardPeriod.DAILY -> LeaderboardTimeWindows.daily(nowEpochMs)
            LeaderboardPeriod.WEEKLY -> LeaderboardTimeWindows.weekly(nowEpochMs)
            LeaderboardPeriod.ALL_TIME -> null
        }

        return entriesByUser.values
            .filter { window == null || it.achievedAtMs in window.startInclusiveMs until window.endExclusiveMs }
            .sortedByDescending { it.bestScore }
            .take(limit)
    }

    /** Seeds a row directly, bypassing the personal-best comparison -- for test setup. */
    fun seed(entry: LeaderboardEntry, nowEpochMs: Long, zone: ZoneId) {
        entriesByUser[entry.userId] = entry
    }

    private fun throwIfErrored() {
        nextError?.let { error -> nextError = null; throw error }
        persistentError?.let { throw it }
    }
}
