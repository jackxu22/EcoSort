package com.ecosort.app.ui.trashpedia

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.LabelOff
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatColorReset
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Recycling
import androidx.compose.material.icons.filled.Wash
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecosort.app.R
import com.ecosort.app.model.DisposalStep
import com.ecosort.app.model.ItemPart
import com.ecosort.app.model.PartDestination
import com.ecosort.app.model.PlasticCodes
import com.ecosort.app.model.StepAction
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.ui.common.DisposalBin
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.Spacing
import com.ecosort.app.ui.theme.StreamColors

/*
 * The Trashpedia page's visual guide: what an item is made of and where each
 * part goes, the plastic-number key, and the disposal steps as picture cards.
 *
 * Every picture here is a Material icon (Apache 2.0) or drawn in code. Zero
 * Waste Malaysia's own illustrations are their intellectual property, so only
 * the facts behind them are used, in the app's own presentation.
 */

/** Which bin a part's destination is, for its colour and glyph. */
internal fun PartDestination.bin(): DisposalBin = when (this) {
    PartDestination.PAPER_BIN -> DisposalBin.PAPER
    PartDestination.PLASTIC_BIN -> DisposalBin.PLASTIC
    PartDestination.METAL_BIN -> DisposalBin.METAL
    PartDestination.GLASS_BIN -> DisposalBin.GLASS
    PartDestination.DROP_OFF -> DisposalBin.E_WASTE
    PartDestination.GENERAL_WASTE -> DisposalBin.GENERAL
}

private fun PartDestination.labelRes(): Int = when (this) {
    PartDestination.PAPER_BIN -> R.string.trashpedia_dest_paper
    PartDestination.PLASTIC_BIN -> R.string.trashpedia_dest_plastic
    PartDestination.METAL_BIN -> R.string.trashpedia_dest_metal
    PartDestination.GLASS_BIN -> R.string.trashpedia_dest_glass
    PartDestination.DROP_OFF -> R.string.trashpedia_dest_drop_off
    PartDestination.GENERAL_WASTE -> R.string.trashpedia_dest_general
}

/**
 * Each part on its own row: its plastic number (or a plain disc for
 * non-plastics), what it is, and the bin it goes in. Plastic items finish
 * with the 1-7 key, so the number on the row means something.
 */
@Composable
internal fun PartsCard(item: TrashpediaItem) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
            item.parts.forEachIndexed { index, part ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PartRow(part)
            }
            if (item.parts.any { it.resinCode != null }) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PlasticCodeKey(highlighted = item.parts.mapNotNull { it.resinCode }.toSet())
            }
        }
    }
}

@Composable
private fun PartRow(part: ItemPart) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        val code = part.resinCode
        if (code != null) {
            ResinBadge(code = code, size = 44)
        } else {
            // The part's own stream, not the item's: a glass bottle's metal cap
            // shows a can, not the bottle's wine glass.
            val bin = part.destination.bin()
            val colors = bin.streamColors()
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.container),
                contentAlignment = Alignment.Center,
            ) {
                Icon(bin.icon(), contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = part.name, style = MaterialTheme.typography.titleSmall)
            Text(
                text = part.material,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DestinationChip(part.destination)
    }
}

