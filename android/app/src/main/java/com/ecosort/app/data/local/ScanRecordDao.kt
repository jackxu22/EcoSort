package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class LabelCount(val label: String, val count: Int)

/**
 * Every read takes the owner's id (schema v10): the table holds the scans of
 * everyone who has used this phone, and a query that forgot to say whose it
 * wanted would show one account's history to the next.
 */
@Dao
interface ScanRecordDao {
    @Insert
    suspend fun insert(record: ScanRecordEntity): Long

    /** For rows restored from the cloud, which arrive a few hundred at a time. */
    @Insert
    suspend fun insertAll(records: List<ScanRecordEntity>)

    @Query("SELECT * FROM scan_records WHERE id = :id")
    suspend fun getById(id: Long): ScanRecordEntity?

    @Query("SELECT * FROM scan_records WHERE user_id = :userId ORDER BY captured_at DESC")
    fun observeAll(userId: String): Flow<List<ScanRecordEntity>>

    /** One-shot counterpart of [observeAll], for callers already off the main thread. */
    @Query("SELECT * FROM scan_records WHERE user_id = :userId ORDER BY captured_at DESC")
    suspend fun getAll(userId: String): List<ScanRecordEntity>

    /**
     * [userId]'s scans captured at or after [fromEpochMs], newest first
     * (WBS 2.6.2 / FR9).
     *
     * This is the History tab's time-window filter, computed in SQLite rather
     * than by loading the whole table and filtering it in Compose. A `null`
     * [fromEpochMs] means "no lower bound" -- ALL_TIME -- and the
     * `:fromEpochMs IS NULL OR` guard lets one query serve every window instead
     * of a branch per filter. The range scan rides the `(user_id, captured_at)`
     * index.
     */
    @Query(
        """
        SELECT * FROM scan_records
        WHERE user_id = :userId AND (:fromEpochMs IS NULL OR captured_at >= :fromEpochMs)
        ORDER BY captured_at DESC
        """
    )
    fun observeScansAfter(userId: String, fromEpochMs: Long?): Flow<List<ScanRecordEntity>>

    /**
     * Total number of [userId]'s saved scans, used to tell a globally empty
     * History apart from one that is empty only for the selected window
     * (WBS 2.6.2 / FR9).
     */
    @Query("SELECT COUNT(*) FROM scan_records WHERE user_id = :userId")
    fun observeCount(userId: String): Flow<Int>

    @Query("SELECT label, COUNT(*) AS count FROM scan_records WHERE user_id = :userId GROUP BY label")
    fun observeLabelCounts(userId: String): Flow<List<LabelCount>>

    @Query("DELETE FROM scan_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM scan_records WHERE user_id = :userId")
    suspend fun deleteAll(userId: String)

    /**
     * [userId]'s oldest not-yet-uploaded rows, capped at [limit] so one sync
     * run cannot grow an unbounded Firestore batch after a long stretch offline.
     *
     * Oldest first matters: a device that keeps hitting the cap still drains its
     * backlog in the order the scans happened, which keeps the cloud history
     * complete from the front instead of full of holes.
     *
     * Only this user's rows: a scan somebody else made on this phone and never
     * uploaded waits for *their* next sign-in rather than going up under
     * whichever account happens to be syncing.
     */
    @Query(
        """
        SELECT * FROM scan_records
        WHERE user_id = :userId AND is_synced = 0
        ORDER BY captured_at ASC, id ASC LIMIT :limit
        """
    )
    suspend fun getUnsyncedRecords(userId: String, limit: Int): List<ScanRecordEntity>

    /**
     * Flags rows as uploaded. Only ever called after the Firestore batch that
     * carried them committed, so a crash between the two leaves the rows
     * unsynced and the next run resends them -- duplicates in the cloud, never
     * gaps in it.
     */
    @Query("UPDATE scan_records SET is_synced = 1 WHERE id IN (:ids)")
    suspend fun markAsSynced(ids: List<Long>)

    /**
     * Hands every row [fromUserId] owns to [toUserId]; see
     * [com.ecosort.app.data.LocalDataOwnership] for when that happens.
     *
     * @param requeue also flag the rows as not uploaded. Whatever cloud path
     *   they reached under the old owner, it was not the new owner's, and the
     *   sync engine only uploads what this flag says it has not.
     * @return rows moved.
     */
    @Query(
        """
        UPDATE scan_records
        SET user_id = :toUserId, is_synced = CASE WHEN :requeue THEN 0 ELSE is_synced END
        WHERE user_id = :fromUserId
        """
    )
    suspend fun reassign(fromUserId: String, toUserId: String, requeue: Boolean): Int
}
