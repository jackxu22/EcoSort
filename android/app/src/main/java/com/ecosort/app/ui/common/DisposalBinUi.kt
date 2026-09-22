package com.ecosort.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Recycling
import androidx.compose.material.icons.filled.Yard
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory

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
 * three `history_bin_*` strings, and nothing else. That is the point of
 * keeping it in one place: bin schemes are municipal, and the one modelled
 * here is not universal.
 *
 * ---
 *
 * **Known divergence from SCRUM-51.** The ticket illustrates a yellow
 * recycling bin, a green organics bin and a red general-waste bin. What is
 * implemented is the scheme already shipping in History: blue, brown and grey.
 * That was a deliberate call, not an oversight -- the category list has
 * changed four times (see R09) and the palette is still in flux, so this keeps
 * one scheme across the whole app rather than introducing a second one that
 * disagrees with the History tab. The colours live in [tagColor] and the
 * scheme names in the strings; both move together when the team settles it.
 *
 * Coarser than [WasteCategory] on purpose -- the tag is about where the item
 * goes, not what it is made of.
 */
enum class DisposalBin(@param:StringRes val labelRes: Int) {
    RECYCLABLE(R.string.history_bin_recyclable),
    ORGANIC(R.string.history_bin_organic),
    GENERAL(R.string.history_bin_general),
}

/** Tag colour per disposal stream; mid-tones that read on both themes. */
fun DisposalBin.tagColor(): Color = when (this) {
    DisposalBin.RECYCLABLE -> Color(0xFF1E88E5)
    DisposalBin.ORGANIC -> Color(0xFF8D6E63)
    DisposalBin.GENERAL -> Color(0xFF757575)
}

/**
 * The glyph drawn on the AR overlay's bin badge.
 *
 * Shape carries the meaning here, not colour: the badge is a few millimetres
 * across on a live camera feed, and the three bin colours are not reliably
 * distinguishable at that size against an arbitrary background. Someone who
 * cannot separate blue from brown still gets the answer from the symbol.
 */
fun DisposalBin.icon(): ImageVector = when (this) {
    DisposalBin.RECYCLABLE -> Icons.Filled.Recycling
    DisposalBin.ORGANIC -> Icons.Filled.Yard
    DisposalBin.GENERAL -> Icons.Filled.Delete
}

/**
 * Which stream a category's disposal advice points at.
 *
 * Keyed on the coarse category, which is right for most items but not all --
 * see the `beverage_carton` note in [WasteCategory]. Advice that has to differ
 * *within* one material must key off the model label instead, and this
 * function is the wrong place for it.
 */
fun WasteCategory.disposalBin(): DisposalBin = when (this) {
    WasteCategory.PAPER,
    WasteCategory.PLASTIC,
    WasteCategory.METAL,
    WasteCategory.GLASS,
    -> DisposalBin.RECYCLABLE
    WasteCategory.ORGANIC -> DisposalBin.ORGANIC
    WasteCategory.UNKNOWN -> DisposalBin.GENERAL
}
