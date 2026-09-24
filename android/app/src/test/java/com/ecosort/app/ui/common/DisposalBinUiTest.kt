package com.ecosort.app.ui.common

import androidx.compose.ui.graphics.Color
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * The class-to-bin dictionary is the one place the app decides where an item
 * goes, and two screens now read it -- the History tag and the AR badge. The
 * bug this file guards against is a coarse mapping that lumps paper, plastic,
 * metal and glass into one recycling stream, so an aluminium can and a glass
 * bottle both come back "Blue Bin". What is pinned down here is that the
 * mapping is total, that it resolves 1-to-1 per material, and that each bin
 * carries the label and colour the scheme promises.
 */
class DisposalBinUiTest {

    @Test
    fun everyCategoryMapsToABin() {
        for (category in WasteCategory.entries) {
            assertNotNull("no bin for $category", category.disposalBin())
        }
    }

    /**
     * Each material resolves to its own municipal bin. If a council ever
     * collapses two of these back together, this is the assertion that should
     * fail and be updated deliberately, rather than the change going unnoticed.
     */
    @Test
    fun everyMaterialMapsToItsOwnBin() {
        assertEquals(DisposalBin.PAPER, WasteCategory.PAPER.disposalBin())
        assertEquals(DisposalBin.PLASTIC, WasteCategory.PLASTIC.disposalBin())
        assertEquals(DisposalBin.METAL, WasteCategory.METAL.disposalBin())
        assertEquals(DisposalBin.GLASS, WasteCategory.GLASS.disposalBin())
        assertEquals(DisposalBin.ORGANIC, WasteCategory.ORGANIC.disposalBin())
    }

    /** The four recyclable materials must no longer share a single stream. */
    @Test
    fun theRecyclableMaterialsDoNotShareOneStream() {
        val recyclable = listOf(
            WasteCategory.PAPER,
            WasteCategory.PLASTIC,
            WasteCategory.METAL,
            WasteCategory.GLASS,
        )

        assertEquals(
            recyclable.size,
            recyclable.map { it.disposalBin() }.distinct().size,
        )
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

    /** Each bin points at the label string the scheme documents. */
    @Test
    fun everyBinCarriesItsDesignatedLabel() {
        assertEquals(R.string.history_bin_blue_paper, DisposalBin.PAPER.labelRes)
        assertEquals(R.string.history_bin_yellow_plastic, DisposalBin.PLASTIC.labelRes)
        assertEquals(R.string.history_bin_grey_metal, DisposalBin.METAL.labelRes)
        assertEquals(R.string.history_bin_green_glass, DisposalBin.GLASS.labelRes)
        assertEquals(R.string.history_bin_green_organic, DisposalBin.ORGANIC.labelRes)
        assertEquals(R.string.history_bin_general, DisposalBin.GENERAL.labelRes)
    }

    /** Each bin draws in its designated tag colour. */
    @Test
    fun everyBinCarriesItsDesignatedColour() {
        assertEquals(Color(0xFF1E88E5), DisposalBin.PAPER.tagColor())
        assertEquals(Color(0xFFF9A825), DisposalBin.PLASTIC.tagColor())
        assertEquals(Color(0xFF546E7A), DisposalBin.METAL.tagColor())
        assertEquals(Color(0xFF00897B), DisposalBin.GLASS.tagColor())
        assertEquals(Color(0xFF43A047), DisposalBin.ORGANIC.tagColor())
        assertEquals(Color(0xFF757575), DisposalBin.GENERAL.tagColor())
    }

    /** Every bin needs a colour and a glyph, or the AR badge draws a blank. */
    @Test
    fun everyBinHasATagColourAndAnIcon() {
        for (bin in DisposalBin.entries) {
            assertNotNull("no colour for $bin", bin.tagColor())
            assertNotNull("no icon for $bin", bin.icon())
        }
    }

    /** One colour per stream -- a duplicate would make the tag useless. */
    @Test
    fun theBinColoursAreDistinct() {
        val colours = DisposalBin.entries.map { it.tagColor() }

        assertEquals(colours.size, colours.distinct().size)
    }
}
