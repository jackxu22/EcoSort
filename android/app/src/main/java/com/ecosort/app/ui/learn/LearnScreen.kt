package com.ecosort.app.ui.learn

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.ui.common.ScreenHeader
import com.ecosort.app.ui.common.SectionHeader
import com.ecosort.app.ui.common.TrophyIllustration
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.labelIcon
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing

/**
 * The Learn tab: the Daily Quiz and its leaderboard (WBS 2.4.4, SCRUM-60),
 * then every item the detector can recognise, each opening its own Trashpedia
 * detail screen (WBS 2.6.x) -- the tab hosts all three rather than any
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
    onNavigateToTrashpedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LearnViewModel = viewModel(factory = LearnViewModel.Factory),
) {
    val detectableItems by viewModel.detectableItems.collectAsStateWithLifecycle()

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
        ObjectGrid(items = detectableItems, onItemClick = onNavigateToTrashpedia)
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
 * The ten detectable objects as tiles, two to a row (an odd one out full
 * width), each opening its own Trashpedia detail screen. The colour is the
 * bin scheme the Scan answer uses; the glyph is the item's own label icon
 * (SCRUM-68), the one the Scan overlay and History draw for it -- the bin
 * glyph gave all four plastics one cup and both cans one hammer.
 */
@Composable
private fun ObjectGrid(items: List<TrashpediaItem>, onItemClick: (String) -> Unit) {
    val rows = items.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        rows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                row.forEach { item ->
                    ObjectTile(
                        item = item,
                        onClick = { onItemClick(item.id) },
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
private fun ObjectTile(item: TrashpediaItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = item.category.streamColors()
    val bin = item.category.disposalBin()
    Surface(
        modifier = modifier.clickable(onClick = onClick),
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
                    imageVector = item.modelLabel?.let { labelIcon(it, item.category) } ?: bin.icon(),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(text = item.name, style = MaterialTheme.typography.titleMedium)
            Text(text = stringResource(bin.labelRes), style = MaterialTheme.typography.labelLarge)
        }
    }
}
