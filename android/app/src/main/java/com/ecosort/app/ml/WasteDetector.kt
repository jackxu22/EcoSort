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

    /**
     * The lowest confidence a returned detection can have: nothing below it
     * reaches the app, so it is also the confidence at which a box first
     * appears on screen. The Scan screen shows it beside the auto-log threshold
     * so a user can see where a given object sits between the two.
     */
    val minConfidence: Float get() = 0f

    suspend fun detect(image: Bitmap): List<Detection>

    override fun close() {}
}
