package com.ecosort.app.model

/** Corner coordinates normalized to [0, 1] of the analyzed image. */
data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** One detection in one frame, as produced by a `WasteDetector`. */
data class Detection(
    val label: String,
    val confidence: Float,
    val boundingBox: NormalizedBox,
) {
    val category: WasteCategory
        get() = WasteCategory.fromLabel(label)
}
