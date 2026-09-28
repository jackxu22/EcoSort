package com.ecosort.app.ui.scan

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecosort.app.model.TrackedDetection
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.LabelIconRes
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.markerColor
import com.ecosort.app.ui.common.markerOnColor
import com.ecosort.app.ui.common.normalisedLabel
import com.ecosort.app.ui.common.toDisplayLabel
import com.ecosort.app.ui.theme.BrandFontFamily

/**
 * Draws the tracked objects over the preview, in the preview's own coordinates.
 *
 * Boxes arrive as fractions of the analysed frame, so this has to know where
 * that frame sits inside the view -- see [PreviewFit] and the `FIT_CENTER` note
 * in [CameraPreview]. Overlay it on the preview at exactly the same size.
 *
 * What a box says, and nothing else:
 *
 * - **Its colour is the bin.** One palette for boxes and bins (see
 *   `StreamColors`), so the colour on the object already answers "where does
 *   this go" -- which is why there is no separate bin badge any more.
 * - **Solid corner brackets: sure.** The model is confident, and the object is
 *   logged or about to be. **A dashed outline: not sure.** Below the auto-log
 *   threshold, nothing is logged unless the user says so, and the outline
 *   looks tentative because it is. This is the hybrid logging rule made
 *   visible; before, a sure box and an unsure one were drawn identically.
 * - **The chip names the item** ("Plastic Bottle") and ticks it once logged.
 *   No confidence percentage: the outline already says sure or not, and a
 *   number on the camera invited people to read 71% as a grade.
 * - **The disc in the bottom-left corner shows the item** (SCRUM-68): its own
 *   glyph on its bin's colour, so the answer survives on a box too small or
 *   too crowded for the chip to be read, and for anyone who cannot tell the
 *   stream colours apart.
 *
 * Brackets "lock on" -- they close in from slightly outside the box over the
 * first quarter-second of a track -- so a new object visibly registers.
 *
 * These are tracked boxes, so what is drawn is the smoothed position, and a box
 * the detector missed this frame is still drawn from its coasted position. A
 * coasted box looks exactly like an observed one on purpose: alternating any
 * visual state with the detector's hit-and-miss pattern would bring back the
 * flicker the tracker removed.
 */
@Composable
fun DetectionOverlay(
    detections: List<TrackedDetection>,
    frameWidth: Int,
    frameHeight: Int,
    modifier: Modifier = Modifier,
    /**
     * True in Quiz (SCRUM-58): every box in white, no chip. A per-bin colour
     * would give the answer away as surely as the text would.
     */
    concealLabel: Boolean = false,
    /**
     * The object the screen is about: the Sort answer panel's subject, or the
     * question being asked in a frozen Quiz scene (SCRUM-102). Drawn heavier;
     * in the Quiz the other boxes fade right back, because "this one of
     * three" is the question and they are only its context.
     */
    focusedTrackId: Int? = null,
    /**
     * In a concealed scene, the one box whose answer has just been revealed:
     * drawn in its bin's colour with its name, while the rest stay white.
     */
    revealedTrackId: Int? = null,
    /** Called with the track under a tap, if any. */
    onTapTrack: ((Int) -> Unit)? = null,
) {
    val textMeasurer = rememberTextMeasurer()
    // Every glyph a box may carry, as painters: the Canvas below has no
    // composition to resolve a drawable in. Both loops run over fixed lists in
    // a fixed order, so the remembered slots never shift.
    val labelPainters = LabelIconRes.mapValues { (_, res) -> rememberVectorPainter(ImageVector.vectorResource(res)) }
    val categoryPainters = WasteCategory.entries.associateWith { rememberVectorPainter(it.icon()) }
    // When each track was first drawn, for the lock-on. A plain map touched only
    // from the draw phase: it is bookkeeping for an animation, not state
    // anything should recompose on.
    val firstSeen = remember { HashMap<Int, Long>() }
    // The lock-on runs on the frame clock, not on detector updates: those come
    // at ~15 FPS on a phone and stop entirely when the feed is frozen, which
    // left the brackets stuck at their starting size. Ticks only while a new
    // track is still locking on, so a steady scene costs no extra frames.
    val clock = remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    val trackIds = detections.map { it.trackId }
    LaunchedEffect(trackIds) {
        val until = SystemClock.uptimeMillis() + LOCK_ON_MILLIS
        while (SystemClock.uptimeMillis() < until) {
            withFrameMillis { clock.longValue = SystemClock.uptimeMillis() }
        }
        clock.longValue = SystemClock.uptimeMillis()
    }
    val currentDetections by rememberUpdatedState(detections)
    val currentOnTap by rememberUpdatedState(onTapTrack)

    val tapModifier = if (onTapTrack == null) {
        Modifier
    } else {
        Modifier.pointerInput(frameWidth, frameHeight) {
            detectTapGestures { tap ->
                val fit = PreviewFit.of(frameWidth, frameHeight, size.width.toFloat(), size.height.toFloat())
                // Topmost first: the last box drawn is the one on top.
                currentDetections.asReversed()
                    .firstOrNull { rectOf(it, fit).contains(tap) }
                    ?.let { currentOnTap?.invoke(it.trackId) }
            }
        }
    }

    Canvas(modifier.then(tapModifier)) {
        val fit = PreviewFit.of(frameWidth, frameHeight, size.width, size.height)
        val now = clock.longValue
        firstSeen.keys.retainAll(detections.mapTo(HashSet()) { it.trackId })
        val several = detections.size > 1

        for (detection in detections) {
            val box = rectOf(detection, fit)
            if (box.width <= 0f || box.height <= 0f) continue

            val age = now - firstSeen.getOrPut(detection.trackId) { now }
            val lockOn = (age / LOCK_ON_MILLIS.toFloat()).coerceIn(0f, 1f)
            val eased = 1f - (1f - lockOn) * (1f - lockOn) * (1f - lockOn)
            val inflate = (1f - eased) * LOCK_ON_INFLATE * minOf(box.width, box.height)
            val drawn = box.inflate(inflate)

            val focused = detection.trackId == focusedTrackId
            val revealed = concealLabel && detection.trackId == revealedTrackId

            if (concealLabel && !revealed) {
                // Emphasis is weight and opacity, never colour (SCRUM-102):
                // the colour is the answer. The others fade well back so the
                // question is unmistakably about the heavy box.
                val quizAlpha = if (focusedTrackId == null || focused) 1f else 0.35f
                drawBrackets(drawn, Color.White.copy(alpha = quizAlpha), focused)
                continue
            }

            // With several objects in view, the ones the panel is not about
            // step back a little, so the heavier focused box reads as "this one".
            val alpha = if (several && !focused) 0.7f else 1f

            val colour = detection.category.markerColor().copy(alpha = alpha)
            val sure = detection.isLogged || detection.confidence >= ScanViewModel.CONFIDENCE_THRESHOLD
            if (sure) {
                drawBrackets(drawn, colour, focused)
            } else {
                drawTentative(drawn, colour, focused)
            }

            drawChip(
                box = drawn,
                text = detection.label.toDisplayLabel(),
                dot = colour,
                logged = detection.isLogged,
                measure = { text, style -> textMeasurer.measure(text, style) },
                alpha = alpha,
            )

            drawItemBadge(
                box = drawn,
                glyph = labelPainters[detection.label.normalisedLabel()]
                    ?: categoryPainters.getValue(detection.category),
                disc = detection.category.markerColor(),
                glyphColour = detection.category.markerOnColor(),
                alpha = alpha,
            )
        }
    }
}

