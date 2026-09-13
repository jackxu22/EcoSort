package com.ecosort.app.data

import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [UserRepository] for ViewModel unit tests.
 *
 * Shaped like [RoomUserRepository] on the two points a ViewModel can observe:
 * profiles are keyed by user id and kept side by side, and
 * [observeCurrentUserState] re-targets when the identity changes -- so a test can
 * sign in mid-collection and see the stream swap profiles the way it does in the
 * app, instead of silently continuing to emit the guest's numbers.
 *
 * [foldScan] is the seam that makes the level-up event testable without a
 * database. On the real write path `RoomScanLedger` folds every saved scan into
 * the profile inside its transaction; wiring this fake to
 * [FakeScanHistoryRepository]'s `onRecorded` hook reproduces that coupling, so a
 * scan driven through [ScanViewModel] moves XP here exactly as it moves the row
 * in Room.
 */
class FakeUserRepository(
    identity: UserIdentity = UserIdentity.Guest(DEFAULT_GUEST_ID),
) : UserRepository {

    private val identityFlow = MutableStateFlow(identity)

    /** userId -> profile. Absent users read back as a zeroed [UserState.empty]. */
    private val profiles = MutableStateFlow<Map<String, UserState>>(emptyMap())

    /** The id the stream is currently pointed at, so a test can seed that profile. */
    val currentUserId: String get() = identityFlow.value.id

    override fun observeUserState(userId: String): Flow<UserState> =
        profiles.map { it[userId] ?: UserState.empty(userId) }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeCurrentUserState(): Flow<UserState> =
        identityFlow.flatMapLatest { identity -> observeUserState(identity.id) }

    override suspend fun userState(userId: String): UserState? = profiles.value[userId]

    override suspend fun currentUserState(): UserState =
        profiles.value[currentUserId] ?: UserState.empty(currentUserId)

    override suspend fun currentIdentity(): UserIdentity = identityFlow.value

    override suspend fun upsertUserState(state: UserState) {
        profiles.update { it + (state.userId to state) }
    }

    /** Switches the stream to a signed-in account, the way a FirebaseAuth listener would. */
    fun signIn(uid: String) {
        identityFlow.value = UserIdentity.Firebase(uid)
    }

    /** Back to the device-local guest profile. */
    fun signOut() {
        identityFlow.value = UserIdentity.Guest(DEFAULT_GUEST_ID)
    }

    /**
     * Folds [scan] into the current profile through the same [UserState.afterScan]
     * the ledger calls, then re-emits so any collector sees the new level.
     */
    fun foldScan(scan: ScanRecord, zone: ZoneId) {
        val userId = currentUserId
        val previous = profiles.value[userId] ?: UserState.empty(userId)
        val next = previous.afterScan(
            category = scan.category,
            correctness = scan.correctness,
            nowEpochMs = scan.capturedAt.toEpochMilli(),
            zone = zone,
        )
        profiles.update { it + (next.userId to next) }
    }

    private companion object {
        const val DEFAULT_GUEST_ID = "guest-device-1"
    }
}
