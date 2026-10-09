package com.ecosort.app.ui.trashpedia

import com.ecosort.app.model.Recyclability
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.model.WasteCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecyclePointCategoryTest {

    private fun item(category: WasteCategory, recyclability: Recyclability) = TrashpediaItem(
        id = "item",
        name = "Item",
        category = category,
        recyclability = recyclability,
        description = "",
        steps = emptyList(),
        impactFact = null,
        reductionTip = null,
        note = null,
        modelLabel = null,
    )

    @Test
    fun aRecyclableItemOpensTheMapFilteredToItsStream() {
        assertEquals(
            WasteCategory.GLASS,
            item(WasteCategory.GLASS, Recyclability.RECYCLABLE).recyclePointCategory(),
        )
    }

    @Test
    fun aConditionalItemStillGetsTheMap() {
        // A PET bottle is CONDITIONAL (rinse it, label off) and still belongs
        // at a recycling point; so does snack film taken to a drop-off.
        assertEquals(
            WasteCategory.PLASTIC,
            item(WasteCategory.PLASTIC, Recyclability.CONDITIONAL).recyclePointCategory(),
        )
    }

    @Test
    fun aNonRecyclableItemHasNowhereToSendTheUser() {
        assertNull(item(WasteCategory.PLASTIC, Recyclability.NOT_RECYCLABLE).recyclePointCategory())
    }

    @Test
    fun aCategoryTheMapCannotFilterOnGetsNoButton() {
        assertNull(item(WasteCategory.UNKNOWN, Recyclability.RECYCLABLE).recyclePointCategory())
    }

    @Test
    fun everyDetectableStreamCanBeHandedToTheMap() {
        WasteCategory.detectable.forEach { category ->
            assertEquals(category, item(category, Recyclability.RECYCLABLE).recyclePointCategory())
        }
    }
}
