package com.ecosort.app.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `daily_stats` queries against real SQLite.
 *
 * The interesting one is [incrementFor_doesNotLoseUpdatesUnderConcurrency]: the
 * whole reason the DAO exposes an `UPDATE ... SET x = x + ?` instead of letting
 * the ledger read a row and write it back is that two scans persisted at the same
 * instant must both be counted. That is a property of the SQL, not of the Kotlin
 * around it, so it is tested here rather than on a fake.
 */
@RunWith(AndroidJUnit4::class)
class DailyStatsDaoTest {

    private lateinit var database: EcoSortDatabase
    private lateinit var dao: DailyStatsDao

    @Before
    fun createDb() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            EcoSortDatabase::class.java,
        ).build()
        dao = database.dailyStatsDao()
    }

    @After
    fun closeDb() {
        database.close()
    }

    @Test
    fun incrementFor_addsToTheCountersOfTheDayItNames() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10", plasticCount = 2, totalScans = 2))

        val rowsUpdated = dao.incrementFor(
            userId = UID,
            date = "2026-03-10",
            plasticDelta = 1,
            paperDelta = 0,
            metalDelta = 2,
            glassDelta = 0,
            eWasteDelta = 0,
            totalDelta = 3,
            correctDelta = 1,
            incorrectDelta = 0,
        )

        assertEquals(1, rowsUpdated)
        val day = dao.getByDate(UID, "2026-03-10")!!
        assertEquals(3, day.plasticCount)
        assertEquals(0, day.paperCount)
        assertEquals(2, day.metalCount)
        assertEquals(5, day.totalScans)
        assertEquals(1, day.correctCount)
        assertEquals(0, day.incorrectCount)
    }

    /**
     * `0` rows is how the ledger learns a day is being seen for the first time
     * and has to be seeded, so the return value is part of the contract.
     */
    @Test
    fun incrementFor_reportsZeroRowsForADayThatDoesNotExist() = runTest {
        val rowsUpdated = dao.incrementFor(
            userId = UID,
            date = "2026-03-10",
            plasticDelta = 1,
            paperDelta = 0,
            metalDelta = 0,
            glassDelta = 0,
            eWasteDelta = 0,
            totalDelta = 1,
            correctDelta = 0,
            incorrectDelta = 0,
        )

        assertEquals(0, rowsUpdated)
        assertNull(dao.getByDate(UID, "2026-03-10"))
    }

    @Test
    fun incrementFor_doesNotLoseUpdatesUnderConcurrency() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10"))

        val results = coroutineScope {
            (1..20).map {
                async(Dispatchers.IO) {
                    dao.incrementFor(
                        userId = UID,
                        date = "2026-03-10",
                        plasticDelta = 1,
                        paperDelta = 0,
                        metalDelta = 0,
                        glassDelta = 0,
                        eWasteDelta = 0,
                        totalDelta = 1,
                        correctDelta = 0,
                        incorrectDelta = 0,
                    )
                }
            }.awaitAll()
        }

        assertEquals(List(20) { 1 }, results)
        val day = dao.getByDate(UID, "2026-03-10")!!
        assertEquals(20, day.plasticCount)
        assertEquals(20, day.totalScans)
    }

    @Test
    fun upsert_replacesTheRowOfADayThatAlreadyExists() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10", plasticCount = 1, totalScans = 1))

        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10", plasticCount = 4, totalScans = 4))

        // One row, not two: `(user_id, date)` is the primary key, which is what
        // lets the sync engine store a day pulled from another device without a
        // merge step.
        assertEquals(1, dao.getRange(UID, "2026-01-01", "2026-12-31").size)
        assertEquals(4, dao.getByDate(UID, "2026-03-10")!!.totalScans)
    }

    @Test
    fun upsertAll_storesEveryDayItIsGiven() = runTest {
        dao.upsertAll(
            listOf(
                DailyStatsEntity(userId = UID, date = "2026-03-09", totalScans = 1),
                DailyStatsEntity(userId = UID, date = "2026-03-10", totalScans = 2),
            )
        )

        assertEquals(listOf("2026-03-09", "2026-03-10"), dao.getRange(UID, "2026-03-01", "2026-03-31").map { it.date })
    }

    @Test
    fun observeByDate_emitsNothingForADayThatWasNeverRecorded() = runTest {
        assertNull(dao.observeByDate(UID, "2026-03-10").first())
    }

    @Test
    fun observeByDate_readsTheRowThatIsThereNow() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10", glassCount = 1, totalScans = 1))
        dao.incrementFor(
            userId = UID,
            date = "2026-03-10",
            plasticDelta = 0,
            paperDelta = 0,
            metalDelta = 0,
            glassDelta = 1,
            eWasteDelta = 0,
            totalDelta = 1,
            correctDelta = 0,
            incorrectDelta = 0,
        )

        val day = dao.observeByDate(UID, "2026-03-10").first()!!

        assertEquals(2, day.glassCount)
        assertEquals(2, day.totalScans)
    }

    @Test
    fun getRange_isInclusiveAtBothEndsAndOldestFirst() = runTest {
        listOf("2026-03-08", "2026-03-10", "2026-03-09", "2026-03-11").forEach { date ->
            dao.upsert(DailyStatsEntity(userId = UID, date = date))
        }

        val days = dao.getRange(UID, "2026-03-09", "2026-03-10")

        assertEquals(listOf("2026-03-09", "2026-03-10"), days.map { it.date })
    }

    /**
     * The same query the sync engine bounds its thirty-day recovery window with,
     * so a day outside it must not come back -- pulling it would mean re-merging
     * history the window was chosen to leave alone.
     */
    @Test
    fun observeRange_leavesOutDaysOutsideTheWindow() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-01-01"))
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10"))
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-06-01"))

        val days = dao.observeRange(UID, "2026-02-09", "2026-03-10").first()

        assertEquals(listOf("2026-03-10"), days.map { it.date })
    }

    // --- one table, several owners (schema v10) -------------------------------

    /**
     * The reason the key grew: two accounts used on one phone on the same day
     * each keep their own count, and neither upsert replaces the other's row.
     */
    @Test
    fun twoUsersEachKeepTheirOwnRowForTheSameDay() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10", plasticCount = 2, totalScans = 2))
        dao.upsert(DailyStatsEntity(userId = OTHER_UID, date = "2026-03-10", glassCount = 5, totalScans = 5))

        assertEquals(2, dao.getByDate(UID, "2026-03-10")!!.totalScans)
        assertEquals(5, dao.getByDate(OTHER_UID, "2026-03-10")!!.totalScans)
        assertEquals(1, dao.observeRange(UID, "2026-01-01", "2026-12-31").first().size)
    }

    @Test
    fun incrementFor_touchesOnlyTheOwnersDay() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10"))
        dao.upsert(DailyStatsEntity(userId = OTHER_UID, date = "2026-03-10"))

        val rowsUpdated = dao.incrementFor(
            userId = UID,
            date = "2026-03-10",
            plasticDelta = 1,
            paperDelta = 0,
            metalDelta = 0,
            glassDelta = 0,
            eWasteDelta = 0,
            totalDelta = 1,
            correctDelta = 0,
            incorrectDelta = 0,
        )

        assertEquals(1, rowsUpdated)
        assertEquals(1, dao.getByDate(UID, "2026-03-10")!!.totalScans)
        assertEquals(0, dao.getByDate(OTHER_UID, "2026-03-10")!!.totalScans)
    }

    @Test
    fun getAll_returnsEveryDayOfOneOwnerOldestFirst() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-06-01"))
        dao.upsert(DailyStatsEntity(userId = UID, date = "2025-01-01"))
        dao.upsert(DailyStatsEntity(userId = OTHER_UID, date = "2026-03-10"))

        assertEquals(listOf("2025-01-01", "2026-06-01"), dao.getAll(UID).map { it.date })
    }

    @Test
    fun deleteAll_removesOnlyTheOwnersDays() = runTest {
        dao.upsert(DailyStatsEntity(userId = UID, date = "2026-03-10", totalScans = 3))
        dao.upsert(DailyStatsEntity(userId = OTHER_UID, date = "2026-03-10", totalScans = 4))

        dao.deleteAll(UID)

        assertEquals(emptyList<DailyStatsEntity>(), dao.getAll(UID))
        assertEquals(4, dao.getByDate(OTHER_UID, "2026-03-10")!!.totalScans)
    }

    private companion object {
        const val UID = "uid-1"
        const val OTHER_UID = "uid-2"
    }
}
