package com.ecosort.app.ui.scan

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecosort.app.R
import com.ecosort.app.ui.theme.BrandFontFamily
import com.ecosort.app.ui.theme.LightReward

/**
 * The payoff at the moment of the action (WBS 2.5.4): the viewfinder flashes
 * and the XP floats up off the object that earned it, on a pill in the reward
 * accent -- the one colour on this screen that never means a bin.
 *
 * This is Goal G2's whole premise -- the reward has to land *when* the scan
 * does, on the thing that was scanned, or it stops reading as a consequence of
 * what the user just did and starts reading as chrome.
 *
 * Each award animates independently, keyed on its own sequence number, so two
 * objects logged in the same frame get two payouts rather than one that
 * restarts. The flash is shared: it is a property of "something scored", not
 * of any one object, and two overlapping flashes would just read as a brighter
 * one.
 *
 * **Frame rate.** Every value here is an [Animatable] read inside a [Canvas]
 * draw block, so a running award redraws that one Canvas and recomposes
 * nothing -- the camera preview, the detection boxes and the status pills are
 * all untouched. That is the NFR7 constraint: the reward must not cost frames
 * on the thing it is rewarding.
 *
 * **Reduced motion.** When the device has animations turned off, nothing
 * moves: the points appear in place, hold, and go, and the flash is skipped
 * entirely. The information survives; only the travel is dropped.
 */
@Composable
fun ScanAwardOverlay(
    awards: List<SequencedAward>,
    frameWidth: Int,
    frameHeight: Int,
    onAwardFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (awards.isEmpty()) return
    val reducedMotion = rememberReducedMotion()

    // Keyed on the newest award rather than on the list: a second award
    // arriving mid-flash restarts it, which is what "something scored" should
    // look like when it happens twice in a row.
    if (!reducedMotion) {
        FlashLayer(trigger = awards.last().sequence, modifier = modifier)
    }

    for (award in awards) {
        key(award.sequence) {
            PointsLayer(
                award = award,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                reducedMotion = reducedMotion,
                onFinished = { onAwardFinished(award.sequence) },
                modifier = modifier,
            )
        }
    }
}

/** An award plus the identity the composition needs to animate it exactly once. */
data class SequencedAward(val sequence: Long, val award: ScanAward)

/**
 * A single white wash over the viewfinder, brightest at the start -- a shutter,
 * not a colour. It used to be green, which now means glass.
 *
 * Deliberately brief and deliberately weak: this sits on top of a live camera
 * feed the user is still aiming, and anything stronger would hide the very
 * thing they are pointing at.
 */
@Composable
private fun FlashLayer(trigger: Long, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(trigger) {
        alpha.snapTo(FLASH_PEAK_ALPHA)
        alpha.animateTo(0f, tween(FLASH_MILLIS, easing = LinearEasing))
    }

    Canvas(modifier) {
        if (alpha.value <= 0f) return@Canvas
        drawRect(color = Color.White.copy(alpha = alpha.value), size = size)
    }
}

/** One "+N" rising off the box that earned it, then fading out. */
@Composable
private fun PointsLayer(
    award: SequencedAward,
    frameWidth: Int,
    frameHeight: Int,
    reducedMotion: Boolean,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(0f) }
    val label = stringResource(R.string.scan_award_points, award.award.points)
    val textMeasurer = rememberTextMeasurer()

    LaunchedEffect(award.sequence) {
        val duration = if (reducedMotion) STATIC_HOLD_MILLIS else RISE_MILLIS
        progress.animateTo(1f, tween(duration, easing = LinearEasing))
        onFinished()
    }

    Canvas(modifier) {
        // Nothing to place a box against until the first analysed frame has
        // reported its size; PreviewFit would divide by zero.
        if (frameWidth <= 0 || frameHeight <= 0) return@Canvas

        val measured = textMeasurer.measure(
            text = label,
            style = TextStyle(fontFamily = BrandFontFamily, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold),
        )
        val fit = PreviewFit.of(frameWidth, frameHeight, size.width, size.height)
        val box = award.award.boundingBox

        // Centred on the box horizontally, starting at its top edge.
        val centreX = fit.x((box.left + box.right) / 2f)
        val startY = fit.y(box.top)

        val travelled = if (reducedMotion) 0f else RISE_DISTANCE_DP.dp.toPx() * progress.value
        // Opaque for the first stretch so the number is readable before it
        // starts to go; a fade that begins at zero never reads as a value.
        val alpha = if (reducedMotion) {
            1f
        } else {
            ((1f - progress.value) / (1f - FADE_STARTS_AT)).coerceIn(0f, 1f)
        }
        if (alpha <= 0f) return@Canvas

        val padH = 10.dp.toPx()
        val padV = 4.dp.toPx()
        val pillWidth = measured.size.width + padH * 2
        val pillHeight = measured.size.height + padV * 2
        val pillLeft = centreX - pillWidth / 2f
        val pillTop = startY - pillHeight - travelled
        drawRoundRect(
            color = AwardPill.copy(alpha = alpha),
            topLeft = Offset(pillLeft, pillTop),
            size = Size(pillWidth, pillHeight),
            cornerRadius = CornerRadius(pillHeight / 2f),
        )
        drawText(
            textLayoutResult = measured,
            color = Color.White.copy(alpha = alpha),
            topLeft = Offset(pillLeft + padH, pillTop + padV),
        )
    }
}

/**
 * Whether the device has been asked to keep still.
 *
 * Android has no direct equivalent of `prefers-reduced-motion`; the setting
 * that actually reflects the user's choice is the animator duration scale,
 * which both Developer options and the Accessibility "Remove animations"
 * toggle drive to zero.
 *
 * Read once per composition rather than observed: the value is stable for the
 * life of a session in practice, and the Scan tab re-enters composition often
 * enough that a mid-session change is picked up on the next visit.
 */
@Composable
private fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { context.animatorDurationScale() == 0f }
}

private fun Context.animatorDurationScale(): Float =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

/**
 * The reward accent's light value, fixed rather than themed: this is drawn over
 * live camera output, which is any colour and any brightness, and white text on
 * it holds up on all of them.
 */
private val AwardPill = LightReward

private const val FLASH_MILLIS = 320
private const val FLASH_PEAK_ALPHA = 0.28f
private const val RISE_MILLIS = 900
private const val RISE_DISTANCE_DP = 56
/** Fraction of the rise the points stay fully opaque for. */
private const val FADE_STARTS_AT = 0.35f
private const val STATIC_HOLD_MILLIS = 700
