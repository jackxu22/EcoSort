package com.ecosort.app.data

import com.ecosort.app.data.local.DailyStatsDao
import com.ecosort.app.data.local.DailyStatsEntity
import com.ecosort.app.data.local.ScanRecordDao
import com.ecosort.app.data.local.ScanRecordEntity
import com.ecosort.app.data.local.UserStateDao
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.data.sync.UserIdentityProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The [UserIdentityProvider] the rest of the data layer is given: it answers
 * "who is this" exactly as [delegate] does, and before it answers it makes the
 * local rows agree with the answer.
 *
 * Every scan, day and profile on the device is filed under the id of whoever
 * made it, and every read asks for one id's rows. That is what makes a
 * sign-out consistent -- History, the day counters and the level all switch to
 * the guest together, and switch back together -- and what stops the sync
 * engine uploading one account's scans under the next account to sign in.
 * Nothing is deleted when the session changes; an account's rows simply stop
 * being the ones on screen until that account is back.
 *
 * Three kinds of row do change hands, all of them here, and all for the same
 * reason -- nobody could ever sign back in to see them otherwise:
 *
 * 1. **Rows from before owners existed** (schema v9 and earlier) carry
 *    [ScanRecordEntity.UNCLAIMED]. They go to whoever holds the device the
 *    first time this runs after the upgrade, so the update does not empty
 *    anybody's History.
 * 2. **What the device's guest collected** goes to the account that signs in.
 *    A guest has no cloud path, so signing in is the only way that progress is
 *    ever backed up, and a user who scanned for a week before making an
 *    account expects the account to start with that week in it. Afterwards the
 *    guest is empty again, which is what a signed-out phone then shows.
 * 3. **What an anonymous session collected** goes to whoever replaces it. An
 *    anonymous account that is *linked* keeps its UID and nothing moves; one
 *    that is signed out, or replaced because the credential already belonged
 *    to another account, is gone for good, so its rows follow the person: to
 *    the account they signed in to, or back to the device's guest.
 *
 * Wrapping the provider, rather than calling a "settle" step from each caller,
 * is what makes the ordering impossible to get wrong: the ledger, the
 * repositories and the sync engine cannot learn the current id without the
 * rows having been moved to it first. The work is done once per identity and
 * skipped afterwards, so a scan does not pay for it.
 *
 * @param guestId the device's guest id, whether or not it is the current
 *   identity -- [delegate] only reveals it while nobody is signed in.
 * @param inTransaction runs its block as one database transaction, so a
 *   half-moved history can never be read. Room's `withTransaction` in
 *   production; tests run the block directly.
 */
class LocalDataOwnership(
    private val delegate: UserIdentityProvider,
    private val guestId: () -> String,
    private val scanRecordDao: ScanRecordDao,
    private val dailyStatsDao: DailyStatsDao,
    private val userStateDao: UserStateDao,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit,
) : UserIdentityProvider {

    private val mutex = Mutex()

    /** The identity the rows were last made to agree with. */
    @Volatile
    private var settled: UserIdentity? = null

    override suspend fun currentIdentity(): UserIdentity = delegate.currentIdentity().also { settle(it) }

    /**
     * `distinctUntilChanged` because FirebaseAuth may report the same session
     * twice, and each emission restarts every query collected through this.
     */
    override fun observeIdentity(): Flow<UserIdentity> =
        delegate.observeIdentity().distinctUntilChanged().onEach { settle(it) }

    private suspend fun settle(identity: UserIdentity) {
        if (settled == identity) return
        mutex.withLock {
            val previous = settled
            if (previous == identity) return
            inTransaction {
                // Unclaimed rows keep their sync flag. On a phone that has only
                // ever had one account -- nearly all of them -- that account is
                // where they were uploaded, and queuing an install's whole
                // history again at the upgrade would be all cost and no gain.
                handOver(from = ScanRecordEntity.UNCLAIMED, to = identity.id, requeue = false)
                if (identity is UserIdentity.Firebase) handOver(from = guestId(), to = identity.id, requeue = true)
                if (previous is UserIdentity.Firebase && previous.isAnonymous && previous.id != identity.id) {
                    handOver(from = previous.id, to = identity.id, requeue = true)
                }
            }
            settled = identity
        }
    }

    /**
     * Moves everything [from] owns to [to].
     *
     * A day both of them have a row for is added up, not overwritten, and the
     * profiles are folded with [com.ecosort.app.model.UserState.absorbing]: the
     * two sides count different scans, and those scans now sit in one History.
     *
     * @param requeue see [ScanRecordDao.reassign].
     */
    private suspend fun handOver(from: String, to: String, requeue: Boolean) {
        scanRecordDao.reassign(fromUserId = from, toUserId = to, requeue = requeue)

        val days = dailyStatsDao.getAll(from)
        days.forEach { day ->
            val existing = dailyStatsDao.getByDate(to, day.date)
            dailyStatsDao.upsert(existing?.plus(day) ?: day.copy(userId = to))
        }
        if (days.isNotEmpty()) dailyStatsDao.deleteAll(from)

        val profile = userStateDao.getUserState(from)?.toModel() ?: return
        val existing = userStateDao.getUserState(to)?.toModel()
        userStateDao.upsert((existing?.absorbing(profile) ?: profile.copy(userId = to)).toEntity())
        userStateDao.delete(from)
    }

    private operator fun DailyStatsEntity.plus(other: DailyStatsEntity) = copy(
        plasticCount = plasticCount + other.plasticCount,
        paperCount = paperCount + other.paperCount,
        metalCount = metalCount + other.metalCount,
        glassCount = glassCount + other.glassCount,
        legacyOrganicCount = legacyOrganicCount + other.legacyOrganicCount,
        totalScans = totalScans + other.totalScans,
        correctCount = correctCount + other.correctCount,
        incorrectCount = incorrectCount + other.incorrectCount,
        eWasteCount = eWasteCount + other.eWasteCount,
    )
}
