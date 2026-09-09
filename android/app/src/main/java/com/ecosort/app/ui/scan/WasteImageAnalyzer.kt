package com.ecosort.app.ui.scan

import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.ecosort.app.ml.CameraFrameConverter
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Runs the detector over camera frames and reports what it finds.
 *
 * Three things about the frame budget, because each has a wrong-looking
 * alternative that also works:
 *
 * - **The frame is closed as soon as it has been copied**, not after detection.
 *   Holding an `ImageProxy` open stalls the camera pipeline; inference at
 *   320x320 is single-digit milliseconds on desktop but has never been measured
 *   on the target device, so it must not sit on the critical path.
 * - **[sampler] runs the model over every second frame**, not every frame. The
 *   preview stays smooth either way; what changes is how much of the battery
 *   the scan screen eats. This only works because the overlay holds its boxes
 *   between detections -- otherwise sampling shows up as blinking.
 * - **[busy] drops frames rather than queueing them.** `STRATEGY_KEEP_ONLY_LATEST`
 *   only drops while `analyze` is *executing*, and detection continues after it
 *   returns, so without this flag frames would pile into the scope and every
 *   one of them would race for the converter's single reused bitmap. Dropping
 *   is also the right behaviour: a stale frame is worth nothing here.
 *
 * The last two compose as a ceiling: sampling caps the rate at half the
 * preview's, and a slow device caps it lower still.
 */
class WasteImageAnalyzer(
    private val detector: WasteDetector,
    private val scope: CoroutineScope,
    private val onDetections: (List<Detection>, Int, Int) -> Unit,
    /**
     * The rate CameraX delivers frames at, once a second. Reported separately
     * from [onDetections] rather than folded into it: the two rates are
     * measured at opposite ends of this class, and a frame that gets sampled
     * out never reaches [onDetections] at all -- which is exactly the frame the
     * preview rate is there to count.
     */
    onPreviewFps: (Int) -> Unit = {},
    analyseEveryNthFrame: Int = DEFAULT_EVERY_NTH_FRAME,
) : ImageAnalysis.Analyzer {

    private val converter = CameraFrameConverter()
    private val sampler = FrameSampler(analyseEveryNthFrame)

    private val frameRateLogger = FrameRateLogger(onSample = onPreviewFps)
    private val busy = AtomicBoolean(false)

    override fun analyze(image: ImageProxy) {
        // Counted before sampling or backpressure get a say, so this reflects
        // what the camera actually delivers rather than what we chose to keep.
        frameRateLogger.onFrame()

        // Sampled first, so the counter advances on every frame the camera
        // delivers rather than only on the ones inference had room for.
        if (!sampler.shouldAnalyse()) {
            image.close()
            return
        }
        if (!busy.compareAndSet(false, true)) {
            image.close()
            return
        }

        val frame = try {
            converter.toUpright(image)
        } catch (error: Throwable) {
            busy.set(false)
            Log.e(TAG, "could not convert a camera frame", error)
            return
        } finally {
            image.close()
        }

        val width = frame.width
        val height = frame.height
        scope.launch {
            try {
                onDetections(detector.detect(frame), width, height)
            } catch (error: Throwable) {
                // One bad frame must not take the camera down with it.
                Log.e(TAG, "detection failed on a frame", error)
            } finally {
                busy.set(false)
            }
        }
    }

    /** Call when the camera is unbound; the reused bitmap is not small. */
    fun release() {
        converter.release()
    }

    companion object {
        /** One detection per two preview frames. See [FrameSampler]. */
        const val DEFAULT_EVERY_NTH_FRAME = 2

        private const val TAG = "EcoSort"
    }
}
