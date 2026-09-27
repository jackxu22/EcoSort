package com.ecosort.app.ui.impact

import com.ecosort.app.ui.common.ScreenHeader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.UserState
import kotlin.math.roundToInt
import com.ecosort.app.ui.theme.Spacing
import androidx.compose.material3.Card
import com.ecosort.app.ui.theme.Elevation
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize

/**
 * Gamification & Environmental Impact dashboard (WBS 2.5 / 2.7).
 *
 * Everything above the badge carousel is real: the profile header reads the
 * [UserState] row Room keeps for whoever is signed in, the three EPA metrics are
 * [ImpactUiState.metrics] derived from that same row, and the streak pill shows
 * [ImpactUiState.streakDays] -- the read-time check, so a run the user has
 * already lost does not stay on screen. Saving a scan moves all of them on the
 * next emission; nothing here is recomputed on a timer or on recomposition.
 *
 * Only [defaultAchievementBadges] is still mock: a badge needs a rule evaluated
 * against history, which is a separate ticket from the metrics.
 *
 * [onNavigateToLogin] is the soft-gate entry point: an anonymous or signed-out
 * user sees a "Sign In / Backup Data" button that pushes the Login screen onto
 * the back stack. Scanning is never blocked.
 */
@Composable
fun ImpactScreen(
    onNavigateToLogin: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ImpactViewModel = viewModel(factory = ImpactViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val badges = remember { defaultAchievementBadges }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(key = "header") {
            ScreenHeader(title = stringResource(R.string.destination_impact))
        }
        item(key = "profile") {
            ProfileHeader(
                userState = uiState.userState,
                streakDays = uiState.streakDays,
                user = uiState.user,
                onNavigateToLogin = onNavigateToLogin,
                onSignOut = viewModel::signOut,
            )
        }
        item(key = "metrics_title") { SectionTitle(textRes = R.string.impact_metrics_title) }
        item(key = "metrics") { ImpactMetricsRow(metrics = uiState.metrics) }
        item(key = "badges_title") { SectionTitle(textRes = R.string.impact_badges_title) }
        item(key = "badges") { BadgeCarousel(badges = badges) }
    }
}

/**
 * Avatar, display name, level title, XP progress bar, streak pill, and the
 * guest/sign-in affordance.
 *
 * The level line and the bar both come from [UserState.tier] rather than from a
 * fixed XP-per-level constant: the ladder is five named rungs of different
 * width, so the denominator is the tier's own span and the title is the tier's
 * own string. At the top rung the countdown is replaced with "max level"
 * instead of reporting `0 XP to go`.
 *
 * When [user] is `null` (nobody signed in, not even anonymously) or
 * [EcoSortUser.isAnonymous] is `true`, a subtle "Guest Account" tag and a
 * "Sign In / Backup Data" button appear below the progress row. The button
 * navigates to Login rather than blocking the screen: the soft gate is a
 * prompt, never a wall.
 */
@Composable
private fun ProfileHeader(
    userState: UserState,
    streakDays: Int,
    user: EcoSortUser?,
    onNavigateToLogin: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isGuest = user == null || user.isAnonymous
    var confirmingSignOut by remember { mutableStateOf(false) }
    val displayName = user?.displayLabel ?: stringResource(R.string.auth_guest_tag)
    val tier = userState.tier

    Card(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level2),
    ) {
        Column(modifier = Modifier.padding(Spacing.lg)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                AvatarPlaceholder()
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.impact_level_format,
                            tier.level,
                            stringResource(tier.titleRes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(
                        progress = { userState.levelProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = if (userState.isMaxLevel) {
                            stringResource(R.string.impact_xp_maxed)
                        } else {
                            stringResource(
                                R.string.impact_xp_progress,
                                userState.xpIntoCurrentLevel,
                                tier.xpSpan,
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StreakBadge(days = streakDays)
            }

            if (isGuest) {
                Spacer(Modifier.size(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = stringResource(R.string.auth_guest_tag),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = Spacing.xs),
                        )
                    }
                    FilledTonalButton(
                        onClick = onNavigateToLogin,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.auth_sign_in_backup))
                    }
                }
            } else {
                // Signed in, so the header offers the way out (SCRUM-109). An
                // outlined button rather than a filled one: leaving is
                // available, not encouraged, and it sits next to nothing that
                // it could be mistaken for.
                Spacer(Modifier.size(Spacing.md))
                OutlinedButton(
                    onClick = { confirmingSignOut = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.auth_sign_out))
                }
            }
        }
    }

    // Asked before the session ends, because the screen that offers the button
    // cannot undo it -- signing back in is a different flow with a password in
    // it. The body says what does *not* happen, since "will I lose my scans?"
    // is the question the button actually raises.
    if (confirmingSignOut) {
        AlertDialog(
            onDismissRequest = { confirmingSignOut = false },
            title = { Text(stringResource(R.string.auth_sign_out_confirm_title)) },
            text = { Text(stringResource(R.string.auth_sign_out_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingSignOut = false
                        onSignOut()
                    },
                ) {
                    Text(stringResource(R.string.auth_sign_out_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingSignOut = false }) {
                    Text(stringResource(R.string.auth_sign_out_cancel))
                }
            },
        )
    }
}

