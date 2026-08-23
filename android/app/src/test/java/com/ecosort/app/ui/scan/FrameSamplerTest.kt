package com.ecosort.app.ui.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Every second frame" has exactly one interesting question -- whether the
 * first frame counts -- and getting it wrong costs a frame of latency on every
 * single scan without ever looking broken.
 */
class FrameSamplerTest {

    @Test
    fun theFirstFrameIsAnalysed() {
        assertTrue(FrameSampler(everyNthFrame = 2).shouldAnalyse())
    }

    @Test
    fun everySecondFrameIsAnalysed() {
        val sampler = FrameSampler(everyNthFrame = 2)

        assertEquals(
            listOf(true, false, true, false, true, false),
            List(6) { sampler.shouldAnalyse() },
        )
    }

    @Test
    fun everyThirdFrameIsAnalysed() {
        val sampler = FrameSampler(everyNthFrame = 3)

        assertEquals(
            listOf(true, false, false, true, false, false, true),
            List(7) { sampler.shouldAnalyse() },
        )
    }

    @Test
    fun oneMeansEveryFrame() {
        val sampler = FrameSampler(everyNthFrame = 1)

        assertEquals(List(5) { true }, List(5) { sampler.shouldAnalyse() })
    }

    @Test
    fun theAdvertisedRateIsTheRateDelivered() {
        val sampler = FrameSampler(everyNthFrame = 2)

        val analysed = (0 until 1000).count { sampler.shouldAnalyse() }

        assertEquals(500, analysed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun samplingNoFramesAtAllIsRejected() {
        FrameSampler(everyNthFrame = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNegativeRateIsRejected() {
        FrameSampler(everyNthFrame = -1)
    }
}
