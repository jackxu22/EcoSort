package com.ecosort.app.ui.dailyquiz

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.model.DailyQuizLeaderboardEntry
import com.ecosort.app.model.DailyQuizPeriod
import com.ecosort.app.ui.common.EmptyState
import com.ecosort.app.ui.common.TrophyIllustration
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing

/**
 * The Daily Quiz leaderboard (WBS 2.4.4, SCRUM-60): Daily and Weekly tabs,
 * adapted from the retired Multi-Sort Challenge leaderboard minus its
 * All-time tab -- see [DailyQuizPeriod].
 */
@Composable
fun DailyQuizLeaderboardScreen(
    modifier: Modifier = Modifier,
    viewModel: DailyQuizLeaderboardViewModel = viewModel(factory = DailyQuizLeaderboardViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = modifier.fillMaxSize()) {
        PeriodTabs(selected = uiState.period, onSelect = viewModel::selectPeriod)

        when {
            uiState.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            uiState.isError -> EmptyState(
                title = stringResource(R.string.dailyquiz_leaderboard_error_title),
                body = stringResource(
                    when (uiState.failure) {
                        DailyQuizFailure.NETWORK -> R.string.dailyquiz_leaderboard_error
                        DailyQuizFailure.SIGN_IN_REQUIRED -> R.string.dailyquiz_leaderboard_sign_in_required
                        else -> R.string.dailyquiz_leaderboard_unavailable
                    },
                ),
                illustration = { TrophyIllustration() },
                action = {
                    OutlinedButton(onClick = viewModel::retry) {
                        Text(stringResource(R.string.dailyquiz_leaderboard_retry))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            uiState.entries.isEmpty() -> EmptyState(
                title = stringResource(R.string.dailyquiz_leaderboard_empty_title),
                body = stringResource(R.string.dailyquiz_leaderboard_empty),
                illustration = { TrophyIllustration() },
                modifier = Modifier.fillMaxSize(),
            )
            else -> DailyQuizLeaderboardList(
                entries = uiState.entries,
                currentUserId = uiState.currentUserId,
                period = uiState.period,
            )
        }
    }
}

@Composable
private fun PeriodTabs(
    selected: DailyQuizPeriod,
    onSelect: (DailyQuizPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val periods = DailyQuizPeriod.entries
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

private fun DailyQuizPeriod.labelRes(): Int = when (this) {
    DailyQuizPeriod.DAILY -> R.string.dailyquiz_leaderboard_period_daily
    DailyQuizPeriod.WEEKLY -> R.string.dailyquiz_leaderboard_period_weekly
}

@Composable
internal fun DailyQuizLeaderboardList(
    entries: List<DailyQuizLeaderboardEntry>,
    currentUserId: String?,
    period: DailyQuizPeriod = DailyQuizPeriod.DAILY,
) {
    val listState = rememberLazyListState()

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
                        text = stringResource(
                            when (period) {
                                DailyQuizPeriod.DAILY -> R.string.dailyquiz_leaderboard_list_title
                                DailyQuizPeriod.WEEKLY -> R.string.dailyquiz_leaderboard_list_title_weekly
                            },
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(
                            when (period) {
                                DailyQuizPeriod.DAILY -> R.string.dailyquiz_leaderboard_list_subtitle
                                DailyQuizPeriod.WEEKLY -> R.string.dailyquiz_leaderboard_list_subtitle_weekly
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(entries, key = { _, entry -> entry.userId }) { index, entry ->
                DailyQuizLeaderboardRow(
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
                    DailyQuizLeaderboardRow(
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
private fun DailyQuizLeaderboardRow(
    rank: Int,
    entry: DailyQuizLeaderboardEntry,
    isCurrentUser: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = EcoSortTheme.colors
    val medal = if (rank <= 3) medalColour(rank) else null
    val name = entry.displayName.ifBlank { stringResource(R.string.dailyquiz_leaderboard_guest_name) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(
                when {
                    rank == 1 || isCurrentUser -> colors.rewardContainer
                    rank <= 3 -> MaterialTheme.colorScheme.surfaceContainerLow
                    else -> MaterialTheme.colorScheme.surfaceContainerLowest
                },
            )
            .then(
                if (isCurrentUser) Modifier.border(1.dp, colors.reward, MaterialTheme.shapes.medium)
                else Modifier,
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
                text = stringResource(R.string.dailyquiz_leaderboard_rank, rank),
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
                    text = stringResource(R.string.dailyquiz_leaderboard_you_tag),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onRewardContainer,
                )
            }
        }
        Text(
            text = stringResource(R.string.dailyquiz_leaderboard_score_points, entry.score),
            style = MaterialTheme.typography.titleMedium,
            color = if (rank == 1 || isCurrentUser) colors.onRewardContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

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

private fun medalColour(rank: Int): Color = when (rank) {
    1 -> Color(0xFFE0A800)
    2 -> Color(0xFF9EA7B0)
    else -> Color(0xFFB87333)
}
