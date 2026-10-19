package com.ecosort.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The tin-can silhouette from the `food_can` label glyph (SCRUM-68), as the
 * metal stream's glyph.
 *
 * Material Icons has no can, and the hammer (`Icons.Filled.Hardware`) metal
 * used before read as "tools", not as anything that goes in a bin. Built in
 * code rather than loaded with `vectorResource` so [WasteCategory.icon] and
 * [DisposalBin.icon] stay plain, non-composable lookups -- the Scan overlay
 * draws them from a `Canvas`.
 *
 * The path is `docs/icons/labels/food_can.svg`'s, and `CategoryGlyphsTest`
 * fails if the two drift apart.
 */
val MetalCanGlyph: ImageVector by lazy {
    ImageVector.Builder(
        name = "MetalCan",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(METAL_CAN_PATH),
        pathFillType = PathFillType.EvenOdd,
        fill = SolidColor(Color.Black),
    ).build()
}

internal const val METAL_CAN_PATH =
    "M4,6.5C4,4.84 7.58,3.5 12,3.5C16.42,3.5 20,4.84 20,6.5V18C20,19.66 16.42,21 12,21C7.58,21 4,19.66 4,18Z" +
        "M4,6.5C4,8.16 7.58,9.5 12,9.5C16.42,9.5 20,8.16 20,6.5V7.9C20,9.56 16.42,10.9 12,10.9C7.58,10.9 4,9.56 4,7.9Z" +
        "M9.6,15.6C9.6,14.27 10.67,13.2 12,13.2C13.33,13.2 14.4,14.27 14.4,15.6C14.4,16.93 13.33,18 12,18C10.67,18 9.6,16.93 9.6,15.6Z"
