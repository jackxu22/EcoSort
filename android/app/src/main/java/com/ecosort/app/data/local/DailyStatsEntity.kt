package com.ecosort.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One local calendar day of sorting activity; the `daily_stats` row is what the
 * stats and impact screens read instead of re-aggregating `scan_records`.
 *
 * [date] is the ISO "YYYY-MM-DD" key produced by
 * [com.ecosort.app.model.DailyStats.Companion.dateKey] in the user's timezone.
 * Making it the primary key means a day can never exist twice, which is what
 * lets the sync engine upsert a row pulled from another device without a merge
 * step of its own.
 */
@Entity(tableName = "daily_stats")
data class DailyStatsEntity(
    @PrimaryKey
    val date: String,
    @ColumnInfo(name = "plastic_count")
    val plasticCount: Int = 0,
    @ColumnInfo(name = "paper_count")
    val paperCount: Int = 0,
    @ColumnInfo(name = "metal_count")
    val metalCount: Int = 0,
    @ColumnInfo(name = "glass_count")
    val glassCount: Int = 0,
    @ColumnInfo(name = "organic_count")
    val organicCount: Int = 0,
    @ColumnInfo(name = "total_scans")
    val totalScans: Int = 0,
    @ColumnInfo(name = "correct_count")
    val correctCount: Int = 0,
    @ColumnInfo(name = "incorrect_count")
    val incorrectCount: Int = 0,
)
