package com.ecosort.app.ui.learn

import com.ecosort.app.ui.common.ScreenHeader
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.binHintRes
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.theme.Spacing
import com.ecosort.app.ui.theme.Elevation
import androidx.compose.material3.CardDefaults

/**
 * Reference for the five materials EcoSort recognises, plus the entry point
 * into the Multi-Sort Challenge and its leaderboard (WBS 2.4.4/2.5,
 * SCRUM-60/99) -- the bottom-nav Learn tab hosts both rather than either
 * getting its own top-level destination, per the confirmed IA decision.
 *
 * The quiz-against-History idea raised when this screen's scope was still
 * undecided became guess-before-reveal Learn Mode instead (WBS 2.4.3, inside
 * the Scan tab's mode switcher), not a feature of this screen.
 */
@Composable
fun LearnScreen(
    onNavigateToChallenge: () -> Unit,
    onNavigateToLeaderboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        ScreenHeader(title = stringResource(R.string.destination_learn))

        ChallengeEntryCard(
            onStartChallenge = onNavigateToChallenge,
            onViewLeaderboard = onNavigateToLeaderboard,
        )

        Text(
            text = stringResource(R.string.learn_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        WasteCategory.detectable.forEach { category ->
            MaterialCard(category)
        }
    }
}

@Composable
private fun ChallengeEntryCard(
    onStartChallenge: () -> Unit,
    onViewLeaderboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level2),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.challenge_entry_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.challenge_entry_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Button(onClick = onStartChallenge, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.challenge_entry_cta))
                }
                OutlinedButton(onClick = onViewLeaderboard, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.leaderboard_entry_cta))
                }
            }
        }
    }
}

@Composable
private fun MaterialCard(category: WasteCategory, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level1),
    ) {
        Row(
            modifier = Modifier.padding(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            CategoryDisc(category = category, size = 44.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(category.displayNameRes()),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(category.binHintRes()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
