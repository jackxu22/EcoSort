package com.ecosort.app.data

import com.ecosort.app.data.local.DailyStatsDao
import com.ecosort.app.model.DailyStats
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

class RoomStatsRepository(
    private val dao: DailyStatsDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : StatsRepository {

    override fun observeDay(date: String): Flow<DailyStats> =
        dao.observeByDate(date).map { entity -> entity?.toModel() ?: DailyStats.empty(date) }

    override fun observeRange(startDate: String, endDate: String): Flow<List<DailyStats>> =
        dao.observeRange(startDate, endDate).map { rows -> rows.map { it.toModel() } }

    override fun observeRecentDays(days: Int): Flow<List<DailyStats>> = flow {
        val (start, end) = recentWindow(days)
        emitAll(observeRange(start, end))
    }

    override suspend fun recentDays(days: Int): List<DailyStats> {
        val (start, end) = recentWindow(days)
        return range(start, end)
    }

    override suspend fun range(startDate: String, endDate: String): List<DailyStats> =
        dao.getRange(startDate, endDate).map { it.toModel() }

    /**
     * Inclusive window of [days] days ending today, so `days = 7` is "the last
     * week including today" -- the reading a chart's x-axis wants.
     */
    private fun recentWindow(days: Int): Pair<String, String> {
        val end = DailyStats.todayKey(zone)
        val span = (days - 1).coerceAtLeast(0).toLong()
        return DailyStats.keyDaysBefore(end, span) to end
    }
}
