package com.ecosort.app.ui.leaderboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.data.LeaderboardFailure
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import com.ecosort.app.ui.theme.Spacing
import com.ecosort.app.ui.theme.Elevation

/**
 * The global Multi-Sort Challenge leaderboard (WBS 2.4.5, SCRUM-99):
 * Daily/Weekly/All-time tabs, a Top-3 podium, and the rest of the field below
 * it with the current user's own row highlighted wherever it falls.
 */
@Composable
fun LeaderboardScreen(
    modifier: Modifier = Modifier,
    viewModel: LeaderboardViewModel = viewModel(factory = LeaderboardViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // No heading of its own. `EcoSortApp`'s top bar already puts
    // "Leaderboard" above this screen, and repeating it left the word on
    // screen twice, one above the other. Every other pushed screen follows the
    // same rule: Challenge's bar says "Multi-Sort Challenge" and its content
    // opens with "Ready to sort?", which is a heading that earns its place.
    Column(modifier = modifier.fillMaxSize()) {
        PeriodTabs(selected = uiState.period, onSelect = viewModel::selectPeriod)

        when {
            uiState.isLoading -> LoadingState()
            uiState.isError -> ErrorState(failure = uiState.failure, onRetry = viewModel::retry)
            uiState.entries.isEmpty() -> EmptyState()
            else -> LeaderboardList(entries = uiState.entries, currentUserId = uiState.currentUserId)
        }
    }
}

@Composable
private fun PeriodTabs(
    selected: LeaderboardPeriod,
    onSelect: (LeaderboardPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val periods = LeaderboardPeriod.entries
    SecondaryTabRow(selectedTabIndex = periods.indexOf(selected), modifier = modifier) {
        periods.forEach { period ->
            Tab(
                selected = period == selected,
                onClick = { onSelect(period) },
                text = { Text(stringResource(period.labelRes())) },
            )
        }
    }
}

private fun LeaderboardPeriod.labelRes(): Int = when (this) {
    LeaderboardPeriod.DAILY -> R.string.leaderboard_period_daily
    LeaderboardPeriod.WEEKLY -> R.string.leaderboard_period_weekly
    LeaderboardPeriod.ALL_TIME -> R.string.leaderboard_period_all_time
}

@Composable
private fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().padding(Spacing.xl), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.leaderboard_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ErrorState(
    failure: LeaderboardFailure?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            text = stringResource(when (failure) {
                LeaderboardFailure.NETWORK -> R.string.leaderboard_error
                LeaderboardFailure.SIGN_IN_REQUIRED -> R.string.leaderboard_sign_in_required
                else -> R.string.leaderboard_unavailable
            }),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        OutlinedButton(onClick = onRetry) {
            Text(stringResource(R.string.leaderboard_retry))
        }
    }
}

/**
 * Top 3 as a podium card, everyone else as a ranked list below it. Both read
 * the same [entries] list -- there is no separate podium query -- so a period
 * with fewer than 3 players just renders a shorter podium row rather than a
 * broken layout.
 */
@Composable
private fun LeaderboardList(
    entries: List<LeaderboardEntry>,
    currentUserId: String?,
    modifier: Modifier = Modifier,
) {
    val podium = entries.take(3)
    val rest = entries.drop(3)

    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            PodiumCard(
                podium = podium,
                currentUserId = currentUserId,
                modifier = Modifier.padding(Spacing.lg),
            )
        }
        items(rest, key = { it.userId }) { entry ->
            val rank = entries.indexOf(entry) + 1
            LeaderboardRow(
                rank = rank,
                entry = entry,
                isCurrentUser = entry.userId == currentUserId,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
            )
        }
    }
}

@Composable
private fun PodiumCard(
    podium: List<LeaderboardEntry>,
    currentUserId: String?,
    modifier: Modifier = Modifier,
) {
    if (podium.isEmpty()) return
    Card(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level2),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            // Rendered in visual podium order (2nd, 1st, 3rd) but each still
            // carries its real rank number, so a two-player leaderboard shows
            // #1 and #2 rather than inventing a 3rd place.
            podium.getOrNull(1)?.let { PodiumSpot(rank = 2, entry = it, isCurrentUser = it.userId == currentUserId, modifier = Modifier.weight(1f)) }
            podium.getOrNull(0)?.let { PodiumSpot(rank = 1, entry = it, isCurrentUser = it.userId == currentUserId, modifier = Modifier.weight(1f)) }
            podium.getOrNull(2)?.let { PodiumSpot(rank = 3, entry = it, isCurrentUser = it.userId == currentUserId, modifier = Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun PodiumSpot(
    rank: Int,
    entry: LeaderboardEntry,
    isCurrentUser: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(text = stringResource(R.string.leaderboard_rank, rank), style = MaterialTheme.typography.labelLarge)
        Text(
            text = entry.displayName.ifBlank { stringResource(R.string.leaderboard_guest_name) },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isCurrentUser) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        Text(
            text = stringResource(R.string.leaderboard_score_points, entry.bestScore),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isCurrentUser) {
            Text(
                text = stringResource(R.string.leaderboard_you_tag),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun LeaderboardRow(
    rank: Int,
    entry: LeaderboardEntry,
    isCurrentUser: Boolean,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = if (isCurrentUser) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.leaderboard_rank, rank),
                style = MaterialTheme.typography.labelLarge,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.displayName.ifBlank { stringResource(R.string.leaderboard_guest_name) },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isCurrentUser) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
                if (isCurrentUser) {
                    Text(
                        text = stringResource(R.string.leaderboard_you_tag),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(
                text = stringResource(R.string.leaderboard_score_points, entry.bestScore),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
