package com.ecosort.app.ui.challenge

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.StreamGuessRow
import com.ecosort.app.ui.common.TrophyIllustration
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing

/**
 * The Multi-Sort Challenge screen (WBS 2.4.4, SCRUM-60): a ready screen, the
 * 30-second guess loop, and the result screen, driven entirely by
 * [ChallengeViewModel.uiState] -- this composable holds no game state of its
 * own.
 *
 * In the reward accent throughout: this is the game, and the one place in the
 * app a colour should say "play" rather than "bin".
 */
@Composable
fun ChallengeScreen(
    onNavigateToLeaderboard: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ChallengeViewModel = viewModel(factory = ChallengeViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Ready and result scroll; the game does not -- it fills the screen so the
    // guess buttons sit at the bottom, where the thumb already is.
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(Spacing.lg),
    ) {
        when (uiState.phase) {
            ChallengePhase.READY -> ReadyContent(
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
            ChallengePhase.FINISHED -> ResultContent(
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
private fun ReadyContent(isGuest: Boolean, onStart: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        TrophyIllustration(size = 144.dp)
        Text(
            text = stringResource(R.string.challenge_ready_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.challenge_ready_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (isGuest) GuestNote()
        RewardButton(text = stringResource(R.string.challenge_start), onClick = onStart)
    }
}

@Composable
private fun PlayingContent(
    secondsRemaining: Int,
    score: Int,
    combo: Int,
    itemLabel: String?,
    onGuess: (WasteCategory) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xl),
    ) {
        ChallengeHeader(secondsRemaining = secondsRemaining, score = score, combo = combo)

        // The item is the hero: the thing being sorted, never the bare
        // category (that would hand over the answer). A new item slides in,
        // so a fast player sees that the question changed.
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .heightIn(min = 180.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterVertically),
            ) {
                Text(
                    text = stringResource(R.string.challenge_item_prompt),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AnimatedContent(
                    targetState = itemLabel.orEmpty(),
                    transitionSpec = { (fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.9f)) togetherWith fadeOut(tween(90)) },
                    label = "challengeItem",
                ) { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.displaySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        StreamGuessRow(onGuess = onGuess, modifier = Modifier.padding(bottom = Spacing.lg))
    }
}

/**
 * Time, score and combo in one row. The timer is a real countdown, not a
 * decoration: a player glancing away mid-guess still knows how long is left.
 */
@Composable
private fun ChallengeHeader(secondsRemaining: Int, score: Int, combo: Int) {
    val colors = EcoSortTheme.colors
    val progress by animateFloatAsState(
        targetValue = secondsRemaining.toFloat() / ChallengeViewModel.CHALLENGE_DURATION_SECONDS,
        animationSpec = tween(900),
        label = "timer",
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.size(68.dp),
                strokeWidth = 6.dp,
                color = colors.reward,
                trackColor = colors.rewardContainer,
            )
            Text(
                text = secondsRemaining.toString(),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.challenge_score_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = score.toString(), style = MaterialTheme.typography.headlineLarge)
        }
        if (combo > 1) {
            Pill(
                text = stringResource(R.string.learn_combo_multiplier, combo),
                icon = Icons.Filled.LocalFireDepartment,
                containerColor = colors.rewardContainer,
                contentColor = colors.onRewardContainer,
            )
        }
    }
}

@Composable
private fun ResultContent(
    score: Int,
    isNewPersonalBest: Boolean,
    isGuest: Boolean,
    onPlayAgain: () -> Unit,
    onViewLeaderboard: () -> Unit,
) {
    val colors = EcoSortTheme.colors
    // Counts up from zero: the number arriving is the payoff, a static total
    // is just a total.
    val shown by animateIntAsState(targetValue = score, animationSpec = tween(900), label = "resultScore")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        TrophyIllustration(size = 128.dp)
        Text(
            text = stringResource(R.string.challenge_result_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = shown.toString(),
            style = MaterialTheme.typography.displayLarge,
            color = colors.reward,
        )
        Text(
            text = stringResource(R.string.challenge_result_points),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isNewPersonalBest) {
            Pill(
                text = stringResource(R.string.challenge_result_new_best),
                icon = Icons.Filled.EmojiEvents,
                containerColor = colors.rewardContainer,
                contentColor = colors.onRewardContainer,
            )
        }
        if (isGuest) GuestNote()
        Spacer(Modifier.height(Spacing.sm))
        RewardButton(text = stringResource(R.string.challenge_play_again), onClick = onPlayAgain)
        OutlinedButton(
            onClick = onViewLeaderboard,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(stringResource(R.string.challenge_view_leaderboard))
        }
    }
}

@Composable
private fun RewardButton(text: String, onClick: () -> Unit) {
    val colors = EcoSortTheme.colors
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = colors.reward, contentColor = colors.onReward),
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.titleMedium)
    }
}

/** Why a guest's score will not reach the leaderboard -- information, not a warning. */
@Composable
private fun GuestNote() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            Icons.Filled.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(R.string.challenge_guest_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
