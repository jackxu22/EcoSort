package com.ecosort.app.model

import java.time.Instant

/** One saved detection; the unit the History and Stats screens work with. */
data class ScanRecord(
    val id: Long = 0,
    val label: String,
    val confidence: Float,
    val capturedAt: Instant,
    val modelVersion: String,
    /**
     * Which mode produced this record (WBS 2.6 / FR8). Quick Mode auto-scans
     * and Learn Mode guesses share one table; this is what keeps a record's
     * provenance explicit rather than inferred from whether [correctness]
     * happens to be null. Defaults to [ScanMode.QUICK], the mode every scan
     * predating this field was made in.
     */
    val mode: ScanMode = ScanMode.QUICK,
    /** Learn Mode guess outcome; `null` for Quick Mode auto-scans. */
    val correctness: Boolean? = null,
) {
    val category: WasteCategory
        get() = WasteCategory.fromLabel(label)
}
