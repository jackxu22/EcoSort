package com.ecosort.app.model

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the label mapping to the label list the build actually ships.
 *
 * A class added to `ai/configs/classes.yaml` reaches the app as one more line
 * in `labels.txt` and one more class id out of the detector. Nothing else in
 * the app would object: the new label simply resolves to `UNKNOWN` and every
 * box for it renders grey and nameless. These tests are the objection.
 */
class WasteCategoryTest {

    private val shippedLabels: List<String> = readShippedLabels()

    @Test
    fun everyShippedLabelResolvesToACategory() {
        val unmapped = shippedLabels.filter { WasteCategory.fromLabel(it) == WasteCategory.UNKNOWN }
        assertEquals(
            "labels.txt has label(s) with no category. Add them to " +
                "WasteCategory.modelLabels: $unmapped",
            emptyList<String>(),
            unmapped,
        )
    }

    @Test
    fun mappingClaimsNoLabelTheModelCannotEmit() {
        val shipped = shippedLabels.toSet()
        val phantom = WasteCategory.detectable
            .flatMap { category -> category.modelLabels.map { category to it } }
            .filterNot { (_, label) -> label in shipped }
        assertEquals(
            "WasteCategory maps label(s) that are not in labels.txt -- a typo, " +
                "or a class that classes.yaml has since dropped: $phantom",
            emptyList<Pair<WasteCategory, String>>(),
            phantom,
        )
    }

    @Test
    fun everyDetectableCategoryCarriesAtLeastOneLabel() {
        val empty = WasteCategory.detectable.filter { it.modelLabels.isEmpty() }
        assertEquals(
            "category/categories the model can never produce: $empty",
            emptyList<WasteCategory>(),
            empty,
        )
    }

    @Test
    fun noLabelBelongsToTwoCategories() {
        val seen = mutableMapOf<String, WasteCategory>()
        val clashes = mutableListOf<String>()
        for (category in WasteCategory.detectable) {
            for (label in category.modelLabels) {
                val owner = seen.put(label, category)
                if (owner != null) clashes += "$label -> $owner and $category"
            }
        }
        assertEquals(emptyList<String>(), clashes)
    }

    /**
     * `scan_records` rows written before the LiteRT swap hold the coarse
     * category label, and History and Stats resolve them the same way. They
     * have to keep working across the swap.
     */
    @Test
    fun coarseCategoryLabelsStillResolve() {
        for (category in WasteCategory.detectable) {
            assertEquals(category, WasteCategory.fromLabel(category.label))
        }
    }

    @Test
    fun resolutionIgnoresCaseAndSurroundingSpace() {
        assertEquals(WasteCategory.PLASTIC, WasteCategory.fromLabel("Plastic_Bottle"))
        assertEquals(WasteCategory.METAL, WasteCategory.fromLabel("  aluminum_can  "))
    }

    @Test
    fun unrecognisedLabelIsUnknownRatherThanAGuess() {
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("tyre"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel(""))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("   "))
        // Substring of a real label, and deliberately not a match.
        assertNotEquals(WasteCategory.PLASTIC, WasteCategory.fromLabel("bottle"))
    }

    /**
     * The material split the enum encodes, spelled out once so a reshuffle has
     * to be deliberate. Cases worth arguing about are commented in
     * [WasteCategory] itself.
     */
    @Test
    fun materialGroupingIsWhatWeThinkItIs() {
        assertEquals(WasteCategory.PLASTIC, WasteCategory.fromLabel("plastic_bottle"))
        assertEquals(WasteCategory.PLASTIC, WasteCategory.fromLabel("plastic_bag"))
        assertEquals(WasteCategory.PLASTIC, WasteCategory.fromLabel("plastic_food_container"))
        assertEquals(WasteCategory.PLASTIC, WasteCategory.fromLabel("snack_bag"))
        assertEquals(WasteCategory.METAL, WasteCategory.fromLabel("aluminum_can"))
        assertEquals(WasteCategory.METAL, WasteCategory.fromLabel("food_can"))
        assertEquals(WasteCategory.GLASS, WasteCategory.fromLabel("glass_bottle"))
        assertEquals(WasteCategory.PAPER, WasteCategory.fromLabel("cardboard_box"))
        assertEquals(WasteCategory.PAPER, WasteCategory.fromLabel("paper_sheet"))
        assertEquals(WasteCategory.E_WASTE, WasteCategory.fromLabel("battery"))
    }

    /**
     * Deleted in classes.yaml 0.6.0, 0.7.0 and 0.9.0 -- the last took the
     * organic classes, and with them the `organic` category label that
     * pre-LiteRT History rows carry. They resolve to UNKNOWN rather than
     * throwing, which is the right behaviour for a label the app has never
     * heard of -- but an installed build staged against an older model still
     * emits them, and History rows written before the deletion still contain
     * them. This pins that they degrade rather than crash.
     */
    @Test
    fun labelsDeletedFromTheClassListResolveToUnknown() {
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("paper_cup"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("beverage_carton"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("foam_food_container"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("plastic_cup"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("plastic_bottle_cap"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("plastic_cutlery"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("straw"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("fruit"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("food_waste"))
        assertEquals(WasteCategory.UNKNOWN, WasteCategory.fromLabel("organic"))
    }

    private fun readShippedLabels(): List<String> {
        val file = locateLabelsFile()
        val labels = file.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        assertTrue("$file is empty", labels.isNotEmpty())
        return labels
    }

    /**
     * Gradle passes the path (see `ecosort.labels` in app/build.gradle.kts).
     * The walk up from the working directory is the fallback for a runner that
     * bypasses Gradle; failing loudly beats silently testing nothing.
     */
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
