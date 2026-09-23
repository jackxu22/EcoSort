package com.ecosort.app.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScanRecordDaoTest {

    private lateinit var database: EcoSortDatabase
    private lateinit var dao: ScanRecordDao

    @Before
    fun createDb() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            EcoSortDatabase::class.java,
        ).build()
        dao = database.scanRecordDao()
    }

    @After
    fun closeDb() {
        database.close()
    }

    private fun entity(
        label: String,
        capturedAt: Long,
        isSynced: Boolean = false,
    ) = ScanRecordEntity(
        label = label,
        confidence = 0.8f,
        capturedAtEpochMs = capturedAt,
        modelVersion = "test",
        isSynced = isSynced,
    )

    @Test
    fun observeAll_returnsNewestFirst() = runTest {
        dao.insert(entity("paper", capturedAt = 1_000))
        dao.insert(entity("glass", capturedAt = 2_000))

        val records = dao.observeAll().first()

        assertEquals(listOf("glass", "paper"), records.map { it.label })
    }

    @Test
    fun observeLabelCounts_groupsByLabel() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000))
        dao.insert(entity("plastic", capturedAt = 2_000))
        dao.insert(entity("metal", capturedAt = 3_000))

        val counts = dao.observeLabelCounts().first().associate { it.label to it.count }

        assertEquals(mapOf("plastic" to 2, "metal" to 1), counts)
    }

    // --- the History time-window filter (WBS 2.6.2 / FR9) ---------------------

    /**
     * A `null` lower bound is ALL_TIME: every row, still newest first, exactly
     * what [ScanRecordDao.observeAll] returns -- one query serving both.
     */
    @Test
    fun observeScansAfter_nullBound_returnsEverythingNewestFirst() = runTest {
        dao.insert(entity("oldest", capturedAt = 1_000))
        dao.insert(entity("newest", capturedAt = 3_000))
        dao.insert(entity("middle", capturedAt = 2_000))

        val records = dao.observeScansAfter(null).first()

        assertEquals(listOf("newest", "middle", "oldest"), records.map { it.label })
    }

    /**
     * The window is applied in SQL, so only rows at or after the bound come
     * back -- and in descending order, without the caller re-sorting.
     */
    @Test
    fun observeScansAfter_dropsRowsBeforeTheBound() = runTest {
        dao.insert(entity("before", capturedAt = 1_000))
        dao.insert(entity("after", capturedAt = 5_000))
        dao.insert(entity("way_after", capturedAt = 9_000))

        val records = dao.observeScansAfter(4_000).first()

        assertEquals(listOf("way_after", "after"), records.map { it.label })
    }

    /** The bound is inclusive: a row captured exactly at `fromEpochMs` is in. */
    @Test
    fun observeScansAfter_includesTheBoundaryRow() = runTest {
        dao.insert(entity("edge", capturedAt = 4_000))
        dao.insert(entity("just_before", capturedAt = 3_999))

        assertEquals(listOf("edge"), dao.observeScansAfter(4_000).first().map { it.label })
    }

    /** Backs the global-empty vs filtered-empty decision in the History UI. */
    @Test
    fun observeCount_reflectsTheNumberOfRows() = runTest {
        assertEquals(0, dao.observeCount().first())

        dao.insert(entity("plastic", capturedAt = 1_000))
        dao.insert(entity("glass", capturedAt = 2_000))

        assertEquals(2, dao.observeCount().first())
    }

    // --- the outbound sync ledger (SCRUM-98) ----------------------------------

    /**
     * A row written without naming the flag is a row the sync engine will pick
     * up, which is the default every write path in the app relies on.
     */
    @Test
    fun insert_defaultsANewRowToUnsynced() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000))

        assertFalse(dao.observeAll().first().single().isSynced)
    }

    @Test
    fun getUnsyncedRecords_skipsTheRowsThatAlreadyReachedTheCloud() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000, isSynced = true))
        dao.insert(entity("glass", capturedAt = 2_000))
        dao.insert(entity("metal", capturedAt = 3_000, isSynced = true))

        assertEquals(listOf("glass"), dao.getUnsyncedRecords(50).map { it.label })
    }

    /**
     * Oldest first, so a device that keeps hitting the cap still drains its
     * backlog in the order the scans happened and the cloud history stays
     * complete from the front.
     */
    @Test
    fun getUnsyncedRecords_returnsTheOldestScansFirst() = runTest {
        dao.insert(entity("newest", capturedAt = 3_000))
        dao.insert(entity("oldest", capturedAt = 1_000))
        dao.insert(entity("middle", capturedAt = 2_000))

        assertEquals(
            listOf("oldest", "middle", "newest"),
            dao.getUnsyncedRecords(50).map { it.label },
        )
    }

    @Test
    fun getUnsyncedRecords_stopsAtTheLimit() = runTest {
        repeat(5) { dao.insert(entity("plastic", capturedAt = it.toLong())) }

        assertEquals(2, dao.getUnsyncedRecords(2).size)
    }

    @Test
    fun markAsSynced_flagsOnlyTheRowsItWasGiven() = runTest {
        val uploaded = dao.insert(entity("plastic", capturedAt = 1_000))
        val stillPending = dao.insert(entity("glass", capturedAt = 2_000))

        dao.markAsSynced(listOf(uploaded))

        val rows = dao.observeAll().first().associateBy { it.id }
        assertTrue(rows.getValue(uploaded).isSynced)
        assertFalse(rows.getValue(stillPending).isSynced)
        assertEquals(emptyList<ScanRecordEntity>(), dao.getUnsyncedRecords(50).filter { it.id == uploaded })
    }

    /**
     * Re-sending a batch after a crash hands `markAsSynced` ids that may already
     * be flagged, and a row deleted in between hands it ids that no longer exist.
     * Neither may fail the run that just succeeded in the cloud.
     */
    @Test
    fun markAsSynced_toleratesIdsThatAreGoneOrAlreadyFlagged() = runTest {
        val uploaded = dao.insert(entity("plastic", capturedAt = 1_000))
        dao.markAsSynced(listOf(uploaded))

        dao.markAsSynced(listOf(uploaded, 999L))

        assertEquals(emptyList<ScanRecordEntity>(), dao.getUnsyncedRecords(50))
    }
}
