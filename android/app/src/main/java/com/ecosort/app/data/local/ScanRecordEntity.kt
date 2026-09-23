package com.ecosort.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One saved detection as Room stores it.
 *
 * [isSynced] is the outbound half of the sync ledger: a row is written with it
 * `false` and only flipped once the Firestore batch carrying it has committed,
 * so a sync that dies halfway re-sends the same rows instead of losing them.
 */
@Entity(tableName = "scan_records")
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
)
