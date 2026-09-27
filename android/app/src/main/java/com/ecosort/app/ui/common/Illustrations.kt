package com.ecosort.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ecosort.app.ui.theme.EcoSortTheme

/*
 * Spot illustrations for empty states and hero blocks.
 *
 * Drawn in code rather than shipped as assets, for two reasons: they take the
 * theme's colours, so they are right in dark mode without a second set, and
 * they cost no downloads and no licence. Each is drawn on a unit square --
 * coordinates are fractions of the side -- so any size works.
 */

/** A bottle inside viewfinder brackets: "point the camera at an item". */
@Composable
fun ScanTargetIllustration(modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val backdrop = MaterialTheme.colorScheme.primaryContainer
    val bracket = MaterialTheme.colorScheme.primary
    val bottle = EcoSortTheme.colors.streams.plastic
    Canvas(modifier.size(size)) {
        drawCircle(backdrop)
        // Bottle: cap, neck, shoulders, body, label band.
        drawRoundRect(bottle.onContainer, u(0.42f, 0.18f), s(0.16f, 0.07f), r(0.02f))
        drawRect(bottle.accent, u(0.445f, 0.24f), s(0.11f, 0.08f))
        val body = Path().apply {
            moveTo(ux(0.445f), uy(0.31f))
            cubicTo(ux(0.445f), uy(0.36f), ux(0.36f), uy(0.37f), ux(0.36f), uy(0.44f))
            lineTo(ux(0.36f), uy(0.76f))
            quadraticTo(ux(0.36f), uy(0.80f), ux(0.40f), uy(0.80f))
            lineTo(ux(0.60f), uy(0.80f))
            quadraticTo(ux(0.64f), uy(0.80f), ux(0.64f), uy(0.76f))
            lineTo(ux(0.64f), uy(0.44f))
            cubicTo(ux(0.64f), uy(0.37f), ux(0.555f), uy(0.36f), ux(0.555f), uy(0.31f))
            close()
        }
        drawPath(body, bottle.accent)
        drawRect(bottle.container, u(0.36f, 0.52f), s(0.28f, 0.12f))
        // Viewfinder brackets.
        corners(bracket, inset = 0.2f, arm = 0.13f, width = 0.035f)
    }
}

/** A bin with a sprout: "nothing sorted yet". */
@Composable
fun EmptyBinIllustration(modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val backdrop = MaterialTheme.colorScheme.surfaceContainerHigh
    val bin = MaterialTheme.colorScheme.primary
    val rib = MaterialTheme.colorScheme.primaryContainer
    val leaf = EcoSortTheme.colors.streams.glass.accent
    Canvas(modifier.size(size)) {
        drawCircle(backdrop)
        sprout(leaf, stemBottom = 0.42f, scale = 0.55f, centreX = 0.5f, top = 0.12f)
        drawRoundRect(bin, u(0.44f, 0.30f), s(0.12f, 0.06f), r(0.02f))
        drawRoundRect(bin, u(0.27f, 0.35f), s(0.46f, 0.07f), r(0.03f))
        val body = Path().apply {
            moveTo(ux(0.31f), uy(0.44f))
            lineTo(ux(0.69f), uy(0.44f))
            lineTo(ux(0.65f), uy(0.80f))
            quadraticTo(ux(0.645f), uy(0.83f), ux(0.61f), uy(0.83f))
            lineTo(ux(0.39f), uy(0.83f))
            quadraticTo(ux(0.355f), uy(0.83f), ux(0.35f), uy(0.80f))
            close()
        }
        drawPath(body, bin)
        for (x in listOf(0.42f, 0.5f, 0.58f)) {
            drawLine(
                rib, Offset(ux(x), uy(0.52f)), Offset(ux(x), uy(0.75f)),
                strokeWidth = ux(0.025f), cap = StrokeCap.Round,
            )
        }
    }
}

