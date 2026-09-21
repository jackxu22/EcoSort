package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class LabelCount(val label: String, val count: Int)

@Dao
interface ScanRecordDao {
    @Insert
    suspend fun insert(record: ScanRecordEntity): Long

    @Query("SELECT * FROM scan_records ORDER BY captured_at DESC")
    fun observeAll(): Flow<List<ScanRecordEntity>>

    @Query("SELECT label, COUNT(*) AS count FROM scan_records GROUP BY label")
    fun observeLabelCounts(): Flow<List<LabelCount>>

    @Query("DELETE FROM scan_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM scan_records")
    suspend fun deleteAll()

    /**
     * The oldest not-yet-uploaded rows, capped at [limit] so one sync run cannot
     * grow an unbounded Firestore batch after a long stretch offline.
     *
     * Oldest first matters: a device that keeps hitting the cap still drains its
     * backlog in the order the scans happened, which keeps the cloud history
     * complete from the front instead of full of holes.
     */
    @Query("SELECT * FROM scan_records WHERE is_synced = 0 ORDER BY captured_at ASC, id ASC LIMIT :limit")
    suspend fun getUnsyncedRecords(limit: Int): List<ScanRecordEntity>

    /**
     * Flags rows as uploaded. Only ever called after the Firestore batch that
     * carried them committed, so a crash between the two leaves the rows
     * unsynced and the next run resends them -- duplicates in the cloud, never
     * gaps in it.
     */
    @Query("UPDATE scan_records SET is_synced = 1 WHERE id IN (:ids)")
    suspend fun markAsSynced(ids: List<Long>)
}
