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
        userId: String = UID,
    ) = ScanRecordEntity(
        label = label,
        confidence = 0.8f,
        capturedAtEpochMs = capturedAt,
        modelVersion = "test",
        isSynced = isSynced,
        userId = userId,
    )

    @Test
    fun observeAll_returnsNewestFirst() = runTest {
        dao.insert(entity("paper", capturedAt = 1_000))
        dao.insert(entity("glass", capturedAt = 2_000))

        val records = dao.observeAll(UID).first()

        assertEquals(listOf("glass", "paper"), records.map { it.label })
    }

    @Test
    fun observeLabelCounts_groupsByLabel() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000))
        dao.insert(entity("plastic", capturedAt = 2_000))
        dao.insert(entity("metal", capturedAt = 3_000))

        val counts = dao.observeLabelCounts(UID).first().associate { it.label to it.count }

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

        val records = dao.observeScansAfter(UID, null).first()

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

        val records = dao.observeScansAfter(UID, 4_000).first()

        assertEquals(listOf("way_after", "after"), records.map { it.label })
    }

    /** The bound is inclusive: a row captured exactly at `fromEpochMs` is in. */
    @Test
    fun observeScansAfter_includesTheBoundaryRow() = runTest {
        dao.insert(entity("edge", capturedAt = 4_000))
        dao.insert(entity("just_before", capturedAt = 3_999))

        assertEquals(listOf("edge"), dao.observeScansAfter(UID, 4_000).first().map { it.label })
    }

    /** Backs the global-empty vs filtered-empty decision in the History UI. */
    @Test
    fun observeCount_reflectsTheNumberOfRows() = runTest {
        assertEquals(0, dao.observeCount(UID).first())

        dao.insert(entity("plastic", capturedAt = 1_000))
        dao.insert(entity("glass", capturedAt = 2_000))

        assertEquals(2, dao.observeCount(UID).first())
    }

    // --- the outbound sync ledger (SCRUM-98) ----------------------------------

    /**
     * A row written without naming the flag is a row the sync engine will pick
     * up, which is the default every write path in the app relies on.
     */
    @Test
    fun insert_defaultsANewRowToUnsynced() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000))

        assertFalse(dao.observeAll(UID).first().single().isSynced)
    }

    @Test
    fun getUnsyncedRecords_skipsTheRowsThatAlreadyReachedTheCloud() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000, isSynced = true))
        dao.insert(entity("glass", capturedAt = 2_000))
        dao.insert(entity("metal", capturedAt = 3_000, isSynced = true))

        assertEquals(listOf("glass"), dao.getUnsyncedRecords(UID, 50).map { it.label })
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
            dao.getUnsyncedRecords(UID, 50).map { it.label },
        )
    }

    @Test
    fun getUnsyncedRecords_stopsAtTheLimit() = runTest {
        repeat(5) { dao.insert(entity("plastic", capturedAt = it.toLong())) }

        assertEquals(2, dao.getUnsyncedRecords(UID, 2).size)
    }

    @Test
    fun markAsSynced_flagsOnlyTheRowsItWasGiven() = runTest {
        val uploaded = dao.insert(entity("plastic", capturedAt = 1_000))
        val stillPending = dao.insert(entity("glass", capturedAt = 2_000))

        dao.markAsSynced(listOf(uploaded))

        val rows = dao.observeAll(UID).first().associateBy { it.id }
        assertTrue(rows.getValue(uploaded).isSynced)
        assertFalse(rows.getValue(stillPending).isSynced)
        assertEquals(emptyList<ScanRecordEntity>(), dao.getUnsyncedRecords(UID, 50).filter { it.id == uploaded })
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

        assertEquals(emptyList<ScanRecordEntity>(), dao.getUnsyncedRecords(UID, 50))
    }

    // --- one table, several owners (schema v10) -------------------------------

    /**
     * Every read names its owner. Two people's scans share the table, and the
     * one signed in must see their own History and counts, not the device's.
     */
    @Test
    fun everyRead_returnsOnlyTheOwnersRows() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000))
        dao.insert(entity("glass", capturedAt = 2_000, userId = OTHER_UID))
        dao.insert(entity("glass", capturedAt = 3_000, userId = OTHER_UID))

        assertEquals(listOf("plastic"), dao.observeAll(UID).first().map { it.label })
        assertEquals(listOf("plastic"), dao.observeScansAfter(UID, null).first().map { it.label })
        assertEquals(1, dao.observeCount(UID).first())
        assertEquals(mapOf("glass" to 2), dao.observeLabelCounts(OTHER_UID).first().associate { it.label to it.count })
    }

    /** What stops one account's backlog going up under the next one to sign in. */
    @Test
    fun getUnsyncedRecords_leavesAnotherUsersBacklogAlone() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000))
        dao.insert(entity("glass", capturedAt = 2_000, userId = OTHER_UID))

        assertEquals(listOf("glass"), dao.getUnsyncedRecords(OTHER_UID, 50).map { it.label })
    }

    @Test
    fun reassign_movesEveryRowOfOneOwnerAndQueuesItForUpload() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000, isSynced = true))
        dao.insert(entity("paper", capturedAt = 2_000))
        dao.insert(entity("glass", capturedAt = 3_000, isSynced = true, userId = OTHER_UID))

        val moved = dao.reassign(fromUserId = UID, toUserId = OTHER_UID, requeue = true)

        assertEquals(2, moved)
        assertEquals(0, dao.observeCount(UID).first())
        assertEquals(3, dao.observeCount(OTHER_UID).first())
        // The row that was already the new owner's keeps its flag; the two
        // that arrived have never been uploaded under this owner.
        assertEquals(listOf("plastic", "paper"), dao.getUnsyncedRecords(OTHER_UID, 50).map { it.label })
    }

    @Test
    fun reassign_withoutRequeue_leavesEachRowsSyncFlagAsItWas() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000, isSynced = true))
        dao.insert(entity("paper", capturedAt = 2_000))

        dao.reassign(fromUserId = UID, toUserId = OTHER_UID, requeue = false)

        assertEquals(listOf("paper"), dao.getUnsyncedRecords(OTHER_UID, 50).map { it.label })
        assertEquals(2, dao.observeCount(OTHER_UID).first())
    }

    // --- restoring history from the cloud -------------------------------------

    /**
     * Restored rows arrive without an id and already flagged as uploaded: they
     * get ids of their own, and the sync engine must not send them back.
     */
    @Test
    fun insertAll_assignsIdsAndKeepsTheSyncFlagItWasGiven() = runTest {
        val existing = dao.insert(entity("paper", capturedAt = 5_000))

        dao.insertAll(
            listOf(
                entity("plastic", capturedAt = 1_000, isSynced = true),
                entity("glass", capturedAt = 2_000, isSynced = true),
            )
        )

        val rows = dao.getAll(UID)
        assertEquals(listOf("paper", "glass", "plastic"), rows.map { it.label })
        assertEquals(3, rows.map { it.id }.toSet().size)
        assertTrue(rows.all { it.id >= existing })
        assertEquals(listOf("paper"), dao.getUnsyncedRecords(UID, 50).map { it.label })
    }

    @Test
    fun getAll_returnsOneOwnersRowsNewestFirst() = runTest {
        dao.insert(entity("oldest", capturedAt = 1_000))
        dao.insert(entity("newest", capturedAt = 3_000))
        dao.insert(entity("other", capturedAt = 2_000, userId = OTHER_UID))

        assertEquals(listOf("newest", "oldest"), dao.getAll(UID).map { it.label })
    }

    @Test
    fun getById_findsTheRowOrNothing() = runTest {
        val id = dao.insert(entity("plastic", capturedAt = 1_000))

        assertEquals("plastic", dao.getById(id)!!.label)
        assertEquals(null, dao.getById(id + 1))
    }

    @Test
    fun deleteAll_removesOnlyTheOwnersRows() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000))
        dao.insert(entity("glass", capturedAt = 2_000, userId = OTHER_UID))

        dao.deleteAll(UID)

        assertEquals(0, dao.observeCount(UID).first())
        assertEquals(1, dao.observeCount(OTHER_UID).first())
    }

    private companion object {
        const val UID = "uid-1"
        const val OTHER_UID = "uid-2"
    }
}
