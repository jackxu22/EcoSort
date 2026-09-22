package com.ecosort.app.data

import com.ecosort.app.model.ScanRecord
import kotlinx.coroutines.flow.Flow

interface ScanHistoryRepository {
    /** All saved scans, newest first. */
    val records: Flow<List<ScanRecord>>

    /** Number of saved scans per raw model label. */
    val labelCounts: Flow<Map<String, Int>>

    /** Returns the id of the inserted row. */
    suspend fun record(scan: ScanRecord): Long

    /**
     * Reverses [record] for [scan] (`scan.id` must be the id that call
     * returned): deletes it and folds the same contribution back out of the
     * day's counters and the profile (WBS 2.4.2's 5-second auto-log undo).
     *
     * Unlike [delete], this is not a plain row removal -- [record] moved XP,
     * lifetime impact and the streak, and an undo that left those credited
     * would recreate the exact History/stats disagreement [ScanLedger] exists
     * to prevent.
     */
    suspend fun undo(scan: ScanRecord)

    suspend fun delete(id: Long)

    suspend fun deleteAll()
}
