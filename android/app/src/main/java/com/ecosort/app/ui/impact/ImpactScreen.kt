package com.ecosort.app.ui.impact

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.ScreenHeader
import com.ecosort.app.ui.common.SectionHeader
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing
import java.util.Locale

/**
 * Gamification & Environmental Impact dashboard (WBS 2.5 / 2.7).
 *
 * Everything here is real: the profile hero reads the [UserState] row Room
 * keeps for whoever is signed in, the three EPA metrics are
 * [ImpactUiState.metrics] derived from that row, the streak is the read-time
 * [ImpactUiState.streakDays], and the achievements are evaluated against
 * lifetime counts ([achievementsFor]) -- until now they were a fixed list that
 * told a brand-new user two badges were already unlocked.
 *
 * [onNavigateToLogin] is the soft gate: a guest sees a quiet "sign in to back
 * up" row, never a wall. Scanning is never blocked.
 */
@Composable
fun ImpactScreen(
    onNavigateToLogin: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ImpactViewModel = viewModel(factory = ImpactViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val profileEdit by viewModel.profileEdit.collectAsStateWithLifecycle()
    val user = uiState.user
    val isGuest = user == null || user.isAnonymous
    var showEditUsername by remember { mutableStateOf(false) }

    // The repository confirmed the rename: close the dialog and clear its state.
    // The hero already shows the new name because it reads authState.
    LaunchedEffect(profileEdit.savedName) {
        if (profileEdit.savedName != null) {
            showEditUsername = false
            viewModel.onProfileEditDismissed()
        }
    }

    // The editor is bound to one account. If the session switches, signs out, or
    // upgrades while the dialog is open, close it so a half-typed name cannot be
    // saved to a different identity; the ViewModel resets its state in step.
    LaunchedEffect(user?.uid) {
        showEditUsername = false
    }

    if (showEditUsername) {
        EditUsernameDialog(
            initialName = user?.displayName.orEmpty(),
            state = profileEdit,
            onSave = viewModel::updateDisplayName,
            onDismiss = {
                showEditUsername = false
                viewModel.onProfileEditDismissed()
            },
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(key = "header") {
            ScreenHeader(title = stringResource(R.string.destination_impact))
        }
        item(key = "profile") {
            ProfileHero(
                userState = uiState.userState,
                streakDays = uiState.streakDays,
                totalScans = uiState.totalScans,
                name = if (isGuest) stringResource(R.string.auth_guest_tag) else user.displayLabel,
                isGuest = isGuest,
            )
        }
        item(key = "account") {
            AccountRow(
                user = user,
                isGuest = isGuest,
                onNavigateToLogin = onNavigateToLogin,
                onEditUsername = { showEditUsername = true },
                onSignOut = viewModel::signOut,
            )
        }
        item(key = "metrics_title") { SectionHeader(text = stringResource(R.string.impact_metrics_title)) }
        item(key = "metrics") { ImpactMetricsPanel(metrics = uiState.metrics) }
        item(key = "metrics_note") {
            Text(
                text = stringResource(R.string.impact_ewaste_caption),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item(key = "badges_title") {
            val unlocked = uiState.badges.count { it.status == BadgeStatus.UNLOCKED }
            SectionHeader(text = stringResource(R.string.impact_badges_title)) {
                Text(
                    text = stringResource(R.string.impact_badges_count, unlocked, uiState.badges.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Two to a row rather than the carousel it replaces: four badges fit,
        // and a carousel hid half of them off the edge of the screen.
        uiState.badges.chunked(2).forEachIndexed { index, row ->
            item(key = "badges_$index") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    row.forEach { badge ->
                        BadgeTile(
                            badge = badge,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Who, what level, how far to the next, and the streak -- on the brand hero
 * gradient, the one block on this screen allowed to be loud.
 *
 * The bar and the countdown come from [UserState.tier]: the ladder is five
 * named rungs of different widths, so the denominator is the tier's own span.
 * At the top rung the countdown becomes "max level" rather than "0 XP to go".
 */
@Composable
private fun ProfileHero(
    userState: UserState,
    streakDays: Int,
    totalScans: Int,
    name: String,
    isGuest: Boolean,
) {
    val tier = userState.tier
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(EcoSortTheme.colors.heroBrush),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    // A guest has no name to take initials from; "GA" for
                    // "Guest Account" read like somebody's initials.
                    if (isGuest) {
                        Icon(Icons.Filled.Person, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
                    } else {
                        Text(text = initialsOf(name), style = MaterialTheme.typography.titleLarge, color = Color.White)
                    }
                }
                // The name gets the whole width: with the streak beside it, a
                // guest read "Guest Acco...".
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.impact_level_format, tier.level, stringResource(tier.titleRes)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                    Text(
                        text = stringResource(R.string.impact_items_sorted, totalScans),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
            }
            LinearProgressIndicator(
                progress = { userState.levelProgress },
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.25f),
                strokeCap = StrokeCap.Round,
                gapSize = 0.dp,
                drawStopIndicator = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (userState.isMaxLevel) {
                        stringResource(R.string.impact_xp_maxed)
                    } else {
                        stringResource(R.string.impact_xp_progress, userState.xpIntoCurrentLevel, tier.xpSpan)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.weight(1f),
                )
                Pill(
                    text = if (streakDays > 0) {
                        stringResource(R.string.impact_streak, streakDays)
                    } else {
                        stringResource(R.string.impact_streak_none)
                    },
                    icon = Icons.Filled.LocalFireDepartment,
                    containerColor = Color.White.copy(alpha = 0.18f),
                    contentColor = Color.White,
                )
            }
        }
    }
}

/**
 * Sign in, or who is signed in and the way out -- a quiet row under the hero,
 * not a button inside it competing with the level.
 */
@Composable
private fun AccountRow(
    user: EcoSortUser?,
    isGuest: Boolean,
    onNavigateToLogin: () -> Unit,
    onEditUsername: () -> Unit,
    onSignOut: () -> Unit,
) {
    var confirmingSignOut by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isGuest) {
                stringResource(R.string.impact_guest_prompt)
            } else {
                stringResource(R.string.impact_signed_in_as, user?.displayLabel.orEmpty())
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (isGuest) {
            TextButton(onClick = onNavigateToLogin) { Text(stringResource(R.string.auth_login_button)) }
        } else {
            // Rename is offered only to signed-in, non-anonymous accounts (email
            // and Google alike): a guest has no Firebase Auth profile to write
            // to, and an unauthenticated visitor has no account at all.
            TextButton(onClick = onEditUsername) { Text(stringResource(R.string.impact_edit_username)) }
            TextButton(onClick = { confirmingSignOut = true }) { Text(stringResource(R.string.auth_sign_out)) }
        }
    }

    // Asked before the session ends, because the screen that offers the button
    // cannot undo it -- signing back in is a different flow with a password in
    // it. The body says what does *not* happen, since "will I lose my scans?"
    // is the question the button actually raises (SCRUM-109).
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

/**
 * Rename editor for a signed-in account, prefilled with the current display
 * name. Save is disabled while a write is in flight ([ProfileEditState.isSaving])
 * so a slow profile update cannot be tapped twice; a recoverable error renders
 * inline and leaves the previous name untouched. Cancelling never mutates.
 */
@Composable
private fun EditUsernameDialog(
    initialName: String,
    state: ProfileEditState,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = { if (!state.isSaving) onDismiss() },
        title = { Text(stringResource(R.string.impact_edit_username_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.auth_username_label)) },
                    singleLine = true,
                    enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.errorMessageRes?.let { messageRes ->
                    Text(
                        text = stringResource(messageRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name) },
                enabled = !state.isSaving,
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(stringResource(R.string.impact_edit_username_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.isSaving) {
                Text(stringResource(R.string.impact_edit_username_cancel))
            }
        },
    )
}

/**
 * The three EPA metrics side by side in one panel, divided by rules rather than
 * boxed in three cards. Each number counts up to its value when it appears.
 */
@Composable
private fun ImpactMetricsPanel(metrics: ImpactMetrics) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .height(IntrinsicSize.Min)
                .padding(vertical = Spacing.lg),
        ) {
            Metric(
                icon = Icons.Filled.Cloud,
                tint = MaterialTheme.colorScheme.primary,
                value = metrics.co2AvoidedKg,
                decimals = 1,
                unit = stringResource(R.string.impact_unit_co2),
                label = stringResource(R.string.impact_metric_co2_title),
                modifier = Modifier.weight(1f),
            )
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Metric(
                icon = Icons.Filled.WaterDrop,
                tint = EcoSortTheme.colors.streams.paper.accent,
                value = metrics.waterPreservedLitres,
                decimals = 1,
                unit = stringResource(R.string.impact_unit_water),
                label = stringResource(R.string.impact_metric_water_title),
                modifier = Modifier.weight(1f),
            )
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Metric(
                icon = Icons.Filled.Forest,
                tint = EcoSortTheme.colors.streams.glass.accent,
                value = metrics.treesSaved,
                decimals = 2,
                unit = stringResource(R.string.impact_unit_trees),
                label = stringResource(R.string.impact_metric_trees_title),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Metric(
    icon: ImageVector,
    tint: Color,
    value: Float,
    decimals: Int,
    unit: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(value) { shown.animateTo(value, tween(900)) }

    Column(
        modifier = modifier.padding(horizontal = Spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(
            text = formatMetric(shown.value, decimals),
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
        )
        Text(text = unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * One achievement: lit in the reward accent once earned, a progress bar with
 * "12 / 20" while under way, faded while not started.
 */
@Composable
private fun BadgeTile(badge: AchievementBadge, modifier: Modifier = Modifier) {
    val colors = EcoSortTheme.colors
    val unlocked = badge.status == BadgeStatus.UNLOCKED
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = if (unlocked) colors.rewardContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (unlocked) colors.onRewardContainer else MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .padding(Spacing.lg)
                .alpha(if (badge.status == BadgeStatus.LOCKED) 0.6f else 1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (unlocked) colors.reward else MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = badge.icon,
                    contentDescription = null,
                    tint = if (unlocked) colors.onReward else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(text = stringResource(badge.titleRes), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(badge.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.alpha(0.8f),
            )
            Spacer(Modifier.weight(1f))
            if (unlocked) {
                Text(
                    text = stringResource(R.string.impact_badge_state_unlocked),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.reward,
                )
            } else {
                LinearProgressIndicator(
                    progress = { badge.progress },
                    color = colors.reward,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.xs),
                )
                Text(
                    text = stringResource(R.string.impact_badge_progress, badge.current, badge.target),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun initialsOf(name: String): String =
    name.split(' ', '.', '_', '@').filter { it.isNotBlank() }.take(2)
        .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

/** Formats a metric with a fixed number of decimals, e.g. 1.8 or 0.05. */
private fun formatMetric(value: Float, decimals: Int): String =
    String.format(Locale.US, "%.${decimals}f", value)
