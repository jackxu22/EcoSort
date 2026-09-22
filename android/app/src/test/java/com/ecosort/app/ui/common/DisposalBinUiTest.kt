package com.ecosort.app.ui.common

import com.ecosort.app.model.WasteCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * The class-to-bin dictionary is the one place the app decides where an item
 * goes, and two screens now read it -- the History tag and the AR badge. What
 * is worth pinning down is not the individual answers, which are a municipal
 * choice and will change, but that the mapping is *total* and that nothing
 * silently falls through to the general-waste bin.
 */
class DisposalBinUiTest {

    @Test
    fun everyCategoryMapsToABin() {
        for (category in WasteCategory.entries) {
            assertNotNull("no bin for $category", category.disposalBin())
        }
    }

    /**
     * The four recyclable materials share one stream in the scheme currently
     * modelled. If a council split them -- Malaysia's own three-bin scheme
     * separates paper, plastics and glass -- this is the assertion that should
     * fail and be updated, rather than the change going unnoticed.
     */
    @Test
    fun theFourRecyclableMaterialsShareOneStream() {
        val recyclable = listOf(
            WasteCategory.PAPER,
            WasteCategory.PLASTIC,
            WasteCategory.METAL,
            WasteCategory.GLASS,
        )

        assertEquals(
            listOf(DisposalBin.RECYCLABLE),
            recyclable.map { it.disposalBin() }.distinct(),
        )
    }

    @Test
    fun organicWasteGoesToTheOrganicStream() {
        assertEquals(DisposalBin.ORGANIC, WasteCategory.ORGANIC.disposalBin())
    }

    /**
     * An item the model cannot name is the one case where general waste is the
     * honest answer: the app must not guess a recycling stream for something
     * it failed to identify.
     */
    @Test
    fun anUnrecognisedItemGoesToGeneralWaste() {
        assertEquals(DisposalBin.GENERAL, WasteCategory.UNKNOWN.disposalBin())
    }

    /** Every bin needs a colour and a glyph, or the AR badge draws a blank. */
    @Test
    fun everyBinHasATagColourAndAnIcon() {
        for (bin in DisposalBin.entries) {
            assertNotNull("no colour for $bin", bin.tagColor())
            assertNotNull("no icon for $bin", bin.icon())
        }
    }

    /** Three streams, three distinct colours -- a duplicate would make the tag useless. */
    @Test
    fun theBinColoursAreDistinct() {
        val colours = DisposalBin.entries.map { it.tagColor() }

        assertEquals(colours.size, colours.distinct().size)
    }
}
