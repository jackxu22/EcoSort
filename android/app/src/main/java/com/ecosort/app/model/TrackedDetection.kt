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

    /** The single-frame view of this track, for the code that predates tracking. */
    fun asDetection(): Detection = Detection(
        label = label,
        confidence = confidence,
        boundingBox = boundingBox,
    )
}