private fun rectOf(detection: TrackedDetection, fit: PreviewFit): Rect {
    val box = detection.boundingBox
    return Rect(fit.x(box.left), fit.y(box.top), fit.x(box.right), fit.y(box.bottom))
}

/**
 * Four L-shaped corners: the "sure" outline.
 *
 * Each corner is one path rather than two lines, so a faded box's corner is not
 * darker where the two arms overlap. Drawn over a [BoxHalo] casing -- see there.
 */
private fun DrawScope.drawBrackets(rect: Rect, colour: Color, focused: Boolean) {
    val stroke = (if (focused) 5.dp else 3.5.dp).toPx()
    val arm = (minOf(rect.width, rect.height) * 0.25f).coerceIn(14.dp.toPx(), 40.dp.toPx())
    val corners = Path().apply {
        fun corner(corner: Offset, dx: Float, dy: Float) {
            moveTo(corner.x + dx, corner.y)
            lineTo(corner.x, corner.y)
            lineTo(corner.x, corner.y + dy)
        }
        with(rect) {
            corner(topLeft, arm, arm)
            corner(topRight, -arm, arm)
            corner(bottomLeft, arm, -arm)
            corner(bottomRight, -arm, -arm)
        }
    }
    fun stroke(width: Float) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

    drawPath(corners, BoxHalo.copy(alpha = colour.alpha), style = stroke(stroke + 2 * BoxHaloWidth.toPx()))
    drawPath(corners, colour, style = stroke(stroke))
}

/** A dashed rounded outline: the "not sure" one, over the same [BoxHalo] casing. */
private fun DrawScope.drawTentative(rect: Rect, colour: Color, focused: Boolean) {
    val width = (if (focused) 3.5.dp else 2.5.dp).toPx()
    // One dash pattern for both passes, so each casing dash sits exactly under
    // its colour dash; the round caps make the casing reach past its ends.
    val dashes = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 8.dp.toPx()))
    fun outline(paint: Color, strokeWidth: Float) = drawRoundRect(
        color = paint,
        topLeft = rect.topLeft,
        size = rect.size,
        cornerRadius = CornerRadius(10.dp.toPx()),
        style = Stroke(width = strokeWidth, pathEffect = dashes, cap = StrokeCap.Round),
    )

    outline(BoxHalo.copy(alpha = colour.alpha), width + 2 * BoxHaloWidth.toPx())
    outline(colour, width)
}

