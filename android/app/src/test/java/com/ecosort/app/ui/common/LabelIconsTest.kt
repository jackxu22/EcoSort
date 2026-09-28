package com.ecosort.app.ui.common

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the label glyphs (SCRUM-68) to the label list the build ships, the way
 * `WasteCategoryTest` pins the categories. A new class would otherwise fall
 * back to its category's glyph without anyone noticing it had no icon.
 */
class LabelIconsTest {

    private val shippedLabels: List<String> = readShippedLabels()

    @Test
    fun everyShippedLabelHasItsOwnGlyph() {
        val missing = shippedLabels.filter { labelIconRes(it) == null }
        assertEquals(
            "labels.txt has label(s) with no glyph. Draw one (docs/icons/labels) " +
                "and add it to LabelIconRes: $missing",
            emptyList<String>(),
            missing,
        )
    }

    @Test
    fun noGlyphForALabelTheModelCannotEmit() {
        val phantom = LabelIconRes.keys - shippedLabels.toSet()
        assertEquals(
            "LabelIconRes has glyph(s) for label(s) not in labels.txt: $phantom",
            emptySet<String>(),
            phantom,
        )
    }

    @Test
    fun lookupIgnoresCaseAndWhitespace() {
        assertNotNull(labelIconRes("  Plastic_Bottle "))
    }

    @Test
    fun categoryNamesFromOldRowsHaveNoLabelGlyph() {
        // Rows written before the LiteRT swap carry "plastic", not a model
        // label; they must fall through to the category glyph.
        assertNull(labelIconRes("plastic"))
        assertNull(labelIconRes(""))
    }

    private fun readShippedLabels(): List<String> {
        val file = locateLabelsFile()
        val labels = file.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        assertTrue("$file is empty", labels.isNotEmpty())
        return labels
    }

    /** Same lookup as `WasteCategoryTest`: Gradle's `ecosort.labels`, else walk up to `models/`. */
    private fun locateLabelsFile(): File {
        System.getProperty("ecosort.labels")?.let { path ->
            val fromGradle = File(path)
            if (fromGradle.isFile) return fromGradle
        }
        val workingDir = System.getProperty("user.dir") ?: "."
        var dir: File? = File(workingDir).absoluteFile
        while (dir != null) {
            val models = File(dir, "models")
            if (models.isDirectory) {
                val found = models.walkTopDown().maxDepth(2)
                    .firstOrNull { it.name == "labels.txt" }
                if (found != null) return found
            }
            dir = dir.parentFile
        }
        throw AssertionError(
            "could not find models/<version>/labels.txt from $workingDir; " +
                "run the unit tests through Gradle so `ecosort.labels` is set"
        )
    }
}
