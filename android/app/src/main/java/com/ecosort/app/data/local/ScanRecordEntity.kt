package com.ecosort.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One saved detection as Room stores it.
 *
 * [isSynced] is the outbound half of the sync ledger: a row is written with it
 * `false` and only flipped once the Firestore batch carrying it has committed,
 * so a sync that dies halfway re-sends the same rows instead of losing them.
 *
 * `(user_id, captured_at)` is indexed because the History tab's time-window
 * filters (WBS 2.6.2 / FR9) are range scans over one owner's rows -- `user_id =
 * :userId AND captured_at >= :from ORDER BY captured_at DESC`. Without the
 * index every filter change is a full table scan plus a sort, which is
 * invisible at a few dozen rows and unbearable at a few thousand. The index
 * moved the filtering into SQLite (schema v5, on `captured_at` alone until v10
 * gave every row an owner) instead of loading the whole table and filtering it
 * in memory in Compose.
 */
@Entity(tableName = "scan_records", indices = [Index("user_id", "captured_at")])
data class ScanRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val label: String,
    val confidence: Float,
    @ColumnInfo(name = "captured_at")
    val capturedAtEpochMs: Long,
    @ColumnInfo(name = "model_version")
    val modelVersion: String,
    /**
     * Which mode produced the row (WBS 2.6 / FR8), stored as the
     * [com.ecosort.app.model.ScanMode] enum's name. `NOT NULL DEFAULT 'QUICK'`
     * rather than nullable so the
     * v3 -> v4 migration can add it without a rewrite and every pre-existing
     * row -- all made in Quick Mode, the only mode that auto-saved -- gets a
     * truthful value for free. [com.ecosort.app.data.toModel] parses it back.
     */
    @ColumnInfo(name = "mode", defaultValue = "QUICK")
    val mode: String = "QUICK",
    /** Learn Mode guess outcome; NULL column for Quick Mode auto-scans. */
    val correctness: Boolean? = null,
    /** `false` until the row has been uploaded to Firestore. */
    @ColumnInfo(name = "is_synced", defaultValue = "0")
    val isSynced: Boolean = false,
    /**
     * Whose scan this is, since schema v10: a Firebase UID, or the device-local
     * guest id. Every read filters on it, which is what keeps one account's
     * history off the screen -- and out of the upload -- of the next one to
     * sign in on the same phone.
     *
     * [UNCLAIMED] only on rows written before v10, which had no owner; the
     * default is what [EcoSortDatabase.MIGRATION_9_10] back-fills them with,
     * and [com.ecosort.app.data.LocalDataOwnership] hands them to whoever
     * holds the device the first time it runs.
     */
    @ColumnInfo(name = "user_id", defaultValue = "")
    val userId: String,
) {
    companion object {
        /** The owner of a row nobody has claimed yet; never a real identity. */
        const val UNCLAIMED = ""
    }
}
