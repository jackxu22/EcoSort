package com.ecosort.app.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.DisposalBin
import com.ecosort.app.ui.common.tagColor
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.markerColor
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The combined History & Stats tab (WBS 2.6 / 2.7).
 *
 * Reads real, persisted scans through [HistoryViewModel] -- this screen
 * started as an M1 demo skeleton over hard-coded data, and [MockScanItem] is
 * still the type it renders, but [ScanRecord.toMockItem] is what populates it
 * now. Everything lives in a single [LazyColumn] so the chips, banner,
 * breakdown and list never fight over nested scrolling.
 */
@Composable
fun HistoryScreen(
    modifier: Modifier = Modifier,
    viewModel: HistoryViewModel = viewModel(factory = HistoryViewModel.Factory),
) {
    var selectedWindow by remember { mutableStateOf(TimeWindowFilter.ALL_TIME) }
    val records by viewModel.records.collectAsStateWithLifecycle()
    val items = remember(records, selectedWindow) {
        records.filter { selectedWindow.includes(it.capturedAt) }.map { it.toMockItem() }
    }
    val stats = remember(items) { computeStats(items) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "filters") {
            TimeWindowChips(
                selected = selectedWindow,
                onSelect = { selectedWindow = it },
            )
        }
        item(key = "summary") { SummaryBanner(stats = stats) }
        item(key = "breakdown") { CategoryBreakdownCard(slices = stats.breakdown) }
        item(key = "list_header") { SectionTitle(textRes = R.string.history_list_title) }
        items(items, key = { it.id }) { entry ->
            MockScanCard(item = entry)
        }
    }
}

/** Single-select row of time-window filter chips. */
@Composable
private fun TimeWindowChips(
    selected: TimeWindowFilter,
    onSelect: (TimeWindowFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TimeWindowFilter.entries.forEach { window ->
            FilterChip(
                selected = window == selected,
                onClick = { onSelect(window) },
                label = { Text(stringResource(window.labelRes)) },
            )
        }
    }
}

/** Two side-by-side summary cards: total scanned count and accuracy rate. */
@Composable
private fun SummaryBanner(stats: MockHistoryStats, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StatCard(
            value = stringResource(R.string.history_stat_total_value, stats.totalScanned),
            label = stringResource(R.string.history_stat_total_label),
            modifier = Modifier.weight(1f),
        )
        val accuracyValue = stats.accuracy?.let {
            stringResource(R.string.history_stat_accuracy_value, formatPercent(it))
        } ?: stringResource(R.string.history_stat_accuracy_unknown)
        StatCard(
            value = accuracyValue,
            label = stringResource(R.string.history_stat_accuracy_label),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatCard(value: String, label: String, modifier: Modifier = Modifier) {
    ElevatedCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Per-category distribution card with marker-coloured progress bars. */
@Composable
private fun CategoryBreakdownCard(slices: List<CategorySlice>, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.history_breakdown_title),
                style = MaterialTheme.typography.titleMedium,
            )
            slices.forEach { slice -> BreakdownRow(slice = slice) }
        }
    }
}

@Composable
private fun BreakdownRow(slice: CategorySlice, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(slice.category.displayNameRes()),
            style = MaterialTheme.typography.labelLarge,
        )
        LinearProgressIndicator(
            progress = { slice.share },
            color = slice.category.markerColor(),
            trackColor = slice.category.markerColor().copy(alpha = 0.15f),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                R.string.history_breakdown_row,
                slice.count,
                (slice.share * 100).roundToInt(),
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** One mock detection card: disc, label, timestamp, bin tag, confidence. */
@Composable
private fun MockScanCard(item: MockScanItem, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CategoryDisc(category = item.category)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.rawLabel,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = formatTimestamp(item.capturedAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                BinTag(bin = item.bin)
            }
            ConfidenceBadge(confidence = item.confidence)
        }
    }
}

/** Coloured tag pointing at the target disposal stream. */
@Composable
private fun BinTag(bin: DisposalBin, modifier: Modifier = Modifier) {
    val color = bin.tagColor()
    AssistChip(
        onClick = {},
        label = {
            Text(
                text = stringResource(bin.labelRes),
                style = MaterialTheme.typography.labelSmall,
            )
        },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = color.copy(alpha = 0.12f),
            labelColor = color,
        ),
        border = AssistChipDefaults.assistChipBorder(
            enabled = true,
            borderColor = color.copy(alpha = 0.5f),
        ),
        modifier = modifier,
    )
}

@Composable
private fun ConfidenceBadge(confidence: Float, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = stringResource(
                R.string.confidence_percent_short,
                (confidence * 100).roundToInt(),
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun SectionTitle(textRes: Int, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 4.dp),
    )
}

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val dateFormatter = DateTimeFormatter.ofPattern("MMM d, HH:mm")

/** Renders "Today, 14:20" / "Yesterday, 09:15", falling back to "MMM d, HH:mm". */
@Composable
private fun formatTimestamp(instant: Instant): String {
    val zone = ZoneId.systemDefault()
    val zoned = instant.atZone(zone)
    val time = timeFormatter.format(zoned)
    val today = LocalDate.now(zone)
    return when (zoned.toLocalDate()) {
        today -> stringResource(R.string.history_time_today, time)
        today.minusDays(1) -> stringResource(R.string.history_time_yesterday, time)
        else -> dateFormatter.format(zoned)
    }
}

/** Formats a 0f..1f fraction as a one-decimal percent string, e.g. "91.7". */
private fun formatPercent(fraction: Float): String =
    String.format(Locale.US, "%.1f", fraction * 100)
