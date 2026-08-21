package com.ecosort.app.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun entity(label: String, capturedAt: Long) = ScanRecordEntity(
        label = label,
        confidence = 0.8f,
        capturedAtEpochMs = capturedAt,
        modelVersion = "test",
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
}
