package com.ecosort.app.data

import com.ecosort.app.data.local.TrashpediaDao
import com.ecosort.app.data.local.TrashpediaItemEntity
import com.ecosort.app.model.WasteCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RoomTrashpediaRepository] against a hand-written in-memory [TrashpediaDao]
 * -- no Room, no Android, since the logic under test (seed-once, exact match
 * before category fallback) doesn't touch SQL itself. The real DDL is
 * [com.ecosort.app.data.local.Migration7To8Test]'s job.
 */
class RoomTrashpediaRepositoryTest {

    private val dao = InMemoryTrashpediaDao()
    private val repository = RoomTrashpediaRepository(dao)

    @Test
    fun seedsTheTableOnFirstUseOnly() = runTest {
        assertEquals(0, dao.rows.size)

        repository.findForDetection("plastic_bottle", WasteCategory.PLASTIC)
        val seededCount = dao.rows.size
        assertEquals(RoomTrashpediaRepository.SEED_ITEMS.size, seededCount)

        // A second call must not insert again -- IGNORE would silently no-op
        // anyway, but ensureSeeded's own flag should skip the count() query
        // entirely once seeded.
        repository.findForDetection("aluminum_can", WasteCategory.METAL)
        assertEquals(seededCount, dao.rows.size)
    }

    @Test
    fun anExactModelLabelMatchWinsOverTheCategoryFallback() = runTest {
        val result = repository.findForDetection("glass_bottle", WasteCategory.GLASS)

        assertEquals("glass_container", result?.id)
    }

    @Test
    fun fallsBackToTheCategoryWhenNoModelLabelMatches() = runTest {
        // "battery_pack" isn't any seeded modelLabel; E_WASTE's first entry
        // alphabetically is "Charging cable".
        val result = repository.findForDetection("battery_pack", WasteCategory.E_WASTE)

        assertEquals(WasteCategory.E_WASTE, result?.category)
    }

    @Test
    fun returnsNullWhenNothingIsSeededForACategoryAtAll() = runTest {
        // UNKNOWN has no seed entries and no detectable model label maps to
        // it, so both lookups in findForDetection come up empty.
        val result = repository.findForDetection("does_not_exist", WasteCategory.UNKNOWN)

        assertNull(result)
    }

    @Test
    fun findByIdReturnsTheMatchingEntrySeedingIfNeeded() = runTest {
        val result = repository.findById("glass_container")

        assertEquals("Glass container", result?.name)
    }

    @Test
    fun findByIdReturnsNullForAnUnknownId() = runTest {
        assertNull(repository.findById("does_not_exist"))
    }

    @Test
    fun findAllDetectableReturnsExactlyTheTenModelLabelEntries() = runTest {
        val result = repository.findAllDetectable()

        assertEquals(10, result.size)
        assertTrue(result.all { it.modelLabel != null })
    }
}

private class InMemoryTrashpediaDao : TrashpediaDao {
    val rows = mutableListOf<TrashpediaItemEntity>()

    override suspend fun findByModelLabel(modelLabel: String): TrashpediaItemEntity? =
        rows.firstOrNull { it.modelLabel == modelLabel }

    override suspend fun findFirstByCategory(category: String): TrashpediaItemEntity? =
        rows.filter { it.category == category }.minByOrNull { it.name }

    override suspend fun findById(id: String): TrashpediaItemEntity? =
        rows.firstOrNull { it.id == id }

    override suspend fun findAllDetectable(): List<TrashpediaItemEntity> =
        rows.filter { it.modelLabel != null }.sortedBy { it.name }

    override suspend fun count(): Int = rows.size

    override suspend fun insertAll(items: List<TrashpediaItemEntity>) {
        val existingIds = rows.map { it.id }.toSet()
        rows += items.filter { it.id !in existingIds }
    }
}
