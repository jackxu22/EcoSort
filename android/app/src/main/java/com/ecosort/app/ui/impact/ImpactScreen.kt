package com.ecosort.app.ui.impact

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
import androidx.compose.material3.ElevatedCard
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

/**
 * Gamification & Environmental Impact dashboard (WBS 2.5 / 2.7).
 *
 * The profile header is now backed by the real [UserState] from Room and the
 * reactive [com.ecosort.app.model.AuthState] from Firebase, so the level, XP,
 * streak and display name follow the signed-in user rather than a hard-coded
 * mock. The metrics and badges remain mock until the aggregation pipeline
 * lands; they are deliberately kept in [MockImpactData] so the swap is one
 * assignment rather than a rewrite.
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
    val metrics = remember { defaultImpactMetrics }
    val badges = remember { defaultAchievementBadges }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "profile") {
            ProfileHeader(
                userState = uiState.userState,
                user = uiState.user,
                onNavigateToLogin = onNavigateToLogin,
            )
        }
        item(key = "metrics_title") { SectionTitle(textRes = R.string.impact_metrics_title) }
        item(key = "metrics") { ImpactMetricsRow(metrics = metrics) }
        item(key = "badges_title") { SectionTitle(textRes = R.string.impact_badges_title) }
        item(key = "badges") { BadgeCarousel(badges = badges) }
    }
}

/**
 * Avatar, display name, level title, XP progress bar, streak pill, and the
 * guest/sign-in affordance.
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
    user: EcoSortUser?,
    onNavigateToLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isGuest = user == null || user.isAnonymous
    val displayName = user?.displayLabel ?: stringResource(R.string.auth_guest_tag)

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                            userState.currentLevel,
                            stringResource(levelTitleForLevel(userState.currentLevel)),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(
                        progress = {
                            userState.xpIntoCurrentLevel.toFloat() / UserState.XP_PER_LEVEL
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(
                            R.string.impact_xp_progress,
                            userState.xpIntoCurrentLevel,
                            UserState.XP_PER_LEVEL,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StreakBadge(days = userState.currentStreak)
            }

            if (isGuest) {
                Spacer(Modifier.size(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = stringResource(R.string.auth_guest_tag),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    FilledTonalButton(
                        onClick = onNavigateToLogin,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.auth_sign_in_backup))
                    }
                }
            }
        }
    }
}

/**
 * Maps a level number to the title string resource.
 *
 * A small ladder rather than a formula: the titles are editorial choices, not
 * a derived value, and a `when` makes the progression visible and editable
 * without touching the XP math.
 */
private fun levelTitleForLevel(level: Int): Int = when {
    level >= 10 -> R.string.impact_level_enthusiast
    level >= 5 -> R.string.impact_level_enthusiast
    else -> R.string.impact_level_enthusiast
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

/** Prominent flame pill for the consecutive-day scan streak. */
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
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.LocalFireDepartment,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.impact_streak, days),
                style = MaterialTheme.typography.labelMedium,
                color = color,
            )
        }
    }
}

/** Three side-by-side EPA impact metric cards. */
@Composable
private fun ImpactMetricsRow(metrics: ImpactMetrics, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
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
    ElevatedCard(modifier = modifier) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(badges, key = { it.id }) { badge ->
            BadgeCard(badge = badge)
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(contentAlpha)
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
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

@Composable
private fun BadgeStatusLine(badge: AchievementBadge, modifier: Modifier = Modifier) {
    when (badge.status) {
        BadgeStatus.UNLOCKED -> {
            Text(
                text = stringResource(R.string.impact_badge_state_unlocked),
                style = MaterialTheme.typography.labelSmall,
                color = badge.accentColor,
                modifier = modifier,
            )
        }

        BadgeStatus.IN_PROGRESS -> {
            Column(
                modifier = modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LinearProgressIndicator(
                    progress = { badge.progress },
                    color = badge.accentColor,
                    trackColor = badge.accentColor.copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
        modifier = modifier.padding(top = 4.dp),
    )
}

/** Mid-tone flame orange that reads on both the light and dark surface. */
private val StreakColor = Color(0xFFEF6C00)

private val BadgeCardWidth = 148.dp

/** Formats a metric with a fixed number of decimals, e.g. 1.8 or 0.05. */
private fun formatMetric(value: Float, decimals: Int): String =
    String.format(java.util.Locale.US, "%.${decimals}f", value)
