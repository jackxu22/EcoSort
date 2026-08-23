package com.ecosort.app.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decoding against a 640x480 frame, which fits at scale 0.5 with 40px of grey
 * above and below. Every expected box below is worked back to the frame by
 * hand, so a change to the inverse has to disagree with arithmetic rather than
 * with a fixture the same code generated.
 */
class DetectionDecoderTest {

    private val labels = listOf(
        "plastic_bottle", "plastic_cup", "plastic_bag", "aluminum_can",
    )
    private val letterbox = Letterbox.fit(sourceWidth = 640, sourceHeight = 480, side = 320)
    private val decoder = DetectionDecoder(labels, confidenceThreshold = 0.25f)

    @Test
    fun decodesABoxBackIntoFrameCoordinates() {
        // Source pixels x 160..480, y 120..360 -- the middle half of the frame.
        val rows = arrayOf(floatArrayOf(80f, 100f, 240f, 220f, 0.9f, 3f))

        val detections = decoder.decode(rows, letterbox)

        assertEquals(1, detections.size)
        val detection = detections.single()
        assertEquals("aluminum_can", detection.label)
        assertEquals(0.9f, detection.confidence, EPSILON)
        assertEquals(0.25f, detection.boundingBox.left, EPSILON)
        assertEquals(0.25f, detection.boundingBox.top, EPSILON)
        assertEquals(0.75f, detection.boundingBox.right, EPSILON)
        assertEquals(0.75f, detection.boundingBox.bottom, EPSILON)
    }

    @Test
    fun dropsThePaddingRowsTheHeadAlwaysEmits() {
        val rows = Array(300) { FloatArray(6) }
        rows[0] = floatArrayOf(80f, 100f, 240f, 220f, 0.9f, 0f)

        assertEquals(1, decoder.decode(rows, letterbox).size)
    }

    @Test
    fun dropsRowsBelowTheThreshold() {
        val strict = DetectionDecoder(labels, confidenceThreshold = 0.5f)
        val rows = arrayOf(
            floatArrayOf(80f, 100f, 240f, 220f, 0.49f, 0f),
            floatArrayOf(80f, 100f, 240f, 220f, 0.51f, 1f),
        )

        assertEquals(listOf("plastic_cup"), strict.decode(rows, letterbox).map { it.label })
    }

    /** Padding rows are not guaranteed zeroed, and NaN fails the comparison. */
    @Test
    fun dropsRowsWithoutAUsableScore() {
        val rows = arrayOf(floatArrayOf(80f, 100f, 240f, 220f, Float.NaN, 0f))

        assertEquals(emptyList<String>(), decoder.decode(rows, letterbox).map { it.label })
    }

    /**
     * A class id past the end of labels.txt means the model and the labels have
     * drifted apart. Indexing anyway would crash on a camera frame.
     */
    @Test
    fun dropsRowsWhoseClassIdIsNotALabel() {
        val rows = arrayOf(
            floatArrayOf(80f, 100f, 240f, 220f, 0.9f, 4f),
            floatArrayOf(80f, 100f, 240f, 220f, 0.9f, -1f),
        )

        assertEquals(emptyList<String>(), decoder.decode(rows, letterbox).map { it.label })
    }

    @Test
    fun roundsAClassIdThatArrivesSlightlyOffAnInteger() {
        val rows = arrayOf(floatArrayOf(80f, 100f, 240f, 220f, 0.9f, 2.0000002f))

        assertEquals(listOf("plastic_bag"), decoder.decode(rows, letterbox).map { it.label })
    }

    @Test
    fun normalisesCornersThatArriveTheWrongWayRound() {
        val rows = arrayOf(floatArrayOf(240f, 220f, 80f, 100f, 0.9f, 0f))

        val box = decoder.decode(rows, letterbox).single().boundingBox
        assertEquals(0.25f, box.left, EPSILON)
        assertEquals(0.25f, box.top, EPSILON)
        assertEquals(0.75f, box.right, EPSILON)
        assertEquals(0.75f, box.bottom, EPSILON)
    }

    @Test
    fun clampsABoxThatOverhangsTheFrame() {
        // Model y 0..60 is 40px of padding followed by 20px of frame.
        val rows = arrayOf(floatArrayOf(-10f, 0f, 330f, 60f, 0.9f, 0f))

        val box = decoder.decode(rows, letterbox).single().boundingBox
        assertEquals(0f, box.left, EPSILON)
        assertEquals(0f, box.top, EPSILON)
        assertEquals(1f, box.right, EPSILON)
        assertTrue("expected a bottom inside the frame, was " + box.bottom, box.bottom < 0.1f)
    }

    /** Entirely inside the grey band, so it describes nothing in the frame. */
    @Test
    fun dropsABoxThatLiesWhollyInThePadding() {
        val rows = arrayOf(floatArrayOf(80f, 0f, 240f, 30f, 0.9f, 0f))

        assertEquals(emptyList<String>(), decoder.decode(rows, letterbox).map { it.label })
    }

    @Test
    fun keepsTheOrderTheModelProducedThemIn() {
        val rows = arrayOf(
            floatArrayOf(80f, 100f, 240f, 220f, 0.9f, 0f),
            floatArrayOf(80f, 100f, 240f, 220f, 0.7f, 1f),
            floatArrayOf(80f, 100f, 240f, 220f, 0.5f, 2f),
        )

        assertEquals(
            listOf("plastic_bottle", "plastic_cup", "plastic_bag"),
            decoder.decode(rows, letterbox).map { it.label },
        )
    }

    private companion object {
        const val EPSILON = 1e-4f
    }
}
