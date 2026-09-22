package com.ecosort.app.ui.scan

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecosort.app.R
import com.ecosort.app.model.Detection
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.markerColor
import kotlin.math.roundToInt

/**
 * Draws detection boxes over the preview, in the preview's own coordinates.
 *
 * Boxes arrive as fractions of the analysed frame, so this has to know where
 * that frame sits inside the view -- see [PreviewFit], and the `FIT_CENTER`
 * note in [CameraPreview]. Overlay this on the preview at exactly the same
 * size, or the two coordinate systems stop agreeing.
 */
@Composable
fun DetectionOverlay(
    detections: List<Detection>,
    frameWidth: Int,
    frameHeight: Int,
    modifier: Modifier = Modifier,
    /**
     * True in Learn Mode (SCRUM-58): draws every box in one shared colour and
     * skips the label chip entirely. A per-category colour would give the
     * answer away as surely as the text would, so concealing only the string
     * and not the colour is not an option here.
     */
    concealLabel: Boolean = false,
) {
    // Resolved here rather than in the draw scope: stringResource is a
    // composable, and DrawScope is not a composition. Skipped entirely when
    // concealed -- there is no reason to resolve a label that will not draw.
    val labelled = if (concealLabel) {
        emptyList()
    } else {
        detections.map { detection ->
            detection to stringResource(
                R.string.scan_box_label,
                stringResource(detection.category.displayNameRes()),
                (detection.confidence * 100).roundToInt(),
            )
        }
    }
    val textMeasurer = rememberTextMeasurer()
    val concealedColor = MaterialTheme.colorScheme.primary

    Canvas(modifier) {
        val fit = PreviewFit.of(frameWidth, frameHeight, size.width, size.height)
        val strokeWidth = 3.dp.toPx()
        val corner = CornerRadius(8.dp.toPx())
        val padding = 4.dp.toPx()

        if (concealLabel) {
            for (detection in detections) {
                val box = detection.boundingBox
                val left = fit.x(box.left)
                val top = fit.y(box.top)
                val width = fit.x(box.right) - left
                val height = fit.y(box.bottom) - top
                if (width <= 0f || height <= 0f) continue

                drawRoundRect(
                    color = concealedColor,
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = corner,
                    style = Stroke(width = strokeWidth),
                )
            }
            return@Canvas
        }

        for ((detection, label) in labelled) {
            val box = detection.boundingBox
            val left = fit.x(box.left)
            val top = fit.y(box.top)
            val width = fit.x(box.right) - left
            val height = fit.y(box.bottom) - top
            if (width <= 0f || height <= 0f) continue

            val color = detection.category.markerColor()
            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = corner,
                style = Stroke(width = strokeWidth),
            )

            val measured = textMeasurer.measure(
                text = label,
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            )
            val chipWidth = measured.size.width + padding * 2
            val chipHeight = measured.size.height + padding
            // Above the box when there is room, tucked inside it when there is
            // not -- an object at the top edge is common, not exceptional.
            val chipTop = if (top - chipHeight >= 0f) top - chipHeight else top
            drawRoundRect(
                color = color,
                topLeft = Offset(left, chipTop),
                size = Size(chipWidth, chipHeight),
                cornerRadius = corner,
            )
            drawText(
                textLayoutResult = measured,
                color = Color.White,
                topLeft = Offset(left + padding, chipTop + padding / 2),
            )
        }
    }
}
