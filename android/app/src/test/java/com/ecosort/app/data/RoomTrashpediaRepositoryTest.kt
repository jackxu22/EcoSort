package com.ecosort.app.data

import com.ecosort.app.data.local.TrashpediaDao
import com.ecosort.app.data.local.TrashpediaItemEntity
import com.ecosort.app.model.PartDestination
import com.ecosort.app.model.StepAction
import com.ecosort.app.model.WasteCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RoomTrashpediaRepository] against a hand-written in-memory [TrashpediaDao]
 * -- no Room, no Android, since the logic under test (reseed once per
 * process, exact match before category fallback) doesn't touch SQL itself. The real DDL is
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

        // A second call in the same process does not write again.
        repository.findForDetection("aluminum_can", WasteCategory.METAL)
        assertEquals(1, dao.upserts)
        assertEquals(seededCount, dao.rows.size)
    }

    @Test
    fun aTableSeededByAnOlderBuildIsBroughtUpToDate() = runTest {
        // What a phone seeded before the glass rename holds: the old id and
        // name, plus a row the seed has since dropped.
        val current = RoomTrashpediaRepository.SEED_ITEMS.first { it.id == "glass_bottle" }
        dao.rows += current.copy(id = "glass_container", name = "Glass container")
        dao.rows += current.copy(id = "retired_item", modelLabel = null)

        val glass = repository.findForDetection("glass_bottle", WasteCategory.GLASS)

        assertEquals("glass_bottle", glass?.id)
        assertEquals("Glass bottle", glass?.name)
        assertNull(repository.findById("glass_container"))
        assertNull(repository.findById("retired_item"))
        assertEquals(RoomTrashpediaRepository.SEED_ITEMS.size, dao.rows.size)
    }

    @Test
    fun anExactModelLabelMatchWinsOverTheCategoryFallback() = runTest {
        val result = repository.findForDetection("glass_bottle", WasteCategory.GLASS)

        assertEquals("glass_bottle", result?.id)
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
        val result = repository.findById("glass_bottle")

        assertEquals("Glass bottle", result?.name)
    }

    @Test
    fun theVisualGuideSurvivesTheTrip() = runTest {
        val bottle = repository.findById("plastic_bottled_water")!!

        assertEquals(listOf(5, 1, 3), bottle.parts.map { it.resinCode })
        assertEquals(
            listOf(PartDestination.PLASTIC_BIN, PartDestination.PLASTIC_BIN, PartDestination.GENERAL_WASTE),
            bottle.parts.map { it.destination },
        )
        assertEquals(StepAction.RECYCLING_BIN, bottle.disposalSteps.last().action)
        assertEquals(bottle.steps, bottle.disposalSteps.map { it.text })
    }

    @Test
    fun anUncuratedEntryHasNoGuideAndPlainSteps() = runTest {
        val magazine = repository.findById("magazine")!!

        assertTrue(magazine.parts.isEmpty())
        assertTrue(magazine.disposalSteps.all { it.action == null })
    }

    @Test
    fun aMalformedPartLineIsSkippedNotFatal() {
        val decoded = RoomTrashpediaRepository.decodeParts(
            "Cap|PP|5|PLASTIC_BIN\nbroken line\nLid|Steel||NOWHERE\nBag|PLA|9|GENERAL_WASTE",
        )
        assertEquals(listOf("Cap"), decoded.map { it.name })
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

    var upserts = 0

    override suspend fun upsertAll(items: List<TrashpediaItemEntity>) {
        upserts++
        val incoming = items.map { it.id }.toSet()
        rows.removeAll { it.id in incoming }
        rows += items
    }

    override suspend fun deleteAllExcept(ids: List<String>) {
        rows.removeAll { it.id !in ids }
    }
}