/** Where a part goes, in that bin's own colour, so a general-waste part reads grey at a glance. */
@Composable
private fun DestinationChip(destination: PartDestination) {
    val bin = destination.bin()
    val colors = bin.streamColors()
    Surface(shape = CircleShape, color = colors.container, contentColor = colors.onContainer) {
        Row(
            modifier = Modifier.padding(start = Spacing.sm, end = Spacing.md, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(bin.icon(), contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Text(text = stringResource(destination.labelRes()), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * The resin identification code as it is moulded into the plastic: a number
 * in a triangle, the abbreviation underneath. Green when Malaysian collectors
 * take it, grey when it goes in general waste.
 */
@Composable
internal fun ResinBadge(code: Int, size: Int, emphasised: Boolean = true) {
    val recyclable = PlasticCodes.isRecyclable(code)
    val tint = if (recyclable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val color = if (emphasised) tint else tint.copy(alpha = 0.35f)
    val name = PlasticCodes.names.getValue(code)
    val description = stringResource(R.string.trashpedia_resin_cd, code, name)
    Column(
        modifier = Modifier.semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size((size * 0.78f).dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = this.size.width
                val h = this.size.height
                val triangle = Path().apply {
                    moveTo(w / 2f, h * 0.06f)
                    lineTo(w * 0.96f, h * 0.9f)
                    lineTo(w * 0.04f, h * 0.9f)
                    close()
                }
                drawPath(triangle, color, style = Stroke(width = w * 0.075f, join = StrokeJoin.Round))
            }
            Text(
                text = code.toString(),
                color = color,
                fontWeight = FontWeight.ExtraBold,
                fontSize = (size * 0.3f).sp,
                modifier = Modifier.padding(top = (size * 0.14f).dp),
            )
        }
        Text(
            text = name,
            color = color,
            fontWeight = FontWeight.Bold,
            fontSize = (size * 0.2f).sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** All seven codes in a row, the item's own ones at full strength, with what the colours mean. */
@Composable
private fun PlasticCodeKey(highlighted: Set<Int>) {
    Column(
        modifier = Modifier.padding(vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(text = stringResource(R.string.trashpedia_plastic_codes_title), style = MaterialTheme.typography.titleSmall)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PlasticCodes.names.keys.forEach { code ->
                ResinBadge(code = code, size = 38, emphasised = code in highlighted)
            }
        }
        Text(
            text = stringResource(R.string.trashpedia_plastic_codes_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The disposal steps as picture cards: a large glyph for what the step asks,
 * then the step number and its text. The last "into the bin" step shows the
 * bin itself in its colour -- the answer the app exists to give.
 */
@Composable
internal fun StepCards(item: TrashpediaItem) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        item.disposalSteps.forEachIndexed { index, step ->
            StepCard(number = index + 1, step = step, item = item)
        }
    }
}

@Composable
private fun StepCard(number: Int, step: DisposalStep, item: TrashpediaItem) {
    val picture = stepPicture(step.action, item)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(picture.colors.container),
                contentAlignment = Alignment.Center,
            ) {
                if (picture.icon != null) {
                    Icon(picture.icon, contentDescription = null, tint = picture.colors.accent, modifier = Modifier.size(36.dp))
                    if (picture.recyclingBadge) RecyclingBadge(picture.colors)
                } else {
                    Text(
                        text = number.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        color = picture.colors.accent,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.trashpedia_step_label, number),
                    style = MaterialTheme.typography.labelMedium,
                    color = picture.colors.accent,
                )
                Text(text = step.text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** A small recycling mark on the bin glyph's corner: this bin recycles. */
@Composable
private fun RecyclingBadge(colors: StreamColors) {
    Box(modifier = Modifier.size(68.dp), contentAlignment = Alignment.BottomEnd) {
        Box(
            modifier = Modifier
                .padding(8.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, colors.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Recycling, contentDescription = null, tint = colors.accent, modifier = Modifier.size(15.dp))
        }
    }
}

private class StepPicture(val icon: ImageVector?, val colors: StreamColors, val recyclingBadge: Boolean = false)

@Composable
private fun stepPicture(action: StepAction?, item: TrashpediaItem): StepPicture {
    val own = item.category.streamColors()
    return when (action) {
        null -> StepPicture(null, own)
        StepAction.CHECK_NUMBER -> StepPicture(Icons.Filled.Recycling, own)
        StepAction.EMPTY -> StepPicture(Icons.Filled.FormatColorReset, own)
        StepAction.RINSE -> StepPicture(Icons.Filled.Wash, own)
        StepAction.DRY -> StepPicture(Icons.Filled.Air, own)
        StepAction.PEEL -> StepPicture(Icons.AutoMirrored.Filled.LabelOff, own)
        StepAction.SEPARATE -> StepPicture(Icons.AutoMirrored.Filled.CallSplit, own)
        StepAction.FLATTEN -> StepPicture(Icons.Filled.Compress, own)
        StepAction.BUNDLE -> StepPicture(Icons.Filled.Inventory2, own)
        StepAction.TAPE -> StepPicture(Icons.Filled.BatteryAlert, own)
        StepAction.RECYCLING_BIN -> {
            val bin = item.category.disposalBin()
            StepPicture(Icons.Filled.Delete, bin.streamColors(), recyclingBadge = true)
        }
        // The item's own colour: a battery drop-off is e-waste orange because
        // a battery is e-waste, a soft-plastic one stays plastic yellow.
        StepAction.DROP_OFF -> StepPicture(Icons.Filled.LocationOn, own)
        StepAction.GENERAL_WASTE -> StepPicture(Icons.Filled.Delete, DisposalBin.GENERAL.streamColors())
    }
}
