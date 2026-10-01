package com.ecosort.app.data

import com.ecosort.app.model.WasteCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural checks on [RoomTrashpediaRepository.SEED_ITEMS] itself -- no
 * Room, no Android, just the plain list every install and test seeds from.
 * A real DB round-trip belongs to an instrumented test; what breaks a live
 * scan's "Learn more" button or the Learn tab's object grid is a bad entry in
 * this list, which these tests catch on the JVM in milliseconds.
 */
class RoomTrashpediaRepositorySeedDataTest {

    private val seed = RoomTrashpediaRepository.SEED_ITEMS

    @Test
    fun everyEntryHasAUniqueId() {
        val ids = seed.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun everyEntryStoresAValidCategoryAndRecyclability() {
        seed.forEach { entity ->
            // WasteCategory.valueOf / Recyclability.valueOf throw on a bad
            // stored name, so a plain call that doesn't throw is the check.
            WasteCategory.valueOf(entity.category)
            com.ecosort.app.model.Recyclability.valueOf(entity.recyclability)
        }
    }

    @Test
    fun everyEntryHasNonBlankNameDescriptionAndSteps() {
        seed.forEach { entity ->
            assertTrue("blank name for id=${entity.id}", entity.name.isNotBlank())
            assertTrue("blank description for id=${entity.id}", entity.description.isNotBlank())
            assertTrue("blank steps for id=${entity.id}", entity.steps.isNotBlank())
            assertTrue(
                "an empty step for id=${entity.id}",
                entity.steps.split("\n").all { it.isNotBlank() },
            )
        }
    }

    /**
     * The ten entries the detector can actually recognise are the ones a user
     * can open the full detail screen for (from a live scan or the Learn
     * tab), so these are held to a higher bar than the rest of the list.
     */
    @Test
    fun everyModelLabelEntryHasTheFullerDetailContent() {
        seed.filter { it.modelLabel != null }.forEach { entity ->
            assertTrue("no impact fact for id=${entity.id}", !entity.impactFact.isNullOrBlank())
            assertTrue("no reduction tip for id=${entity.id}", !entity.reductionTip.isNullOrBlank())
            assertTrue(
                "only one step for id=${entity.id}, expected a fuller list",
                entity.steps.split("\n").size > 1,
            )
        }
    }

    /**
     * Every one of the model's ten fine-grained labels (WasteCategory.modelLabels)
     * resolves to exactly one seed entry -- otherwise a live detection for that
     * label would silently fall through to the category-level fallback in
     * [RoomTrashpediaRepository.findForDetection] instead of its own entry.
     */
    @Test
    fun everyModelLabelHasExactlyOneMatchingEntry() {
        val allModelLabels = WasteCategory.detectable.flatMap { it.modelLabels }
        val seededLabels = seed.mapNotNull { it.modelLabel }

        assertEquals(allModelLabels.size, seededLabels.size)
        assertEquals(allModelLabels.toSet(), seededLabels.toSet())
        assertEquals(seededLabels.size, seededLabels.toSet().size)
    }

    /** A model-label entry's own category must agree with the label's category. */
    @Test
    fun modelLabelEntriesAgreeWithTheirCategory() {
        seed.filter { it.modelLabel != null }.forEach { entity ->
            val category = WasteCategory.detectable.first { entity.modelLabel in it.modelLabels }
            assertEquals(
                "entry '${entity.id}' filed under ${entity.category} but model label '${entity.modelLabel}' belongs to $category",
                category.name,
                entity.category,
            )
        }
    }

    /** Every detectable category has at least one seed entry, or its fallback lookup finds nothing. */
    @Test
    fun everyDetectableCategoryHasAtLeastOneEntry() {
        WasteCategory.detectable.forEach { category ->
            assertTrue(
                "no seed entries for $category",
                seed.any { it.category == category.name },
            )
        }
    }
}
