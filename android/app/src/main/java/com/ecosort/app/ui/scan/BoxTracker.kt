package com.ecosort.app.ui.scan

import com.ecosort.app.model.Detection
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.TrackedDetection
import kotlin.math.max
import kotlin.math.min

/**
 * Follows detections across frames, so the same object keeps the same id.
 *
 * The detector has no memory: every analysed frame is scored from scratch, and
 * two sightings of one bottle come back as two unrelated boxes. This closes
 * that gap by matching each new box against the boxes already being followed --
 * an object barely moves in the 60-odd milliseconds between analysed frames, so
 * a large overlap is strong evidence of "same thing again". [iou] is the
 * measure of that overlap.
 *
 * Three things it does, each of which is a separate acceptance criterion of
 * SCRUM-49 and each of which has a wrong-looking alternative:
 *
 * - **Stable ids.** Matching is greedy on overlap, taking the strongest pair
 *   first, and it does *not* require the label to agree. A bottle whose label
 *   flickers between `plastic_bottle` and `glass_bottle` is still one bottle;
 *   splitting it into two tracks on the flicker would hand SCRUM-100 two
 *   objects to log rather than one.
 * - **Smoothing.** A matched track moves a fraction of the way to the new box
 *   rather than snapping onto it, which is what removes the few-pixel tremble
 *   the detector produces on a still object. The first sighting is taken
 *   exactly as given; there is nothing to smooth against yet.
 * - **Coasting.** A track the detector missed is carried forward along its last
 *   velocity instead of vanishing, which fills in the frames inference skipped
 *   and the ones it simply lost. This replaces the wall-clock hold the
 *   ViewModel used to keep -- frames are the unit that matters here, because
 *   the gap being bridged is a *sampling* gap.
 *
 * A coasted box is deliberately **not** clamped back into the frame. An object
 * carried off the edge is an object that has left the viewfinder, and that is
 * exactly the signal SCRUM-100 needs to release its id and allow a re-scan;
 * clamping would pin it to the border forever.
 *
 * Not thread-safe, and does not need to be: detections arrive on one analyzer
 * thread and are handed to [ScanViewModel] in order.
 */
