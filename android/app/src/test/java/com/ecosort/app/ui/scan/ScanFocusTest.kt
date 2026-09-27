package com.ecosort.app.ui.scan

import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.TrackedDetection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanFocusTest {

    private fun track(id: Int, side: Float, confidence: Float = 0.9f) = TrackedDetection(
        trackId = id,
        label = "plastic_bottle",
        confidence = confidence,
        boundingBox = NormalizedBox(0f, 0f, side, side),
    )

    @Test
    fun nothingInViewMeansNothingToTalkAbout() {
        assertNull(focusOf(emptyList(), chosenTrackId = null))
    }

    /** The item held up to the camera is the biggest box, not the surest one. */
    @Test
    fun withoutAChoiceTheLargestBoxIsTheSubject() {
        val nearButUnsure = track(id = 1, side = 0.6f, confidence = 0.5f)
        val farAndSure = track(id = 2, side = 0.2f, confidence = 0.99f)

        assertEquals(1, focusOf(listOf(farAndSure, nearButUnsure), chosenTrackId = null)?.trackId)
    }

    @Test
    fun aTappedBoxWinsWhileItIsStillInView() {
        val big = track(id = 1, side = 0.6f)
        val small = track(id = 2, side = 0.2f)

        assertEquals(2, focusOf(listOf(big, small), chosenTrackId = 2)?.trackId)
    }

    /** A choice does not outlive its object: once it leaves, the rule takes over again. */
    @Test
    fun aTappedBoxThatLeftFallsBackToTheLargest() {
        val big = track(id = 1, side = 0.6f)
        val small = track(id = 2, side = 0.2f)

        assertEquals(1, focusOf(listOf(big, small), chosenTrackId = 7)?.trackId)
    }
}
