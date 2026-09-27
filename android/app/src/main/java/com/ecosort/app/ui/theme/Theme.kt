package com.ecosort.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    inversePrimary = LightInversePrimary,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    inverseSurface = LightInverseSurface,
    inverseOnSurface = LightInverseOnSurface,
    surfaceDim = LightSurfaceDim,
    surfaceBright = LightSurfaceBright,
    surfaceContainerLowest = LightSurfaceContainerLowest,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    inversePrimary = DarkInversePrimary,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    inverseSurface = DarkInverseSurface,
    inverseOnSurface = DarkInverseOnSurface,
    surfaceDim = DarkSurfaceDim,
    surfaceBright = DarkSurfaceBright,
    surfaceContainerLowest = DarkSurfaceContainerLowest,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    surfaceContainerHighest = DarkSurfaceContainerHighest,
)

/**
 * The brand colours Material's [androidx.compose.material3.ColorScheme] has no
 * slot for: the disposal streams, the reward accent and the hero gradient.
 * Read through [EcoSortTheme.colors].
 */
@Immutable
data class EcoSortColors(
    val streams: StreamPalette,
    val reward: Color,
    val onReward: Color,
    val rewardContainer: Color,
    val onRewardContainer: Color,
    val heroStart: Color,
    val heroEnd: Color,
    val rewardHeroStart: Color,
    val rewardHeroEnd: Color,
) {
    /** The hero block's background, diagonal so it reads as a surface, not a stripe. */
    val heroBrush: Brush get() = Brush.linearGradient(listOf(heroStart, heroEnd))

    /** The same, in the reward accent, for the challenge. White content on it. */
    val rewardHeroBrush: Brush get() = Brush.linearGradient(listOf(rewardHeroStart, rewardHeroEnd))
}

private val LightEcoSortColors = EcoSortColors(
    streams = LightStreamPalette,
    reward = LightReward,
    onReward = LightOnReward,
    rewardContainer = LightRewardContainer,
    onRewardContainer = LightOnRewardContainer,
    heroStart = LightHeroStart,
    heroEnd = LightHeroEnd,
    rewardHeroStart = LightRewardHeroStart,
    rewardHeroEnd = LightRewardHeroEnd,
)

private val DarkEcoSortColors = EcoSortColors(
    streams = DarkStreamPalette,
    reward = DarkReward,
    onReward = DarkOnReward,
    rewardContainer = DarkRewardContainer,
    onRewardContainer = DarkOnRewardContainer,
    heroStart = DarkHeroStart,
    heroEnd = DarkHeroEnd,
    rewardHeroStart = DarkRewardHeroStart,
    rewardHeroEnd = DarkRewardHeroEnd,
)

private val LocalEcoSortColors = staticCompositionLocalOf { LightEcoSortColors }

/** Access to the brand colours, alongside [MaterialTheme]'s own. */
object EcoSortTheme {
    val colors: EcoSortColors
        @Composable
        @ReadOnlyComposable
        get() = LocalEcoSortColors.current
}

@Composable
fun EcoSortTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Off by default: the brand palette should look the same on every demo device.
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    CompositionLocalProvider(
        LocalEcoSortColors provides if (darkTheme) DarkEcoSortColors else LightEcoSortColors,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = EcoSortShapes,
            content = content,
        )
    }
}
