package com.ecosort.app.ui.scan

import com.ecosort.app.model.Detection
import com.ecosort.app.model.NormalizedBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tracker is the only thing in the app that claims two frames show the
 * *same* object, and everything downstream takes that claim at face value:
 * SCRUM-100 will refuse to log a second row because of it. So the cases that
 * matter are the two ways it can lie -- calling two objects one, and calling
 * one object two -- rather than the happy path.
 */
class BoxTrackerTest {

    private fun box(left: Float, top: Float, right: Float, bottom: Float) =
        NormalizedBox(left, top, right, bottom)

    private fun detection(
        label: String = "plastic_bottle",
        confidence: Float = 0.9f,
        box: NormalizedBox,
    ) = Detection(label = label, confidence = confidence, boundingBox = box)

    // --- IoU itself ------------------------------------------------------

    @Test
    fun identicalBoxesOverlapCompletely() {
        assertEquals(1f, iou(box(0f, 0f, 1f, 1f), box(0f, 0f, 1f, 1f)), 1e-5f)
    }

    @Test
    fun boxesThatDoNotTouchDoNotOverlap() {
        assertEquals(0f, iou(box(0f, 0f, 0.2f, 0.2f), box(0.8f, 0.8f, 1f, 1f)), 1e-5f)
    }

    /** Boxes sharing exactly an edge overlap over zero area, not a sliver. */
    @Test
    fun boxesSharingOnlyAnEdgeDoNotOverlap() {
        assertEquals(0f, iou(box(0f, 0f, 0.5f, 1f), box(0.5f, 0f, 1f, 1f)), 1e-5f)
    }

    @Test
    fun partialOverlapIsIntersectionOverUnion() {
        // Two unit-area boxes sharing half their width: 0.5 shared, 1.5 covered.
        assertEquals(1f / 3f, iou(box(0f, 0f, 1f, 1f), box(0.5f, 0f, 1.5f, 1f)), 1e-5f)
    }

    /**
     * A zero-area box has nothing to share. Returning 0 rather than dividing by
     * a zero union is the whole reason this case is written down.
     */
    @Test
    fun aDegenerateBoxOverlapsNothing() {
        assertEquals(0f, iou(box(0.5f, 0.5f, 0.5f, 0.5f), box(0f, 0f, 1f, 1f)), 1e-5f)
    }

    /** Scale-free: an object twice the size at the same centre is not a perfect match. */
    @Test
    fun overlapIsScaleFree() {
        val small = box(0.25f, 0.25f, 0.75f, 0.75f)
        val large = box(0f, 0f, 1f, 1f)

        // 0.25 shared out of 1.0 covered.
        assertEquals(0.25f, iou(small, large), 1e-5f)
    }

    // --- identity across frames -----------------------------------------

    @Test
    fun theFirstSightingOpensATrack() {
        val tracker = BoxTracker()

        val tracked = tracker.track(listOf(detection(box = box(0.2f, 0.2f, 0.6f, 0.6f))))

        assertEquals(1, tracked.size)
        assertEquals("plastic_bottle", tracked.single().label)
        assertEquals(0, tracked.single().missedFrames)
    }

    /** The point of the whole class: one object, one id, however many frames. */
    @Test
    fun anObjectThatBarelyMovesKeepsItsId() {
        val tracker = BoxTracker()

        val first = tracker.track(listOf(detection(box = box(0.2f, 0.2f, 0.6f, 0.6f))))
        val second = tracker.track(listOf(detection(box = box(0.22f, 0.21f, 0.62f, 0.61f))))
        val third = tracker.track(listOf(detection(box = box(0.24f, 0.22f, 0.64f, 0.62f))))

        assertEquals(first.single().trackId, second.single().trackId)
        assertEquals(first.single().trackId, third.single().trackId)
    }

    /**
     * Held ten seconds at fifteen frames a second, a bottle must still be one
     * object. This is the acceptance criterion SCRUM-100 keys off.
     */
    @Test
    fun aStationaryObjectIsOneTrackAcrossAHundredAndFiftyFrames() {
        val tracker = BoxTracker()
        val steady = box(0.3f, 0.3f, 0.7f, 0.7f)

        val ids = (1..150).map { tracker.track(listOf(detection(box = steady))).single().trackId }

        assertEquals(1, ids.distinct().size)
    }

