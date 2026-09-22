package com.ecosort.app.ui.history

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.ecosort.app.R
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.WasteCategory
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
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

/**
 * Which stream a category's disposal advice points at. Coarser than
 * [WasteCategory] on purpose -- the tag is about where the item goes, not
 * what it is made of.
 */
fun WasteCategory.disposalBin(): DisposalBin = when (this) {
    WasteCategory.PAPER,
    WasteCategory.PLASTIC,
    WasteCategory.METAL,
    WasteCategory.GLASS,
    -> DisposalBin.RECYCLABLE
    WasteCategory.ORGANIC -> DisposalBin.ORGANIC
    WasteCategory.UNKNOWN -> DisposalBin.GENERAL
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

/** Whether [capturedAt] falls inside this window, evaluated against [now] in [zone]. */
fun TimeWindowFilter.includes(
    capturedAt: Instant,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): Boolean = when (this) {
    TimeWindowFilter.TODAY ->
        capturedAt.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()
    // Rolling 7 days rather than a calendar week -- "this week" resetting at
    // midnight Monday would make an item vanish from the filter with no scan
    // having happened, which reads as a bug.
    TimeWindowFilter.THIS_WEEK -> !capturedAt.isBefore(now.minus(7, ChronoUnit.DAYS))
    TimeWindowFilter.ALL_TIME -> true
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
