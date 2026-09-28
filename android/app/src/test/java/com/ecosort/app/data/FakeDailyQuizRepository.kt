package com.ecosort.app.data

import com.ecosort.app.data.remote.dailyQuizDateKey
import com.ecosort.app.model.DailyQuizLeaderboardEntry
import com.ecosort.app.model.DailyQuizPayload
import kotlinx.coroutines.CompletableDeferred

/**
 * In-memory [DailyQuizRepository] for ViewModel unit tests.
 *
 * Unlike the retired [FakeLeaderboardRepository], [submitScore] is
 * unconditional -- there is no personal-best gate to model, matching
 * [FirestoreDailyQuizRepository][com.ecosort.app.data.remote.FirestoreDailyQuizRepository]'s
 * one-row-per-player-per-day upsert.
 */
class FakeDailyQuizRepository : DailyQuizRepository {

    /** What [fetchTodayQuiz] returns for [payload]'s own [DailyQuizPayload.dateKey]. */
    var payload: DailyQuizPayload? = null

    private val leaderboardByDateAndUser = mutableMapOf<String, DailyQuizLeaderboardEntry>()

    /** When set, the next call to any method throws this once, then clears it. */
    var nextError: Exception? = null

    /** When set, every [fetchTodayQuiz] call throws this and it is never cleared. */
    var persistentFetchError: Exception? = null

    /** How many times [fetchTodayQuiz] has been invoked -- for retry-count assertions. */
    var fetchAttempts: Int = 0

    /** Suspends [fetchTodayQuiz] on this before doing any work, for cancellation tests. */
    var fetchGate: CompletableDeferred<Unit>? = null

    /** Every score this fake was asked to submit, in order -- for call-count assertions. */
    val submittedScores = mutableListOf<Int>()

    /**
     * When set, *every* [fetchLeaderboard] call throws this and it is never
     * cleared -- the persistent-failure case [DailyQuizLeaderboardViewModel]'s
     * retry loop has to exhaust before surfacing an error.
     */
    var persistentLeaderboardError: Exception? = null

    /** How many times [fetchLeaderboard] has been invoked -- for retry-count assertions. */
    var leaderboardFetchAttempts: Int = 0

    /** Suspends [fetchLeaderboard] on this before doing any work, for cancellation tests. */
    var leaderboardFetchGate: CompletableDeferred<Unit>? = null

    override suspend fun fetchTodayQuiz(nowEpochMs: Long): DailyQuizPayload {
        fetchAttempts++
        fetchGate?.await()
        throwIfErrored()
        persistentFetchError?.let { throw it }
        val dateKey = dailyQuizDateKey(nowEpochMs)
        val today = payload
        if (today == null || today.dateKey != dateKey) {
            throw DailyQuizLoadException(
                failure = DailyQuizFailure.NOT_AVAILABLE,
                retryable = false,
                cause = IllegalStateException("No quiz seeded for $dateKey"),
            )
        }
        return today
    }

    override suspend fun submitScore(
        userId: String,
        displayName: String,
        score: Int,
        correctCount: Int,
        totalQuestions: Int,
        nowEpochMs: Long,
    ) {
        throwIfErrored()
        submittedScores += score
        val dateKey = dailyQuizDateKey(nowEpochMs)
        leaderboardByDateAndUser["${dateKey}_$userId"] = DailyQuizLeaderboardEntry(
            userId = userId,
            displayName = displayName,
            score = score,
            correctCount = correctCount,
            totalQuestions = totalQuestions,
            achievedAtMs = nowEpochMs,
        )
    }

    override suspend fun fetchLeaderboard(nowEpochMs: Long, limit: Int): List<DailyQuizLeaderboardEntry> {
        leaderboardFetchAttempts++
        leaderboardFetchGate?.await()
        throwIfErrored()
        persistentLeaderboardError?.let { throw it }
        val dateKey = dailyQuizDateKey(nowEpochMs)
        return leaderboardByDateAndUser
            .filterKeys { it.startsWith("${dateKey}_") }
            .values
            .sortedByDescending { it.score }
            .take(limit)
    }

    /** Seeds a row directly, bypassing [submitScore] -- for test setup. */
    fun seed(entry: DailyQuizLeaderboardEntry, nowEpochMs: Long) {
        val dateKey = dailyQuizDateKey(nowEpochMs)
        leaderboardByDateAndUser["${dateKey}_${entry.userId}"] = entry
    }

    private fun throwIfErrored() {
        nextError?.let { error -> nextError = null; throw error }
    }
}