/** Circular avatar placeholder; swapped for the user image later. */
@Composable
private fun AvatarPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = stringResource(R.string.impact_avatar_desc),
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(30.dp),
        )
    }
}

/**
 * Prominent flame pill for the consecutive-day scan streak.
 *
 * [days] is the *effective* streak, so `0` is a real state rather than a
 * missing one: it means the grace period ran out and the next scan starts a new
 * run. Printing "0 Days Streak" there would read like a rendering bug, so the
 * pill says what the user can do about it instead.
 */
@Composable
private fun StreakBadge(days: Int, modifier: Modifier = Modifier) {
    val color = StreakColor
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = color.copy(alpha = 0.14f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Icon(
                imageVector = Icons.Filled.LocalFireDepartment,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = if (days > 0) {
                    stringResource(R.string.impact_streak, days)
                } else {
                    stringResource(R.string.impact_streak_none)
                },
                style = MaterialTheme.typography.labelMedium,
                color = color,
            )
        }
    }
}

/** Three side-by-side EPA impact metric cards, fed from the Room profile. */
@Composable
private fun ImpactMetricsRow(metrics: ImpactMetrics, modifier: Modifier = Modifier) {
    // `IntrinsicSize.Min` measures the tallest card first and hands that height
    // to all three (SCRUM-109). Without it each card was only as tall as its
    // own text, and "Water Preserved" wrapping to two lines while "Trees Saved"
    // did not left the row visibly ragged along the bottom -- on a narrow
    // screen a different card wrapped and the ragged edge moved.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        MetricCard(
            icon = Icons.Filled.Cloud,
            iconTint = MaterialTheme.colorScheme.primary,
            iconContainer = MaterialTheme.colorScheme.primaryContainer,
            value = stringResource(
                R.string.impact_metric_co2_value,
                formatMetric(metrics.co2AvoidedKg, decimals = 1),
            ),
            label = stringResource(R.string.impact_metric_co2_title),
            modifier = Modifier.weight(1f),
        )
        MetricCard(
            icon = Icons.Filled.WaterDrop,
            iconTint = MaterialTheme.colorScheme.tertiary,
            iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
            value = stringResource(
                R.string.impact_metric_water_value,
                formatMetric(metrics.waterPreservedLitres, decimals = 1),
            ),
            label = stringResource(R.string.impact_metric_water_title),
            modifier = Modifier.weight(1f),
        )
        MetricCard(
            icon = Icons.Filled.Forest,
            iconTint = MaterialTheme.colorScheme.secondary,
            iconContainer = MaterialTheme.colorScheme.secondaryContainer,
            value = stringResource(
                R.string.impact_metric_trees_value,
                formatMetric(metrics.treesSaved, decimals = 2),
            ),
            label = stringResource(R.string.impact_metric_trees_title),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MetricCard(
    icon: ImageVector,
    iconTint: Color,
    iconContainer: Color,
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxHeight(),
        elevation = CardDefaults.cardElevation(Elevation.level1),
    ) {
        // `fillMaxHeight` above plus `Arrangement.Top` here: the card takes the
        // row's shared height and its content stays pinned to the top, so three
        // cards of different text length line their icons and numbers up
        // instead of each centring inside its own box.
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.Top),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(iconContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Horizontal carousel of achievement badges. */
@Composable
private fun BadgeCarousel(badges: List<AchievementBadge>, modifier: Modifier = Modifier) {
    // A fixed height for every card, not each card's own (SCRUM-109). The
    // three states carry different amounts of content -- an unlocked badge has
    // one status line, an in-progress one has a bar and a percentage -- so
    // sized individually they stood at three different heights in a row, with
    // the tops aligned and the bottoms ragged.
    //
    // `contentPadding` gives the last card the same breathing room as the
    // first: without it the row ended flush against the screen edge, which
    // reads as a card cut in half rather than as a row that has more to it.
    LazyRow(
        modifier = modifier.height(BadgeCardHeight),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        contentPadding = PaddingValues(end = Spacing.lg),
    ) {
        items(badges, key = { it.id }) { badge ->
            BadgeCard(badge = badge, modifier = Modifier.fillMaxHeight())
        }
    }
}

/**
 * One badge card. Unlocked badges show vibrant accent colours; locked and
 * in-progress badges render muted, with a progress bar for in-progress ones.
 */
@Composable
private fun BadgeCard(badge: AchievementBadge, modifier: Modifier = Modifier) {
    val unlocked = badge.status == BadgeStatus.UNLOCKED
    val contentAlpha = when (badge.status) {
        BadgeStatus.UNLOCKED -> 1f
        BadgeStatus.IN_PROGRESS -> 0.8f
        BadgeStatus.LOCKED -> 0.5f
    }
    OutlinedCard(modifier = modifier.width(BadgeCardWidth)) {
        // The status line is pushed to the bottom by `SpaceBetween`, so it sits
        // on the same baseline across all three cards however much description
        // each one carries above it.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .alpha(contentAlpha)
                .padding(Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        if (unlocked) {
                            badge.accentColor.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = badge.icon,
                    contentDescription = null,
                    tint = if (unlocked) {
                        badge.accentColor
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                text = stringResource(badge.titleRes),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(badge.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BadgeStatusLine(badge = badge)
        }
    }
}

/**
 * The status word under a badge.
 *
 * The word takes a **state** colour, never the badge's own [accentColor]. The
 * accent is decoration -- it is per badge, and letting it reach the status
 * text meant `First Scan` said "Unlocked" in amber while `Recycle Streak 3`
 * said the same word in green, side by side in the same row. One state has to
 * look like one state, or the colour stops carrying meaning at all.
 *
 * The accent still owns the decoration it was made for: the icon, and the
 * progress bar and its percentage while a badge is in progress.
 */
@Composable
private fun BadgeStatusLine(badge: AchievementBadge, modifier: Modifier = Modifier) {
    when (badge.status) {
        BadgeStatus.UNLOCKED -> {
            Text(
                text = stringResource(R.string.impact_badge_state_unlocked),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = modifier,
            )
        }

        BadgeStatus.IN_PROGRESS -> {
            Column(
                modifier = modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                LinearProgressIndicator(
                    progress = { badge.progress },
                    color = badge.accentColor,
                    trackColor = badge.accentColor.copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(
                        text = stringResource(R.string.impact_badge_state_in_progress),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            R.string.confidence_percent_short,
                            (badge.progress * 100).roundToInt(),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = badge.accentColor,
                    )
                }
            }
        }

        BadgeStatus.LOCKED -> {
            Text(
                text = stringResource(R.string.impact_badge_state_locked),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun SectionTitle(textRes: Int, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = Spacing.xs),
    )
}

/** Mid-tone flame orange that reads on both the light and dark surface. */
private val StreakColor = Color(0xFFEF6C00)

private val BadgeCardWidth = 148.dp

/**
 * Shared height for every achievement card (SCRUM-109).
 *
 * Tall enough for the state that carries the most -- an in-progress badge,
 * which adds a progress bar and a percentage under its description -- so the
 * other two states pad rather than the row going ragged.
 */
private val BadgeCardHeight = 196.dp

/** Formats a metric with a fixed number of decimals, e.g. 1.8 or 0.05. */
private fun formatMetric(value: Float, decimals: Int): String =
    String.format(java.util.Locale.US, "%.${decimals}f", value)
