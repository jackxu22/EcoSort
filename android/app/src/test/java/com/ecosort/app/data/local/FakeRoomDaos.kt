package com.ecosort.app.data.local

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory stand-ins for the three Room DAOs, so the sync engine's
 * orchestration -- what it uploads, what it merges, when it retries -- and the
 * rules for which rows change owner can be tested on the JVM instead of on a
 * device.
 *
 * Each fake reproduces the *semantics* the callers depend on rather than SQLite
 * itself: every read is filtered to one owner, [FakeScanRecordDao.getUnsyncedRecords]
 * returns oldest-first and honours the limit, [FakeDailyStatsDao.incrementFor]
 * returns the rows it touched, and the range queries compare ISO date keys the
 * same way `BETWEEN` does. Anything the callers cannot observe is deliberately
 * absent; the real queries are covered by the instrumented DAO tests, which run
 * against actual SQLite.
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

    override suspend fun insertAll(records: List<ScanRecordEntity>) {
        records.forEach { insert(it) }
    }

    override suspend fun getById(id: Long): ScanRecordEntity? = rows.value.firstOrNull { it.id == id }

    override fun observeAll(userId: String): Flow<List<ScanRecordEntity>> =
        rows.map { records -> records.ownedBy(userId).sortedByDescending { it.capturedAtEpochMs } }

    override suspend fun getAll(userId: String): List<ScanRecordEntity> =
        rows.value.ownedBy(userId).sortedByDescending { it.capturedAtEpochMs }

    override fun observeScansAfter(userId: String, fromEpochMs: Long?): Flow<List<ScanRecordEntity>> =
        rows.map { records ->
            records.ownedBy(userId)
                .filter { fromEpochMs == null || it.capturedAtEpochMs >= fromEpochMs }
                .sortedByDescending { it.capturedAtEpochMs }
        }

    override fun observeCount(userId: String): Flow<Int> = rows.map { it.ownedBy(userId).size }

    override fun observeLabelCounts(userId: String): Flow<List<LabelCount>> =
        rows.map { records ->
            records.ownedBy(userId).groupingBy { it.label }.eachCount()
                .map { (label, count) -> LabelCount(label, count) }
        }

    override suspend fun deleteById(id: Long) {
        rows.update { records -> records.filterNot { it.id == id } }
    }

    override suspend fun deleteAll(userId: String) {
        rows.update { records -> records.filterNot { it.userId == userId } }
    }

    override suspend fun getUnsyncedRecords(userId: String, limit: Int): List<ScanRecordEntity> =
        rows.value.ownedBy(userId)
            .filterNot(ScanRecordEntity::isSynced)
            .sortedWith(compareBy({ it.capturedAtEpochMs }, { it.id }))
            .take(limit)

    override suspend fun markAsSynced(ids: List<Long>) {
        markedSynced += ids
        rows.update { records -> records.map { if (it.id in ids) it.copy(isSynced = true) else it } }
    }

    override suspend fun reassign(fromUserId: String, toUserId: String, requeue: Boolean): Int {
        val moving = rows.value.count { it.userId == fromUserId }
        rows.update { records ->
            records.map { row ->
                if (row.userId != fromUserId) row
                else row.copy(userId = toUserId, isSynced = row.isSynced && !requeue)
            }
        }
        return moving
    }

    /** Every row on the device, whoever owns it. */
    fun snapshot(): List<ScanRecordEntity> = rows.value

    private fun List<ScanRecordEntity>.ownedBy(userId: String) = filter { it.userId == userId }
}

class FakeDailyStatsDao : DailyStatsDao {

    /** Keyed like the table: one row per (owner, day). */
    private val days = MutableStateFlow<Map<Pair<String, String>, DailyStatsEntity>>(emptyMap())

    override suspend fun upsert(stats: DailyStatsEntity) {
        days.update { it + ((stats.userId to stats.date) to stats) }
    }

    override suspend fun upsertAll(stats: List<DailyStatsEntity>) {
        stats.forEach { upsert(it) }
    }

    override suspend fun incrementFor(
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
    ): Int {
        val existing = days.value[userId to date] ?: return 0
        upsert(
            existing.copy(
                plasticCount = existing.plasticCount + plasticDelta,
                paperCount = existing.paperCount + paperDelta,
                metalCount = existing.metalCount + metalDelta,
                glassCount = existing.glassCount + glassDelta,
                eWasteCount = existing.eWasteCount + eWasteDelta,
                totalScans = existing.totalScans + totalDelta,
                correctCount = existing.correctCount + correctDelta,
                incorrectCount = existing.incorrectCount + incorrectDelta,
            )
        )
        return 1
    }

    override fun observeByDate(userId: String, date: String): Flow<DailyStatsEntity?> =
        days.map { it[userId to date] }

    override suspend fun getByDate(userId: String, date: String): DailyStatsEntity? = days.value[userId to date]

    override fun observeRange(userId: String, startDate: String, endDate: String): Flow<List<DailyStatsEntity>> =
        days.map { range(it.values, userId, startDate, endDate) }

    override suspend fun getRange(userId: String, startDate: String, endDate: String): List<DailyStatsEntity> =
        range(days.value.values, userId, startDate, endDate)

    override suspend fun getAll(userId: String): List<DailyStatsEntity> =
        days.value.values.filter { it.userId == userId }.sortedBy { it.date }

    override suspend fun deleteAll(userId: String) {
        days.update { rows -> rows.filterValues { it.userId != userId } }
    }

    /** ISO date keys sort chronologically, which is what makes `BETWEEN` on TEXT work. */
    private fun range(rows: Collection<DailyStatsEntity>, userId: String, start: String, end: String) =
        rows.filter { it.userId == userId && it.date in start..end }.sortedBy { it.date }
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

    override suspend fun delete(userId: String) {
        profiles.update { it - userId }
    }

    override suspend fun deleteAll() {
        profiles.value = emptyMap()
    }
}
