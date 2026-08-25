package com.ecosort.app.ui.history

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import java.time.Instant

/**
 * Mock data layer for the M1 History & Stats skeleton.
 *
 * Everything in this file is hard-coded so the screen layout, interactions and
 * visual hierarchy can be validated before the real Room-backed queries land.
 */

/** Time-window options for the filter chips; the screen keeps one selected. */
enum class TimeWindowFilter(@param:StringRes val labelRes: Int) {
    TODAY(R.string.history_filter_today),
    THIS_WEEK(R.string.history_filter_this_week),
    ALL_TIME(R.string.history_filter_all_time),
}

/** Target disposal stream shown as a coloured tag on each scan card. */
enum class DisposalBin(@param:StringRes val labelRes: Int) {
    RECYCLABLE(R.string.history_bin_recyclable),
    ORGANIC(R.string.history_bin_organic),
    GENERAL(R.string.history_bin_general),
}

/** Tag colour per disposal stream; mid-tones that read on both themes. */
fun DisposalBin.tagColor(): Color = when (this) {
    DisposalBin.RECYCLABLE -> Color(0xFF1E88E5)
    DisposalBin.ORGANIC -> Color(0xFF8D6E63)
    DisposalBin.GENERAL -> Color(0xFF757575)
}

/** One mock scan entry rendered in the history list. */
data class MockScanItem(
    val id: Long,
    /** Human-readable raw model label, e.g. "Plastic Bottle". */
    val rawLabel: String,
    val category: WasteCategory,
    val capturedAt: Instant,
    val confidence: Float,
    val bin: DisposalBin,
    /** Learn Mode guess outcome; `null` for Quick Mode auto-scans. */
    val wasCorrect: Boolean?,
)

/** One row of the per-category breakdown. */
data class CategorySlice(
    val category: WasteCategory,
    val count: Int,
    /** Share of the total in 0f..1f. */
    val share: Float,
)

/** Derived summary feeding the banner and the breakdown card. */
data class MockHistoryStats(
    val totalScanned: Int,
    /** Fraction of judged items marked correct; `null` when nothing judged. */
    val accuracy: Float?,
    val breakdown: List<CategorySlice>,
)

/** Derives the banner/breakdown stats from the visible items. */
fun computeStats(items: List<MockScanItem>): MockHistoryStats {
    val judged = items.filter { it.wasCorrect != null }
    val accuracy = if (judged.isEmpty()) {
        null
    } else {
        judged.count { it.wasCorrect == true } / judged.size.toFloat()
    }
    val breakdown = if (items.isEmpty()) {
        emptyList()
    } else {
        items.groupingBy { it.category }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { (category, count) ->
                CategorySlice(
                    category = category,
                    count = count,
                    share = count / items.size.toFloat(),
                )
            }
    }
    return MockHistoryStats(totalScanned = items.size, accuracy = accuracy, breakdown = breakdown)
}

/**
 * Hard-coded sample entries per window, newest first. Timestamps are offsets
 * from [now] so the "Today" / "Yesterday" labels stay truthful whenever the
 * demo is run.
 */
fun mockItemsFor(window: TimeWindowFilter, now: Instant = Instant.now()): List<MockScanItem> {
    val today = listOf(
        MockScanItem(
            id = 1,
            rawLabel = "Plastic Bottle",
            category = WasteCategory.PLASTIC,
            capturedAt = now.minusSeconds(1 * 3600L + 5 * 60),
            confidence = 0.94f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 2,
            rawLabel = "Cardboard Box",
            category = WasteCategory.PAPER,
            capturedAt = now.minusSeconds(3 * 3600L + 20 * 60),
            confidence = 0.88f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 3,
            rawLabel = "Food Waste",
            category = WasteCategory.ORGANIC,
            capturedAt = now.minusSeconds(5 * 3600L + 45 * 60),
            confidence = 0.91f,
            bin = DisposalBin.ORGANIC,
            wasCorrect = true,
        ),
    )
    val thisWeek = listOf(
        MockScanItem(
            id = 4,
            rawLabel = "Aluminum Can",
            category = WasteCategory.METAL,
            capturedAt = now.minusSeconds(26 * 3600L),
            confidence = 0.96f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 5,
            rawLabel = "Glass Bottle",
            category = WasteCategory.GLASS,
            capturedAt = now.minusSeconds(2 * 86400L + 30 * 60),
            confidence = 0.85f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = false,
        ),
        MockScanItem(
            id = 6,
            rawLabel = "Paper Cup",
            category = WasteCategory.PAPER,
            capturedAt = now.minusSeconds(3 * 86400L + 4 * 3600L),
            confidence = 0.79f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 7,
            rawLabel = "Foam Food Container",
            category = WasteCategory.PLASTIC,
            capturedAt = now.minusSeconds(4 * 86400L + 3600L),
            confidence = 0.62f,
            bin = DisposalBin.GENERAL,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 8,
            rawLabel = "Fruit",
            category = WasteCategory.ORGANIC,
            capturedAt = now.minusSeconds(6 * 86400L + 3 * 3600L),
            confidence = 0.93f,
            bin = DisposalBin.ORGANIC,
            wasCorrect = true,
        ),
    )
    val earlier = listOf(
        MockScanItem(
            id = 9,
            rawLabel = "Food Can",
            category = WasteCategory.METAL,
            capturedAt = now.minusSeconds(9 * 86400L + 5 * 3600L),
            confidence = 0.90f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 10,
            rawLabel = "Plastic Bag",
            category = WasteCategory.PLASTIC,
            capturedAt = now.minusSeconds(12 * 86400L + 2 * 3600L),
            confidence = 0.71f,
            bin = DisposalBin.GENERAL,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 11,
            rawLabel = "Paper Sheet",
            category = WasteCategory.PAPER,
            capturedAt = now.minusSeconds(15 * 86400L + 6 * 3600L),
            confidence = 0.97f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = true,
        ),
        MockScanItem(
            id = 12,
            rawLabel = "Beverage Carton",
            category = WasteCategory.PAPER,
            capturedAt = now.minusSeconds(20 * 86400L + 3 * 3600L),
            confidence = 0.83f,
            bin = DisposalBin.RECYCLABLE,
            wasCorrect = true,
        ),
    )
    return when (window) {
        TimeWindowFilter.TODAY -> today
        TimeWindowFilter.THIS_WEEK -> today + thisWeek
        TimeWindowFilter.ALL_TIME -> today + thisWeek + earlier
    }
}
