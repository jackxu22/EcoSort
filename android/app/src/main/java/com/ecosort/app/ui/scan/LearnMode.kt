package com.ecosort.app.ui.scan

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.ScanTargetIllustration
import com.ecosort.app.ui.common.StreamGuessRow
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.labelIcon
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.common.toDisplayLabel
import com.ecosort.app.ui.theme.Spacing

/**
 * The Scan tab's Quiz (Learn Mode in the tickets and the code: WBS 2.4.3,
 * SCRUM-58/59, and SCRUM-102's frozen scene).
 *
 * Two states. **Live**: the camera runs and the Freeze button waits until
 * something in view has been confident enough to ask about (see
 * `ScanUiState.canFreezeScene`). **Frozen**: one still picture and one
 * question per object in it, in turn -- the highlighted box is the one being
 * asked about, and "Item 2 of 3" says how many are left.
 *
 * Each answer is revealed in place, in the answer's bin colour, rather than in
 * a dialog over the picture the question was about. The five bins are one row
 * of round buttons so the question fits under the camera without scrolling.
 */
@Composable
fun LearnModeContent(
    snapshot: LearnSnapshot?,
    canFreeze: Boolean,
    onFreeze: () -> Unit,
    onGuess: (WasteCategory) -> Unit,
    onDismissReveal: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keyed on where in the quiz we are, not on the snapshot object: the same
    // question re-emitted must not replay the transition.
    val stage = when {
        snapshot == null -> QuizStage.Live
        snapshot.reveal == null -> QuizStage.Asking(snapshot.index)
        else -> QuizStage.Revealed(snapshot.index)
    }
    AnimatedContent(
        targetState = stage,
        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
        label = "quiz",
        modifier = modifier,
    ) { shown ->
        when (shown) {
            QuizStage.Live -> LivePrompt(canFreeze = canFreeze, onFreeze = onFreeze)
            is QuizStage.Asking -> snapshot?.let {
                Question(snapshot = it, onGuess = onGuess, onExit = onExit)
            }
            is QuizStage.Revealed -> snapshot?.reveal?.let { reveal ->
                Reveal(
                    reveal = reveal,
                    isLast = snapshot.questionNumber >= snapshot.questionCount,
                    onNext = onDismissReveal,
                )
            }
        }
    }
}

private sealed interface QuizStage {
    data object Live : QuizStage
    data class Asking(val index: Int) : QuizStage
    data class Revealed(val index: Int) : QuizStage
}

/**
 * The live half: what the Quiz is, and the Freeze button that starts it.
 *
 * Disabled until there is something to ask about. Eligibility is sticky per
 * object, not per frame, so the button does not blink as the detector's
 * confidence wobbles around the threshold.
 */
@Composable
private fun LivePrompt(canFreeze: Boolean, onFreeze: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            ScanTargetIllustration(size = 80.dp)
            Text(
                text = stringResource(
                    if (canFreeze) R.string.learn_ready_to_freeze else R.string.learn_awaiting_target,
                ),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
        }
        Button(
            onClick = onFreeze,
            enabled = canFreeze,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
        ) {
            Icon(Icons.Filled.PauseCircle, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.size(Spacing.sm))
            Text(text = stringResource(R.string.learn_freeze), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** One question: where we are in the scene, the prompt, the five bins, and the way out. */
@Composable
private fun Question(
    snapshot: LearnSnapshot,
    onGuess: (WasteCategory) -> Unit,
    onExit: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        // The counter/prompt/hint block is what can run long (a translated
        // hint, a larger system font); it gets the weighted, scrollable share
        // so it can never push the five bins -- or their labels underneath,
        // the actual thing being tapped -- out of frame (WBS 2.6.x bug fix).
        // StreamGuessRow stays unweighted below it, always shown in full.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Shown even for a single object: "1 of 1" answers "is
                    // there more after this?" before the user has to wonder.
                    Pill(text = stringResource(R.string.learn_question_counter, snapshot.questionNumber, snapshot.questionCount))
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onExit) { Text(stringResource(R.string.learn_exit_snapshot)) }
                }
                Text(
                    text = stringResource(R.string.learn_question_prompt),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.learn_question_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        StreamGuessRow(
            onGuess = onGuess,
            modifier = Modifier.padding(top = Spacing.sm),
        )
    }
}

/**
 * The payoff: the answer's bin colour fills the panel, a tick or a cross, where
 * it goes, and -- only when the guess was wrong -- a disposal tip. The row
 * underneath keeps the right bin lit and fades the rest, so the answer is shown
 * on the same control the guess was made with. On the scene's last object,
 * Next becomes Done, since it leads back to the live camera.
 *
 * The sound/vibration for a correct guess fires from [ScanScreen] via
 * [playLearnCorrectFeedback]; this draws only the visual half.
 */
@Composable
private fun Reveal(reveal: LearnGuessResult, isLast: Boolean, onNext: () -> Unit) {
    val answer = reveal.target.category
    val colors = answer.streamColors()
    val correct = reveal.correct

    // Scales in from small rather than arriving at full size, the same trick
    // LevelUpDialog uses -- the movement reads as a reaction to the guess.
    var settled by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (settled) 1f else 0.4f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "revealIconScale",
    )
    LaunchedEffect(reveal) { settled = true }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.container,
        contentColor = colors.onContainer,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                // The item itself (SCRUM-68), with the verdict as a badge on it:
                // the answer is "a Food Can goes in Grey", not just "wrong".
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        },
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = labelIcon(reveal.target.label, answer),
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    // On a disc of the panel colour, which shows through the
                    // glyph's cut-out and rings it off from the item disc.
                    Icon(
                        imageVector = if (correct) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                        contentDescription = null,
                        modifier = Modifier
                            .size(24.dp)
                            .align(Alignment.BottomEnd)
                            .clip(CircleShape)
                            .background(colors.container),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(if (correct) R.string.learn_reveal_correct else R.string.learn_reveal_incorrect),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = stringResource(
                            R.string.learn_reveal_answer,
                            reveal.target.label.toDisplayLabel(),
                            stringResource(answer.disposalBin().labelRes),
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
                    Text(stringResource(if (isLast) R.string.learn_done else R.string.learn_next))
                }
            }
            // Only the wrong-guess case gets a tip -- repeating advice the
            // user just showed they know would read as condescending.
            if (!correct) {
                Text(text = stringResource(tipFor(answer)), style = MaterialTheme.typography.bodyMedium)
            }
            StreamGuessRow(
                onGuess = {},
                answer = answer,
                guess = reveal.guess,
            )
        }
    }
}

/** Disposal tips shown on an incorrect guess. */
private fun tipFor(category: WasteCategory): Int = when (category) {
    WasteCategory.PAPER -> R.string.learn_tip_paper
    WasteCategory.PLASTIC -> R.string.learn_tip_plastic
    WasteCategory.METAL -> R.string.learn_tip_metal
    WasteCategory.GLASS -> R.string.learn_tip_glass
    WasteCategory.E_WASTE -> R.string.learn_tip_e_waste
    WasteCategory.UNKNOWN -> R.string.learn_tip_unknown
}
