package com.ecosort.app.data

import com.ecosort.app.data.local.ScanRecordDao
import com.ecosort.app.data.sync.SyncApi
import com.ecosort.app.data.sync.SyncScheduler
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.data.sync.UserIdentityProvider
import com.ecosort.app.model.ScanRecord
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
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
 *
 * Every read is the current user's history and follows the session: signing
 * out or switching account swaps the rows on screen instead of leaving the
 * previous account's scans under the new one's name.
 */
class RoomScanHistoryRepository(
    private val dao: ScanRecordDao,
    private val ledger: ScanLedger,
    private val syncScheduler: SyncScheduler,
    private val identityProvider: UserIdentityProvider,
    private val syncApi: SyncApi,
) : ScanHistoryRepository {

    override val records: Flow<List<ScanRecord>> =
        forCurrentUser { userId -> dao.observeAll(userId) }.map { entities -> entities.map { it.toModel() } }

    override fun observeRecords(fromEpochMs: Long?): Flow<List<ScanRecord>> =
        forCurrentUser { userId -> dao.observeScansAfter(userId, fromEpochMs) }
            .map { entities -> entities.map { it.toModel() } }

    override val totalRecordCount: Flow<Int> = forCurrentUser { userId -> dao.observeCount(userId) }

    override val labelCounts: Flow<Map<String, Int>> =
        forCurrentUser { userId -> dao.observeLabelCounts(userId) }
            .map { rows -> rows.associate { it.label to it.count } }

    /**
     * Follows the identity, then the query behind it; `flatMapLatest` cancels
     * the previous user's query the moment the session changes.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> forCurrentUser(query: (userId: String) -> Flow<T>): Flow<T> =
        identityProvider.observeIdentity().flatMapLatest { identity -> query(identity.id) }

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
     *
     * The upload [record] asked for may already have run inside those five
     * seconds, so the cloud copy is withdrawn too.
     */
    override suspend fun undo(scan: ScanRecord) {
        ledger.unrecordScanTransaction(scan)
        forgetInCloud(scan)
    }

    /**
     * Deletes the row here and asks for its cloud copy to go with it.
     *
     * Both halves are needed now that an install's first sync restores scan
     * history: a document left behind would bring the scan back on the next
     * reinstall, or on a second phone. The local delete does not wait for the
     * cloud one, which is queued and sent whenever there is a connection.
     */
    override suspend fun delete(id: Long) {
        val row = dao.getById(id) ?: return
        dao.deleteById(id)
        forgetInCloud(row.toModel())
    }

    /** A guest's scans were never uploaded, so there is nothing to withdraw. */
    private suspend fun forgetInCloud(scan: ScanRecord) {
        val identity = identityProvider.currentIdentity()
        if (identity is UserIdentity.Firebase) syncApi.requestScanDeletion(identity.id, scan)
    }

    /** The current user's history only; anyone else's rows on this device stay. */
    override suspend fun deleteAll() = dao.deleteAll(identityProvider.currentIdentity().id)
}
