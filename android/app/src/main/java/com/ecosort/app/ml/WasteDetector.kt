package com.ecosort.app.ml

import android.graphics.Bitmap
import com.ecosort.app.model.Detection

/**
 * The single seam between the app and the LiteRT model. The camera analyzer
 * calls [detect] off the main thread; implementations own their interpreter
 * and release it in [close].
 */
interface WasteDetector : AutoCloseable {
    /** Version string, from `models/<version>/model_card.json` for real models. */
    val modelVersion: String

    suspend fun detect(image: Bitmap): List<Detection>

    override fun close() {}
}
