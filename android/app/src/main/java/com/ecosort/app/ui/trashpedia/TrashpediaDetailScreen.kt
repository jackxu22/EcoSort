package com.ecosort.app.ui.trashpedia

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.model.Recyclability
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.SectionHeader
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.labelIcon
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.Spacing

/**
 * The Trashpedia detail screen (WBS 2.6.x): everything the offline lookup has
 * for one item, reached either by tapping "Learn more" on a live Scan
 * detection or a tile on the Learn tab's object grid.
 *
 * Replaces the old `TrashpediaGuidanceDialog` popup, which showed only
 * [TrashpediaItem.instructions] (one sentence). This screen is a normal
 * pushed destination -- its back arrow and app bar come from [EcoSortApp]'s
 * Scaffold, the same as the Daily Quiz and its leaderboard -- so there is
 * room for the item's full detail: what it is, why it matters, every
 * disposal step, and how to avoid needing to dispose of it at all.
 */
@Composable
fun TrashpediaDetailScreen(
    itemId: String,
    modifier: Modifier = Modifier,
    viewModel: TrashpediaDetailViewModel = viewModel(factory = TrashpediaDetailViewModel.factory(itemId)),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    when (val state = uiState) {
        is TrashpediaDetailUiState.Loading -> LoadingState(modifier)
        is TrashpediaDetailUiState.NotFound -> NotFoundState(modifier)
        is TrashpediaDetailUiState.Loaded -> TrashpediaDetailContent(item = state.item, modifier = modifier)
    }
}

@Composable
private fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun NotFoundState(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().padding(Spacing.xl), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.trashpedia_not_found),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TrashpediaDetailContent(item: TrashpediaItem, modifier: Modifier = Modifier) {
    val colors = item.category.streamColors()
    val bin = item.category.disposalBin()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Column(
            modifier = Modifier.padding(top = Spacing.lg, bottom = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
                contentAlignment = Alignment.Center,
            ) {
                // The item's own glyph, matching the Learn tile that opened this
                // screen; entries with no model label fall back to the bin's.
                Icon(
                    imageVector = item.modelLabel?.let { labelIcon(it, item.category) } ?: bin.icon(),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(32.dp),
                )
            }
            Text(text = item.name, style = MaterialTheme.typography.headlineMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Pill(text = stringResource(bin.labelRes))
                Pill(text = stringResource(item.recyclability.labelRes()))
            }
        }

        SectionHeader(text = stringResource(R.string.trashpedia_section_what_it_is))
        Text(text = item.description, style = MaterialTheme.typography.bodyLarge)

        if (item.impactFact != null) {
            SectionHeader(text = stringResource(R.string.trashpedia_section_why_it_matters))
            Text(text = item.impactFact, style = MaterialTheme.typography.bodyLarge)
        }

        SectionHeader(text = stringResource(R.string.trashpedia_section_how_to_dispose))
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            item.steps.forEachIndexed { index, step ->
                StepRow(number = index + 1, text = step, accent = colors.accent)
            }
        }

        if (item.note != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.sm),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Text(
                        text = stringResource(R.string.trashpedia_note_label).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(text = item.note, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (item.reductionTip != null) {
            SectionHeader(text = stringResource(R.string.trashpedia_section_reduce_it))
            Text(text = item.reductionTip, style = MaterialTheme.typography.bodyLarge)
        }

        Text(
            text = stringResource(R.string.trashpedia_source_attribution),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.lg),
        )
    }
}

/** One numbered disposal step: a small filled circle with its index, then the text. */
@Composable
private fun StepRow(number: Int, text: String, accent: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.surface,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

private fun Recyclability.labelRes(): Int = when (this) {
    Recyclability.RECYCLABLE -> R.string.trashpedia_recyclable_yes
    Recyclability.NOT_RECYCLABLE -> R.string.trashpedia_recyclable_no
    Recyclability.CONDITIONAL -> R.string.trashpedia_recyclable_conditional
}
