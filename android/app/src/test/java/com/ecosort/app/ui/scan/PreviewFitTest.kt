package com.ecosort.app.ui.scan

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where the analysed frame sits inside the preview view.
 *
 * Every failure mode of this class is silent: the boxes still draw, still track
 * the object, and are wrong by a constant fraction of the view. That reads as a
 * model that localises badly rather than as a coordinate bug, which is why it
 * is worth pinning by arithmetic anyone can redo on paper.
 */
class PreviewFitTest {

    @Test
    fun aLandscapeFrameInATallViewIsLetterboxed() {
        // 4:3 frame, 1000x1000 view -> 1000x750 centred, 125px bars.
        val fit = PreviewFit.of(frameWidth = 640, frameHeight = 480, 1000f, 1000f)

        assertEquals(0f, fit.left, EPSILON)
        assertEquals(125f, fit.top, EPSILON)
        assertEquals(1000f, fit.width, EPSILON)
        assertEquals(750f, fit.height, EPSILON)
    }

    @Test
    fun aPortraitFrameInAWideViewIsPillarboxed() {
        // 3:4 frame, 1000x1000 view -> 750x1000 centred.
        val fit = PreviewFit.of(frameWidth = 480, frameHeight = 640, 1000f, 1000f)

        assertEquals(125f, fit.left, EPSILON)
        assertEquals(0f, fit.top, EPSILON)
        assertEquals(750f, fit.width, EPSILON)
        assertEquals(1000f, fit.height, EPSILON)
    }

    @Test
    fun aMatchingAspectRatioFillsTheView() {
        val fit = PreviewFit.of(frameWidth = 640, frameHeight = 480, 800f, 600f)

        assertEquals(0f, fit.left, EPSILON)
        assertEquals(0f, fit.top, EPSILON)
        assertEquals(800f, fit.width, EPSILON)
        assertEquals(600f, fit.height, EPSILON)
    }

    /** Fitting, never filling: the whole frame has to stay visible. */
    @Test
    fun theFrameNeverOverflowsTheView() {
        for (frame in listOf(640 to 480, 480 to 640, 1920 to 1080, 100 to 3000)) {
            val fit = PreviewFit.of(frame.first, frame.second, 1000f, 1000f)
            assertEquals("left+width for $frame", 1000f, fit.left * 2 + fit.width, TOLERANCE)
            assertEquals("top+height for $frame", 1000f, fit.top * 2 + fit.height, TOLERANCE)
            assertEquals("width for $frame", true, fit.width <= 1000f + TOLERANCE)
            assertEquals("height for $frame", true, fit.height <= 1000f + TOLERANCE)
        }
    }

    @Test
    fun aspectRatioSurvivesTheFit() {
        val fit = PreviewFit.of(frameWidth = 1920, frameHeight = 1080, 800f, 800f)

        assertEquals(1920f / 1080f, fit.width / fit.height, 1e-3f)
    }

    @Test
    fun fractionsMapOntoTheFittedRectangle() {
        val fit = PreviewFit.of(frameWidth = 640, frameHeight = 480, 1000f, 1000f)

        assertEquals(0f, fit.x(0f), EPSILON)
        assertEquals(1000f, fit.x(1f), EPSILON)
        assertEquals(500f, fit.x(0.5f), EPSILON)
        // The vertical axis is the one with bars, so it is the one that would
        // be wrong if the fit were ignored.
        assertEquals(125f, fit.y(0f), EPSILON)
        assertEquals(875f, fit.y(1f), EPSILON)
        assertEquals(500f, fit.y(0.5f), EPSILON)
    }

    /**
     * Before the first analysed frame, and on the simulateDetection path, there
     * is no frame geometry. Falling back to the whole view is right there: the
     * viewfinder *is* the frame, and there is nothing to letterbox.
     */
    @Test
    fun anUnknownFrameSizeFallsBackToTheWholeView() {
        val fit = PreviewFit.of(frameWidth = 0, frameHeight = 0, 800f, 600f)

        assertEquals(0f, fit.left, EPSILON)
        assertEquals(0f, fit.top, EPSILON)
        assertEquals(800f, fit.width, EPSILON)
        assertEquals(600f, fit.height, EPSILON)
    }

    @Test
    fun aViewWithNoAreaProducesNothingToDraw() {
        val fit = PreviewFit.of(frameWidth = 640, frameHeight = 480, 0f, 0f)

        assertEquals(0f, fit.width, EPSILON)
        assertEquals(0f, fit.height, EPSILON)
    }

    private companion object {
        const val EPSILON = 1e-4f
        const val TOLERANCE = 1e-2f
    }
}