    @Test
    fun anObjectSomewhereElseGetsItsOwnId() {
        val tracker = BoxTracker()

        val first = tracker.track(listOf(detection(box = box(0.05f, 0.05f, 0.35f, 0.35f))))
        val second = tracker.track(listOf(detection(box = box(0.6f, 0.6f, 0.9f, 0.9f))))

        // The original track is still alive and coasting, so both are reported.
        assertEquals(2, second.size)
        assertNotEquals(first.single().trackId, second.last().trackId)
        assertEquals(0, second.last().missedFrames)
    }

    /**
     * A label that flickers between two classes is the model changing its mind
     * about one object, not the object being replaced. Splitting the track on
     * the flicker would hand SCRUM-100 two objects to log.
     */
    @Test
    fun aTrackSurvivesItsLabelChanging() {
        val tracker = BoxTracker()
        val steady = box(0.3f, 0.3f, 0.7f, 0.7f)

        val first = tracker.track(listOf(detection("plastic_bottle", box = steady)))
        val second = tracker.track(listOf(detection("glass_bottle", box = steady)))

        assertEquals(first.single().trackId, second.single().trackId)
        assertEquals("glass_bottle", second.single().label)
    }

    // --- several objects at once ----------------------------------------

    @Test
    fun twoObjectsAreTrackedIndependently() {
        val tracker = BoxTracker()
        val left = box(0.05f, 0.05f, 0.35f, 0.35f)
        val right = box(0.6f, 0.6f, 0.9f, 0.9f)

        val first = tracker.track(
            listOf(detection("plastic_bottle", box = left), detection("aluminum_can", box = right)),
        )
        val second = tracker.track(
            listOf(
                detection("plastic_bottle", box = box(0.07f, 0.05f, 0.37f, 0.35f)),
                detection("aluminum_can", box = box(0.62f, 0.6f, 0.92f, 0.9f)),
            ),
        )

        assertEquals(2, first.size)
        assertEquals(first.map { it.trackId }, second.map { it.trackId })
        assertEquals(listOf("plastic_bottle", "aluminum_can"), second.map { it.label })
    }

    /**
     * The detector reorders its results frame to frame. Ids have to follow the
     * boxes, not the positions in the list.
     */
    @Test
    fun idsFollowTheObjectsRatherThanTheDetectionOrder() {
        val tracker = BoxTracker()
        val left = box(0.05f, 0.05f, 0.35f, 0.35f)
        val right = box(0.6f, 0.6f, 0.9f, 0.9f)

        val first = tracker.track(
            listOf(detection("plastic_bottle", box = left), detection("aluminum_can", box = right)),
        )
        // Same two objects, reported the other way round.
        val second = tracker.track(
            listOf(detection("aluminum_can", box = right), detection("plastic_bottle", box = left)),
        )

        val firstById = first.associate { it.trackId to it.label }
        val secondById = second.associate { it.trackId to it.label }
        assertEquals(firstById, secondById)
    }

    // --- duplicate detections of one object ------------------------------

    /**
     * The detector reports one bottle twice in the same frame, its two boxes
     * overlapping heavily. The exported model fuses NMS at IoU 0.6, which is
     * loose enough to let a pair like this through, and on a device it showed
     * up as one object wearing two boxes -- and two database rows, because each
     * track carries its own id.
     *
     * The second detection lost the assignment to the first; that is not the
     * same as being a new object.
     */
    @Test
    fun twoOverlappingDetectionsOfOneObjectMakeOneTrack() {
        val tracker = BoxTracker()

        val tracked = tracker.track(
            listOf(
                detection(box = box(0.30f, 0.30f, 0.70f, 0.70f)),
                detection(confidence = 0.4f, box = box(0.34f, 0.32f, 0.74f, 0.72f)),
            ),
        )

        assertEquals(1, tracked.size)
    }

    /** Three boxes on one bottle is still one bottle. */
    @Test
    fun threeOverlappingDetectionsStillMakeOneTrack() {
        val tracker = BoxTracker()

        val tracked = tracker.track(
            listOf(
                detection(box = box(0.30f, 0.30f, 0.70f, 0.70f)),
                detection(box = box(0.33f, 0.31f, 0.73f, 0.71f)),
                detection(box = box(0.28f, 0.33f, 0.68f, 0.73f)),
            ),
        )

        assertEquals(1, tracked.size)
    }

