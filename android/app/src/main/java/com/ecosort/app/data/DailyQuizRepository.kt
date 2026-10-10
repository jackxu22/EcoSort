package com.ecosort.app.data

import com.ecosort.app.model.DailyQuizLeaderboardEntry
import com.ecosort.app.model.DailyQuizPayload
import com.ecosort.app.model.DailyQuizPeriod

/**
 * The cloud-synced Daily Quiz (WBS 2.4.4, SCRUM-60), replacing the
 * Multi-Sort Challenge's [LeaderboardRepository].
 *
 * There is no client-side question generation and no client-side "personal
 * best" gate here, unlike the Challenge it replaces: [fetchTodayQuiz] always
 * returns whatever the cloud published for the caller's current UTC day, and
 * [submitScore] always records the just-completed attempt as that day's
 * score for the player -- a Daily Quiz has exactly one attempt worth showing
 * per day, so there is nothing to compare a new run against before deciding
 * whether to write it.
 */
interface DailyQuizRepository {

    /**
     * Today's question set, keyed by the UTC calendar day containing
     * [nowEpochMs].
     *
     * Throws [DailyQuizLoadException] with [DailyQuizFailure.NOT_AVAILABLE]
     * when nothing has been published for today yet -- distinct from a
     * network failure, since retrying a request that already reached the
     * server cannot make a document exist that was never written.
     */
    suspend fun fetchTodayQuiz(nowEpochMs: Long): DailyQuizPayload

    /**
     * Records this run as [userId]'s Daily Quiz result for the UTC day
     * containing [nowEpochMs], overwriting whatever that day already held for
     * them.
     */
    suspend fun submitScore(
        userId: String,
        displayName: String,
        score: Int,
        correctCount: Int,
        totalQuestions: Int,
        nowEpochMs: Long,
    )

    /**
     * The top [limit] rows of the [period] Daily Quiz leaderboard, highest
     * score first -- today's ranking for [DailyQuizPeriod.DAILY], or the
     * current ISO-8601 week's (UTC) summed ranking for
     * [DailyQuizPeriod.WEEKLY].
     *
     * Backed by Firestore's persistent disk cache the same way the retired
     * [LeaderboardRepository.fetchLeaderboard] was: an offline query is served
     * from the last-synced cache rather than failing outright.
     */
    suspend fun fetchLeaderboard(
        nowEpochMs: Long,
        limit: Int = DEFAULT_LIMIT,
        period: DailyQuizPeriod = DailyQuizPeriod.DAILY,
    ): List<DailyQuizLeaderboardEntry>

    companion object {
        const val DEFAULT_LIMIT = 50
    }
}

/** Failures callers can handle without depending on Firebase exception types. */
enum class DailyQuizFailure { NETWORK, ACCESS_DENIED, SIGN_IN_REQUIRED, CONFIGURATION, NOT_AVAILABLE, UNKNOWN }

class DailyQuizLoadException(
    val failure: DailyQuizFailure,
    val retryable: Boolean = false,
    cause: Throwable,
) : Exception(cause.message, cause)
