package com.ecosort.app.ui.scan

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.Detection
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.theme.Spacing
import com.ecosort.app.ui.theme.Elevation
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button

/**
 * Guess-before-reveal Learn Mode (WBS 2.4.3, merging SCRUM-58/59).
 *
 * [target] is [ScanViewModel]'s currently locked detection -- the same real
 * camera feed Quick Mode auto-saves from, just concealed on screen by
 * [DetectionOverlay]'s `concealLabel` instead of shown. This content only
 * ever compares a guess against [target]; it has no target of its own to
 * pick, unlike the SCRUM-93 mock this replaced.
 */
/**
 * Learn Mode below the viewfinder (SCRUM-102).
 *
 * Two states. Live: a Freeze button, enabled once anything in view has been
 * confident enough to ask about. Frozen: the quiz, one question per object,
 * over a scene that is no longer moving.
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
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        if (snapshot == null) {
            LivePrompt(canFreeze = canFreeze, onFreeze = onFreeze)
        } else {
            QuestionPromptCard(
                questionNumber = snapshot.questionNumber,
                questionCount = snapshot.questionCount,
            )
            CategoryGrid(
                // Disabled while a reveal is showing: the same double-submit
                // gap ScanViewModel.submitLearnGuess also guards.
                enabled = snapshot.reveal == null,
                onGuess = onGuess,
            )
            TextButton(onClick = onExit, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_exit_snapshot))
            }
        }
    }

    snapshot?.reveal?.let {
        RevealDialog(reveal = it, onDismiss = onDismissReveal)
    }
}

/**
 * The live half: an instruction and the Freeze button.
 *
 * The button is what starts the quiz, so it stays disabled until there is
 * something to ask about -- but eligibility is sticky per object rather than
 * per frame (see `ScanUiState.canFreezeScene`), because a button that blinked
 * on and off with the detector's confidence would be unusable.
 */
@Composable
private fun LivePrompt(canFreeze: Boolean, onFreeze: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            text = stringResource(
                if (canFreeze) R.string.learn_ready_to_freeze else R.string.learn_awaiting_target
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = onFreeze,
            enabled = canFreeze,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.learn_freeze))
        }
    }
}

/** "What material is this?", with the user's place in the set of questions. */
@Composable
private fun QuestionPromptCard(
    questionNumber: Int,
    questionCount: Int,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level2),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            // Shown even for a single object: "1 of 1" answers "is there more
            // after this?" before the user has to wonder.
            Text(
                text = stringResource(R.string.learn_question_counter, questionNumber, questionCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.learn_question_prompt),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Two per row; a lone last button gets a spacer rather than stretching to fill the row. */
@Composable
private fun CategoryGrid(
    enabled: Boolean,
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
                        enabled = enabled,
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
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "categoryButtonScale",
    )

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .scale(scale)
            // Comfortably above the 48dp minimum touch target.
            .heightIn(min = 56.dp),
    ) {
        CategoryDisc(category = category, size = 28.dp)
        Text(
            text = stringResource(category.displayNameRes()),
            modifier = Modifier.padding(start = Spacing.sm),
        )
    }
}

/**
 * The guess-before-reveal payoff (WBS 2.4.3): an animated correct/incorrect
 * icon, the real category [reveal.target] actually was, and -- only when the
 * guess was wrong -- a disposal tip. The sound/vibration reward for a correct
 * guess is fired from [ScanScreen] via [playLearnCorrectFeedback], not here;
 * this dialog only draws the visual half of the feedback.
 */
@Composable
private fun RevealDialog(
    reveal: LearnGuessResult,
    onDismiss: () -> Unit,
) {
    val correct = reveal.correct
    val target = reveal.target.category

    // Scales in from small rather than arriving at full size with the
    // dialog's own fade, the same trick LevelUpDialog uses -- the movement is
    // what reads as a reaction to the guess, not just a static verdict.
    var settled by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (settled) 1f else 0.4f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "learnRevealIconScale",
    )
    LaunchedEffect(reveal) { settled = true }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (correct) Icons.Filled.CheckCircle else Icons.Filled.Close,
                contentDescription = null,
                tint = if (correct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            )
        },
        title = {
            Text(stringResource(if (correct) R.string.learn_reveal_correct else R.string.learn_reveal_incorrect))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    text = stringResource(R.string.learn_reveal_answer, stringResource(target.displayNameRes())),
                    style = MaterialTheme.typography.bodyMedium,
                )
                // Only the wrong-guess case gets a tip -- a correct guess
                // already gets the sound/vibration reward, and repeating
                // advice the user just demonstrated they know would read as
                // condescending, not educational.
                if (!correct) {
                    Text(
                        text = stringResource(tipFor(target)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.learn_next)) }
        },
    )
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