/** A trophy with sparkles: the challenge and the level-up. */
@Composable
fun TrophyIllustration(modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val colors = EcoSortTheme.colors
    val backdrop = colors.rewardContainer
    val cup = colors.reward
    val spark = EcoSortTheme.colors.streams.plastic.accent
    Canvas(modifier.size(size)) {
        drawCircle(backdrop)
        val handle = Stroke(width = ux(0.04f), cap = StrokeCap.Round)
        drawArc(cup, 90f, 180f, false, u(0.21f, 0.27f), s(0.16f, 0.16f), style = handle)
        drawArc(cup, -90f, 180f, false, u(0.63f, 0.27f), s(0.16f, 0.16f), style = handle)
        val bowl = Path().apply {
            moveTo(ux(0.31f), uy(0.24f))
            lineTo(ux(0.69f), uy(0.24f))
            lineTo(ux(0.69f), uy(0.36f))
            cubicTo(ux(0.69f), uy(0.50f), ux(0.60f), uy(0.57f), ux(0.5f), uy(0.57f))
            cubicTo(ux(0.40f), uy(0.57f), ux(0.31f), uy(0.50f), ux(0.31f), uy(0.36f))
            close()
        }
        drawPath(bowl, cup)
        drawRect(cup, u(0.46f, 0.56f), s(0.08f, 0.10f))
        drawRoundRect(cup, u(0.37f, 0.65f), s(0.26f, 0.07f), r(0.02f))
        drawRoundRect(cup, u(0.33f, 0.72f), s(0.34f, 0.07f), r(0.02f))
        sparkle(spark, 0.24f, 0.16f, 0.05f)
        sparkle(spark, 0.80f, 0.60f, 0.04f)
        sparkle(spark, 0.18f, 0.66f, 0.03f)
    }
}

/** The brand mark: a two-leaf sprout. */
@Composable
fun SproutMark(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(modifier.size(size)) {
        sprout(color, stemBottom = 0.92f, scale = 1f, centreX = 0.5f, top = 0.06f)
    }
}

// --- drawing helpers, all in unit-square coordinates -------------------------

private fun DrawScope.ux(f: Float) = f * size.minDimension
private fun DrawScope.uy(f: Float) = f * size.minDimension
private fun DrawScope.u(x: Float, y: Float) = Offset(ux(x), uy(y))
private fun DrawScope.s(w: Float, h: Float) = Size(ux(w), uy(h))
private fun DrawScope.r(f: Float) = CornerRadius(ux(f))

private fun DrawScope.corners(color: Color, inset: Float, arm: Float, width: Float) {
    val lo = inset
    val hi = 1f - inset
    val stroke = ux(width)
    fun l(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
        color, Offset(ux(x1), uy(y1)), Offset(ux(x2), uy(y2)),
        strokeWidth = stroke, cap = StrokeCap.Round,
    )
    l(lo, lo, lo + arm, lo); l(lo, lo, lo, lo + arm)
    l(hi, lo, hi - arm, lo); l(hi, lo, hi, lo + arm)
    l(lo, hi, lo + arm, hi); l(lo, hi, lo, hi - arm)
    l(hi, hi, hi - arm, hi); l(hi, hi, hi, hi - arm)
}

/**
 * Two leaves on a stem. [top] is where the taller leaf's tip sits, [stemBottom]
 * where the stem ends; [scale] shrinks the leaves about the stem.
 */
private fun DrawScope.sprout(
    color: Color,
    stemBottom: Float,
    scale: Float,
    centreX: Float,
    top: Float,
) {
    val span = stemBottom - top
    fun x(f: Float) = ux(centreX + (f - 0.5f) * scale)
    fun y(f: Float) = uy(top + f * span)
    drawLine(
        color, Offset(x(0.5f), y(1f)), Offset(x(0.5f), y(0.42f)),
        strokeWidth = ux(0.05f * scale), cap = StrokeCap.Round,
    )
    val left = Path().apply {
        moveTo(x(0.5f), y(0.62f))
        cubicTo(x(0.28f), y(0.62f), x(0.14f), y(0.46f), x(0.16f), y(0.30f))
        cubicTo(x(0.36f), y(0.30f), x(0.5f), y(0.42f), x(0.5f), y(0.62f))
        close()
    }
    val right = Path().apply {
        moveTo(x(0.5f), y(0.46f))
        cubicTo(x(0.5f), y(0.22f), x(0.66f), y(0.02f), x(0.88f), y(0f))
        cubicTo(x(0.90f), y(0.24f), x(0.74f), y(0.46f), x(0.5f), y(0.46f))
        close()
    }
    drawPath(left, color)
    drawPath(right, color)
}

/** A four-point star. */
private fun DrawScope.sparkle(color: Color, cx: Float, cy: Float, radius: Float) {
    val c = u(cx, cy)
    val r = ux(radius)
    val w = r * 0.28f
    val star = Path().apply {
        moveTo(c.x, c.y - r)
        quadraticTo(c.x + w, c.y - w, c.x + r, c.y)
        quadraticTo(c.x + w, c.y + w, c.x, c.y + r)
        quadraticTo(c.x - w, c.y + w, c.x - r, c.y)
        quadraticTo(c.x - w, c.y - w, c.x, c.y - r)
        close()
    }
    drawPath(star, color)
}
