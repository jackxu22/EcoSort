package com.ecosort.app.ui.trashpedia

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.model.PartDestination
import com.ecosort.app.model.Recyclability
import com.ecosort.app.model.RecyclePointPolicy
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.DisposalBin
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.labelIcon
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.EcoSortTheme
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
 *
 * **Laid out for scanning, not reading top to bottom** (2026-10). The first
 * version was five headed paragraphs of the same weight, and the answer to
 * "where does this go" was a grey pill. Now: a hero in the item's stream
 * colour that answers it at once (bin and recyclability as coloured badges,
 * the description as its lead), then the disposal steps as a numbered
 * timeline -- the part someone standing at the bins needs -- then any
 * caveat and the way to the nearest recycling point, then the background,
 * each kind of content in its own card.
 *
 * [onFindWhereToRecycle] carries the item's stream to the Map tab, closing
 * the loop from "what is this" through "how do I prepare it" to "where do I
 * take it".
 */
@Composable
fun TrashpediaDetailScreen(
    itemId: String,
    onFindWhereToRecycle: (WasteCategory) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TrashpediaDetailViewModel = viewModel(factory = TrashpediaDetailViewModel.factory(itemId)),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    when (val state = uiState) {
        is TrashpediaDetailUiState.Loading -> LoadingState(modifier)
        is TrashpediaDetailUiState.NotFound -> NotFoundState(modifier)
        is TrashpediaDetailUiState.Loaded -> TrashpediaDetailContent(
            item = state.item,
            onFindWhereToRecycle = onFindWhereToRecycle,
            modifier = modifier,
        )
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
private fun TrashpediaDetailContent(
    item: TrashpediaItem,
    onFindWhereToRecycle: (WasteCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(top = Spacing.sm, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        Hero(item)

        // The key facts first: which part goes where, and for plastics the
        // number that decides it -- what the plain steps used to leave out.
        if (item.parts.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                SectionTitle(icon = Icons.Filled.Category, text = stringResource(R.string.trashpedia_section_parts))
                PartsCard(item)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            SectionTitle(icon = Icons.AutoMirrored.Filled.Rule, text = stringResource(R.string.trashpedia_section_how_to_dispose))
            StepCards(item)
        }

        // Straight after the steps: it qualifies them ("grease blocks
        // recycling", "sharp edges"), so it must not sit below the trivia.
        if (item.note != null) {
            Callout(
                icon = Icons.Filled.Info,
                title = stringResource(R.string.trashpedia_note_label),
                body = item.note,
                containerColor = EcoSortTheme.colors.rewardContainer,
                contentColor = EcoSortTheme.colors.onRewardContainer,
            )
        }

        // The step after the last step: somewhere to take it.
        item.recyclePointCategory()?.let { category ->
            FindWhereToRecycleButton(onClick = { onFindWhereToRecycle(category) })
        }

        if (item.impactFact != null) {
            Callout(
                icon = Icons.Filled.Lightbulb,
                title = stringResource(R.string.trashpedia_section_why_it_matters),
                body = item.impactFact,
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                iconTint = item.category.streamColors().accent,
            )
        }

        if (item.reductionTip != null) {
            Callout(
                icon = Icons.Filled.Eco,
                title = stringResource(R.string.trashpedia_section_reduce_it),
                body = item.reductionTip,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }

        Text(
            text = stringResource(R.string.trashpedia_source_attribution),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The item at a glance, in its stream's colour: glyph, name, where it goes,
 * whether it is recyclable, and the description as the lead paragraph.
 */
@Composable
private fun Hero(item: TrashpediaItem) {
    val colors = item.category.streamColors()
    val bin = item.category.disposalBin()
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
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    // The item's own glyph, matching the Learn tile that opened
                    // this screen; entries with no model label fall back to the bin's.
                    Icon(
                        imageVector = item.modelLabel?.let { labelIcon(it, item.category) } ?: bin.icon(),
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                // Where it actually goes, not just its material: snack wrappers
                // are plastic, but every part of one goes in general waste.
                val toGeneralWaste = item.recyclability == Recyclability.NOT_RECYCLABLE ||
                    (item.parts.isNotEmpty() && item.parts.all { it.destination == PartDestination.GENERAL_WASTE })
                val destination = if (toGeneralWaste) DisposalBin.GENERAL else bin
                val destinationColors = destination.streamColors()
                Badge(
                    icon = destination.icon(),
                    text = stringResource(destination.labelRes),
                    containerColor = destinationColors.accent,
                    contentColor = destinationColors.onAccent,
                )
                RecyclabilityBadge(item.recyclability)
            }

            Text(text = item.description, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** A filled, non-interactive tag with a leading glyph. */
@Composable
private fun Badge(icon: ImageVector, text: String, containerColor: Color, contentColor: Color) {
    Surface(shape = CircleShape, color = containerColor, contentColor = contentColor) {
        Row(
            modifier = Modifier.padding(start = Spacing.sm, end = Spacing.md, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(text = text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Recyclable / not / depends, each with its own glyph and colour, so the
 * answer reads without the label -- the grey pill it replaces looked the same
 * for all three.
 */
@Composable
private fun RecyclabilityBadge(recyclability: Recyclability) {
    val scheme = MaterialTheme.colorScheme
    val (icon, container, content) = when (recyclability) {
        Recyclability.RECYCLABLE -> Triple(Icons.Filled.CheckCircle, scheme.surface, scheme.primary)
        Recyclability.NOT_RECYCLABLE -> Triple(Icons.Filled.Block, scheme.errorContainer, scheme.onErrorContainer)
        Recyclability.CONDITIONAL ->
            Triple(Icons.Filled.Info, EcoSortTheme.colors.rewardContainer, EcoSortTheme.colors.onRewardContainer)
    }
    Badge(icon = icon, text = stringResource(recyclability.labelRes()), containerColor = container, contentColor = content)
}

@Composable
private fun SectionTitle(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Text(text = text, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun FindWhereToRecycleButton(onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(
            text = stringResource(R.string.trashpedia_find_where_to_recycle),
            modifier = Modifier.padding(start = Spacing.xs),
        )
    }
}

/** A titled card with a leading glyph: the caveat, the fact, the tip. */
@Composable
private fun Callout(
    icon: ImageVector,
    title: String,
    body: String,
    containerColor: Color,
    contentColor: Color,
    iconTint: Color = contentColor,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(text = body, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/**
 * The Map tab filter "Find where to recycle" opens with, or null when no
 * recycling point applies: a NOT_RECYCLABLE item only ever goes in general
 * waste. CONDITIONAL items keep the button, because their steps often end at
 * a drop-off point rather than a kerbside bin (foil-lined snack film, for one).
 */
internal fun TrashpediaItem.recyclePointCategory(): WasteCategory? =
    category.takeIf { recyclability != Recyclability.NOT_RECYCLABLE && it in RecyclePointPolicy.selectableCategories }

private fun Recyclability.labelRes(): Int = when (this) {
    Recyclability.RECYCLABLE -> R.string.trashpedia_recyclable_yes
    Recyclability.NOT_RECYCLABLE -> R.string.trashpedia_recyclable_no
    Recyclability.CONDITIONAL -> R.string.trashpedia_recyclable_conditional
}
