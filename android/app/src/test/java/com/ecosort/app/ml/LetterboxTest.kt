package com.ecosort.app.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fit is easy to get right and easy to get subtly wrong -- an inverse that
 * divides by the input side rather than by the scaled side is off by exactly
 * the padding, which looks like a model that is merely bad at boxes.
 */
class LetterboxTest {

    @Test
    fun landscapeFramePadsTopAndBottom() {
        val fit = Letterbox.fit(sourceWidth = 640, sourceHeight = 480, side = 320)
        assertEquals(0.5f, fit.scale, EPSILON)
        assertEquals(320f, fit.scaledWidth, EPSILON)
        assertEquals(240f, fit.scaledHeight, EPSILON)
        assertEquals(0f, fit.padLeft, EPSILON)
        assertEquals(40f, fit.padTop, EPSILON)
    }

    @Test
    fun portraitFramePadsLeftAndRight() {
        val fit = Letterbox.fit(sourceWidth = 480, sourceHeight = 640, side = 320)
        assertEquals(0.5f, fit.scale, EPSILON)
        assertEquals(240f, fit.scaledWidth, EPSILON)
        assertEquals(320f, fit.scaledHeight, EPSILON)
        assertEquals(40f, fit.padLeft, EPSILON)
        assertEquals(0f, fit.padTop, EPSILON)
    }

    @Test
    fun squareFrameNeedsNoPadding() {
        val fit = Letterbox.fit(sourceWidth = 500, sourceHeight = 500, side = 320)
        assertEquals(0f, fit.padLeft, EPSILON)
        assertEquals(0f, fit.padTop, EPSILON)
        assertEquals(320f, fit.scaledWidth, EPSILON)
        assertEquals(320f, fit.scaledHeight, EPSILON)
    }

    /** The whole reason for letterboxing rather than stretching. */
    @Test
    fun aspectRatioSurvivesTheFit() {
        val fit = Letterbox.fit(sourceWidth = 1920, sourceHeight = 1080, side = 320)
        assertEquals(1920f / 1080f, fit.scaledWidth / fit.scaledHeight, 1e-4f)
    }

    @Test
    fun paddingIsSplitEvenly() {
        val fit = Letterbox.fit(sourceWidth = 640, sourceHeight = 480, side = 320)
        assertEquals(fit.padTop, 320f - fit.padBottom, EPSILON)
        assertEquals(fit.padLeft, 320f - fit.padRight, EPSILON)
    }

    @Test
    fun theImageEdgesMapToZeroAndOne() {
        val fit = Letterbox.fit(sourceWidth = 640, sourceHeight = 480, side = 320)
        assertEquals(0f, fit.toSourceX(fit.padLeft), EPSILON)
        assertEquals(1f, fit.toSourceX(fit.padRight), EPSILON)
        assertEquals(0f, fit.toSourceY(fit.padTop), EPSILON)
        assertEquals(1f, fit.toSourceY(fit.padBottom), EPSILON)
    }

    @Test
    fun forwardAndInverseAgree() {
        val fit = Letterbox.fit(sourceWidth = 1280, sourceHeight = 720, side = 320)
        for (fraction in listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 1f)) {
            val modelX = fit.padLeft + fraction * fit.scaledWidth
            val modelY = fit.padTop + fraction * fit.scaledHeight
            assertEquals(fraction, fit.toSourceX(modelX), EPSILON)
            assertEquals(fraction, fit.toSourceY(modelY), EPSILON)
        }
    }

    /** A box running into the padding is normal, and reads as out of range. */
    @Test
    fun coordinatesInsideThePaddingFallOutsideZeroToOne() {
        val fit = Letterbox.fit(sourceWidth = 640, sourceHeight = 480, side = 320)
        assertTrue(fit.toSourceY(0f) < 0f)
        assertTrue(fit.toSourceY(320f) > 1f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aZeroSizedFrameIsRejected() {
        Letterbox.fit(sourceWidth = 0, sourceHeight = 480, side = 320)
    }

    private companion object {
        const val EPSILON = 1e-4f
    }
}
