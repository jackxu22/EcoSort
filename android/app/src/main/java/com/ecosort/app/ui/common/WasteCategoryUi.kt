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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory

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
 * Marker color for overlay boxes, icons and progress bars. Mid-tones chosen to
 * stay legible on both the light and dark surface, so there is one set for
 * both themes.
 */
fun WasteCategory.markerColor(): Color = when (this) {
    WasteCategory.PAPER -> Color(0xFF8D6E63)
    WasteCategory.PLASTIC -> Color(0xFF1E88E5)
    WasteCategory.METAL -> Color(0xFF607D8B)
    WasteCategory.GLASS -> Color(0xFF00897B)
    WasteCategory.E_WASTE -> Color(0xFFE64A19)
    WasteCategory.UNKNOWN -> Color(0xFF757575)
}

/** Category icon in a tinted circle — the shared list/card leading element. */
@Composable
fun CategoryDisc(
    category: WasteCategory,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(category.markerColor().copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = category.icon(),
            contentDescription = null,
            tint = category.markerColor(),
            modifier = Modifier.size(size * 0.55f),
        )
    }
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
