package com.ecosort.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The colours of one disposal stream -- a bin, or the e-waste drop-off.
 *
 * **Colour means stream, everywhere.** Until this existed the app spoke two
 * colour languages at once: `WasteCategory.markerColor()` painted plastic blue,
 * `DisposalBin.tagColor()` painted paper blue and plastic yellow, and the AR
 * overlay drew both on the same object -- a plastic bottle got a blue box with a
 * yellow badge. Now there is one palette, keyed by stream, and a category's
 * colour is simply its stream's.
 *
 * - [accent] -- strokes, bars and glyphs on a neutral surface. Mid-tones that
 *   read on both light and dark surfaces and on live camera output.
 * - [container] -- a filled block of the stream's colour: the answer panel, a
 *   disc behind a glyph, a tag.
 * - [onContainer] -- text and glyphs on [container]. Never use [accent] for
 *   text on a light surface: plastic's yellow fails contrast there.
 * - [onAccent] -- a glyph on a disc of [accent]. White for most, dark where
 *   the accent is light (plastic's yellow, and every dark-theme accent).
 */
@Immutable
data class StreamColors(
    val accent: Color,
    val container: Color,
    val onContainer: Color,
    val onAccent: Color,
)

/**
 * One [StreamColors] per stream, for one theme.
 *
 * Named fields rather than a map keyed by `DisposalBin` so the theme package
 * does not depend on the UI layer; `DisposalBinUi.kt` does the lookup.
 *
 * The bin scheme is the team's (blue paper, yellow plastic, grey metal, green
 * glass, e-waste drop-off). Glass is a true green, kept visibly apart from the
 * brand's forest primary so "glass" never reads as "the app".
 */
@Immutable
data class StreamPalette(
    val paper: StreamColors,
    val plastic: StreamColors,
    val metal: StreamColors,
    val glass: StreamColors,
    val eWaste: StreamColors,
    val general: StreamColors,
)

val LightStreamPalette = StreamPalette(
    paper = StreamColors(
        accent = Color(0xFF1E88E5),
        container = Color(0xFFD6E8FB),
        onContainer = Color(0xFF0B2E55),
        onAccent = Color(0xFFFFFFFF),
    ),
    plastic = StreamColors(
        accent = Color(0xFFF9A825),
        container = Color(0xFFFFEDB3),
        onContainer = Color(0xFF4A3500),
        onAccent = Color(0xFF3D2B00),
    ),
    metal = StreamColors(
        accent = Color(0xFF607D8B),
        container = Color(0xFFDDE5E9),
        onContainer = Color(0xFF1E2A30),
        onAccent = Color(0xFFFFFFFF),
    ),
    glass = StreamColors(
        accent = Color(0xFF43A047),
        container = Color(0xFFD5F0D6),
        onContainer = Color(0xFF0F3811),
        onAccent = Color(0xFFFFFFFF),
    ),
    eWaste = StreamColors(
        accent = Color(0xFFE8590C),
        container = Color(0xFFFFDDC9),
        onContainer = Color(0xFF4A1A00),
        onAccent = Color(0xFFFFFFFF),
    ),
    general = StreamColors(
        accent = Color(0xFF757575),
        container = Color(0xFFE6E6E6),
        onContainer = Color(0xFF212121),
        onAccent = Color(0xFFFFFFFF),
    ),
)

val DarkStreamPalette = StreamPalette(
    paper = StreamColors(
        accent = Color(0xFF64B5F6),
        container = Color(0xFF12406E),
        onContainer = Color(0xFFD6E8FB),
        onAccent = Color(0xFF0B2E55),
    ),
    plastic = StreamColors(
        accent = Color(0xFFFFCA28),
        container = Color(0xFF5A4200),
        onContainer = Color(0xFFFFEDB3),
        onAccent = Color(0xFF3D2B00),
    ),
    metal = StreamColors(
        accent = Color(0xFF90A4AE),
        container = Color(0xFF34444C),
        onContainer = Color(0xFFDDE5E9),
        onAccent = Color(0xFF1E2A30),
    ),
    glass = StreamColors(
        accent = Color(0xFF81C784),
        container = Color(0xFF1D5520),
        onContainer = Color(0xFFD5F0D6),
        onAccent = Color(0xFF0F3811),
    ),
    eWaste = StreamColors(
        accent = Color(0xFFFF8A50),
        container = Color(0xFF6E2A05),
        onContainer = Color(0xFFFFDDC9),
        onAccent = Color(0xFF4A1A00),
    ),
    general = StreamColors(
        accent = Color(0xFFBDBDBD),
        container = Color(0xFF3A3A3A),
        onContainer = Color(0xFFEEEEEE),
        onAccent = Color(0xFF212121),
    ),
)
