package com.ecosort.app.ui.learn

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.ScreenHeader
import com.ecosort.app.ui.common.SectionHeader
import com.ecosort.app.ui.common.TrophyIllustration
import com.ecosort.app.ui.common.binHintRes
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing

/**
 * The Learn tab: the Daily Quiz and its leaderboard (WBS 2.4.4, SCRUM-60),
 * then where each material goes -- the tab hosts both rather than either
 * getting its own top-level destination, per the confirmed IA decision that
 * held for the Multi-Sort Challenge this replaces.
 *
 * The quiz on real objects is the Scan tab's Quiz mode (WBS 2.4.3), not a
 * feature of this screen.
 */
@Composable
fun LearnScreen(
    onNavigateToDailyQuiz: () -> Unit,
    onNavigateToLeaderboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        ScreenHeader(title = stringResource(R.string.destination_learn))

        DailyQuizHero(
            onStartQuiz = onNavigateToDailyQuiz,
            onViewLeaderboard = onNavigateToLeaderboard,
        )

        SectionHeader(text = stringResource(R.string.learn_where_title))
        Text(
            text = stringResource(R.string.learn_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StreamGrid()
    }
}

/**
 * The Daily Quiz as the screen's one hero block (WBS 2.4.4, SCRUM-60), in the
 * reward accent: it is the game, and the only thing on this tab that earns
 * points. Replaces the retired Multi-Sort Challenge's entry card.
 */
@Composable
private fun DailyQuizHero(
    onStartQuiz: () -> Unit,
    onViewLeaderboard: () -> Unit,
) {
    val colors = EcoSortTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(colors.rewardHeroBrush),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(
                        text = stringResource(R.string.dailyquiz_entry_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                    )
                    Text(
                        text = stringResource(R.string.dailyquiz_entry_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
                TrophyIllustration(size = 88.dp, modifier = Modifier.padding(start = Spacing.md))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Button(
                    onClick = onStartQuiz,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = colors.rewardHeroStart,
                    ),
                    contentPadding = PaddingValues(horizontal = Spacing.sm),
                    modifier = Modifier.weight(1f).height(56.dp),
                ) {
                    Text(
                        text = stringResource(R.string.dailyquiz_entry_cta),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onViewLeaderboard,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = Spacing.sm),
                    modifier = Modifier.weight(1f).height(56.dp),
                ) {
                    Text(
                        text = stringResource(R.string.dailyquiz_leaderboard_entry_cta),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The five streams as tiles, two to a row, the odd one out full width. Each is
 * the same colour block the Scan answer uses, so the reference and the answer
 * look like the same thing.
 */
@Composable
private fun StreamGrid() {
    val rows = WasteCategory.detectable.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        rows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                row.forEach { category ->
                    StreamTile(
                        category = category,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun StreamTile(category: WasteCategory, modifier: Modifier = Modifier) {
    val colors = category.streamColors()
    val bin = category.disposalBin()
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = colors.container,
        contentColor = colors.onContainer,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = bin.icon(),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(text = stringResource(category.displayNameRes()), style = MaterialTheme.typography.titleLarge)
            Text(text = stringResource(bin.labelRes), style = MaterialTheme.typography.labelLarge)
            Text(text = stringResource(category.binHintRes()), style = MaterialTheme.typography.bodySmall)
        }
    }
}
