package com.ecosort.app.ml

import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rotation is applied by an `android.graphics.Matrix`, which cannot run in
 * a JVM test. So [cornersLandOnTheUprightFrame] rebuilds the transform from
 * first principles instead and checks the numbers this class hands that matrix.
 * An off-by-one-quarter-turn here is not a crash; it is a model quietly scoring
 * badly on sideways frames.
 */
class UprightFrameTest {

    @Test
    fun anUprightFrameIsLeftAlone() {
        val frame = UprightFrame.of(640, 480, 0)

        assertEquals(640, frame.width)
        assertEquals(480, frame.height)
        assertEquals(0f, frame.translateX, EPSILON)
        assertEquals(0f, frame.translateY, EPSILON)
        assertFalse(frame.isQuarterTurned)
    }

    @Test
    fun aQuarterTurnSwapsTheSides() {
        for (degrees in listOf(90, 270)) {
            val frame = UprightFrame.of(640, 480, degrees)
            assertEquals("at $degrees", 480, frame.width)
            assertEquals("at $degrees", 640, frame.height)
            assertTrue("at $degrees", frame.isQuarterTurned)
        }
    }

    @Test
    fun aHalfTurnKeepsTheSides() {
        val frame = UprightFrame.of(640, 480, 180)

        assertEquals(640, frame.width)
        assertEquals(480, frame.height)
        assertFalse(frame.isQuarterTurned)
    }

    /** The property that actually matters: nothing lands outside the frame. */
    @Test
    fun cornersLandOnTheUprightFrame() {
        val sourceWidth = 640
        val sourceHeight = 480
        for (degrees in listOf(0, 90, 180, 270)) {
            val frame = UprightFrame.of(sourceWidth, sourceHeight, degrees)
            val corners = listOf(
                0f to 0f,
                sourceWidth.toFloat() to 0f,
                sourceWidth.toFloat() to sourceHeight.toFloat(),
                0f to sourceHeight.toFloat(),
            ).map { (x, y) -> transform(frame, x, y) }

            val left = corners.minOf { it.first }
            val right = corners.maxOf { it.first }
            val top = corners.minOf { it.second }
            val bottom = corners.maxOf { it.second }

            assertEquals("left at $degrees", 0f, left, TOLERANCE)
            assertEquals("top at $degrees", 0f, top, TOLERANCE)
            assertEquals("right at $degrees", frame.width.toFloat(), right, TOLERANCE)
            assertEquals("bottom at $degrees", frame.height.toFloat(), bottom, TOLERANCE)
        }
    }

    /** A quarter turn has to move the corners, not merely relabel the sides. */
    @Test
    fun aQuarterTurnActuallyMovesPixels() {
        val frame = UprightFrame.of(640, 480, 90)

        // The source's top-left ends up at the upright frame's top-right.
        val (x, y) = transform(frame, 0f, 0f)
        assertEquals(frame.width.toFloat(), x, TOLERANCE)
        assertEquals(0f, y, TOLERANCE)
    }

    @Test
    fun rotationIsNormalisedIntoZeroToThreeSixty() {
        assertEquals(90, UprightFrame.of(640, 480, 450).rotationDegrees)
        assertEquals(270, UprightFrame.of(640, 480, -90).rotationDegrees)
        assertEquals(0, UprightFrame.of(640, 480, 720).rotationDegrees)
    }

    @Test(expected = IllegalArgumentException::class)
    fun anArbitraryAngleIsRejected() {
        UprightFrame.of(640, 480, 45)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aZeroSizedFrameIsRejected() {
        UprightFrame.of(0, 480, 90)
    }

    /**
     * Rotate about the origin, then translate -- the same order the production
     * path uses via `postRotate` then `postTranslate`. Android maps
     * (x, y) -> (x*cos - y*sin, x*sin + y*cos).
     */
    private fun transform(frame: UprightFrame, x: Float, y: Float): Pair<Float, Float> {
        val radians = Math.toRadians(frame.rotationDegrees.toDouble())
        // Snapped: cos(90 degrees) is 6.1e-17 in floating point, not 0, and the
        // resulting drift makes the corner assertions read as near-misses.
        val cosine = cos(radians).roundToInt().toFloat()
        val sine = sin(radians).roundToInt().toFloat()
        return (x * cosine - y * sine + frame.translateX) to
            (x * sine + y * cosine + frame.translateY)
    }

    private companion object {
        const val EPSILON = 1e-4f
        const val TOLERANCE = 1e-3f
    }
}
