package com.ecosort.app.ui.challenge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.theme.Spacing
import com.ecosort.app.ui.theme.Elevation
import androidx.compose.material3.CardDefaults

/**
 * The Multi-Sort Challenge screen (WBS 2.4.4, SCRUM-60): a ready screen, the
 * 30-second guess loop, and the result screen, driven entirely by
 * [ChallengeViewModel.uiState] -- this composable holds no game state of its
 * own, unlike the Sprint 1 mock it replaces.
 */
@Composable
fun ChallengeScreen(
    onNavigateToLeaderboard: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ChallengeViewModel = viewModel(factory = ChallengeViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Box(modifier = modifier.fillMaxSize().padding(Spacing.lg)) {
        when (uiState.phase) {
            ChallengePhase.READY -> ReadyCard(
                isGuest = uiState.isGuest,
                onStart = viewModel::startChallenge,
            )
            ChallengePhase.PLAYING -> PlayingContent(
                secondsRemaining = uiState.secondsRemaining,
                score = uiState.score,
                combo = uiState.combo,
                itemLabel = uiState.itemLabel,
                onGuess = viewModel::submitGuess,
            )
            ChallengePhase.FINISHED -> ResultCard(
                score = uiState.score,
                isNewPersonalBest = uiState.isNewPersonalBest,
                isGuest = uiState.isGuest,
                onPlayAgain = viewModel::startChallenge,
                onViewLeaderboard = onNavigateToLeaderboard,
            )
        }
    }
}

@Composable
private fun ReadyCard(isGuest: Boolean, onStart: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Text(
            text = stringResource(R.string.challenge_ready_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(R.string.challenge_ready_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isGuest) {
            Text(
                text = stringResource(R.string.challenge_guest_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.challenge_start))
        }
    }
}

@Composable
private fun PlayingContent(
    secondsRemaining: Int,
    score: Int,
    combo: Int,
    itemLabel: String?,
    onGuess: (WasteCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        ChallengeHeader(secondsRemaining = secondsRemaining, combo = combo)
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(Elevation.level2),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.challenge_score, score),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // The actual thing being sorted -- a specific item name, never
                // the bare category (that would just hand over the answer).
                Text(
                    text = itemLabel.orEmpty(),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.challenge_item_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        CategoryGrid(onGuess = onGuess)
    }
}

/** Real countdown (not a decoration): a player glancing away mid-guess still knows how long is left. */
@Composable
private fun ChallengeHeader(secondsRemaining: Int, combo: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = {
                    secondsRemaining.toFloat() / ChallengeViewModel.CHALLENGE_DURATION_SECONDS
                },
                modifier = Modifier.size(48.dp),
                strokeWidth = 4.dp,
            )
            Text(
                text = stringResource(R.string.challenge_time_left, secondsRemaining),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        AssistChip(
            onClick = {},
            label = { Text(stringResource(R.string.learn_combo_multiplier, combo)) },
            leadingIcon = {
                Icon(
                    Icons.Filled.EmojiEvents,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

/** Two per row; a lone last button gets a spacer rather than stretching to fill the row. */
@Composable
private fun CategoryGrid(
    onGuess: (WasteCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        WasteCategory.detectable.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                row.forEach { category ->
                    CategoryButton(
                        category = category,
                        onClick = { onGuess(category) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) {
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CategoryButton(
    category: WasteCategory,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        // Comfortably above the 48dp minimum touch target.
        modifier = modifier.heightIn(min = 56.dp),
    ) {
        CategoryDisc(category = category, size = 28.dp)
        Text(
            text = stringResource(category.displayNameRes()),
            modifier = Modifier.padding(start = Spacing.sm),
        )
    }
}

@Composable
private fun ResultCard(
    score: Int,
    isNewPersonalBest: Boolean,
    isGuest: Boolean,
    onPlayAgain: () -> Unit,
    onViewLeaderboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Text(
            text = stringResource(R.string.challenge_result_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.challenge_result_score, score),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (isNewPersonalBest) {
            AssistChip(
                onClick = {},
                label = { Text(stringResource(R.string.challenge_result_new_best)) },
                leadingIcon = {
                    Icon(
                        Icons.Filled.EmojiEvents,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        if (isGuest) {
            Text(
                text = stringResource(R.string.challenge_guest_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(onClick = onPlayAgain, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.challenge_play_again))
        }
        OutlinedButton(onClick = onViewLeaderboard, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.challenge_view_leaderboard))
        }
    }
}
