package com.ecosort.app.ui.history

import androidx.annotation.StringRes
import com.ecosort.app.R
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.DisposalBin
import com.ecosort.app.ui.common.disposalBin
import java.time.Instant
import java.util.Locale

/**
 * Read-model types for the History & Stats tab (WBS 2.6 / 2.7), plus the
 * adapter that turns a real [ScanRecord] into one.
 *
 * [MockScanItem] kept its name from the M1 demo skeleton this screen used to
 * render exclusively; it is still what the screen draws, just populated from
 * [HistoryViewModel]'s real records now instead of a hard-coded list.
 */

/** Time-window options for the filter chips; the screen keeps one selected. */
enum class TimeWindowFilter(@param:StringRes val labelRes: Int) {
    TODAY(R.string.history_filter_today),
    THIS_WEEK(R.string.history_filter_this_week),
    ALL_TIME(R.string.history_filter_all_time),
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

/**
 * Summary + per-category breakdown for the History tab (WBS 2.6.3 / FR9),
 * folded from the pre-aggregated [DailyStats] rows -- never by re-scanning
 * `scan_records` or grouping the visible list, which is exactly what
 * [com.ecosort.app.data.StatsRepository] exists to prevent.
 *
 * [isEmpty] is driven purely by [totalScanned]: a window with no scans shows a
 * placeholder rather than five zeroed bars. When [totalScanned] is `0` every
 * [CategorySlice.share] is `0f` and [accuracy] is `null`, so no division by zero
 * can ever produce a NaN that a progress bar would then choke on.
 */
data class CategoryBreakdownUiState(
    val totalScanned: Int = 0,
    /** Fraction of answered Learn Mode quizzes marked correct; `null` if none were answered. */
    val accuracy: Float? = null,
    val slices: List<CategorySlice> = emptyList(),
    val isEmpty: Boolean = true,
) {
    companion object {
        /**
         * Folds a window's [DailyStats] rows into the UI state. All five
         * detectable categories are always present, ordered by descending count,
         * so the breakdown stays stable as the window changes and shares the
         * palette the viewfinder overlay uses through `WasteCategory.markerColor()`.
         */
        fun from(days: List<DailyStats>): CategoryBreakdownUiState {
            val total = days.sumOf { it.totalScans }
            if (total == 0) return CategoryBreakdownUiState()

            val slices = WasteCategory.detectable
                .map { category ->
                    val count = days.sumOf { it.countFor(category) }
                    CategorySlice(
                        category = category,
                        count = count,
                        share = count / total.toFloat(),
                    )
                }
                .sortedByDescending { it.count }

            val answered = days.sumOf { it.correctCount + it.incorrectCount }
            val correct = days.sumOf { it.correctCount }
            val accuracy = if (answered == 0) null else correct / answered.toFloat()

            return CategoryBreakdownUiState(
                totalScanned = total,
                accuracy = accuracy,
                slices = slices,
                isEmpty = false,
            )
        }
    }
}

/** The day's bucket for [category]; UNKNOWN has no material bucket, so it counts as zero. */
private fun DailyStats.countFor(category: WasteCategory): Int = when (category) {
    WasteCategory.PAPER -> paperCount
    WasteCategory.PLASTIC -> plasticCount
    WasteCategory.METAL -> metalCount
    WasteCategory.GLASS -> glassCount
    WasteCategory.ORGANIC -> organicCount
    WasteCategory.UNKNOWN -> 0
}

/** Adapts a persisted [ScanRecord] to what this screen renders. */
fun ScanRecord.toMockItem(): MockScanItem = MockScanItem(
    id = id,
    rawLabel = label.toDisplayLabel(),
    category = category,
    capturedAt = capturedAt,
    confidence = confidence,
    bin = category.disposalBin(),
    wasCorrect = correctness,
)

/** "plastic_bottle" -> "Plastic Bottle"; already-title-cased category labels pass through unchanged. */
private fun String.toDisplayLabel(): String = split('_', ' ')
    .filter { it.isNotBlank() }
    .joinToString(" ") { word ->
        word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }
