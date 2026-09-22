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
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.displayNameRes
import kotlinx.coroutines.delay

/**
 * Learn Mode / Multi-Sort Challenge skeleton (SCRUM-93).
 *
 * Entirely mock: the "target" category is picked locally, the countdown and
 * combo tag are decoration, and nothing here is persisted --
 * [com.ecosort.app.model.ScanRecord.correctness] is reserved for whichever
 * follow-up ticket wires this into real detections and Room. The point of
 * this pass is the interaction shape (guess, reveal, next) and the visual
 * language, for the M1 demo.
 */
@Composable
fun LearnModeContent(modifier: Modifier = Modifier) {
    var target by remember { mutableStateOf(WasteCategory.detectable.random()) }
    var guess by remember { mutableStateOf<WasteCategory?>(null) }

    // No Viewfinder of its own any more (SCRUM-54): ScanScreen now keeps the
    // real camera box mounted above this content in both modes, with
    // DetectionOverlay's concealLabel hiding what it finds while Learn Mode
    // is active. Wiring this content's guess grid to those real detections is
    // SCRUM-58/59; it still picks a random mock target for now.
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ChallengeHeader()
        QuestionPromptCard()
        CategoryGrid(onGuess = { category -> guess = category })
    }

    guess?.let { picked ->
        RevealDialog(
            picked = picked,
            target = target,
            onDismiss = {
                guess = null
                target = WasteCategory.detectable.random()
            },
        )
    }
}

/** 30s loop plus a static combo tag -- both mock, neither reads real game state yet. */
@Composable
private fun ChallengeHeader(modifier: Modifier = Modifier) {
    // Ticks a real number down rather than just animating a ring: a demo
    // audience reads "12" faster than it reads a sweep angle.
    var secondsLeft by remember { mutableStateOf(CHALLENGE_SECONDS) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            secondsLeft = if (secondsLeft <= 1) CHALLENGE_SECONDS else secondsLeft - 1
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { secondsLeft / CHALLENGE_SECONDS.toFloat() },
                modifier = Modifier.size(48.dp),
                strokeWidth = 4.dp,
            )
            Text(text = "$secondsLeft", style = MaterialTheme.typography.labelLarge)
        }
        AssistChip(
            onClick = {},
            label = { Text(stringResource(R.string.learn_combo_multiplier, MOCK_COMBO)) },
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

@Composable
private fun QuestionPromptCard(modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.learn_question_prompt),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WasteCategory.detectable.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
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
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "categoryButtonScale",
    )

    OutlinedButton(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .scale(scale)
            // Comfortably above the 48dp minimum touch target.
            .heightIn(min = 56.dp),
    ) {
        CategoryDisc(category = category, size = 28.dp)
        Text(
            text = stringResource(category.displayNameRes()),
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun RevealDialog(
    picked: WasteCategory,
    target: WasteCategory,
    onDismiss: () -> Unit,
) {
    val correct = picked == target
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (correct) Icons.Filled.CheckCircle else Icons.Filled.Close,
                contentDescription = null,
                tint = if (correct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        },
        title = {
            Text(stringResource(if (correct) R.string.learn_reveal_correct else R.string.learn_reveal_incorrect))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.learn_reveal_answer, stringResource(target.displayNameRes())),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(tipFor(target)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.learn_next)) }
        },
    )
}

/** Mock disposal tips -- placeholder copy for the M1 demo, not the real advice engine. */
private fun tipFor(category: WasteCategory): Int = when (category) {
    WasteCategory.PAPER -> R.string.learn_tip_paper
    WasteCategory.PLASTIC -> R.string.learn_tip_plastic
    WasteCategory.METAL -> R.string.learn_tip_metal
    WasteCategory.GLASS -> R.string.learn_tip_glass
    WasteCategory.ORGANIC, WasteCategory.UNKNOWN -> R.string.learn_tip_organic
}



private const val CHALLENGE_SECONDS = 30
private const val MOCK_COMBO = 2