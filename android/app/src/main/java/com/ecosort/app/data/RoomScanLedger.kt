package com.ecosort.app.data

import androidx.room.withTransaction
import com.ecosort.app.data.local.DailyStatsDao
import com.ecosort.app.data.local.EcoSortDatabase
import com.ecosort.app.data.local.ScanRecordDao
import com.ecosort.app.data.local.UserStateDao
import com.ecosort.app.data.sync.UserIdentityProvider
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import com.ecosort.app.model.WasteCategory
import java.time.ZoneId

/**
 * Room-backed [ScanLedger]: one transaction, three tables.
 *
 * The transaction is the point of the class. `withTransaction` pins all three
 * writes to Room's single writer connection, so the profile's read-modify-write
 * cannot interleave with another scan being persisted, and a failure anywhere
 * rolls the whole thing back -- History, the day's counters and the streak can
 * never disagree about whether a scan happened.
 */
class RoomScanLedger(
    private val database: EcoSortDatabase,
    private val scanRecordDao: ScanRecordDao,
    private val dailyStatsDao: DailyStatsDao,
    private val userStateDao: UserStateDao,
    private val identityProvider: UserIdentityProvider,
    /** The user's zone: it decides both the day a scan belongs to and what "yesterday" means. */
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ScanLedger {

    /**
     * What [unrecordScanTransaction] needs to reverse the streak fields that
     * [UserState.afterScan] can't express as a running total: the profile
     * exactly as it stood the instant before a given scan folded into it. See
     * [UserState.afterUndoingScan] for why XP and lifetime impact don't need
     * this at all -- they're subtracted straight from whatever the profile
     * currently holds.
     *
     * In memory only, on purpose: the undo affordance this backs
     * ([ScanViewModel]'s 5-second window) never survives a process restart
     * either, so persisting this would outlive every caller that could ever
     * read it. Bounded by [MAX_PENDING_RECEIPTS] rather than left to grow for
     * the life of the process -- a receipt nobody claims within the undo
     * window is simply never claimed, and the eldest ones are the safest to
     * drop first.
     */
    private val pendingReceipts = object : LinkedHashMap<Long, UserState>(
        MAX_PENDING_RECEIPTS,
        0.75f,
        /* accessOrder = */ false,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, UserState>) =
            size > MAX_PENDING_RECEIPTS
    }

    override suspend fun recordScanTransaction(scan: ScanRecord): Long {
        // Resolved *before* the transaction opens. Reading the identity can
        // touch FirebaseAuth, and holding an exclusive database transaction
        // across anything that may block is how an offline-first app earns an
        // ANR when every other write queues up behind it.
        val userId = identityProvider.currentIdentity().id
        val category = WasteCategory.fromLabel(scan.label)
        // The day, the streak and `last_active_at` all come from when the scan was
        // *taken*, not from when it reached the database: a detection captured at
        // 23:59 and persisted a second later still belongs to the day the user was
        // holding the phone, and the three tables have to agree on which day that
        // was or the stats screen and the streak badge contradict each other.
        val capturedAtEpochMs = scan.capturedAt.toEpochMilli()
        val date = DailyStats.dateKey(scan.capturedAt, zone)

        return database.withTransaction {
            // isSynced defaults to false, so the sync engine picks the row up.
            val rowId = scanRecordDao.insert(scan.toEntity(userId))
            accumulateDay(userId, date, category, scan.correctness)
            val previousProfile = accumulateProfile(userId, category, scan.correctness, capturedAtEpochMs)
            synchronized(pendingReceipts) { pendingReceipts[rowId] = previousProfile }
            rowId
        }
    }

    override suspend fun unrecordScanTransaction(scan: ScanRecord) {
        val userId = identityProvider.currentIdentity().id
        val category = WasteCategory.fromLabel(scan.label)
        val capturedAtEpochMs = scan.capturedAt.toEpochMilli()
        val date = DailyStats.dateKey(scan.capturedAt, zone)
        // Claimed (removed) here, not just read: an undo is one-shot, and a
        // second call for the same row -- there shouldn't be one, but the row
        // is already gone by then regardless -- must not reverse the profile
        // twice.
        val previousProfile = synchronized(pendingReceipts) { pendingReceipts.remove(scan.id) }

        database.withTransaction {
            scanRecordDao.deleteById(scan.id)
            reverseDay(userId, date, category, scan.correctness)
            if (previousProfile != null) {
                reverseProfile(userId, category, scan.correctness, capturedAtEpochMs, previousProfile)
            }
            // else: this process has no receipt for the row -- the undo window
            // technically stayed open longer than five seconds, or the process
            // restarted in between. The row is still deleted either way, which
            // is what "undo" promised; leaving the profile alone is the safer
            // failure than guessing at a reversal with nothing to check it
            // against.
        }
    }

    /**
     * Adds this scan to the day's counters.
     *
     * [DailyStatsDao.incrementFor] is a single `UPDATE ... SET x = x + ?`, so
     * SQLite applies the delta rather than this code writing back a value it
     * read a moment ago. When it reports `0` rows the day has no row yet, and
     * the same fold that produced the deltas *is* the seed row -- one source of
     * truth for what a scan contributes, whether the day is new or not.
     */
    private suspend fun accumulateDay(
        userId: String,
        date: String,
        category: WasteCategory,
        correctness: Boolean?,
    ) {
        val delta = DailyStats.empty(date).afterScan(category, correctness)
        val updatedRows = dailyStatsDao.incrementFor(
            userId = userId,
            date = date,
            plasticDelta = delta.plasticCount,
            paperDelta = delta.paperCount,
            metalDelta = delta.metalCount,
            glassDelta = delta.glassCount,
            eWasteDelta = delta.eWasteCount,
            totalDelta = delta.totalScans,
            correctDelta = delta.correctCount,
            incorrectDelta = delta.incorrectCount,
        )
        if (updatedRows == 0) dailyStatsDao.upsert(delta.toEntity(userId))
    }

    /**
     * Folds the scan into the profile: XP, level, lifetime CO2 and water, and
     * the streak. All the rules live on [UserState] so they can be tested
     * without a database; this only supplies the previous row and stores the
     * next one.
     *
     * The read-modify-write is safe because it runs inside the transaction:
     * Room hands the whole block to a single writer connection, so no second
     * scan can read the same old profile and overwrite this one.
     *
     * @return the profile as it stood *before* this scan, so
     * [recordScanTransaction] can hand it to [pendingReceipts] for a possible
     * later undo.
     */
    private suspend fun accumulateProfile(
        userId: String,
        category: WasteCategory,
        correctness: Boolean?,
        capturedAtEpochMs: Long,
    ): UserState {
        val previous = userStateDao.getUserState(userId)?.toModel() ?: UserState.empty(userId)
        val next = previous.afterScan(category, correctness, capturedAtEpochMs, zone)
        userStateDao.upsert(next.toEntity())
        return previous
    }

    /**
     * [accumulateDay]'s inverse: the same delta, subtracted. `incrementFor` is
     * a single `UPDATE ... SET x = x + ?`, so this is exact and commutative
     * regardless of what other scans have landed on the same day since --
     * unlike the profile, the day's counters never needed a snapshot to undo.
     *
     * A `0` row count (the day's row is gone, or was never created) is not
     * treated as an error: [unrecordScanTransaction] tolerates a day it can no
     * longer find rather than failing the whole undo over a bucket that,
     * either way, no longer credits this scan.
     */
    private suspend fun reverseDay(
        userId: String,
        date: String,
        category: WasteCategory,
        correctness: Boolean?,
    ) {
        val delta = DailyStats.empty(date).afterScan(category, correctness)
        dailyStatsDao.incrementFor(
            userId = userId,
            date = date,
            plasticDelta = -delta.plasticCount,
            paperDelta = -delta.paperCount,
            metalDelta = -delta.metalCount,
            glassDelta = -delta.glassCount,
            eWasteDelta = -delta.eWasteCount,
            totalDelta = -delta.totalScans,
            correctDelta = -delta.correctCount,
            incorrectDelta = -delta.incorrectCount,
        )
    }

    /**
     * [accumulateProfile]'s inverse, given the receipt that call produced.
     * Reads the *current* profile rather than trusting [previousProfile]
     * verbatim -- see [UserState.afterUndoingScan] for why that matters when a
     * second scan has landed in between.
     */
    private suspend fun reverseProfile(
        userId: String,
        category: WasteCategory,
        correctness: Boolean?,
        capturedAtEpochMs: Long,
        previousProfile: UserState,
    ) {
        val current = userStateDao.getUserState(userId)?.toModel() ?: return
        val reversed = current.afterUndoingScan(
            category = category,
            correctness = correctness,
            scanCapturedAtEpochMs = capturedAtEpochMs,
            previousStreak = previousProfile.currentStreak,
            previousLongestStreak = previousProfile.longestStreak,
            previousLastActiveTimestamp = previousProfile.lastActiveTimestamp,
        )
        userStateDao.upsert(reversed.toEntity())
    }

    private companion object {
        const val MAX_PENDING_RECEIPTS = 50
    }
}
