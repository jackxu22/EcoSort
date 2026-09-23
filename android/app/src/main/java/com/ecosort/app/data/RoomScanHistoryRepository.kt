package com.ecosort.app.data

import com.ecosort.app.data.local.ScanRecordDao
import com.ecosort.app.data.sync.SyncScheduler
import com.ecosort.app.model.ScanRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room-backed scan history: reads straight from the database, writes through
 * [ScanLedger] so the record, the day's counters and the user profile land in
 * one transaction.
 *
 * Local-first in the strict sense: [record] returns as soon as the row is
 * durable on the device. Uploading is a *request* to WorkManager made after
 * that, never part of the write path, so a scan saved in a basement with no
 * signal is exactly as saved as one made on wifi.
 */
class RoomScanHistoryRepository(
    private val dao: ScanRecordDao,
    private val ledger: ScanLedger,
    private val syncScheduler: SyncScheduler,
) : ScanHistoryRepository {

    override val records: Flow<List<ScanRecord>> =
        dao.observeAll().map { entities -> entities.map { it.toModel() } }

    override fun observeRecords(fromEpochMs: Long?): Flow<List<ScanRecord>> =
        dao.observeScansAfter(fromEpochMs).map { entities -> entities.map { it.toModel() } }

    override val totalRecordCount: Flow<Int> = dao.observeCount()

    override val labelCounts: Flow<Map<String, Int>> =
        dao.observeLabelCounts().map { rows -> rows.associate { it.label to it.count } }

    override suspend fun record(scan: ScanRecord): Long {
        val id = ledger.recordScanTransaction(scan)
        // The row is written with is_synced = 0, so even if this enqueue is
        // dropped -- process death a millisecond later, WorkManager disabled --
        // the periodic catch-up still finds it. Scheduling is an optimisation
        // for latency, not the thing that makes the upload happen.
        syncScheduler.requestSync()
        return id
    }

    /**
     * Reverses [record] for [scan] (WBS 2.4.2's 5-second auto-log undo):
     * delegates to [ScanLedger.unrecordScanTransaction] so the row, the day's
     * counters and the profile are folded back out together, the same way
     * [record] folds them in.
     */
    override suspend fun undo(scan: ScanRecord) = ledger.unrecordScanTransaction(scan)

    /**
     * Local-only delete.
     *
     * The cloud copy is deliberately left in place: propagating a deletion needs
     * a tombstone (a `deleted` flag kept in sync and honoured on the way back
     * down), and without one a "delete" that removed the document remotely would
     * be undone by the next device that still had the row. Nothing in the
     * downstream path pulls scan history, so the row does not reappear here.
     */
    override suspend fun delete(id: Long) = dao.deleteById(id)

    override suspend fun deleteAll() = dao.deleteAll()
}
