package com.ecosort.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The brand face. One family, so swapping it is a one-line change.
 *
 * Headings run heavy (ExtraBold display and headline, Bold titles) because the
 * screens are built around a few large answers -- which bin, how many items,
 * how much CO2 -- and those have to carry the screen at a glance. Body text
 * stays Regular for reading.
 */
val BrandFontFamily: FontFamily = FontFamily.Default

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
