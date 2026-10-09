package com.ecosort.app.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.EmptyBinIllustration
import com.ecosort.app.ui.common.EmptyState
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.ScreenHeader
import com.ecosort.app.ui.common.SectionHeader
import com.ecosort.app.ui.common.StatNumber
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.markerColor
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.theme.Spacing
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The combined History & Stats tab (WBS 2.6 / 2.7).
 *
 * Reads real, persisted scans through [HistoryViewModel] ([MockScanItem] is a
 * name left over from the M1 skeleton; [ScanRecord.toMockItem] fills it from
 * Room). Everything lives in one [LazyColumn] so the window control, the
 * numbers, the breakdown and the list never fight over nested scrolling.
 *
 * Numbers, not boxes: the totals are large type on the background, the
 * breakdown is one stacked bar, and the list is flat rows grouped by day. The
 * screen used to be a stack of cards inside cards.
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
    // a second before Room replied -- see HistoryViewModel.records.
    val loaded = records
    val anyHistory = hasAnyHistory
    val stats = statsState
    if (loaded == null || anyHistory == null || stats == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    // Only when the user genuinely has no scans at all, in any window. A filter
    // that matches nothing keeps the window control on screen, because there
    // the answer is "not in this window" and hiding the control would leave no
    // way back.
    if (!anyHistory) {
        Column(modifier = modifier.fillMaxSize().padding(horizontal = Spacing.lg)) {
            ScreenHeader(title = stringResource(R.string.destination_history))
            EmptyState(
                title = stringResource(R.string.history_empty_title),
                body = stringResource(R.string.history_empty),
                illustration = { EmptyBinIllustration() },
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    // The window was already applied in SQL, so this is a straight map, newest
    // first; grouping by day only inserts headers between rows.
    val zone = remember { ZoneId.systemDefault() }
    val days = remember(loaded) {
        loaded.map { it.toMockItem() }.groupBy { it.capturedAt.atZone(zone).toLocalDate() }.toList()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.xl),
    ) {
        item(key = "header") { ScreenHeader(title = stringResource(R.string.destination_history)) }
        item(key = "filters") {
            TimeWindowSwitch(selected = selectedFilter, onSelect = viewModel::setFilter)
        }
        item(key = "summary") { Summary(stats = stats) }
        item(key = "breakdown") { Breakdown(state = stats) }

        if (days.isEmpty()) {
            item(key = "filtered_empty") {
                EmptyState(
                    title = stringResource(R.string.history_filtered_empty_title),
                    body = stringResource(R.string.history_filtered_empty),
                )
            }
        } else {
            days.forEach { (day, entries) ->
                item(key = "day_$day") {
                    SectionHeader(
                        text = dayLabel(day, zone),
                        modifier = Modifier.padding(top = Spacing.md),
                    ) {
                        Text(
                            text = entries.size.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(entries, key = { it.id }) { entry -> ScanRow(item = entry, zone = zone) }
            }
        }
    }
}

/** Today / This week / All-time, as one segmented control. */
@Composable
private fun TimeWindowSwitch(
    selected: TimeWindowFilter,
    onSelect: (TimeWindowFilter) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        TimeWindowFilter.entries.forEachIndexed { index, window ->
            SegmentedButton(
                selected = window == selected,
                onClick = { onSelect(window) },
                shape = SegmentedButtonDefaults.itemShape(index, TimeWindowFilter.entries.size),
                icon = {},
                label = { Text(stringResource(window.labelRes)) },
            )
        }
    }
}

/**
 * The window's totals as big numbers. Quiz accuracy only appears once there
 * are Quiz answers to be accurate about -- before, it sat there as a dash.
 */
@Composable
private fun Summary(stats: CategoryBreakdownUiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xl, bottom = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
    ) {
        StatNumber(
            value = stats.totalScanned.toString(),
            label = stringResource(R.string.history_stat_total_label),
        )
        stats.accuracy?.let { accuracy ->
            StatNumber(
                value = stringResource(R.string.history_stat_accuracy_value, formatPercent(accuracy)),
                label = stringResource(R.string.history_stat_accuracy_label),
                valueColor = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * The per-bin split of the window (WBS 2.6.3 / FR9) as a single stacked bar
 * with a legend, fed by the `daily_stats` aggregate. One bar reads as "the
 * whole, divided"; five separate bars read as five unrelated scores.
 */
@Composable
private fun Breakdown(state: CategoryBreakdownUiState) {
    if (state.isEmpty) return
    val visible = state.slices.filter { it.count > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(CircleShape),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            visible.forEach { slice ->
                Box(
                    modifier = Modifier
                        .weight(slice.share)
                        .height(14.dp)
                        .background(slice.category.markerColor()),
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            visible.forEach { slice ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(slice.category.markerColor()),
                    )
                    Text(
                        text = stringResource(slice.category.displayNameRes()),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        text = slice.count.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * One scan: what it was, when, how sure the model was, and where it went. A
 * Quiz answer carries its outcome.
 */
@Composable
private fun ScanRow(item: MockScanItem, zone: ZoneId) {
    val colors = item.category.streamColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        CategoryDisc(category = item.category, size = 44.dp, label = item.label)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.rawLabel,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    text = stringResource(
                        R.string.history_row_meta,
                        timeFormatter.format(item.capturedAt.atZone(zone)),
                        (item.confidence * 100).roundToInt(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // An icon, not a labelled pill: the line also carries the time
                // and the confidence, and a pill squeezed to "✓ ..." there.
                // The words stay, as the screen reader's description.
                item.wasCorrect?.let { correct ->
                    Icon(
                        imageVector = if (correct) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                        contentDescription = stringResource(
                            if (correct) R.string.history_quiz_right else R.string.history_quiz_wrong,
                        ),
                        tint = if (correct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Pill(
            text = stringResource(item.bin.labelRes),
            containerColor = colors.container,
            contentColor = colors.onContainer,
        )
    }
}

@Composable
private fun dayLabel(day: LocalDate, zone: ZoneId): String {
    val today = LocalDate.now(zone)
    return when (day) {
        today -> stringResource(R.string.history_filter_today)
        today.minusDays(1) -> stringResource(R.string.history_yesterday)
        else -> dayFormatter.format(day)
    }
}

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormatter = DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.ENGLISH)

/** Formats a 0f..1f fraction as a whole percent string, e.g. "92". */
private fun formatPercent(fraction: Float): String =
    String.format(Locale.US, "%.0f", fraction * 100)
