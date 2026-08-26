package com.ecosort.app.ui.scan

import android.util.Log

/**
 * Logs the raw rate CameraX calls [WasteImageAnalyzer.analyze] at, before
 * sampling or inference get a say. This is the pre-inference baseline
 * SCRUM-30 asks for: measured with nothing yet competing for the analyzer
 * thread, it is close to the sensor's own frame rate, and it is what
 * [ScanViewModel]'s post-inference `inferenceFps` should be read against --
 * without it there is no way to tell "the model is the bottleneck" apart
 * from "the camera itself is slow on this device."
 *
 * Not thread-safe, and does not need to be: CameraX calls the analyzer on one
 * executor thread (see [FrameSampler]).
 */
class FrameRateLogger(private val windowMillis: Long = DEFAULT_WINDOW_MILLIS) {

    private var windowStartAt = 0L
    private var framesInWindow = 0

    /** Call once per frame CameraX delivers, before any sampling/backpressure drop. */
    fun onFrame() {
        val now = System.currentTimeMillis()
        if (windowStartAt == 0L) windowStartAt = now
        framesInWindow++

        val elapsed = now - windowStartAt
        if (elapsed < windowMillis) return

        val fps = (framesInWindow * 1000L / elapsed).toInt()
        Log.d(TAG, "camera preview: $fps fps (pre-inference baseline, NFR2)")

        windowStartAt = now
        framesInWindow = 0
    }

    companion object {
        private const val DEFAULT_WINDOW_MILLIS = 1000L
        private const val TAG = "EcoSort"
    }
}