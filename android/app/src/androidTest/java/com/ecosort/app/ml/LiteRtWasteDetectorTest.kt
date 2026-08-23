package com.ecosort.app.ml

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.WasteCategory
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The end of the models/ handoff contract that no script can reach.
 *
 * `09_export_litert.py` measures almost everything it writes into the model
 * card by asking the interpreter, but `output.format` -- the order of the six
 * numbers in a row -- is typed in by a human and its own help text admits as
 * much. The only way to check it is to decode a real frame and see whether the
 * boxes land on the objects, which needs the app's decoder and a device.
 *
 * So that is what [detectsThePlasticBagInAHeldOutFrame] does. If the row order
 * were wrong, or the coordinates normalized rather than pixels, or the
 * letterbox inverse dropped, the box would still be returned and would simply
 * be somewhere else.
 *
 * The fixture is `1a97bb789f4361f6.jpg`, taken from the held-out set -- its
 * hash is in `ai/data/test_manifest.txt`, so the merge guarantees the model
 * never trained on it. Ground truth is its label file, converted to corners.
 */
@RunWith(AndroidJUnit4::class)
class LiteRtWasteDetectorTest {

    private lateinit var detector: LiteRtWasteDetector

    @Before
    fun loadModel() {
        // targetContext: the model is staged into the *app* assets by the
        // copyModelAssets task. The fixture below lives in the test APK.
        detector = LiteRtWasteDetector.fromAssets(
            InstrumentationRegistry.getInstrumentation().targetContext
        )
    }

    @After
    fun releaseModel() {
        detector.close()
    }

    /**
     * Construction runs [ModelCard.disagreements] against the interpreter, so
     * reaching [Before] at all means the shipped assets agree with each other.
     */
    @Test
    fun theShippedModelHonoursItsCard() {
        assertEquals("0.1.0", detector.modelVersion)
    }

    @Test
    fun detectsThePlasticBagInAHeldOutFrame() = runTest {
        val detections = detector.detect(fixture())

        assertTrue("no detections at all in the fixture frame", detections.isNotEmpty())

        val best = detections.maxByOrNull { it.confidence }!!
        assertEquals("plastic_bag", best.label)
        assertEquals(WasteCategory.PLASTIC, best.category)
        assertTrue("confidence was ${best.confidence}", best.confidence > 0.5f)

        // Measured at 0.91 against this frame; 0.7 leaves room for the
        // difference between Canvas and PIL resampling without leaving room
        // for a box in the wrong place.
        val overlap = intersectionOverUnion(best.boundingBox, GROUND_TRUTH)
        assertTrue(
            "box ${best.boundingBox} overlaps the ground truth by only $overlap",
            overlap > 0.7f,
        )
    }

    @Test
    fun everyBoxLiesInsideTheFrame() = runTest {
        for (detection in detector.detect(fixture())) {
            val box = detection.boundingBox
            assertTrue("$box escapes the frame", box.left >= 0f && box.top >= 0f)
            assertTrue("$box escapes the frame", box.right <= 1f && box.bottom <= 1f)
            assertTrue("$box is empty", box.right > box.left && box.bottom > box.top)
        }
    }

    /** The graph bakes in 0.25, so only stricter thresholds can bite. */
    @Test
    fun aStricterThresholdRemovesDetections() = runTest {
        val strict = LiteRtWasteDetector.fromAssets(
            InstrumentationRegistry.getInstrumentation().targetContext,
            confidenceThreshold = 0.999f,
        )
        try {
            assertEquals(emptyList<String>(), strict.detect(fixture()).map { it.label })
        } finally {
            strict.close()
        }
    }

    /** A frame the model has no opinion about must not crash the decoder. */
    @Test
    fun aBlankFrameDecodesToNothingSurprising() = runTest {
        val blank = Bitmap.createBitmap(1024, 768, Bitmap.Config.ARGB_8888)
        try {
            for (detection in detector.detect(blank)) {
                assertTrue(detection.confidence in 0f..1f)
                assertTrue(detection.category != WasteCategory.UNKNOWN)
            }
        } finally {
            blank.recycle()
        }
    }

    private fun fixture(): Bitmap =
        InstrumentationRegistry.getInstrumentation().context.assets.open(FIXTURE).use { stream ->
            checkNotNull(BitmapFactory.decodeStream(stream)) { "could not decode $FIXTURE" }
        }

    private fun intersectionOverUnion(a: NormalizedBox, b: NormalizedBox): Float {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        val intersection = maxOf(0f, right - left) * maxOf(0f, bottom - top)
        val union = (a.right - a.left) * (a.bottom - a.top) +
            (b.right - b.left) * (b.bottom - b.top) - intersection
        return if (union > 0f) intersection / union else 0f
    }

    private companion object {
        const val FIXTURE = "1a97bb789f4361f6.jpg"

        /**
         * `2 0.709062 0.541667 0.580625 0.915000` from the frame's held-out
         * label file, as centre/size, converted to corners.
         */
        val GROUND_TRUTH = NormalizedBox(
            left = 0.709062f - 0.580625f / 2f,
            top = 0.541667f - 0.915000f / 2f,
            right = 0.709062f + 0.580625f / 2f,
            bottom = 0.541667f + 0.915000f / 2f,
        )
    }
}