    /**
     * The rule must not swallow real objects. Two bottles side by side overlap
     * nothing, so both are tracked -- this is the case SCRUM-100 exists to keep
     * working, and the duplicate-suppression above sits one threshold away
     * from breaking it.
     */
    @Test
    fun twoSeparateObjectsAreStillTrackedSeparately() {
        val tracker = BoxTracker()

        val tracked = tracker.track(
            listOf(
                detection(box = box(0.05f, 0.05f, 0.35f, 0.35f)),
                detection(box = box(0.60f, 0.60f, 0.90f, 0.90f)),
            ),
        )

        assertEquals(2, tracked.size)
    }

    /**
     * A duplicate must not resurrect a track that is coasting either: the
     * coasted box is still "something tracked", so a second report of the same
     * object does not get promoted to a track of its own behind it.
     */
    @Test
    fun aDuplicateDoesNotSpawnATrackBesideACoastingOne() {
        val tracker = BoxTracker()
        val spot = box(0.30f, 0.30f, 0.70f, 0.70f)

        val first = tracker.track(listOf(detection(box = spot)))
        tracker.track(emptyList())
        val back = tracker.track(
            listOf(detection(box = spot), detection(box = box(0.33f, 0.32f, 0.73f, 0.72f))),
        )

        assertEquals(1, back.size)
        assertEquals(first.single().trackId, back.single().trackId)
    }

    /** One object leaving must not disturb the id of the one that stayed. */
    @Test
    fun losingOneObjectLeavesTheOtherUntouched() {
        val tracker = BoxTracker()
        val stays = box(0.05f, 0.05f, 0.35f, 0.35f)
        val leaves = box(0.6f, 0.6f, 0.9f, 0.9f)

        val first = tracker.track(
            listOf(detection("plastic_bottle", box = stays), detection("aluminum_can", box = leaves)),
        )
        val stayingId = first.first().trackId
        repeat(6) { tracker.track(listOf(detection("plastic_bottle", box = stays))) }
        val latest = tracker.track(listOf(detection("plastic_bottle", box = stays)))

        assertEquals(1, latest.size)
        assertEquals(stayingId, latest.single().trackId)
    }

    // --- centroid dedup (SCRUM-104: paper/book/stationery duplicates) ----

    /**
     * A tight box and a loose box on one flat object -- a sheet of paper, a
     * book -- can share a centre almost exactly while disagreeing enough on
     * extent that their IoU (0.25 here) falls under the matching threshold
     * (0.3). Before centroid dedup this was reported as two objects; it is
     * one.
     */
    @Test
    fun twoDifferentlySizedBoxesOnOneFlatObjectMakeOneTrack() {
        val tracker = BoxTracker()

        val tracked = tracker.track(
            listOf(
                detection(label = "paper_sheet", box = box(0.4f, 0.4f, 0.6f, 0.6f)),
                detection(label = "paper_sheet", confidence = 0.4f, box = box(0.3f, 0.3f, 0.7f, 0.7f)),
            ),
        )

        assertEquals(1, tracked.size)
    }

    /**
     * Position alone is weak evidence -- two unrelated objects can happen to
     * be centred on the same spot (one behind the other, say). Centroid dedup
     * only ever fires alongside a label match, so a mismatched pair with the
     * same low-IoU geometry as the test above stays two tracks.
     */
    @Test
    fun centroidDedupNeverMergesDifferentLabels() {
        val tracker = BoxTracker()

        val tracked = tracker.track(
            listOf(
                detection(label = "paper_sheet", box = box(0.4f, 0.4f, 0.6f, 0.6f)),
                detection(label = "cardboard_box", box = box(0.3f, 0.3f, 0.7f, 0.7f)),
            ),
        )

        assertEquals(2, tracked.size)
    }

