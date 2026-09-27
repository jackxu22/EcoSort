package com.ecosort.app.data

import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.ZoneId

/**
 * The global Multi-Sort Challenge leaderboard (WBS 2.4.4/2.5, SCRUM-60/99).
 *
 * Global scope only, by design -- there is no class or friends-group
 * leaderboard to filter by. Each user is represented by exactly one row, their
 * personal best: [submitScore] overwrites it only when the new run beats the
 * stored best, which is both the write-reduction the ticket asked for and what
 * makes [fetchLeaderboard]'s Daily/Weekly slices meaningful -- a Daily
 * leaderboard row is a user who *set* their personal best today, not one who
 * merely played today.
 *
 * Daily and Weekly use UTC calendar windows on every device. [ZoneId] remains
 * in the API for compatibility with callers and legacy score metadata.
 */
interface LeaderboardRepository {

    /**
     * Records one completed challenge run, but only if it beats [userId]'s
     * current personal best (or they have none yet). Returns `true` when the
     * write happened -- the caller's cue to celebrate a new personal best --
     * and `false` when the existing best stood and nothing was written.
     */
    suspend fun submitScore(
        userId: String,
        displayName: String,
        score: Int,
        nowEpochMs: Long,
        zone: ZoneId,
    ): Boolean

    /**
     * The top [limit] personal-best rows for [period], highest score first.
     *
     * Backed by Firestore's persistent disk cache (enabled by default, see
     * [com.ecosort.app.data.remote.FirebaseProvider.firestore]): a query made
     * while offline is served from the last-synced cache automatically rather
     * than failing, so the leaderboard screen degrades to "possibly stale"
     * instead of "broken" with no extra code here.
     */
    suspend fun fetchLeaderboard(
        period: LeaderboardPeriod,
        nowEpochMs: Long,
        zone: ZoneId,
        limit: Int = DEFAULT_LIMIT,
    ): List<LeaderboardEntry>

    companion object {
        const val DEFAULT_LIMIT = 50
    }
}

/** Failures callers can handle without depending on Firebase exception types. */
enum class LeaderboardFailure { NETWORK, ACCESS_DENIED, SIGN_IN_REQUIRED, CONFIGURATION, UNKNOWN }

class LeaderboardLoadException(
    val failure: LeaderboardFailure,
    val retryable: Boolean = false,
    cause: Throwable,
) : Exception(cause.message, cause)
