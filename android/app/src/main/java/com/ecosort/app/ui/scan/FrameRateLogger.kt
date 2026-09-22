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
 * Logcat is where this started and it stays there, because it is the only
 * readout that still works while the app is under a profiler or on a device
 * with the screen off. [onSample] is the addition SCRUM-49 needs: the >=30 FPS
 * half of NFR2 has to be *demonstrable*, and a number that only exists in a
 * `adb logcat` buffer cannot be shown to anyone or captured in a report. Both
 * halves of the requirement now surface on the Scan screen side by side, which
 * is the point -- either one alone reads as "fine" while the other is broken.
 *
 * Not thread-safe, and does not need to be: CameraX calls the analyzer on one
 * executor thread (see [FrameSampler]).
 */
class FrameRateLogger(
    private val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    /**
     * Called with each completed window's rate, on the analyzer thread. Do not
     * do real work in it -- it sits directly in the camera's frame path.
     */
    private val onSample: (Int) -> Unit = {},
) {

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
        onSample(fps)

        windowStartAt = now
        framesInWindow = 0
    }

    companion object {
        private const val DEFAULT_WINDOW_MILLIS = 1000L
        private const val TAG = "EcoSort"
    }
}