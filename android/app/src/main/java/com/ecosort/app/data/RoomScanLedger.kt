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
            val rowId = scanRecordDao.insert(scan.toEntity())
            accumulateDay(date, category, scan.correctness)
            accumulateProfile(userId, category, scan.correctness, capturedAtEpochMs)
            rowId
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
        date: String,
        category: WasteCategory,
        correctness: Boolean?,
    ) {
        val delta = DailyStats.empty(date).afterScan(category, correctness)
        val updatedRows = dailyStatsDao.incrementFor(
            date = date,
            plasticDelta = delta.plasticCount,
            paperDelta = delta.paperCount,
            metalDelta = delta.metalCount,
            glassDelta = delta.glassCount,
            organicDelta = delta.organicCount,
            totalDelta = delta.totalScans,
            correctDelta = delta.correctCount,
            incorrectDelta = delta.incorrectCount,
        )
        if (updatedRows == 0) dailyStatsDao.upsert(delta.toEntity())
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
     */
    private suspend fun accumulateProfile(
        userId: String,
        category: WasteCategory,
        correctness: Boolean?,
        capturedAtEpochMs: Long,
    ) {
        val previous = userStateDao.getUserState(userId)?.toModel() ?: UserState.empty(userId)
        val next = previous.afterScan(category, correctness, capturedAtEpochMs, zone)
        userStateDao.upsert(next.toEntity())
    }
}
