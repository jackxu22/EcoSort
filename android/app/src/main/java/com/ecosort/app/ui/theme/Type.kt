package com.ecosort.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ecosort.app.R

/**
 * The brand face: Nunito, bundled as one variable font (res/font/nunito.ttf,
 * SIL Open Font License 1.1 -- the licence travels in
 * assets/licenses/Nunito-OFL.txt, as the OFL requires).
 *
 * Rounded terminals make it read friendly rather than corporate, which suits a
 * sorting game, and it stays legible at the small sizes the camera chips use.
 * Bundled rather than fetched through Google Play's font provider: a demo room
 * without a network would otherwise start in the system font.
 *
 * Each weight below is the same file at a different point on its `wght` axis.
 * Headings run heavy -- ExtraBold
 * display and headline, Bold titles -- because the screens are built around a
 * few large answers; body text stays Regular for reading.
 */
val BrandFontFamily: FontFamily = FontFamily(
    nunito(FontWeight.Normal),
    nunito(FontWeight.Medium),
    nunito(FontWeight.SemiBold),
    nunito(FontWeight.Bold),
    nunito(FontWeight.ExtraBold),
)

/**
 * One weight of the variable file, with its `wght` axis set explicitly.
 *
 * The short `Font(resId, weight)` form does not touch the axis, so every weight
 * rendered at the file's default instance -- ExtraLight -- and a screen full of
 * ExtraBold headlines came out hairline-thin. Checked on the emulator.
 */
private fun nunito(weight: FontWeight) = Font(
    resId = R.font.nunito,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

private fun style(
    size: Int,
    lineHeight: Int,
    weight: FontWeight,
    tracking: Double = 0.0,
) = TextStyle(
    fontFamily = BrandFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
)

val Typography = Typography(
    displayLarge = style(57, 64, FontWeight.ExtraBold, -0.5),
    displayMedium = style(45, 52, FontWeight.ExtraBold, -0.25),
    displaySmall = style(36, 44, FontWeight.ExtraBold),
    headlineLarge = style(32, 40, FontWeight.ExtraBold),
    headlineMedium = style(28, 36, FontWeight.ExtraBold),
    headlineSmall = style(24, 32, FontWeight.ExtraBold),
    titleLarge = style(22, 28, FontWeight.Bold),
    titleMedium = style(16, 24, FontWeight.Bold, 0.15),
    titleSmall = style(14, 20, FontWeight.Bold, 0.1),
    bodyLarge = style(16, 24, FontWeight.Normal, 0.25),
    bodyMedium = style(14, 20, FontWeight.Normal, 0.2),
    bodySmall = style(12, 16, FontWeight.Normal, 0.3),
    labelLarge = style(14, 20, FontWeight.Bold, 0.1),
    labelMedium = style(12, 16, FontWeight.Bold, 0.4),
    labelSmall = style(11, 16, FontWeight.Bold, 0.4),
)
