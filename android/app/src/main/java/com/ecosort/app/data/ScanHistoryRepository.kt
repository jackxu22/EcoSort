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

    suspend fun delete(id: Long)

    suspend fun deleteAll()
}