/**
 * The dark casing under every box outline, as on a map's roads.
 *
 * A single-colour stroke cannot hold 3:1 (WCAG 1.4.11, non-text contrast)
 * against every scene a camera sees: plastic's yellow is 1.97:1 on a white wall,
 * and every stream colour drops to about 1:1 on a mid-grey one. With a casing,
 * the colour's neighbour is always this black, whatever is behind it, and the
 * casing itself stands off any light background. The weakest pairs are the
 * greys -- general waste at 4.56:1, metal at 4.80:1 -- pinned by
 * `BoxContrastTest`.
 *
 * Opaque on purpose: a translucent casing takes on the scene's lightness, and
 * even 80% black over white leaves metal at 2.89:1. Boxes faded back as
 * context (several objects, the other boxes in a Quiz scene) fade the casing
 * with them, and give up the guarantee along with their emphasis.
 */
internal val BoxHalo = Color.Black

/** How far the casing reaches past the colour stroke on each side. */
private val BoxHaloWidth = 1.5.dp

/**
 * The item's name on a white chip above the box, with a dot of the bin colour.
 *
 * White with dark text rather than the bin colour with white text: the chip sits
 * on live camera output of any brightness, and white text fails contrast on
 * three of the five stream colours (plastic's yellow worst of all). The dot
 * keeps the colour link.
 */
private fun DrawScope.drawChip(
    box: Rect,
    text: String,
    dot: Color,
    logged: Boolean,
    measure: (String, TextStyle) -> androidx.compose.ui.text.TextLayoutResult,
    alpha: Float,
) {
    val label = if (logged) "$text  ✓" else text
    val measured = measure(label, ChipStyle)
    val padH = 8.dp.toPx()
    val padV = 4.dp.toPx()
    val dotSize = 8.dp.toPx()
    val gap = 6.dp.toPx()
    val width = padH + dotSize + gap + measured.size.width + padH
    val height = measured.size.height + padV * 2
    val margin = 6.dp.toPx()

    // Above the box when there is room, tucked inside it when there is not --
    // an object at the top edge of the frame is common, not exceptional.
    val top = if (box.top - height - margin >= 0f) box.top - height - margin else box.top + margin
    val left = box.left.coerceIn(0f, (size.width - width).coerceAtLeast(0f))

    drawRoundRect(
        color = Color.White.copy(alpha = 0.94f * alpha),
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = CornerRadius(height / 2f),
    )
    // A hairline, so the chip still has an edge over a white wall or sky.
    drawRoundRect(
        color = Color.Black.copy(alpha = 0.18f * alpha),
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = CornerRadius(height / 2f),
        style = Stroke(width = 1.dp.toPx()),
    )
    drawCircle(
        color = dot,
        radius = dotSize / 2f,
        center = Offset(left + padH + dotSize / 2f, top + height / 2f),
    )
    drawText(
        textLayoutResult = measured,
        color = ChipText.copy(alpha = alpha),
        topLeft = Offset(left + padH + dotSize + gap, top + padV),
    )
}

/**
 * The item's glyph in a small disc of its bin colour, just inside the box's
 * bottom-left corner -- clear of the bracket, and kept on screen when the box
 * runs off the edge.
 *
 * Ringed in white for the same reason the chip is white: it sits on live camera
 * output of any brightness, and a grey disc on a grey tin has no edge otherwise.
 */
private fun DrawScope.drawItemBadge(
    box: Rect,
    glyph: Painter,
    disc: Color,
    glyphColour: Color,
    alpha: Float,
) {
    val radius = BadgeDiameter.toPx() / 2f
    val inset = BadgeInset.toPx()
    val centre = Offset(
        x = (box.left + inset + radius).coerceIn(radius, (size.width - radius).coerceAtLeast(radius)),
        y = (box.bottom - inset - radius).coerceIn(radius, (size.height - radius).coerceAtLeast(radius)),
    )
    drawCircle(Color.White.copy(alpha = 0.94f * alpha), radius + BadgeRim.toPx(), centre)
    drawCircle(disc.copy(alpha = alpha), radius, centre)

    val side = BadgeGlyph.toPx()
    translate(centre.x - side / 2f, centre.y - side / 2f) {
        with(glyph) {
            draw(Size(side, side), alpha = alpha, colorFilter = ColorFilter.tint(glyphColour))
        }
    }
}

private val BadgeDiameter = 26.dp
private val BadgeGlyph = 16.dp
private val BadgeRim = 1.5.dp

/** From the box's corner to the disc's edge: clear of the widest bracket stroke. */
private val BadgeInset = 8.dp

private val ChipStyle = TextStyle(
    fontFamily = BrandFontFamily,
    fontSize = 13.sp,
    fontWeight = FontWeight.Bold,
)

private val ChipText = Color(0xFF1A1C1A)

private const val LOCK_ON_MILLIS = 250

/** How far outside the box, as a fraction of its short side, the lock-on starts. */
private const val LOCK_ON_INFLATE = 0.18f
