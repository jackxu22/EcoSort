package com.ecosort.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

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
    /** Learn Mode guess outcome; NULL column for Quick Mode auto-scans. */
    val correctness: Boolean? = null,
)
