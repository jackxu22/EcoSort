package com.ecosort.app.ui.leaderboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * Daily/Weekly/All-time tabs, a Top-3 podium, and the rest of the field below
 * it with the current user's own row highlighted wherever it falls -- and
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

/**
 * The podium, then everyone else. Both read the same [entries] -- there is no
 * separate podium query -- so a period with fewer than three players renders a
 * shorter podium rather than a broken layout.
 */
@Composable
private fun LeaderboardList(
    entries: List<LeaderboardEntry>,
    currentUserId: String?,
) {
    val podium = entries.take(3)
    val rest = entries.drop(3)
    val listState = rememberLazyListState()

    // The user's own row, when it is below the podium: its rank, and its index
    // in the list (the podium is item 0, so row n of `rest` is item n + 1).
    val ownIndexInRest = rest.indexOfFirst { it.userId == currentUserId }
    val ownRowScrolledAway by remember(ownIndexInRest) {
        derivedStateOf {
            ownIndexInRest >= 0 &&
                listState.layoutInfo.visibleItemsInfo.none { it.index == ownIndexInRest + 1 }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (ownIndexInRest >= 0) 88.dp else Spacing.lg),
        ) {
            item(key = "podium") {
                Podium(podium = podium, currentUserId = currentUserId)
            }
            itemsIndexed(rest, key = { _, entry -> entry.userId }) { index, entry ->
                LeaderboardRow(
                    rank = index + 4,
                    entry = entry,
                    isCurrentUser = entry.userId == currentUserId,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                )
            }
        }

        AnimatedVisibility(
            visible = ownRowScrolledAway,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            if (ownIndexInRest >= 0) {
                Surface(
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    LeaderboardRow(
                        rank = ownIndexInRest + 4,
                        entry = rest[ownIndexInRest],
                        isCurrentUser = true,
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    )
                }
            }
        }
    }
}

/**
 * First, second and third standing on steps of three heights, 2-1-3 left to
 * right as a podium is read. The steps grow up from nothing when the list
 * arrives, so the ranking lands as a small event rather than a table.
 */
@Composable
private fun Podium(podium: List<LeaderboardEntry>, currentUserId: String?) {
    if (podium.isEmpty()) return
    var raised by remember { mutableStateOf(false) }
    LaunchedEffect(podium) { raised = true }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xl),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (rank in listOf(2, 1, 3)) {
            val entry = podium.getOrNull(rank - 1)
            Box(modifier = Modifier.weight(1f)) {
                if (entry != null) {
                    PodiumSpot(
                        rank = rank,
                        entry = entry,
                        isCurrentUser = entry.userId == currentUserId,
                        raised = raised,
                    )
                }
            }
        }
    }
}

@Composable
private fun PodiumSpot(
    rank: Int,
    entry: LeaderboardEntry,
    isCurrentUser: Boolean,
    raised: Boolean,
) {
    val medal = medalColour(rank)
    val stepHeight by animateDpAsState(
        targetValue = if (raised) stepHeightFor(rank) else 0.dp,
        animationSpec = tween(durationMillis = 500 + rank * 120),
        label = "podiumStep",
    )
    val name = entry.displayName.ifBlank { stringResource(R.string.leaderboard_guest_name) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Avatar(
            name = name,
            size = if (rank == 1) 64.dp else 52.dp,
            ring = medal,
        )
        Text(
            text = if (isCurrentUser) stringResource(R.string.leaderboard_you_tag) else name,
            style = MaterialTheme.typography.titleSmall,
            color = if (isCurrentUser) EcoSortTheme.colors.reward else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.leaderboard_score_points, entry.bestScore),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(stepHeight)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(medal.copy(alpha = 0.28f)),
            contentAlignment = Alignment.TopCenter,
        ) {
            Text(
                text = rank.toString(),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = Spacing.sm),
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
    val colors = EcoSortTheme.colors
    val name = entry.displayName.ifBlank { stringResource(R.string.leaderboard_guest_name) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(if (isCurrentUser) colors.rewardContainer else Color.Transparent)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(28.dp),
        )
        Avatar(name = name, size = 40.dp, ring = null)
        Text(
            text = if (isCurrentUser) "$name · ${stringResource(R.string.leaderboard_you_tag)}" else name,
            style = MaterialTheme.typography.titleSmall,
            color = if (isCurrentUser) colors.onRewardContainer else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.leaderboard_score_points, entry.bestScore),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/** Initials in a circle; a medal-coloured ring on the podium. */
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

private fun stepHeightFor(rank: Int): Dp = when (rank) {
    1 -> 104.dp
    2 -> 76.dp
    else -> 56.dp
}

/** Gold, silver, bronze -- muted, so they sit next to the bin colours without shouting. */
private fun medalColour(rank: Int): Color = when (rank) {
    1 -> Color(0xFFE0A800)
    2 -> Color(0xFF9EA7B0)
    else -> Color(0xFFB87333)
}
