package com.ecosort.app.model

import java.time.Instant

/** One saved detection; the unit the History and Stats screens work with. */
data class ScanRecord(
    val id: Long = 0,
    val label: String,
    val confidence: Float,
    val capturedAt: Instant,
    val modelVersion: String,
    /** Learn Mode guess outcome; `null` for Quick Mode auto-scans. */
    val correctness: Boolean? = null,
) {
    val category: WasteCategory
        get() = WasteCategory.fromLabel(label)
}
