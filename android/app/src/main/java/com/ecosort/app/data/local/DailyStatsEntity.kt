package com.ecosort.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * One local calendar day of one user's sorting activity; the `daily_stats` row
 * is what the stats and impact screens read instead of re-aggregating
 * `scan_records`.
 *
 * [date] is the ISO "YYYY-MM-DD" key produced by
 * [com.ecosort.app.model.DailyStats.Companion.dateKey] in the user's timezone.
 * Together with [userId] it is the primary key (since schema v10; the day alone
 * before that), so a user's day can never exist twice, which is what lets the
 * sync engine upsert a row pulled from another device without a merge step of
 * its own -- while two accounts used on one phone each keep their own Tuesday.
 */
@Entity(tableName = "daily_stats", primaryKeys = ["user_id", "date"])
data class DailyStatsEntity(
    /**
     * Whose day this is: a Firebase UID, or the device-local guest id.
     * [ScanRecordEntity.UNCLAIMED] only on rows that predate schema v10.
     */
    @ColumnInfo(name = "user_id")
    val userId: String,
    val date: String,
    @ColumnInfo(name = "plastic_count")
    val plasticCount: Int = 0,
    @ColumnInfo(name = "paper_count")
    val paperCount: Int = 0,
    @ColumnInfo(name = "metal_count")
    val metalCount: Int = 0,
    @ColumnInfo(name = "glass_count")
    val glassCount: Int = 0,
    /**
     * Scans counted under ORGANIC before classes.yaml 0.9.0 removed that
     * category. A column still, but never written again, and not carried by
     * [com.ecosort.app.model.DailyStats]: SQLite only gained DROP COLUMN in
     * 3.35, newer than most of the API 26+ devices this app supports ship, and
     * rebuilding the table to lose a count nobody reads is more migration risk
     * than it is worth. A day rewritten from the model (a sync pull, say) comes
     * back with 0 here.
     */
    @ColumnInfo(name = "organic_count")
    val legacyOrganicCount: Int = 0,
    @ColumnInfo(name = "total_scans")
    val totalScans: Int = 0,
    @ColumnInfo(name = "correct_count")
    val correctCount: Int = 0,
    @ColumnInfo(name = "incorrect_count")
    val incorrectCount: Int = 0,
    /**
     * Batteries, since schema v6. Last because that is where
     * [EcoSortDatabase.MIGRATION_5_6] puts it; the default is declared so a
     * fresh install and a migrated one agree on the column.
     */
    @ColumnInfo(name = "e_waste_count", defaultValue = "0")
    val eWasteCount: Int = 0,
)
