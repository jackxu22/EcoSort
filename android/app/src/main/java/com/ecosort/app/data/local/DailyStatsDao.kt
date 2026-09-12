package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Read/write access to the per-day aggregates.
 *
 * Two write shapes on purpose:
 *
 * - [incrementFor] is a single `UPDATE ... SET x = x + ?`, so the counters are
 *   advanced by SQLite itself. Two scans persisted at the same instant cannot
 *   read the same old value and overwrite each other, which is exactly what a
 *   read-modify-write would do;
 * - [upsert] seeds the row the first time a day is seen, and is what the sync
 *   engine uses to store a day pulled from another device.
 *
 * [incrementFor] returns the number of rows it touched, so callers can tell
 * "day already existed" from "day is new" without a separate read.
 */
@Dao
interface DailyStatsDao {

    @Upsert
    suspend fun upsert(stats: DailyStatsEntity)

    @Upsert
    suspend fun upsertAll(stats: List<DailyStatsEntity>)

    /**
     * Adds the given deltas to one day in a single statement. Every delta may be
     * `0`, which is how a scan that only touches one material bucket is expressed.
     *
     * @return rows updated; `0` means the day has no row yet.
     */
    @Query(
        """
        UPDATE daily_stats SET
            plastic_count = plastic_count + :plasticDelta,
            paper_count = paper_count + :paperDelta,
            metal_count = metal_count + :metalDelta,
            glass_count = glass_count + :glassDelta,
            organic_count = organic_count + :organicDelta,
            total_scans = total_scans + :totalDelta,
            correct_count = correct_count + :correctDelta,
            incorrect_count = incorrect_count + :incorrectDelta
        WHERE date = :date
        """
    )
    suspend fun incrementFor(
        date: String,
        plasticDelta: Int,
        paperDelta: Int,
        metalDelta: Int,
        glassDelta: Int,
        organicDelta: Int,
        totalDelta: Int,
        correctDelta: Int,
        incorrectDelta: Int,
    ): Int

    /** One day, or `null` while it has no row; emits again whenever the day changes. */
    @Query("SELECT * FROM daily_stats WHERE date = :date")
    fun observeByDate(date: String): Flow<DailyStatsEntity?>

    @Query("SELECT * FROM daily_stats WHERE date = :date")
    suspend fun getByDate(date: String): DailyStatsEntity?

    /** Inclusive on both ends, oldest day first -- the order a chart wants. */
    @Query("SELECT * FROM daily_stats WHERE date BETWEEN :startDate AND :endDate ORDER BY date ASC")
    fun observeRange(startDate: String, endDate: String): Flow<List<DailyStatsEntity>>

    /** One-shot read of the same range, for callers already off the main thread. */
    @Query("SELECT * FROM daily_stats WHERE date BETWEEN :startDate AND :endDate ORDER BY date ASC")
    suspend fun getRange(startDate: String, endDate: String): List<DailyStatsEntity>

    @Query("DELETE FROM daily_stats")
    suspend fun deleteAll()
}
