package com.ecosort.app.ui.dailyquiz

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalFireDepartment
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.ecosort.app.R
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.model.DailyQuizQuestion
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.EmptyState
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.StreamGuessRow
import com.ecosort.app.ui.common.TrophyIllustration
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing
import androidx.compose.ui.platform.LocalContext

/**
 * The Daily Quiz screen (WBS 2.4.4, SCRUM-60): a ready screen, a
 * question-then-reveal loop over the cloud-synced set, and a result screen --
 * all driven by [DailyQuizViewModel.uiState], the same shape the Multi-Sort
 * Challenge this replaces used.
 *
 * Unlike the Challenge, there is no clock: each question is answered and
 * revealed in turn, the shape [com.ecosort.app.ui.scan.LearnModeContent]
 * already uses for the Scan tab's own Quiz.
 */
@Composable
fun DailyQuizScreen(
    onNavigateToLeaderboard: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DailyQuizViewModel = viewModel(factory = DailyQuizViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(Spacing.lg),
    ) {
        when (uiState.phase) {
            DailyQuizPhase.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            DailyQuizPhase.ERROR -> EmptyState(
                title = stringResource(R.string.dailyquiz_error_title),
                body = stringResource(uiState.failure.toBodyRes()),
                illustration = { TrophyIllustration() },
                action = {
                    OutlinedButton(onClick = viewModel::loadTodayQuiz) {
                        Text(stringResource(R.string.dailyquiz_retry))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            DailyQuizPhase.READY -> ReadyContent(isGuest = uiState.isGuest, onStart = viewModel::startQuiz)
            DailyQuizPhase.PLAYING -> {
                val question = uiState.currentQuestion
                if (question != null) {
                    PlayingContent(
                        question = question,
                        questionNumber = uiState.questionNumber,
                        questionCount = uiState.questionCount,
                        reveal = uiState.reveal,
                        onGuess = viewModel::submitGuess,
                        onNext = viewModel::advance,
                        isLast = uiState.isLastQuestion,
                    )
                }
            }
            DailyQuizPhase.RESULT -> ResultContent(
                uiState = uiState,
                onPlayAgain = viewModel::reset,
                onViewLeaderboard = onNavigateToLeaderboard,
            )
        }
    }
}

private fun DailyQuizFailure?.toBodyRes(): Int = when (this) {
    DailyQuizFailure.NETWORK -> R.string.dailyquiz_error_network
    DailyQuizFailure.NOT_AVAILABLE -> R.string.dailyquiz_error_not_available
    DailyQuizFailure.SIGN_IN_REQUIRED -> R.string.dailyquiz_error_sign_in_required
    else -> R.string.dailyquiz_error_unavailable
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
            text = stringResource(R.string.dailyquiz_ready_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.dailyquiz_ready_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (isGuest) GuestNote()
        RewardButton(text = stringResource(R.string.dailyquiz_start), onClick = onStart)
    }
}

@Composable
private fun PlayingContent(
    question: DailyQuizQuestion,
    questionNumber: Int,
    questionCount: Int,
    reveal: DailyQuizReveal?,
    onGuess: (WasteCategory) -> Unit,
    onNext: () -> Unit,
    isLast: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(text = stringResource(R.string.dailyquiz_question_counter, questionNumber, questionCount))
        }
        Text(
            text = stringResource(R.string.dailyquiz_question_prompt),
            style = MaterialTheme.typography.titleLarge,
        )

        QuestionImage(question = question, revealed = reveal != null)

        if (reveal == null) {
            Text(
                text = stringResource(R.string.dailyquiz_question_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            RevealPanel(question = question, reveal = reveal, isLast = isLast, onNext = onNext)
        }

        StreamGuessRow(
            onGuess = onGuess,
            enabled = reveal == null,
            answer = reveal?.let { question.category },
            guess = reveal?.guess,
            modifier = Modifier.padding(bottom = Spacing.lg),
        )
    }
}

/**
 * The curated photo with its one annotated box drawn on top, in the image's
 * own display coordinates. While unanswered the box is white, matching the
 * "concealed" convention [com.ecosort.app.ui.scan.DetectionOverlay] already
 * uses for a Scan-tab question -- the colour is the answer, so it cannot show
 * before a guess is made.
 */
@Composable
private fun QuestionImage(question: DailyQuizQuestion, revealed: Boolean) {
    val colors = question.category.streamColors()
    val boxColor = if (revealed) colors.accent else Color.White

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 220.dp, max = 340.dp),
    ) {
        val context = LocalContext.current
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(question.imageUrl)
                .crossfade(true)
                .build(),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val box = question.boundingBox
            val rect = Rect(
                left = box.left * size.width,
                top = box.top * size.height,
                right = box.right * size.width,
                bottom = box.bottom * size.height,
            )
            drawRect(
                color = boxColor,
                topLeft = rect.topLeft,
                size = rect.size,
                style = Stroke(width = 4.dp.toPx()),
            )
        }
    }
}

@Composable
private fun RevealPanel(
    question: DailyQuizQuestion,
    reveal: DailyQuizReveal,
    isLast: Boolean,
    onNext: () -> Unit,
) {
    val colors = question.category.streamColors()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.container,
        contentColor = colors.onContainer,
    ) {
        Row(
            modifier = Modifier.padding(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (reveal.correct) R.string.dailyquiz_reveal_correct else R.string.dailyquiz_reveal_incorrect,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(
                        R.string.dailyquiz_reveal_answer,
                        stringResource(question.category.displayNameRes()),
                        stringResource(question.category.disposalBin().labelRes),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(
                onClick = onNext,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.onContainer,
                    contentColor = colors.container,
                ),
            ) {
                Text(stringResource(if (isLast) R.string.dailyquiz_done else R.string.dailyquiz_next))
            }
        }
    }
}

@Composable
private fun ResultContent(
    uiState: DailyQuizUiState,
    onPlayAgain: () -> Unit,
    onViewLeaderboard: () -> Unit,
) {
    val colors = EcoSortTheme.colors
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
            text = stringResource(R.string.dailyquiz_result_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = uiState.score.toString(),
            style = MaterialTheme.typography.displayLarge,
            color = colors.reward,
        )
        Text(
            text = stringResource(R.string.dailyquiz_result_accuracy, uiState.correctCount, uiState.questionCount),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Pill(
                text = stringResource(R.string.dailyquiz_result_xp, uiState.xpEarned),
                icon = Icons.Filled.EmojiEvents,
                containerColor = colors.rewardContainer,
                contentColor = colors.onRewardContainer,
            )
            if (uiState.streak > 0) {
                Pill(
                    text = stringResource(R.string.dailyquiz_result_streak, uiState.streak),
                    icon = Icons.Filled.LocalFireDepartment,
                    containerColor = colors.rewardContainer,
                    contentColor = colors.onRewardContainer,
                )
            }
        }
        if (uiState.isGuest) GuestNote()
        Spacer(Modifier.height(Spacing.sm))
        RewardButton(text = stringResource(R.string.dailyquiz_play_again), onClick = onPlayAgain)
        OutlinedButton(
            onClick = onViewLeaderboard,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(stringResource(R.string.dailyquiz_view_leaderboard))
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
            text = stringResource(R.string.dailyquiz_guest_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