    /**
     * Same label, same rough size, but nowhere near each other: two genuinely
     * separate objects must not be folded into one just because they share a
     * label. This is the failure mode the label restriction alone does not
     * prevent -- distance is what does.
     */
    @Test
    fun centroidDedupDoesNotMergeSeparateObjectsOfTheSameLabel() {
        val tracker = BoxTracker()

        val tracked = tracker.track(
            listOf(
                detection(label = "paper_sheet", box = box(0.05f, 0.05f, 0.35f, 0.35f)),
                detection(label = "paper_sheet", box = box(0.60f, 0.60f, 0.90f, 0.90f)),
            ),
        )

        assertEquals(2, tracked.size)
    }

    /**
     * The frame-to-frame version of the same problem: a book's candidate box
     * changes extent between two analysed frames (tight, then loose) without
     * moving. The IoU against the track's stored box drops below threshold, so
     * without centroid dedup this reads as "lost the old track, found a new
     * object" instead of one book that changed apparent shape.
     */
    @Test
    fun aFlatObjectChangingShapeAcrossFramesKeepsItsId() {
        val tracker = BoxTracker()

        val first = tracker.track(
            listOf(detection(label = "paper_sheet", box = box(0.4f, 0.4f, 0.6f, 0.6f))),
        )
        val second = tracker.track(
            listOf(detection(label = "paper_sheet", box = box(0.3f, 0.3f, 0.7f, 0.7f))),
        )

        assertEquals(1, second.size)
        assertEquals(first.single().trackId, second.single().trackId)
    }

    /** The parameter actually gates the behaviour -- `null` restores the pre-SCRUM-104 reading. */
    @Test
    fun centroidDedupCanBeDisabled() {
        val tracker = BoxTracker(centroidDistanceThreshold = null)

        val tracked = tracker.track(
            listOf(
                detection(label = "paper_sheet", box = box(0.4f, 0.4f, 0.6f, 0.6f)),
                detection(label = "paper_sheet", confidence = 0.4f, box = box(0.3f, 0.3f, 0.7f, 0.7f)),
            ),
        )

        assertEquals(2, tracked.size)
    }

    // --- smoothing and coasting -----------------------------------------

    /**
     * A matched track travels part of the way to the new box. Snapping onto it
     * is what makes a still object's outline tremble.
     */
    @Test
    fun aMatchedTrackMovesPartOfTheWayToTheNewBox() {
        val tracker = BoxTracker(smoothing = 0.5f)

        tracker.track(listOf(detection(box = box(0f, 0f, 0.4f, 0.4f))))
        val second = tracker.track(listOf(detection(box = box(0.2f, 0f, 0.6f, 0.4f))))

        // Halfway between 0.0 and 0.2, not sitting on the observation.
        assertEquals(0.1f, second.single().boundingBox.left, 1e-5f)
        assertEquals(0.5f, second.single().boundingBox.right, 1e-5f)
    }

    /** Nothing to smooth against on the first frame, so it is taken as given. */
    @Test
    fun theFirstSightingIsNotSmoothed() {
        val tracker = BoxTracker(smoothing = 0.5f)

        val tracked = tracker.track(listOf(detection(box = box(0.2f, 0.3f, 0.6f, 0.7f))))

        assertEquals(box(0.2f, 0.3f, 0.6f, 0.7f), tracked.single().boundingBox)
    }

    /** A frame the detector missed holds the box rather than dropping it. */
    @Test
    fun aMissedFrameKeepsTheBoxOnScreen() {
        val tracker = BoxTracker()

        val first = tracker.track(listOf(detection(box = box(0.3f, 0.3f, 0.7f, 0.7f))))
        val second = tracker.track(emptyList())

        assertEquals(1, second.size)
        assertEquals(first.single().trackId, second.single().trackId)
        assertEquals(1, second.single().missedFrames)
        assertTrue(second.single().isHeld)
    }

    /**
     * A lost track keeps moving the way it was moving. Freezing it in place
     * leaves the box behind an object that is still crossing the frame.
     */
    @Test
    fun aLostTrackCoastsAlongItsLastVelocity() {
        val tracker = BoxTracker(smoothing = 0.5f)

        tracker.track(listOf(detection(box = box(0f, 0f, 0.4f, 0.4f))))
        // Smoothed to left = 0.1, so the velocity carried forward is +0.1.
        tracker.track(listOf(detection(box = box(0.2f, 0f, 0.6f, 0.4f))))
        val coasted = tracker.track(emptyList())

        assertEquals(0.2f, coasted.single().boundingBox.left, 1e-5f)
        assertEquals(0.6f, coasted.single().boundingBox.right, 1e-5f)
    }

