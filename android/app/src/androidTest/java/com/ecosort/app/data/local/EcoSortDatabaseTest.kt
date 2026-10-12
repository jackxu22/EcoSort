package com.ecosort.app.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented round-trip tests for the Room schema: verifies that the
 * nullable `correctness` column survives an insert/read cycle for both
 * Quick Mode (null) and Learn Mode (true/false) scan records.
 */
@RunWith(AndroidJUnit4::class)
class EcoSortDatabaseTest {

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
        correctness: Boolean?,
        mode: String = "QUICK",
    ) = ScanRecordEntity(
        label = label,
        confidence = 0.87f,
        capturedAtEpochMs = capturedAt,
        modelVersion = "stub-v0",
        mode = mode,
        correctness = correctness,
        userId = UID,
    )

    @Test
    fun insert_returnsGeneratedRowIds() = runTest {
        val firstId = dao.insert(entity("plastic", capturedAt = 1_000, correctness = null))
        val secondId = dao.insert(entity("glass", capturedAt = 2_000, correctness = true))

        assertEquals(1L, firstId)
        assertEquals(2L, secondId)
    }

    @Test
    fun quickModeRecord_persistsNullCorrectness() = runTest {
        val record = entity("paper", capturedAt = 1_700_000_000_000, correctness = null)

        dao.insert(record)
        val saved = dao.observeAll(UID).first().single()

        assertNull(saved.correctness)
        assertEquals("paper", saved.label)
        assertEquals(0.87f, saved.confidence)
        assertEquals(1_700_000_000_000, saved.capturedAtEpochMs)
        assertEquals("stub-v0", saved.modelVersion)
    }

    @Test
    fun learnModeRecord_persistsCorrectGuess() = runTest {
        dao.insert(entity("metal", capturedAt = 1_000, correctness = true))

        val saved = dao.observeAll(UID).first().single()

        assertEquals(true, saved.correctness)
        assertEquals("metal", saved.label)
    }

    @Test
    fun learnModeRecord_persistsIncorrectGuess() = runTest {
        dao.insert(entity("plastic", capturedAt = 1_000, correctness = false))

        val saved = dao.observeAll(UID).first().single()

        assertEquals(false, saved.correctness)
        assertEquals("plastic", saved.label)
    }

    @Test
    fun mixedRecords_roundTripAllStates() = runTest {
        dao.insert(entity("plastic", capturedAt = 3_000, correctness = null))
        dao.insert(entity("glass", capturedAt = 2_000, correctness = true))
        dao.insert(entity("metal", capturedAt = 1_000, correctness = false))

        val records = dao.observeAll(UID).first()

        assertEquals(listOf(null, true, false), records.map { it.correctness })
        assertEquals(listOf("plastic", "glass", "metal"), records.map { it.label })
    }

    /**
     * The `mode` column (WBS 2.6 / FR8) round-trips as stored, so a Learn Mode
     * guess stays distinguishable from a Quick Mode auto-scan on read-back.
     */
    @Test
    fun modeColumn_roundTrips() = runTest {
        dao.insert(entity("plastic", capturedAt = 2_000, correctness = null, mode = "QUICK"))
        dao.insert(entity("glass", capturedAt = 1_000, correctness = true, mode = "LEARN"))

        val records = dao.observeAll(UID).first().associateBy { it.label }

        assertEquals("QUICK", records.getValue("plastic").mode)
        assertEquals("LEARN", records.getValue("glass").mode)
    }

    /**
     * A row inserted without naming `mode` gets the column default, which is
     * what lets the v3 -> v4 migration add the column without a rewrite.
     */
    @Test
    fun modeColumn_defaultsToQuick() = runTest {
        dao.insert(entity("paper", capturedAt = 1_000, correctness = null))

        assertEquals("QUICK", dao.observeAll(UID).first().single().mode)
    }

    private companion object {
        const val UID = "uid-1"
    }
}
