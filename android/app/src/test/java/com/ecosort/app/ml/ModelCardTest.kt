package com.ecosort.app.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Each case here is a way the handoff contract can break without anything
 * throwing: the app would keep decoding, keep drawing boxes, and be wrong.
 * `output.format` is the sharpest of them, because nothing on the AI side
 * measures it -- `10_export_litert.py` says so itself.
 */
class ModelCardTest {

    @Test
    fun theShippedContractIsAccepted() {
        assertEquals(emptyList<String>(), card().disagreements(LABELS, INPUT_SHAPE, OUTPUT_SHAPE))
    }

    @Test
    fun aReorderedRowIsRefused() {
        val problems = card(
            output = output().copy(format = "class_id,score,xyxy")
        ).disagreements(LABELS, INPUT_SHAPE, OUTPUT_SHAPE)

        assertMentions(problems, "output.format")
    }

    @Test
    fun normalizedCoordinatesAreRefused() {
        val problems = card(
            output = output().copy(coords = "normalized")
        ).disagreements(LABELS, INPUT_SHAPE, OUTPUT_SHAPE)

        assertMentions(problems, "output.coords")
    }

    /** The app has no NMS. A card asking for it is asking for stacked boxes. */
    @Test
    fun aModelStillNeedingNmsIsRefused() {
        val problems = card(
            output = output().copy(nmsRequired = true)
        ).disagreements(LABELS, INPUT_SHAPE, OUTPUT_SHAPE)

        assertMentions(problems, "nms_required")
    }

    @Test
    fun aChannelsFirstInputIsRefused() {
        val problems = card(
            input = input().copy(layout = "NCHW", shape = listOf(1, 3, 320, 320))
        ).disagreements(LABELS, listOf(1, 3, 320, 320).toIntArray(), OUTPUT_SHAPE)

        assertMentions(problems, "input.layout")
    }

    @Test
    fun anUnnormalizedInputIsRefused() {
        val problems = card(
            input = input().copy(normalize = "none")
        ).disagreements(LABELS, INPUT_SHAPE, OUTPUT_SHAPE)

        assertMentions(problems, "input.normalize")
    }

    @Test
    fun aNonSquareInputIsRefused() {
        val shape = listOf(1, 320, 256, 3)
        val problems = card(input = input().copy(shape = shape))
            .disagreements(LABELS, shape.toIntArray(), OUTPUT_SHAPE)

        assertMentions(problems, "square")
    }

    /**
     * The card describes an artifact. If it does not describe *this* artifact,
     * nothing else it says is evidence for anything.
     */
    @Test
    fun aCardThatDoesNotMatchTheInterpreterIsRefused() {
        val problems = card().disagreements(
            LABELS,
            intArrayOf(1, 640, 640, 3),
            intArrayOf(1, 300, 6),
        )

        assertMentions(problems, "does not describe this artifact")
    }

    /**
     * One extra class relabels everything above it and stays in range, which is
     * exactly the failure ai/configs/classes.yaml warns about.
     */
    @Test
    fun aClassListThatHasDriftedIsRefused() {
        val problems = card().disagreements(
            LABELS.dropLast(1),
            INPUT_SHAPE,
            OUTPUT_SHAPE,
        )

        assertMentions(problems, "disagree on the class list")
    }

    /** Missing fields parse to defaults, and the defaults have to fail. */
    @Test
    fun anEmptyCardIsRefusedOnEveryCount() {
        val empty = ModelCard(
            version = "",
            classesVersion = "",
            input = ModelCard.Input(emptyList(), "", "", ""),
            output = ModelCard.Output(emptyList(), "", "", nmsRequired = true, Float.NaN, Float.NaN),
            classes = emptyList(),
        )

        val problems = empty.disagreements(LABELS, INPUT_SHAPE, OUTPUT_SHAPE)

        assertMentions(problems, "input.layout")
        assertMentions(problems, "output.format")
        assertMentions(problems, "output.coords")
        assertMentions(problems, "nms_required")
        assertMentions(problems, "conf_threshold")
    }

    @Test
    fun sidesAreReadOffTheShapes() {
        assertEquals(320, card().inputSide)
        assertEquals(300, card().maxDetections)
    }

    private fun assertMentions(problems: List<String>, fragment: String) {
        assertTrue(
            "expected a complaint mentioning \"" + fragment + "\", got " + problems,
            problems.any { it.contains(fragment) },
        )
    }

    private fun input() = ModelCard.Input(
        shape = listOf(1, 320, 320, 3),
        layout = "NHWC",
        dtype = "float32",
        normalize = "x/255.0",
    )

    private fun output() = ModelCard.Output(
        shape = listOf(1, 300, 6),
        format = "xyxy,score,class_id",
        coords = "pixels",
        nmsRequired = false,
        confThreshold = 0.25f,
        nmsIou = 0.6f,
    )

    private fun card(
        input: ModelCard.Input = input(),
        output: ModelCard.Output = output(),
        classes: List<String> = LABELS,
    ) = ModelCard(
        version = "0.1.0",
        classesVersion = "0.4.0",
        input = input,
        output = output,
        classes = classes,
    )

    private companion object {
        val LABELS = listOf(
            "plastic_bottle", "plastic_cup", "plastic_bag", "aluminum_can", "food_can",
            "glass_bottle", "cardboard_box", "paper_cup", "paper_sheet", "fruit",
            "food_waste", "beverage_carton", "foam_food_container",
        )
        val INPUT_SHAPE = intArrayOf(1, 320, 320, 3)
        val OUTPUT_SHAPE = intArrayOf(1, 300, 6)
    }
}
