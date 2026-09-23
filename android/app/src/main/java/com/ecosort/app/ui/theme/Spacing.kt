package com.ecosort.app.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The spacing scale (WBS 2.7.1, SCRUM-57).
 *
 * Before this there were 169 hard-coded `.dp` values across the UI package and
 * no way to change a rhythm without finding every site by hand. The scale is
 * not invented: it is the one the screens were already mostly using --
 * 4/8/12/16/24 accounted for roughly two thirds of those values -- so adopting
 * it is a rename rather than a redesign, and introducing it moved nothing on
 * screen by design. Deciding the values are *right* is a separate job from
 * giving them names, and it needs a device.
 *
 * A 4dp grid, which is what Material's own metrics assume.
 *
 * **Use these for the space between and around things** -- padding, arrangement
 * spacing, insets. Do not use them for the *size* of a thing: an icon that is
 * 18dp across is 18dp because that is how big the icon should be, and coupling
 * it to the padding scale means one has to move when the other does. Corner
 * radii have their own scale already, in [EcoSortShapes].
 */
object Spacing {

    /** 4dp. Between a label and the thing it labels. */
    val xs: Dp = 4.dp

    /** 8dp. Between tightly related items in a row or column. */
    val sm: Dp = 8.dp

    /** 12dp. Inside a chip or a compact card; between list rows. */
    val md: Dp = 12.dp

    /** 16dp. The default screen margin, and the inside of a standard card. */
    val lg: Dp = 16.dp

    /** 24dp. Between sections of a screen. */
    val xl: Dp = 24.dp

    /** 32dp. Around a lone focal element, such as an empty state. */
    val xxl: Dp = 32.dp
}

/**
 * Surface elevation (WBS 2.7.1, SCRUM-57).
 *
 * Material 3's tonal elevation levels. Tonal rather than shadow-based:
 * Material 3 conveys depth by tinting the surface with the primary colour,
 * which is what keeps a raised card legible in dark mode, where a drop shadow
 * has nothing to fall on.
 *
 * ---
 *
 * **These values are defined and not yet applied, on purpose.** An audit of
 * the UI package found four different surface treatments in use --
 * `ElevatedCard`, `OutlinedCard`, `Card` and bare `Surface` -- with no rule
 * separating them, and **not one explicit elevation value anywhere**: every
 * card in the app takes whatever default its component ships with. The Impact
 * screen alone uses all four.
 *
 * The rule the app should follow, once the team agrees it:
 *
 * - [level0] -- a container that only groups things. It has no depth because
 *   it is not above anything; it is a boundary. `OutlinedCard`.
 * - [level1] -- the screen's own content rows: a scan in History, a rank in
 *   the Leaderboard. They sit *on* the background, not over it.
 * - [level2] -- something the user acts on, or the one card a screen is about.
 *   The Challenge entry card is the clearest example.
 * - [level3] -- genuinely floating over the content: dialogs, bottom sheets.
 *
 * Applying it is deliberately left out of this pass. It restyles screens four
 * people own, and unlike the spacing rename it is a visible change on every
 * one of them -- that needs a decision from the team, not an overnight
 * refactor. The values are here so that decision is a small edit rather than
 * an argument about numbers.
 */
object Elevation {

    /** Flush with the background. A container that only groups things. */
    val level0: Dp = 0.dp

    /** 1dp. The screen's own content rows -- on the background, not over it. */
    val level1: Dp = 1.dp

    /** 3dp. Something the user acts on, or the one card a screen is about. */
    val level2: Dp = 3.dp

    /** 6dp. Floating over the content: dialogs, bottom sheets. */
    val level3: Dp = 6.dp
}
