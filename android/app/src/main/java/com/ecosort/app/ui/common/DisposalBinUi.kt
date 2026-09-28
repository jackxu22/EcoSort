package com.ecosort.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Hardware
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.filled.WineBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.LightStreamPalette
import com.ecosort.app.ui.theme.StreamColors
import com.ecosort.app.ui.theme.StreamPalette

/**
 * Where an item goes, and how that is shown (WBS 2.3.4, SCRUM-51).
 *
 * This is the single class-to-bin dictionary the app has. It used to live in
 * `ui/history`, next to the one screen that drew it; the Scan overlay now
 * needs the same answer, and two copies of "which bin is this" is exactly the
 * kind of split that lets History and the viewfinder tell a user two different
 * things about the same object.
 *
 * **Localising this for another council** means editing this file and the
 * `history_bin_*` strings, and nothing else. That is the point of keeping it
 * in one place: bin schemes are municipal, and the one modelled here is not
 * universal.
 *
 * ---
 *
 * **One bin per material (SCRUM-xx).** An earlier revision collapsed paper,
 * plastic, metal and glass into a single `RECYCLABLE` stream, so an aluminium
 * can and a glass bottle were both told "Blue Bin". That was the bug this
 * refactor fixes: the scheme now resolves 1-to-1 with [WasteCategory], each
 * material getting its own municipal bin, label, colour and glyph. The palette
 * is a mid-tone per stream (see [tagColor]); the colours live there and the
 * scheme names in the strings, and both move together when the team settles
 * the final council scheme.
 */
enum class DisposalBin(@param:StringRes val labelRes: Int) {
    PAPER(R.string.history_bin_blue_paper),
    PLASTIC(R.string.history_bin_yellow_plastic),
    METAL(R.string.history_bin_grey_metal),
    GLASS(R.string.history_bin_green_glass),
    // Not a kerbside bin at all: batteries go to an e-waste drop-off point.
    E_WASTE(R.string.history_bin_e_waste),
    GENERAL(R.string.history_bin_general),
}

/**
 * The stream's colours for the current theme -- filled blocks, discs, tags.
 * See [StreamColors] for which of the three to use where.
 */
@Composable
@ReadOnlyComposable
fun DisposalBin.streamColors(): StreamColors = EcoSortTheme.colors.streams.of(this)

/**
 * The stream's mid-tone accent, the same in both themes.
 *
 * Not composable on purpose: the AR overlay draws inside a `Canvas` over live
 * camera output, where neither the theme nor a composition is available, and
 * where a colour that shifted with dark mode would be wrong anyway. This is the
 * light palette's accent, which is chosen to hold up on any background.
 */
fun DisposalBin.tagColor(): Color = LightStreamPalette.of(this).accent

/** A glyph on a disc of [tagColor]: white, or dark on plastic's yellow. Same reasoning. */
fun DisposalBin.tagOnColor(): Color = LightStreamPalette.of(this).onAccent

/** One palette lookup, so a new bin cannot be added without a colour. */
fun StreamPalette.of(bin: DisposalBin): StreamColors = when (bin) {
    DisposalBin.PAPER -> paper
    DisposalBin.PLASTIC -> plastic
    DisposalBin.METAL -> metal
    DisposalBin.GLASS -> glass
    DisposalBin.E_WASTE -> eWaste
    DisposalBin.GENERAL -> general
}

/**
 * The glyph drawn on the AR overlay's bin badge.
 *
 * Shape carries the meaning here, not colour: the badge is a few millimetres
 * across on a live camera feed, and the bin colours are not reliably
 * distinguishable at that size against an arbitrary background. Someone who
 * cannot separate the greens still gets the answer from the symbol.
 */
fun DisposalBin.icon(): ImageVector = when (this) {
    DisposalBin.PAPER -> Icons.Filled.Description
    DisposalBin.PLASTIC -> Icons.Filled.LocalDrink
    DisposalBin.METAL -> Icons.Filled.Hardware
    DisposalBin.GLASS -> Icons.Filled.WineBar
    DisposalBin.E_WASTE -> Icons.Filled.BatteryAlert
    DisposalBin.GENERAL -> Icons.Filled.Delete
}

/**
 * Which stream a category's disposal advice points at.
 *
 * A strict 1-to-1 resolution: every material has its own bin, and nothing
 * falls through to a shared recycling stream. Advice that has to differ
 * *within* one material -- see the `beverage_carton` note in [WasteCategory] --
 * must key off the model label instead, and this function is the wrong place
 * for it.
 */
fun WasteCategory.disposalBin(): DisposalBin = when (this) {
    WasteCategory.PAPER -> DisposalBin.PAPER
    WasteCategory.PLASTIC -> DisposalBin.PLASTIC
    WasteCategory.METAL -> DisposalBin.METAL
    WasteCategory.GLASS -> DisposalBin.GLASS
    WasteCategory.E_WASTE -> DisposalBin.E_WASTE
    WasteCategory.UNKNOWN -> DisposalBin.GENERAL
}
