package com.ecosort.app.ui.scan

/**
 * Decides which camera frames are worth running the model over.
 *
 * Inference does not have to keep up with the preview. Halving the rate halves
 * the battery and thermal cost of the scan screen for no visible loss, provided
 * the overlay holds its boxes between detections -- see the hold window in
 * [ScanViewModel.onDetections], which is the other half of this. Without it,
 * sampling just makes the boxes blink.
 *
 * This is a ceiling, not a schedule: [WasteImageAnalyzer] also drops frames
 * that arrive while a detection is still running, so the real rate is whichever
 * of the two is slower.
 *
 * Not thread-safe, and does not need to be: CameraX calls the analyzer on one
 * executor thread.
 */
class FrameSampler(private val everyNthFrame: Int) {

    init {
        require(everyNthFrame >= 1) {
            "everyNthFrame is $everyNthFrame; 1 means every frame, and there is " +
                "no sensible reading below that"
        }
    }

    private var seen = 0L

    /** True for the first frame and every [everyNthFrame] one after it. */
    fun shouldAnalyse(): Boolean = (seen++ % everyNthFrame) == 0L
}
