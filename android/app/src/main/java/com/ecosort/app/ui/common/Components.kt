package com.ecosort.app.ui.common

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.theme.Spacing

/*
 * The shared building blocks of the redesign. Each exists because the same
 * thing was being built by hand, differently, on several screens.
 */

/**
 * A tab's title, drawn in the content rather than in a top app bar.
 *
 * The bar it replaces only repeated the label of the tab the user had just
 * tapped, and cost 64dp -- most of it on Scan, where the camera needs it.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = Spacing.lg, bottom = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing?.invoke(this)
    }
}

/** The title over one section of a screen, with an optional action on the right. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = Spacing.md, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke(this)
    }
}

/**
 * A small non-interactive tag: a status, a bin, a streak.
 *
 * Replaces the `AssistChip(onClick = {})` the app used for this. An assist chip
 * is a button; one that does nothing when tapped tells a screen reader, and
 * anyone who tries it, that something is broken.
 */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A big number over its caption. The numbers are the point of a stats screen. */
@Composable
fun StatNumber(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(modifier = modifier) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineLarge,
            color = valueColor,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The one empty/fallback layout: illustration, title, explanation, and the way
 * out when there is one. Every "nothing here" screen used its own spacing, and
 * the camera-permission one used none.
 */
@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    illustration: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (illustration != null) {
            illustration()
            Spacer(Modifier.height(Spacing.lg))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        if (body != null) {
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(Spacing.lg))
            action()
        }
    }
}

/**
 * The five streams as one row of round buttons -- the answer control for both
 * the Scan tab's Quiz and the Multi-Sort Challenge, which each carried their
 * own two-column copy of it.
 *
 * One row rather than a grid so it fits the Scan answer panel without
 * scrolling; the grid it replaces needed ~264dp and was clipped inside a 168dp
 * area. After a Quiz answer, [answer] and [guess] mark the result: the right
 * stream keeps full strength and gains a ring, every other one fades.
 */
@Composable
fun StreamGuessRow(
    onGuess: (WasteCategory) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    answer: WasteCategory? = null,
    guess: WasteCategory? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        WasteCategory.detectable.forEach { category ->
            StreamGuessButton(
                category = category,
                enabled = enabled && answer == null,
                emphasis = when {
                    answer == null -> GuessEmphasis.NORMAL
                    category == answer -> GuessEmphasis.ANSWER
                    category == guess -> GuessEmphasis.WRONG_GUESS
                    else -> GuessEmphasis.FADED
                },
                onClick = { onGuess(category) },
            )
        }
    }
}

private enum class GuessEmphasis { NORMAL, ANSWER, WRONG_GUESS, FADED }

@Composable
private fun StreamGuessButton(
    category: WasteCategory,
    enabled: Boolean,
    emphasis: GuessEmphasis,
    onClick: () -> Unit,
) {
    val colors = category.streamColors()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.9f
            emphasis == GuessEmphasis.ANSWER -> 1.08f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "guessScale",
    )
    val alpha = when (emphasis) {
        GuessEmphasis.FADED -> 0.35f
        GuessEmphasis.WRONG_GUESS -> 0.6f
        else -> 1f
    }

    // The whole column is the button, label included: people tap the word as
    // often as the circle, and a label that ignores taps reads as broken.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        modifier = Modifier
            .scale(scale)
            .alpha(alpha)
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(Spacing.xs),
    ) {
        Box(
            modifier = Modifier
                .size(GuessButtonSize)
                .clip(CircleShape)
                .background(colors.container)
                .then(
                    if (emphasis == GuessEmphasis.ANSWER) {
                        Modifier.border(BorderStroke(3.dp, colors.accent), CircleShape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = category.icon(),
                contentDescription = null,
                tint = colors.onContainer,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = stringResource(category.displayNameRes()),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

/** 56dp: comfortably above the 48dp touch minimum, five across a 360dp phone. */
private val GuessButtonSize = 56.dp
