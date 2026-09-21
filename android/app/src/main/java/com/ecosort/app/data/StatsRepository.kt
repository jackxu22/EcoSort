package com.ecosort.app.data

import com.ecosort.app.model.DailyStats
import kotlinx.coroutines.flow.Flow

/**
 * Read side of the per-day aggregates (SCRUM-52).
 *
 * Nothing here re-scans `scan_records`: the counters were folded in when the
 * scan was persisted, so a month of history costs one indexed range query
 * instead of a full-table aggregate on every recomposition. Writes go through
 * [ScanLedger], deliberately not through this interface -- a screen should not
 * be able to edit a day's numbers.
 */
interface StatsRepository {

    /**
     * One calendar day. Emits an all-zero [DailyStats] instead of `null` while
     * the day has no row, so a screen shows "nothing sorted yet" rather than
     * branching on absence.
     */
    fun observeDay(date: String): Flow<DailyStats>

    /** Inclusive on both ends, oldest day first. */
    fun observeRange(startDate: String, endDate: String): Flow<List<DailyStats>>

    /**
     * The last [days] days including today, oldest first.
     *
     * "Today" is resolved when the flow is collected rather than when the
     * function is called, so a screen left open across midnight starts reading
     * the new day on its next collection instead of one day behind.
     */
    fun observeRecentDays(days: Int = RECENT_DAYS): Flow<List<DailyStats>>

    /** One-shot counterpart of [observeRecentDays], for callers already off the main thread. */
    suspend fun recentDays(days: Int = RECENT_DAYS): List<DailyStats>

    suspend fun range(startDate: String, endDate: String): List<DailyStats>

    companion object {
        /** Default window; matches the range the sync engine recovers from the cloud. */
        const val RECENT_DAYS = 30
    }
}
