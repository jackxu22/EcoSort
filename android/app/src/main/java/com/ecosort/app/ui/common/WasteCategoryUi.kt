package com.ecosort.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Hardware
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.filled.WineBar
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.theme.StreamColors
import java.util.Locale

@StringRes
fun WasteCategory.displayNameRes(): Int = when (this) {
    WasteCategory.PAPER -> R.string.category_paper
    WasteCategory.PLASTIC -> R.string.category_plastic
    WasteCategory.METAL -> R.string.category_metal
    WasteCategory.GLASS -> R.string.category_glass
    WasteCategory.E_WASTE -> R.string.category_e_waste
    WasteCategory.UNKNOWN -> R.string.category_unknown
}

fun WasteCategory.icon(): ImageVector = when (this) {
    WasteCategory.PAPER -> Icons.Filled.Description
    WasteCategory.PLASTIC -> Icons.Filled.LocalDrink
    WasteCategory.METAL -> Icons.Filled.Hardware
    WasteCategory.GLASS -> Icons.Filled.WineBar
    WasteCategory.E_WASTE -> Icons.Filled.BatteryChargingFull
    WasteCategory.UNKNOWN -> Icons.Filled.HelpOutline
}

/**
 * The category's stream accent -- overlay boxes, bars, glyphs on a neutral
 * surface. A category has no colour of its own any more: it takes its bin's, so
 * the box around an object and the badge that says where it goes can never
 * disagree again (see [StreamColors]).
 */
fun WasteCategory.markerColor(): Color = disposalBin().tagColor()

/** A glyph on a disc of [markerColor]. */
fun WasteCategory.markerOnColor(): Color = disposalBin().tagOnColor()

/** The category's stream colours for the current theme. */
@Composable
@ReadOnlyComposable
fun WasteCategory.streamColors(): StreamColors = disposalBin().streamColors()

/**
 * Category glyph in a disc of its stream's container colour -- the shared
 * leading element for lists and cards. The glyph takes `onContainer` rather
 * than the accent: plastic's yellow on a pale yellow disc is unreadable.
 *
 * Pass [label] to draw the item's own glyph instead of its category's (see
 * [labelIcon]); the disc keeps the stream colour either way.
 */
@Composable
fun CategoryDisc(
    category: WasteCategory,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    label: String? = null,
) {
    val colors = category.streamColors()
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (label == null) category.icon() else labelIcon(label, category),
            contentDescription = null,
            tint = colors.onContainer,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

/**
 * A model label as a person would read it: `plastic_food_container` ->
 * "Plastic Food Container". Category labels pass through the same way
 * ("plastic" -> "Plastic"), which is what rows written before the LiteRT swap
 * contain. The one formatter for History, the Scan overlay and the Challenge.
 */
fun String.toDisplayLabel(): String = split('_', ' ')
    .filter { it.isNotBlank() }
    .joinToString(" ") { word ->
        word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

/**
 * Where the item belongs. Shown on Learn.
 *
 * Keyed on the coarse category, which is right for most items but not all --
 * see the `beverage_carton` note in [WasteCategory]. Advice that has to differ
 * within one material must key off the model label instead.
 */
@StringRes
fun WasteCategory.binHintRes(): Int = when (this) {
    WasteCategory.PAPER -> R.string.learn_bin_paper
    WasteCategory.PLASTIC -> R.string.learn_bin_plastic
    WasteCategory.METAL -> R.string.learn_bin_metal
    WasteCategory.GLASS -> R.string.learn_bin_glass
    WasteCategory.E_WASTE -> R.string.learn_bin_e_waste
    WasteCategory.UNKNOWN -> R.string.learn_bin_unknown
}
