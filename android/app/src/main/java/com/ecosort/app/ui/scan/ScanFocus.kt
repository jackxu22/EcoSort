package com.ecosort.app.ui.scan

import com.ecosort.app.model.TrackedDetection

/**
 * Which object the Scan answer panel talks about.
 *
 * The one the user tapped, while it is still in view; otherwise the largest box
 * on screen. Largest rather than most confident, because the object someone is
 * asking about is the one they are holding up to the camera, and that is the
 * one closest to it -- a confident bottle on a shelf behind them is not the
 * question.
 *
 * Kept out of the composable so the rule is testable on the JVM.
 */
fun focusOf(detections: List<TrackedDetection>, chosenTrackId: Int?): TrackedDetection? =
    detections.firstOrNull { it.trackId == chosenTrackId }
        ?: detections.maxByOrNull { it.area }

private val TrackedDetection.area: Float
    get() = with(boundingBox) { (right - left).coerceAtLeast(0f) * (bottom - top).coerceAtLeast(0f) }
