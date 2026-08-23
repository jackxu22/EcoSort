package com.ecosort.app.ml

/**
 * `models/<version>/model_card.json` -- the handoff contract between the AI
 * side and this app.
 *
 * Most of the card is measured rather than declared: `09_export_litert.py`
 * reads the shapes back out of the exported `.tflite` and probes a real frame
 * to decide whether coordinates are pixels or normalized. One field is not
 * measured and never has been -- `output.format`, the order of the six numbers
 * in a row. Its own help text says so: "cannot be introspected; must be filled
 * in by a human."
 *
 * So [disagreements] refuses anything it was not written against, rather than
 * decoding on the assumption that the card still says what it said today. Every
 * one of these mismatches is silent otherwise: boxes land in the wrong place,
 * or on the wrong object, and the app looks like it is merely inaccurate.
 */
data class ModelCard(
    val version: String,
    val classesVersion: String,
    val input: Input,
    val output: Output,
    val classes: List<String>,
) {
    data class Input(
        val shape: List<Int>,
        val layout: String,
        val dtype: String,
        val normalize: String,
    )

    data class Output(
        val shape: List<Int>,
        val format: String,
        val coords: String,
        val nmsRequired: Boolean,
        val confThreshold: Float,
        val nmsIou: Float,
    )

    /** Side of the square input, in pixels. Only meaningful once [disagreements] is empty. */
    val inputSide: Int get() = input.shape[1]

    /** Rows the output holds, padding included. Only meaningful once [disagreements] is empty. */
    val maxDetections: Int get() = output.shape[1]

    /**
     * Every reason this card cannot drive [LiteRtWasteDetector], as sentences.
     * Empty means the contract holds.
     *
     * [interpreterInput] and [interpreterOutput] come from the loaded `.tflite`
     * and win any argument: the card describes the artifact, so if they differ
     * it is the card that is wrong, and a card that is wrong about the shapes
     * is not evidence for anything else it claims.
     */
    fun disagreements(
        labels: List<String>,
        interpreterInput: IntArray,
        interpreterOutput: IntArray,
    ): List<String> {
        val problems = mutableListOf<String>()

        if (input.layout != SUPPORTED_LAYOUT) {
            problems += "input.layout is ${input.layout}; this app feeds $SUPPORTED_LAYOUT"
        }
        if (input.dtype != SUPPORTED_DTYPE) {
            problems += "input.dtype is ${input.dtype}; this app feeds $SUPPORTED_DTYPE"
        }
        if (input.normalize != SUPPORTED_NORMALIZE) {
            problems += "input.normalize is ${input.normalize}; this app applies $SUPPORTED_NORMALIZE"
        }
        if (output.format != SUPPORTED_FORMAT) {
            problems += "output.format is ${output.format}; this app decodes $SUPPORTED_FORMAT"
        }
        if (output.coords != SUPPORTED_COORDS) {
            problems += "output.coords is ${output.coords}; this app un-letterboxes $SUPPORTED_COORDS"
        }
        if (output.nmsRequired) {
            problems += "output.nms_required is true; this app does not run NMS, so the " +
                "export must fuse it (see docs/decisions/0004-inference-head.md)"
        }

        if (input.shape.size != 4 || input.shape[0] != 1 || input.shape[3] != 3) {
            problems += "input.shape is ${input.shape}; expected [1, side, side, 3]"
        } else if (input.shape[1] != input.shape[2]) {
            problems += "input.shape is ${input.shape}; the letterbox assumes a square input"
        }
        if (output.shape.size != 3 || output.shape[0] != 1 || output.shape[2] != ROW_WIDTH) {
            problems += "output.shape is ${output.shape}; expected [1, detections, $ROW_WIDTH]"
        }

        if (interpreterInput.toList() != input.shape) {
            problems += "the .tflite takes ${interpreterInput.toList()} but the card says " +
                "${input.shape}; the card does not describe this artifact"
        }
        if (interpreterOutput.toList() != output.shape) {
            problems += "the .tflite emits ${interpreterOutput.toList()} but the card says " +
                "${output.shape}; the card does not describe this artifact"
        }

        // A class list that has drifted by one entry relabels everything above
        // the drift and raises no error anywhere -- the ids stay in range.
        if (classes != labels) {
            problems += "labels.txt and model_card.json disagree on the class list: " +
                "labels.txt has ${labels.size} (${labels.take(3)}...), the card has " +
                "${classes.size} (${classes.take(3)}...)"
        }

        if (output.confThreshold !in 0f..1f) {
            problems += "output.conf_threshold is ${output.confThreshold}, which is not a confidence"
        }

        return problems
    }

    companion object {
        const val SUPPORTED_LAYOUT = "NHWC"
        const val SUPPORTED_DTYPE = "float32"
        const val SUPPORTED_NORMALIZE = "x/255.0"
        const val SUPPORTED_FORMAT = "xyxy,score,class_id"
        const val SUPPORTED_COORDS = "pixels"

        /** x1, y1, x2, y2, score, class_id. */
        const val ROW_WIDTH = 6
    }
}
