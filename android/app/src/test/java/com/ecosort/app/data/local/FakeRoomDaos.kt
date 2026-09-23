package com.ecosort.app.data.local

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory stand-ins for the three Room DAOs, so the sync engine's
 * orchestration -- what it uploads, what it merges, when it retries -- can be
 * tested on the JVM instead of on a device.
 *
 * Each fake reproduces the *semantics* the engine depends on rather than SQLite
 * itself: [FakeScanRecordDao.getUnsyncedRecords] returns oldest-first and honours
 * the limit, [FakeDailyStatsDao.incrementFor] returns the rows it touched, and
 * the range queries compare ISO date keys the same way `BETWEEN` does. Anything
 * the engine cannot observe is deliberately absent; the real queries are covered
 * by the instrumented DAO tests, which run against actual SQLite.
 */

class FakeScanRecordDao : ScanRecordDao {

    private val rows = MutableStateFlow<List<ScanRecordEntity>>(emptyList())
    private var nextId = 1L

    /** Id lists handed to [markAsSynced], in call order. */
    val markedSynced = mutableListOf<List<Long>>()

    override suspend fun insert(record: ScanRecordEntity): Long {
        val id = if (record.id == 0L) nextId else record.id
        nextId = maxOf(nextId, id + 1)
        rows.update { it + record.copy(id = id) }
        return id
    }

    override fun observeAll(): Flow<List<ScanRecordEntity>> =
        rows.map { records -> records.sortedByDescending { it.capturedAtEpochMs } }

    override fun observeScansAfter(fromEpochMs: Long?): Flow<List<ScanRecordEntity>> =
        rows.map { records ->
            records
                .filter { fromEpochMs == null || it.capturedAtEpochMs >= fromEpochMs }
                .sortedByDescending { it.capturedAtEpochMs }
        }

    override fun observeCount(): Flow<Int> = rows.map { it.size }

    override fun observeLabelCounts(): Flow<List<LabelCount>> =
        rows.map { records ->
            records.groupingBy { it.label }.eachCount().map { (label, count) -> LabelCount(label, count) }
        }

    override suspend fun deleteById(id: Long) {
        rows.update { records -> records.filterNot { it.id == id } }
    }

    override suspend fun deleteAll() {
        rows.value = emptyList()
    }

    override suspend fun getUnsyncedRecords(limit: Int): List<ScanRecordEntity> =
        rows.value
            .filterNot(ScanRecordEntity::isSynced)
            .sortedWith(compareBy({ it.capturedAtEpochMs }, { it.id }))
            .take(limit)

    override suspend fun markAsSynced(ids: List<Long>) {
        markedSynced += ids
        rows.update { records -> records.map { if (it.id in ids) it.copy(isSynced = true) else it } }
    }

    fun snapshot(): List<ScanRecordEntity> = rows.value
}

class FakeDailyStatsDao : DailyStatsDao {

    private val days = MutableStateFlow<Map<String, DailyStatsEntity>>(emptyMap())

    override suspend fun upsert(stats: DailyStatsEntity) {
        days.update { it + (stats.date to stats) }
    }

    override suspend fun upsertAll(stats: List<DailyStatsEntity>) {
        stats.forEach { upsert(it) }
    }

    override suspend fun incrementFor(
        date: String,
        plasticDelta: Int,
        paperDelta: Int,
        metalDelta: Int,
        glassDelta: Int,
        organicDelta: Int,
        totalDelta: Int,
        correctDelta: Int,
        incorrectDelta: Int,
    ): Int {
        val existing = days.value[date] ?: return 0
        upsert(
            existing.copy(
                plasticCount = existing.plasticCount + plasticDelta,
                paperCount = existing.paperCount + paperDelta,
                metalCount = existing.metalCount + metalDelta,
                glassCount = existing.glassCount + glassDelta,
                organicCount = existing.organicCount + organicDelta,
                totalScans = existing.totalScans + totalDelta,
                correctCount = existing.correctCount + correctDelta,
                incorrectCount = existing.incorrectCount + incorrectDelta,
            )
        )
        return 1
    }

    override fun observeByDate(date: String): Flow<DailyStatsEntity?> =
        days.map { it[date] }

    override suspend fun getByDate(date: String): DailyStatsEntity? = days.value[date]

    override fun observeRange(startDate: String, endDate: String): Flow<List<DailyStatsEntity>> =
        days.map { range(it.values, startDate, endDate) }

    override suspend fun getRange(startDate: String, endDate: String): List<DailyStatsEntity> =
        range(days.value.values, startDate, endDate)

    override suspend fun deleteAll() {
        days.value = emptyMap()
    }

    /** ISO date keys sort chronologically, which is what makes `BETWEEN` on TEXT work. */
    private fun range(rows: Collection<DailyStatsEntity>, start: String, end: String) =
        rows.filter { it.date in start..end }.sortedBy { it.date }
}

class FakeUserStateDao : UserStateDao {

    private val profiles = MutableStateFlow<Map<String, UserStateEntity>>(emptyMap())

    override suspend fun upsert(state: UserStateEntity) {
        profiles.update { it + (state.userId to state) }
    }

    override suspend fun upsertAll(states: List<UserStateEntity>) {
        states.forEach { upsert(it) }
    }

    override fun observeUserState(userId: String): Flow<UserStateEntity?> =
        profiles.map { it[userId] }

    override suspend fun getUserState(userId: String): UserStateEntity? = profiles.value[userId]

    override suspend fun getAll(): List<UserStateEntity> =
        profiles.value.values.sortedByDescending { it.lastActiveTimestamp }

    override suspend fun deleteAll() {
        profiles.value = emptyMap()
    }
}
