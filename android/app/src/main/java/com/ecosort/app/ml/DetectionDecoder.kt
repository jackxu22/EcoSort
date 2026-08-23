package com.ecosort.app.ml

import com.ecosort.app.model.Detection
import com.ecosort.app.model.NormalizedBox
import kotlin.math.roundToInt

/**
 * Turns the model's `[detections, 6]` output block into [Detection]s.
 *
 * The head emits a fixed number of rows whatever the frame contains -- 300 for
 * this export -- and pads the unused ones. Rows are `x1, y1, x2, y2, score,
 * class_id`, with the coordinates in pixels of the square model input, so
 * un-letterboxing is this class's job as much as thresholding is.
 *
 * NMS is not: the export fuses it, and [ModelCard.disagreements] refuses any
 * card that says otherwise. See docs/decisions/0004-inference-head.md.
 */
class DetectionDecoder(
    private val labels: List<String>,
    /**
     * Rows below this are dropped. The graph already applies the card's
     * `conf_threshold`, so the only useful values here are stricter ones.
     */
    private val confidenceThreshold: Float,
) {

    /**
     * Decodes one frame's rows, in the order the model produced them -- which
     * for this export is descending by score.
     */
    fun decode(rows: Array<FloatArray>, letterbox: Letterbox): List<Detection> {
        val detections = ArrayList<Detection>()
        for (row in rows) {
            if (row.size < ModelCard.ROW_WIDTH) continue

            // Written as `!(score >= t)` so a NaN score is dropped rather than
            // kept; padding rows are not guaranteed to be zeroed.
            val score = row[4]
            if (!(score >= confidenceThreshold)) continue

            val classId = row[5].roundToInt()
            if (classId !in labels.indices) continue

            var left = letterbox.toSourceX(row[0])
            var right = letterbox.toSourceX(row[2])
            var top = letterbox.toSourceY(row[1])
            var bottom = letterbox.toSourceY(row[3])
            if (right < left) left = right.also { right = left }
            if (bottom < top) top = bottom.also { bottom = top }

            // Clamped to the frame: a box may legitimately extend into the
            // padding, and the overlay would otherwise draw outside the preview.
            left = left.coerceIn(0f, 1f)
            top = top.coerceIn(0f, 1f)
            right = right.coerceIn(0f, 1f)
            bottom = bottom.coerceIn(0f, 1f)
            // Everything that survives to here and still has no area sat
            // entirely in the padding, which is not a detection in the frame.
            if (right <= left || bottom <= top) continue

            detections += Detection(
                label = labels[classId],
                confidence = score.coerceIn(0f, 1f),
                boundingBox = NormalizedBox(left, top, right, bottom),
            )
        }
        return detections
    }
}
