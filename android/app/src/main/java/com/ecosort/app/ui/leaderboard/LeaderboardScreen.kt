package com.ecosort.app.ui.leaderboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.data.LeaderboardFailure
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import com.ecosort.app.ui.common.EmptyState
import com.ecosort.app.ui.common.TrophyIllustration
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing

/**
 * The global Multi-Sort Challenge leaderboard (WBS 2.4.5, SCRUM-99):
 * Daily/Weekly/All-time tabs share a vertically ordered ranking, with the
 * current user's own row highlighted wherever it falls -- and
 * pinned to the bottom of the screen while it is scrolled out of view, since
 * "where am I" is the question anyone opening this is asking.
 */
@Composable
fun LeaderboardScreen(
    modifier: Modifier = Modifier,
    viewModel: LeaderboardViewModel = viewModel(factory = LeaderboardViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = modifier.fillMaxSize()) {
        PeriodTabs(selected = uiState.period, onSelect = viewModel::selectPeriod)

        when {
            uiState.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            // Why it failed decides what the user can do about it: a network
            // problem is worth a retry, a missing sign-in is not.
            uiState.isError -> EmptyState(
                title = stringResource(R.string.leaderboard_error_title),
                body = stringResource(
                    when (uiState.failure) {
                        LeaderboardFailure.NETWORK -> R.string.leaderboard_error
                        LeaderboardFailure.SIGN_IN_REQUIRED -> R.string.leaderboard_sign_in_required
                        else -> R.string.leaderboard_unavailable
                    },
                ),
                illustration = { TrophyIllustration() },
                action = {
                    OutlinedButton(onClick = viewModel::retry) { Text(stringResource(R.string.leaderboard_retry)) }
                },
                modifier = Modifier.fillMaxSize(),
            )
            uiState.entries.isEmpty() -> EmptyState(
                title = stringResource(R.string.leaderboard_empty_title),
                body = stringResource(R.string.leaderboard_empty),
                illustration = { TrophyIllustration() },
                modifier = Modifier.fillMaxSize(),
            )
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
internal fun LeaderboardList(
    entries: List<LeaderboardEntry>,
    currentUserId: String?,
) {
    val listState = rememberLazyListState()

    // The header is item 0; a ranked row's lazy-list index is its rank.
    val ownIndex = entries.indexOfFirst { it.userId == currentUserId }
    val ownRowScrolledAway by remember(ownIndex) {
        derivedStateOf {
            ownIndex >= 0 && listState.layoutInfo.visibleItemsInfo.isNotEmpty() &&
                listState.layoutInfo.visibleItemsInfo.none { it.index == ownIndex + 1 }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = Spacing.lg,
                end = Spacing.lg,
                top = Spacing.lg,
                bottom = if (ownIndex >= 0) 88.dp else Spacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            item(key = "heading") {
                Column(modifier = Modifier.padding(bottom = Spacing.xs)) {
                    Text(
                        text = stringResource(R.string.leaderboard_list_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(R.string.leaderboard_list_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(entries, key = { _, entry -> entry.userId }) { index, entry ->
                LeaderboardRow(
                    rank = index + 1,
                    entry = entry,
                    isCurrentUser = entry.userId == currentUserId,
                )
            }
        }

        AnimatedVisibility(
            visible = ownRowScrolledAway,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            if (ownIndex >= 0) {
                Surface(
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    LeaderboardRow(
                        rank = ownIndex + 1,
                        entry = entries[ownIndex],
                        isCurrentUser = true,
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    )
                }
            }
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
    val colors = EcoSortTheme.colors
    val medal = if (rank <= 3) medalColour(rank) else null
    val name = entry.displayName.ifBlank { stringResource(R.string.leaderboard_guest_name) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(when {
                rank == 1 || isCurrentUser -> colors.rewardContainer
                rank <= 3 -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surfaceContainerLowest
            })
            .then(
                if (isCurrentUser) Modifier.border(1.dp, colors.reward, MaterialTheme.shapes.medium)
                else Modifier
            )
            .padding(Spacing.lg),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(medal?.copy(alpha = 0.22f) ?: MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.leaderboard_rank, rank),
                style = MaterialTheme.typography.labelLarge,
                color = if (rank == 1) colors.onRewardContainer else MaterialTheme.colorScheme.onSurface,
            )
        }
        Avatar(name = name, size = 40.dp, ring = medal)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = if (rank == 1 || isCurrentUser) colors.onRewardContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isCurrentUser) {
                Text(
                    text = stringResource(R.string.leaderboard_you_tag),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onRewardContainer,
                )
            }
        }
        Text(
            text = stringResource(R.string.leaderboard_score_points, entry.bestScore),
            style = MaterialTheme.typography.titleMedium,
            color = if (rank == 1 || isCurrentUser) colors.onRewardContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Initials in a circle; top-three rows retain their medal-coloured rings. */
@Composable
private fun Avatar(name: String, size: Dp, ring: Color?) {
    val initials = name.split(' ', '.', '_').filter { it.isNotBlank() }.take(2)
        .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .then(if (ring != null) Modifier.border(3.dp, ring, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            style = if (size >= 52.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** Gold, silver, bronze -- muted, so they sit next to the bin colours without shouting. */
private fun medalColour(rank: Int): Color = when (rank) {
    1 -> Color(0xFFE0A800)
    2 -> Color(0xFF9EA7B0)
    else -> Color(0xFFB87333)
}
