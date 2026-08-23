package com.ecosort.app.ui.scan

import kotlin.math.min

/**
 * The rectangle an analysed frame occupies inside the preview view.
 *
 * Detections come back as fractions of the frame, and the overlay has to draw
 * them as pixels on screen. That conversion is only sound if the preview shows
 * *exactly* the frame that was analysed -- so the preview runs `FIT_CENTER`
 * (whole frame, letterboxed) rather than `FILL_CENTER` (cropped to fill), and
 * both use cases are pinned to the same aspect ratio in [CameraPreview].
 *
 * Get that wrong and nothing raises: every box is off by a constant fraction,
 * which looks like a model that is slightly bad at localisation.
 */
data class PreviewFit(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    /** A fraction across the frame, as an x in view pixels. */
    fun x(fraction: Float): Float = left + fraction * width

    /** A fraction down the frame, as a y in view pixels. */
    fun y(fraction: Float): Float = top + fraction * height

    companion object {
        /**
         * Where a [frameWidth] x [frameHeight] frame lands in a view, scaled to
         * fit and centred.
         *
         * Returns the whole view when the frame size is not known yet -- which
         * is the state before the first analysed frame arrives, and also the
         * state on the `simulateDetection` path, where the "frame" genuinely is
         * the viewfinder and there is nothing to letterbox.
         */
        fun of(
            frameWidth: Int,
            frameHeight: Int,
            viewWidth: Float,
            viewHeight: Float,
        ): PreviewFit {
            if (viewWidth <= 0f || viewHeight <= 0f) return PreviewFit(0f, 0f, 0f, 0f)
            if (frameWidth <= 0 || frameHeight <= 0) {
                return PreviewFit(0f, 0f, viewWidth, viewHeight)
            }
            val scale = min(viewWidth / frameWidth, viewHeight / frameHeight)
            val width = frameWidth * scale
            val height = frameHeight * scale
            return PreviewFit(
                left = (viewWidth - width) / 2f,
                top = (viewHeight - height) / 2f,
                width = width,
                height = height,
            )
        }
    }
}
