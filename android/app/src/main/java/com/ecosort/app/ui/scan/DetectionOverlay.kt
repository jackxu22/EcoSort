package com.ecosort.app.ui.scan

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecosort.app.R
import com.ecosort.app.model.TrackedDetection
import com.ecosort.app.ui.common.DisposalBin
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.markerColor
import com.ecosort.app.ui.common.tagColor
import kotlin.math.roundToInt

/**
 * Draws detection boxes over the preview, in the preview's own coordinates.
 *
 * Boxes arrive as fractions of the analysed frame, so this has to know where
 * that frame sits inside the view -- see [PreviewFit], and the `FIT_CENTER`
 * note in [CameraPreview]. Overlay this on the preview at exactly the same
 * size, or the two coordinate systems stop agreeing.
 *
 * These are tracked boxes, so what is drawn is the smoothed position rather
 * than the detector's raw one, and a box the detector missed this frame is
 * still drawn from its coasted position. Both are why the overlay no longer
 * blinks between analysed frames. A coasted box is drawn identically to an
 * observed one on purpose: alternating any visual state with the detector's
 * hit-and-miss pattern would put the flicker straight back in.
 */
@Composable
fun DetectionOverlay(
    detections: List<TrackedDetection>,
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
    /**
     * Track id of the object currently being asked about in a frozen Learn
     * Mode scene (SCRUM-102), or null when nothing is singled out.
     *
     * The others stay on screen rather than being hidden: "this one of three"
     * is the context the quiz depends on, and a scene that drops to one box
     * loses it.
     */
    emphasisedTrackId: Int? = null,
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
    val loggedLabel = stringResource(R.string.scan_box_logged)
    val textMeasurer = rememberTextMeasurer()
    val concealedColor = MaterialTheme.colorScheme.primary

    // One painter per bin rather than per box: rememberVectorPainter is a
    // composable and cannot be called from the draw scope, and there are only
    // ever as many as there are DisposalBin entries however many objects are
    // in frame.
    val binPainters = DisposalBin.entries.associateWith { rememberVectorPainter(it.icon()) }

    Canvas(modifier) {
        val fit = PreviewFit.of(frameWidth, frameHeight, size.width, size.height)
        val strokeWidth = 3.dp.toPx()
        val corner = CornerRadius(8.dp.toPx())
        val padding = 4.dp.toPx()
        val chipStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
        // Same text on every logged box, so measured once rather than per box.
        val loggedMeasured = textMeasurer.measure(text = loggedLabel, style = chipStyle)

        if (concealLabel) {
            for (detection in detections) {
                val box = detection.boundingBox
                val left = fit.x(box.left)
                val top = fit.y(box.top)
                val width = fit.x(box.right) - left
                val height = fit.y(box.bottom) - top
                if (width <= 0f || height <= 0f) continue

                // Emphasis is weight and opacity, never colour: the category
                // colour is the answer, and Learn Mode is the one screen that
                // must not give it away.
                val isTarget = emphasisedTrackId == null || detection.trackId == emphasisedTrackId
                drawRoundRect(
                    color = concealedColor.copy(alpha = if (isTarget) 1f else 0.3f),
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = corner,
                    style = Stroke(width = if (isTarget) strokeWidth * 2f else strokeWidth),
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

            val measured = textMeasurer.measure(text = label, style = chipStyle)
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

            // The logged state sits at the box's other top corner, in a colour
            // that means "done" rather than the category's. It is a second chip
            // rather than a change to the box itself: recolouring or dimming the
            // outline would fight the category colours SCRUM-51 is about to make
            // load-bearing, and a box that dims the instant it is logged reads as
            // the detector losing confidence, not as a success.
            if (detection.isLogged) {
                val loggedWidth = loggedMeasured.size.width + padding * 2
                // Right-aligned to the box, but never past its left edge on a
                // narrow box -- the two chips then simply overlap, which is
                // preferable to a badge hanging in space beside nothing.
                val loggedLeft = maxOf(left, left + width - loggedWidth)
                drawRoundRect(
                    color = LoggedChipColor,
                    topLeft = Offset(loggedLeft, chipTop),
                    size = Size(loggedWidth, chipHeight),
                    cornerRadius = corner,
                )
                drawText(
                    textLayoutResult = loggedMeasured,
                    color = Color.White,
                    topLeft = Offset(loggedLeft + padding, chipTop + padding / 2),
                )
            }

            // Where it goes, on the object it belongs to (SCRUM-51). Sits at
            // the box's bottom-left, the one corner the category chip and the
            // logged chip both leave free.
            val bin = detection.category.disposalBin()
            val painter = binPainters[bin] ?: continue
            val badge = BADGE_SIZE_DP.dp.toPx()
            // Clamped into the Canvas rather than to the box: an object at the
            // very edge of frame has a box that is partly off-screen, and a
            // badge pinned to it would be half-cut or invisible. Clamping to
            // what the user can actually see keeps the advice readable, which
            // matters more than the badge sitting exactly on the corner.
            val badgeLeft = (left).coerceIn(0f, (size.width - badge).coerceAtLeast(0f))
            val badgeTop = (top + height - badge)
                .coerceIn(0f, (size.height - badge).coerceAtLeast(0f))

            drawRoundRect(
                color = bin.tagColor(),
                topLeft = Offset(badgeLeft, badgeTop),
                size = Size(badge, badge),
                cornerRadius = corner,
            )
            translate(left = badgeLeft + badge * BADGE_INSET, top = badgeTop + badge * BADGE_INSET) {
                with(painter) {
                    draw(
                        size = Size(badge * (1f - 2 * BADGE_INSET), badge * (1f - 2 * BADGE_INSET)),
                        colorFilter = ColorFilter.tint(Color.White),
                    )
                }
            }
        }
    }
}

private const val BADGE_SIZE_DP = 30

/** Padding around the glyph, as a fraction of the badge. */
private const val BADGE_INSET = 0.18f

/**
 * A fixed green rather than a theme colour: this is drawn over live camera
 * output, so it has to hold up on any background, and it must not shift with
 * light and dark mode the way `colorScheme.primary` does. Material's green 700.
 */
private val LoggedChipColor = Color(0xFF388E3C)
