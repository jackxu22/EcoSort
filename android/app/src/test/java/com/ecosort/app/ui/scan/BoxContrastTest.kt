package com.ecosort.app.ui.scan

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.ecosort.app.ui.common.DisposalBin
import com.ecosort.app.ui.common.tagColor
import com.ecosort.app.ui.common.tagOnColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The AR overlay's legibility on live camera output, as numbers (WCAG 1.4.11:
 * a graphical object needs 3:1 against what it sits on).
 *
 * The camera scene is unknown, so no colour can be checked against it. What is
 * checked is what the overlay controls: each outline against the [BoxHalo]
 * casing that is always its neighbour, and each badge glyph against its disc.
 */
class BoxContrastTest {

    @Test
    fun everyStreamColourStandsOffTheCasing() {
        val failing = DisposalBin.entries
            .map { it to contrast(it.tagColor(), BoxHalo) }
            .filter { (_, ratio) -> ratio < NON_TEXT_MINIMUM }
        assertEquals("stream colour(s) under 3:1 against the box casing: $failing", emptyList<Any>(), failing)
    }

    /** The Quiz draws every unanswered box in white; the casing has to hold that too. */
    @Test
    fun theQuizWhiteStandsOffTheCasing() {
        assertTrue(contrast(Color.White, BoxHalo) >= NON_TEXT_MINIMUM)
    }

    /**
     * The weakest pair, pinned so that a palette change which narrows the
     * margin is a visible decision rather than a silent one.
     */
    @Test
    fun theGreysAreTheWeakestPairs() {
        val ranked = DisposalBin.entries.sortedBy { contrast(it.tagColor(), BoxHalo) }
        // General waste only outlines an item the model could not name.
        assertEquals(DisposalBin.GENERAL, ranked[0])
        assertEquals(4.56, contrast(DisposalBin.GENERAL.tagColor(), BoxHalo), 0.01)
        assertEquals(DisposalBin.METAL, ranked[1])
        assertEquals(4.80, contrast(DisposalBin.METAL.tagColor(), BoxHalo), 0.01)
    }

    /** The item badge (SCRUM-68): the glyph is the information, the disc its ground. */
    @Test
    fun everyBadgeGlyphStandsOffItsDisc() {
        val failing = DisposalBin.entries
            .map { it to contrast(it.tagOnColor(), it.tagColor()) }
            .filter { (_, ratio) -> ratio < NON_TEXT_MINIMUM }
        assertEquals("badge glyph(s) under 3:1 against their disc: $failing", emptyList<Any>(), failing)
    }

    @Test
    fun theContrastFormulaMatchesWcag() {
        assertEquals(21.0, contrast(Color.White, Color.Black), 0.01)
        assertEquals(1.0, contrast(Color.Gray, Color.Gray), 0.001)
    }

    /** WCAG 2 contrast ratio. Both colours are opaque here, so alpha plays no part. */
    private fun contrast(a: Color, b: Color): Double {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    private companion object {
        const val NON_TEXT_MINIMUM = 3.0
    }
}
