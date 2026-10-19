package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Read/write access to the per-day aggregates, one user's at a time: like
 * [ScanRecordDao], every query names the owner whose days it means.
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
     * Adds the given deltas to one of [userId]'s days in a single statement.
     * Every delta may be `0`, which is how a scan that only touches one
     * material bucket is expressed.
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
            e_waste_count = e_waste_count + :eWasteDelta,
            total_scans = total_scans + :totalDelta,
            correct_count = correct_count + :correctDelta,
            incorrect_count = incorrect_count + :incorrectDelta
        WHERE user_id = :userId AND date = :date
        """
    )
    suspend fun incrementFor(
        userId: String,
        date: String,
        plasticDelta: Int,
        paperDelta: Int,
        metalDelta: Int,
        glassDelta: Int,
        eWasteDelta: Int,
        totalDelta: Int,
        correctDelta: Int,
        incorrectDelta: Int,
    ): Int

    /** One day, or `null` while it has no row; emits again whenever the day changes. */
    @Query("SELECT * FROM daily_stats WHERE user_id = :userId AND date = :date")
    fun observeByDate(userId: String, date: String): Flow<DailyStatsEntity?>

    @Query("SELECT * FROM daily_stats WHERE user_id = :userId AND date = :date")
    suspend fun getByDate(userId: String, date: String): DailyStatsEntity?

    /** Inclusive on both ends, oldest day first -- the order a chart wants. */
    @Query(
        """
        SELECT * FROM daily_stats
        WHERE user_id = :userId AND date BETWEEN :startDate AND :endDate ORDER BY date ASC
        """
    )
    fun observeRange(userId: String, startDate: String, endDate: String): Flow<List<DailyStatsEntity>>

    /** One-shot read of the same range, for callers already off the main thread. */
    @Query(
        """
        SELECT * FROM daily_stats
        WHERE user_id = :userId AND date BETWEEN :startDate AND :endDate ORDER BY date ASC
        """
    )
    suspend fun getRange(userId: String, startDate: String, endDate: String): List<DailyStatsEntity>

    /** Every day [userId] has a row for, oldest first. */
    @Query("SELECT * FROM daily_stats WHERE user_id = :userId ORDER BY date ASC")
    suspend fun getAll(userId: String): List<DailyStatsEntity>

    @Query("DELETE FROM daily_stats WHERE user_id = :userId")
    suspend fun deleteAll(userId: String)
}
