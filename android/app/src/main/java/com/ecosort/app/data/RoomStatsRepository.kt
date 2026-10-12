package com.ecosort.app.data

import com.ecosort.app.data.local.DailyStatsDao
import com.ecosort.app.data.sync.UserIdentityProvider
import com.ecosort.app.model.DailyStats
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * The current user's days. Like [RoomScanHistoryRepository], every stream
 * follows the session, so the totals a screen shows change hands at the same
 * moment as the profile they sit next to.
 */
class RoomStatsRepository(
    private val dao: DailyStatsDao,
    private val identityProvider: UserIdentityProvider,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : StatsRepository {

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeDay(date: String): Flow<DailyStats> =
        identityProvider.observeIdentity()
            .flatMapLatest { identity -> dao.observeByDate(identity.id, date) }
            .map { entity -> entity?.toModel() ?: DailyStats.empty(date) }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeRange(startDate: String, endDate: String): Flow<List<DailyStats>> =
        identityProvider.observeIdentity()
            .flatMapLatest { identity -> dao.observeRange(identity.id, startDate, endDate) }
            .map { rows -> rows.map { it.toModel() } }

    override fun observeRecentDays(days: Int): Flow<List<DailyStats>> = flow {
        val (start, end) = recentWindow(days)
        emitAll(observeRange(start, end))
    }

    override suspend fun recentDays(days: Int): List<DailyStats> {
        val (start, end) = recentWindow(days)
        return range(start, end)
    }

    override suspend fun range(startDate: String, endDate: String): List<DailyStats> =
        dao.getRange(identityProvider.currentIdentity().id, startDate, endDate).map { it.toModel() }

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
