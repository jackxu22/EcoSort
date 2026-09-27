package com.ecosort.app.ui.history

import com.ecosort.app.ui.common.ScreenHeader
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.ecosort.app.ui.theme.Spacing
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.OutlinedCard
import com.ecosort.app.ui.theme.Elevation
import androidx.compose.material3.CardDefaults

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
    val records by viewModel.records.collectAsStateWithLifecycle()
    val hasAnyHistory by viewModel.hasAnyHistory.collectAsStateWithLifecycle()
    val statsState by viewModel.statsUiState.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()

    // Three states per read, not two. Null is a first read still in flight; an
    // empty list / all-zero aggregate is the answer "nothing in this window".
    // Collapsing them showed a confident, wrong empty state for the fraction of
    // a second before Room replied -- see HistoryViewModel.records. The screen
    // waits for the list, the count and the aggregate alike, so no section ever
    // states a wrong "empty" before its own read has landed.
    val loaded = records
    val anyHistory = hasAnyHistory
    val stats = statsState
    if (loaded == null || anyHistory == null || stats == null) {
        HistoryLoading(modifier = modifier.fillMaxSize())
        return
    }

    // Only when the user genuinely has no scans at all, in any window. A filter
    // that matches nothing keeps the chips and the summary on screen, because
    // there the answer is "not in this window", and hiding the window control
    // would leave no way back.
    if (!anyHistory) {
        HistoryEmpty(modifier = modifier.fillMaxSize())
        return
    }

    // The window was already applied in SQL (HistoryViewModel.fromEpochMsFor ->
    // ScanRecordDao.observeScansAfter), so this is a straight map to the
    // read-model -- no in-memory filtering, and the rows arrive newest first.
    val items = remember(loaded) { loaded.map { it.toMockItem() } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(key = "header") {
            ScreenHeader(title = stringResource(R.string.destination_history))
        }
        item(key = "filters") {
            TimeWindowChips(
                selected = selectedFilter,
                onSelect = viewModel::setFilter,
            )
        }
        item(key = "summary") { SummaryBanner(stats = stats) }
        // Aggregate-driven (daily_stats), so it renders independently of the
        // scan list below and carries its own empty state.
        item(key = "breakdown") { CategoryBreakdownCard(state = stats) }
        item(key = "list_header") { SectionTitle(textRes = R.string.history_list_title) }
        if (items.isEmpty()) {
            // Has history, just none in this window. An inline card rather than
            // the full-screen empty layout, so the chips stay reachable and the
            // user can switch back to All-time.
            item(key = "filtered_empty") { FilteredEmptyCard() }
        } else {
            items(items, key = { it.id }) { entry ->
                MockScanCard(item = entry)
            }
        }
    }
}

/**
 * Shown while the first read is in flight.
 *
 * A spinner rather than a skeleton of the real layout: the read is a local
 * Room query and normally resolves in well under a second, and a skeleton that
 * flashes for 200ms is more distracting than a spinner that does the same.
 */
@Composable
private fun HistoryLoading(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/** Shown when the user genuinely has no scans yet -- not while loading. */
@Composable
private fun HistoryEmpty(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(Spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterVertically),
    ) {
        Text(
            text = stringResource(R.string.history_empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.history_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Inline "nothing in this window" card, shown when the user has scans but none
 * match the selected filter.
 *
 * A card inside the list rather than the full-screen [HistoryEmpty] layout: the
 * chips and the summary stay on screen above it, so the answer reads as "not in
 * this period" and the control to switch back to All-time is still there. The
 * full-screen layout would replace the whole tab and strand the user on a
 * window they cannot leave.
 */
@Composable
private fun FilteredEmptyCard(modifier: Modifier = Modifier) {
    OutlinedCard(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level1),
    ) {
        Text(
            text = stringResource(R.string.history_filtered_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.xl),
        )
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
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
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
private fun SummaryBanner(stats: CategoryBreakdownUiState, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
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
    Card(
        modifier = modifier,
        elevation = CardDefaults.cardElevation(Elevation.level1),
    ) {
        Column(modifier = Modifier.padding(Spacing.lg)) {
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

/**
 * Per-category distribution card with marker-coloured progress bars, fed by the
 * `daily_stats` aggregate (WBS 2.6.3 / FR9).
 *
 * When the window holds no scans the card shows a placeholder rather than five
 * zeroed bars: a breakdown of all-zero shares reads as broken data, while the
 * message says plainly that nothing has been sorted in this period yet.
 */
@Composable
private fun CategoryBreakdownCard(state: CategoryBreakdownUiState, modifier: Modifier = Modifier) {
    OutlinedCard(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level1),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                text = stringResource(R.string.history_breakdown_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.isEmpty) {
                Text(
                    text = stringResource(R.string.stats_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.slices.forEach { slice -> BreakdownRow(slice = slice) }
            }
        }
    }
}

@Composable
private fun BreakdownRow(slice: CategorySlice, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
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
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            CategoryDisc(category = item.category)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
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
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        )
    }
}

@Composable
private fun SectionTitle(textRes: Int, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = Spacing.xs),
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
