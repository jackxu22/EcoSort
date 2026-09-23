package com.ecosort.app.data

import com.ecosort.app.model.DailyStats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [StatsRepository] for ViewModel unit tests.
 *
 * Backed by a date-keyed map rather than SQLite. [observeRange] filters the way
 * the real `BETWEEN` does -- ISO date keys sort chronologically -- and returns
 * oldest day first, matching [RoomStatsRepository]. Every range asked for is
 * recorded in [observedRanges] so a test can assert the ViewModel translated a
 * `TimeWindowFilter` into the right start/end dates: the aggregate boundary is
 * computed in the ViewModel and pushed down to the query, exactly as the epoch
 * bound is for the scan list, never applied to a fully-loaded table in memory.
 */
class FakeStatsRepository(
    initialDays: List<DailyStats> = emptyList(),
) : StatsRepository {

    private val dayRows = MutableStateFlow(initialDays.associateBy { it.date })

    /** Every `(start, end)` range [observeRange] was asked for, in call order. */
    val observedRanges = mutableListOf<Pair<String, String>>()

    /** Adds or replaces one day's aggregate, re-emitting every active range that covers it. */
    fun upsertDay(stats: DailyStats) {
        dayRows.update { it + (stats.date to stats) }
    }

    override fun observeDay(date: String): Flow<DailyStats> =
        dayRows.map { rows -> rows[date] ?: DailyStats.empty(date) }

    override fun observeRange(startDate: String, endDate: String): Flow<List<DailyStats>> {
        observedRanges += startDate to endDate
        return dayRows.map { rows ->
            rows.values.filter { it.date in startDate..endDate }.sortedBy { it.date }
        }
    }

    // HistoryViewModel never calls the recent-days helpers; they return every
    // stored day oldest-first so an incidental caller still gets a coherent list.
    override fun observeRecentDays(days: Int): Flow<List<DailyStats>> =
        dayRows.map { rows -> rows.values.sortedBy { it.date } }

    override suspend fun recentDays(days: Int): List<DailyStats> =
        dayRows.value.values.sortedBy { it.date }

    override suspend fun range(startDate: String, endDate: String): List<DailyStats> =
        dayRows.value.values.filter { it.date in startDate..endDate }.sortedBy { it.date }
}