class BoxTracker(
    private val iouThreshold: Float = DEFAULT_IOU_THRESHOLD,
    private val maxMissedFrames: Int = DEFAULT_MAX_MISSED_FRAMES,
    private val smoothing: Float = DEFAULT_SMOOTHING,
) {

    init {
        require(iouThreshold > 0f && iouThreshold <= 1f) {
            "iouThreshold is $iouThreshold; 0 would match every box against " +
                "every other one, and above 1 nothing can ever match"
        }
        require(maxMissedFrames >= 0) {
            "maxMissedFrames is $maxMissedFrames; 0 means drop a track the " +
                "first frame it is missed, and there is no reading below that"
        }
        require(smoothing > 0f && smoothing <= 1f) {
            "smoothing is $smoothing; 1 follows the detector exactly and 0 " +
                "would leave a track frozen on its first sighting forever"
        }
    }

    private val tracks = mutableListOf<Track>()
    private var nextId = 1

    /**
     * Folds one analysed frame's detections into the tracks, and returns every
     * track still alive afterwards -- including the ones this frame missed,
     * which is what stops a steady object blinking between analysed frames.
     *
     * Output order follows the tracks rather than the detections, so boxes keep
     * their positions in the list while an object stays in view even though the
     * detector reorders its results frame to frame.
     */
    fun track(detections: List<Detection>): List<TrackedDetection> {
        // Every pair that overlaps enough to be worth considering, strongest
        // first. Greedy from there: the best pair wins, and both sides of it
        // are out of the running for anything else. Optimal assignment
        // (Hungarian) is the textbook answer, but it only differs from greedy
        // when one detection contests two tracks at similar overlap, which
        // needs two objects nearly on top of each other -- and at that point
        // either answer is a guess.
        val candidates = mutableListOf<Match>()
        tracks.forEachIndexed { trackIndex, track ->
            detections.forEachIndexed { detectionIndex, detection ->
                val score = iou(track.box, detection.boundingBox)
                if (score >= iouThreshold) {
                    candidates += Match(score, trackIndex, detectionIndex)
                }
            }
        }
        candidates.sortByDescending { it.score }

        val matchedTracks = HashSet<Int>()
        val matchedDetections = HashSet<Int>()
        for (candidate in candidates) {
            if (candidate.trackIndex in matchedTracks) continue
            if (candidate.detectionIndex in matchedDetections) continue
            matchedTracks += candidate.trackIndex
            matchedDetections += candidate.detectionIndex
            tracks[candidate.trackIndex].observe(detections[candidate.detectionIndex], smoothing)
        }

        tracks.forEachIndexed { index, track -> if (index !in matchedTracks) track.coast() }
        // Expired before the new tracks are appended, so a track created this
        // frame cannot be caught by the sweep meant for the old ones.
        tracks.removeAll { it.missedFrames > maxMissedFrames }

        // An unmatched detection is only a *new* object if it overlaps nothing
        // already being followed. Losing the assignment is not the same as
        // being new: a detection that overlapped a track but lost it to a
        // better-scoring one is the detector reporting the same object twice.
        //
        // Without this check those duplicates became tracks of their own, and
        // one bottle wore two or three boxes -- and, because each track has its
        // own id, SCRUM-100 wrote it to the database once per box. The model
        // ships with NMS fused at IoU 0.6, which is loose enough that boxes
        // overlapping at around a half survive it and arrive here in pairs.
        //
        // The cost is that two genuinely distinct objects overlapping by more
        // than [iouThreshold] are reported as one. That takes a lot of overlap,
        // and it fails quietly in the direction of under-counting rather than
        // inventing rows.
        detections.forEachIndexed { index, detection ->
            if (index in matchedDetections) return@forEachIndexed
            val overlapsSomethingTracked = tracks.any {
                iou(it.box, detection.boundingBox) >= iouThreshold
            }
            if (!overlapsSomethingTracked) tracks += Track(nextId++, detection)
        }

        return tracks.map { it.toTrackedDetection() }
    }

    /** Drops every track. For leaving the Scan screen; ids are not reused. */
    fun reset() {
        tracks.clear()
    }

    private class Match(val score: Float, val trackIndex: Int, val detectionIndex: Int)

    private class Track(private val id: Int, detection: Detection) {

        private var label = detection.label
        private var confidence = detection.confidence
        private var velocity = EdgeDelta.NONE

        /** The first sighting is taken as given; there is nothing to smooth against. */
        var box: NormalizedBox = detection.boundingBox
            private set

        var missedFrames = 0
            private set

        fun observe(detection: Detection, smoothing: Float) {
            val moved = box.movedTowards(detection.boundingBox, smoothing)
            // Measured from the smoothed positions rather than the raw ones, so
            // detector tremble does not become velocity a lost track then
            // coasts along.
            velocity = moved.minus(box)
            box = moved
            label = detection.label
            confidence = detection.confidence
            missedFrames = 0
        }

        fun coast() {
            missedFrames++
            box = box.plus(velocity)
        }

        fun toTrackedDetection() = TrackedDetection(
            trackId = id,
            label = label,
            confidence = confidence,
            boundingBox = box,
            missedFrames = missedFrames,
        )
    }

    companion object {
        /**
         * Minimum overlap for two boxes to be the same object.
         *
         * Low on purpose. Between two analysed frames a hand-held object can
         * move a good fraction of its own width, and a threshold tuned for a
         * still scene breaks a track every time the user moves -- which is a
         * worse failure than the one it prevents, because a broken track is a
         * duplicate database row once SCRUM-100 keys off these ids.
         */
        const val DEFAULT_IOU_THRESHOLD = 0.3f

        /** Frames a track survives unmatched before it is dropped. Per SCRUM-49. */
        const val DEFAULT_MAX_MISSED_FRAMES = 5

        /** Fraction of the way to each new observation a matched track travels. */
        const val DEFAULT_SMOOTHING = 0.5f
    }
}

/**
 * Intersection over Union: overlapping area divided by the area the two boxes
 * cover between them. 1 is identical boxes, 0 is no overlap at all.
 *
 * Scale-free by construction, which is the property that matters here -- an
 * object approaching the camera grows frame to frame, and a measure of raw
 * overlapping area would read that growth as a weaker match.
 */
internal fun iou(a: NormalizedBox, b: NormalizedBox): Float {
    val overlapWidth = min(a.right, b.right) - max(a.left, b.left)
    val overlapHeight = min(a.bottom, b.bottom) - max(a.top, b.top)
    if (overlapWidth <= 0f || overlapHeight <= 0f) return 0f

    val intersection = overlapWidth * overlapHeight
    val union = a.area() + b.area() - intersection
    // A degenerate box has no area to share, so nothing can overlap it.
    return if (union <= 0f) 0f else intersection / union
}

/** Per-edge movement between two frames; the velocity a lost track coasts along. */
private data class EdgeDelta(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    companion object {
        val NONE = EdgeDelta(0f, 0f, 0f, 0f)
    }
}

private fun NormalizedBox.area(): Float =
    max(0f, right - left) * max(0f, bottom - top)

private fun NormalizedBox.movedTowards(target: NormalizedBox, fraction: Float) = NormalizedBox(
    left = left + (target.left - left) * fraction,
    top = top + (target.top - top) * fraction,
    right = right + (target.right - right) * fraction,
    bottom = bottom + (target.bottom - bottom) * fraction,
)

private fun NormalizedBox.minus(previous: NormalizedBox) = EdgeDelta(
    left = left - previous.left,
    top = top - previous.top,
    right = right - previous.right,
    bottom = bottom - previous.bottom,
)

private fun NormalizedBox.plus(delta: EdgeDelta) = NormalizedBox(
    left = left + delta.left,
    top = top + delta.top,
    right = right + delta.right,
    bottom = bottom + delta.bottom,
)
