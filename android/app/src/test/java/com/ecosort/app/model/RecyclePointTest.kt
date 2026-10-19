package com.ecosort.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecyclePointTest {

    private fun point(categories: Set<WasteCategory>) = RecyclePoint(
        id = "p",
        name = "Bins",
        location = GeoCoordinate(3.0, 101.0),
        type = RecyclePointType.BIN,
        acceptedCategories = categories,
        status = RecyclePointStatus.APPROVED,
        source = RecyclePointSource.OSM,
    )

    private fun draft(
        name: String = "Block B bins",
        categories: Set<WasteCategory> = setOf(WasteCategory.PAPER),
        note: String = "",
    ) = RecyclePointDraft(name, GeoCoordinate(3.0, 101.0), RecyclePointType.BIN, categories, note)

    @Test
    fun oneDegreeOfLongitudeOnTheEquatorIsAbout111Km() {
        val distance = GeoCoordinate(0.0, 0.0).distanceMetersTo(GeoCoordinate(0.0, 1.0))
        assertEquals(111_195.0, distance, 1.0)
    }

    @Test
    fun distanceIsSymmetricAndZeroToItself() {
        val campus = GeoCoordinate(3.0640, 101.6007)
        val mall = GeoCoordinate(3.0733, 101.6071)
        assertEquals(0.0, campus.distanceMetersTo(campus), 1e-9)
        assertEquals(campus.distanceMetersTo(mall), mall.distanceMetersTo(campus), 1e-9)
        // Monash Malaysia to Sunway Pyramid.
        assertEquals(1_255.0, campus.distanceMetersTo(mall), 5.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun latitudeOutsideTheGlobeIsRejected() {
        GeoCoordinate(90.5, 0.0)
    }

    @Test
    fun aPointWithUnlistedStreamsPassesEveryFilter() {
        val unlisted = point(emptySet())
        WasteCategory.detectable.forEach { assertTrue(unlisted.accepts(it)) }
    }

    @Test
    fun aPointPassesOnlyTheFiltersOfStreamsItTakes() {
        val paperOnly = point(setOf(WasteCategory.PAPER))
        assertTrue(paperOnly.accepts(null))
        assertTrue(paperOnly.accepts(WasteCategory.PAPER))
        assertFalse(paperOnly.accepts(WasteCategory.GLASS))
    }

    @Test
    fun draftValidationMirrorsTheRuleLimits() {
        assertTrue(RecyclePointPolicy.isValid(draft()))
        assertTrue(RecyclePointPolicy.isValid(draft(name = "x".repeat(RecyclePointPolicy.NAME_MAX_LENGTH))))
        assertFalse(RecyclePointPolicy.isValid(draft(name = "   ")))
        assertFalse(RecyclePointPolicy.isValid(draft(name = "x".repeat(RecyclePointPolicy.NAME_MAX_LENGTH + 1))))
        assertFalse(RecyclePointPolicy.isValid(draft(note = "x".repeat(RecyclePointPolicy.NOTE_MAX_LENGTH + 1))))
        assertFalse(RecyclePointPolicy.isValid(draft(categories = emptySet())))
        assertFalse(RecyclePointPolicy.isValid(draft(categories = setOf(WasteCategory.UNKNOWN))))
    }

    @Test
    fun everySelectableCategoryHasALabelTheRulesAccept() {
        // firestore.rules: categories.hasOnly(['paper', 'plastic', 'metal', 'glass', 'e_waste'])
        val ruleLabels = setOf("paper", "plastic", "metal", "glass", "e_waste")
        assertEquals(ruleLabels, RecyclePointPolicy.selectableCategories.map { it.label }.toSet())
    }
}