    /** A coasted box keeps reporting what was last actually seen. */
    @Test
    fun aCoastedTrackKeepsItsLastLabelAndConfidence() {
        val tracker = BoxTracker()

        tracker.track(listOf(detection("aluminum_can", confidence = 0.77f, box = box(0.3f, 0.3f, 0.7f, 0.7f))))
        val coasted = tracker.track(emptyList())

        assertEquals("aluminum_can", coasted.single().label)
        assertEquals(0.77f, coasted.single().confidence, 1e-5f)
    }

    /** An object carried off the edge is not clamped back in; SCRUM-100 reads that. */
    @Test
    fun aCoastedTrackIsAllowedToLeaveTheFrame() {
        val tracker = BoxTracker(smoothing = 1f)

        tracker.track(listOf(detection(box = box(0.5f, 0.4f, 0.8f, 0.7f))))
        // Moving right at 0.1 a frame, which is what the coast carries forward.
        tracker.track(listOf(detection(box = box(0.6f, 0.4f, 0.9f, 0.7f))))
        tracker.track(emptyList())
        val coasted = tracker.track(emptyList())

        assertTrue(
            "expected the box to coast past the right edge, was ${coasted.single().boundingBox}",
            coasted.single().boundingBox.right > 1f,
        )
    }

    // --- lifecycle -------------------------------------------------------

    @Test
    fun aTrackSurvivesExactlyTheAllowedNumberOfMissedFrames() {
        val tracker = BoxTracker(maxMissedFrames = 5)

        tracker.track(listOf(detection(box = box(0.3f, 0.3f, 0.7f, 0.7f))))
        val whileMissed = (1..5).map { tracker.track(emptyList()) }

        assertEquals(listOf(1, 2, 3, 4, 5), whileMissed.map { it.single().missedFrames })
    }

    @Test
    fun aTrackExpiresOnceItHasBeenMissedTooLong() {
        val tracker = BoxTracker(maxMissedFrames = 5)

        tracker.track(listOf(detection(box = box(0.3f, 0.3f, 0.7f, 0.7f))))
        repeat(5) { tracker.track(emptyList()) }

        assertEquals(emptyList<Int>(), tracker.track(emptyList()).map { it.trackId })
    }

    /**
     * Leaving the viewfinder and coming back is a new object as far as the
     * tracker is concerned, which is what lets SCRUM-100 allow a re-scan of the
     * same bottle instead of suppressing it forever.
     */
    @Test
    fun anObjectThatLeavesAndReturnsGetsAFreshId() {
        val tracker = BoxTracker(maxMissedFrames = 5)
        val spot = box(0.3f, 0.3f, 0.7f, 0.7f)

        val before = tracker.track(listOf(detection(box = spot)))
        repeat(6) { tracker.track(emptyList()) }
        val after = tracker.track(listOf(detection(box = spot)))

        assertNotEquals(before.single().trackId, after.single().trackId)
        assertEquals(0, after.single().missedFrames)
    }

    @Test
    fun resetDropsEveryTrack() {
        val tracker = BoxTracker()
        val spot = box(0.3f, 0.3f, 0.7f, 0.7f)

        val before = tracker.track(listOf(detection(box = spot)))
        tracker.reset()
        val after = tracker.track(listOf(detection(box = spot)))

        assertNotEquals(before.single().trackId, after.single().trackId)
    }

    // --- configuration ---------------------------------------------------

    @Test(expected = IllegalArgumentException::class)
    fun anOverlapThresholdOfZeroIsRejected() {
        BoxTracker(iouThreshold = 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun anUnreachableOverlapThresholdIsRejected() {
        BoxTracker(iouThreshold = 1.5f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNegativeMissedFrameBudgetIsRejected() {
        BoxTracker(maxMissedFrames = -1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aZeroCentroidDistanceThresholdIsRejected() {
        BoxTracker(centroidDistanceThreshold = 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun smoothingThatNeverMovesIsRejected() {
        BoxTracker(smoothing = 0f)
    }
}
