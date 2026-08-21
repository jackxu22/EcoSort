package com.ecosort.app.ml

import android.graphics.Bitmap
import com.ecosort.app.model.Detection
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.WasteCategory

/** Cycles through the known categories until the LiteRT detector lands. */
class StubWasteDetector : WasteDetector {
    override val modelVersion: String = "stub"

    private var nextIndex = 0

    override suspend fun detect(image: Bitmap): List<Detection> {
        val category = WasteCategory.detectable[nextIndex]
        nextIndex = (nextIndex + 1) % WasteCategory.detectable.size
        return listOf(
            Detection(
                label = category.label,
                confidence = 0.9f,
                boundingBox = NormalizedBox(0.25f, 0.25f, 0.75f, 0.75f),
            )
        )
    }
}
