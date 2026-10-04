package com.ecosort.app.ui.common

import com.ecosort.app.model.WasteCategory
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CategoryGlyphsTest {

    @Test
    fun metalUsesTheCanGlyphForTheCategoryAndTheBin() {
        assertSame(MetalCanGlyph, WasteCategory.METAL.icon())
        assertSame(MetalCanGlyph, DisposalBin.METAL.icon())
    }

    @Test
    fun theCanGlyphIsTheFoodCanLabelMaster() {
        val svg = locateRepoFile("docs/icons/labels/food_can.svg").readText()
        val masterPath = Regex(""" d="([^"]+)"""").find(svg)!!.groupValues[1]
        assertEquals(masterPath, METAL_CAN_PATH)
    }

    @Test
    fun theCanGlyphParsesIntoThreeSubpaths() {
        // Body, lid band and the label disc: one fill, holes by even-odd.
        assertEquals(24f, MetalCanGlyph.viewportWidth)
        assertEquals(3, METAL_CAN_PATH.count { it == 'M' })
    }

    /** Walks up from the working directory, like `LabelIconsTest` does for `models/`. */
    private fun locateRepoFile(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        throw AssertionError("could not find $relative above ${System.getProperty("user.dir")}")
    }
}
