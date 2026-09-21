package com.ecosort.app.data

import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.model.UserState
import kotlinx.coroutines.flow.Flow

/**
 * Read/write access to the gamification + impact profile (SCRUM-52).
 *
 * Screens collect [observeCurrentUserState] and never ask who the current user
 * is: the identity (Firebase UID or device-local guest) is a data-layer detail,
 * and leaking it upward would put a sign-in branch into every ViewModel that
 * wants to show a streak.
 */
interface UserRepository {

    /**
     * The profile for one user id. Emits a zeroed [UserState] rather than
     * `null` before the first scan, so a fresh install reads "level 1, no
     * streak" without the UI deciding what absence looks like.
     */
    fun observeUserState(userId: String): Flow<UserState>

    /** [observeUserState] for whoever the device currently belongs to. */
    fun observeCurrentUserState(): Flow<UserState>

    suspend fun userState(userId: String): UserState?

    /** One-shot read for the current identity; a zeroed profile when none exists yet. */
    suspend fun currentUserState(): UserState

    suspend fun currentIdentity(): UserIdentity

    /**
     * Stores [state] verbatim.
     *
     * Exposed for the sync engine's merge path and for tests; ordinary progress
     * changes go through [ScanLedger], which owns the rules for how a scan
     * moves these numbers.
     */
    suspend fun upsertUserState(state: UserState)
}
