package com.ecosort.app.model

/**
 * One object followed across frames, as produced by a `BoxTracker`.
 *
 * A [Detection] describes one frame and nothing else: the detector is run from
 * scratch on every frame it sees and has no memory of the last one, so two
 * detections of the same bottle are, to it, two unrelated facts. [trackId] is
 * what the tracker adds -- the same physical object keeps the same id for as
 * long as it stays in view, which is what lets anything downstream reason about
 * *objects* rather than about sightings. De-duplicated logging (SCRUM-100) is
 * the first caller that needs that distinction; without it the only way to stop
 * a bottle being written to the database fifteen times a second is a wall-clock
 * cooldown, which cannot tell one bottle from two.
 *
 * [boundingBox] is the **smoothed** box, not the raw one the detector returned.
 * That is deliberate and it is the box to draw: the raw box jitters by a few
 * pixels on a perfectly still object, and the smoothed one is also what carries
 * a track through the frames where the detector missed it.
 */
data class TrackedDetection(
    val trackId: Int,
    val label: String,
    val confidence: Float,
    val boundingBox: NormalizedBox,
    /**
     * Consecutive analysed frames this track has gone unmatched. Zero means the
     * detector saw it in this frame; anything above means the box is carried
     * forward from an earlier sighting.
     */
    val missedFrames: Int = 0,
    /**
     * Whether this object has already been written to the database.
     *
     * Stamped by `ScanViewModel`, never by the tracker -- the tracker knows
     * where things are, not what has been done about them. It is on this type
     * rather than beside it so the overlay can draw the "Logged" state off the
     * same list it draws the boxes from, with nothing to keep in step.
     */
    val isLogged: Boolean = false,
) {
    val category: WasteCategory
        get() = WasteCategory.fromLabel(label)

    /**
     * True when this frame's box is extrapolated rather than observed.
     *
     * Held boxes are a drawing decision. Nothing may be persisted from one --
     * writing a record for a frame the detector found nothing in would be
     * inventing data.
     */
    val isHeld: Boolean
        get() = missedFrames > 0

    /**
     * True once the box sits entirely outside the analysed frame.
     *
     * Only a coasted box can get here: the detector cannot see past the frame
     * edge, so this is the tracker having carried a moving object off it. That
     * is the "viewfinder exit" SCRUM-100 keys off -- the object has left, and
     * whatever was remembered about it can be forgotten.
     */
    val hasLeftFrame: Boolean
        get() = boundingBox.right <= 0f || boundingBox.left >= 1f ||
            boundingBox.bottom <= 0f || boundingBox.top >= 1f

    /** The single-frame view of this track, for the code that predates tracking. */
    fun asDetection(): Detection = Detection(
        label = label,
        confidence = confidence,
        boundingBox = boundingBox,
    )
}
