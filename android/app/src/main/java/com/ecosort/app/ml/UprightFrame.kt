package com.ecosort.app.ml

/**
 * Where an analysed camera frame's pixels have to move to end up upright.
 *
 * The sensor does not care which way the phone is held: a portrait frame
 * arrives as a landscape buffer plus a `rotationDegrees` telling you what to do
 * about it. [LiteRtWasteDetector] takes upright bitmaps and will not complain
 * about a sideways one -- it will just score badly, which reads as a weak model
 * rather than a bug. So the rotation is applied here, explicitly.
 *
 * CameraX can also do this itself via `setOutputImageRotationEnabled`, which we
 * deliberately do not rely on: its support varies by device and there is no way
 * to check that from a unit test. These numbers can be checked.
 *
 * [translateX] and [translateY] are what a rotate-about-the-origin leaves out.
 * Rotating a w*h frame about (0, 0) puts it in a negative quadrant; the
 * translation slides it back so its corners land exactly on the upright frame.
 */
data class UprightFrame(
    val width: Int,
    val height: Int,
    /** Normalized to 0, 90, 180 or 270. */
    val rotationDegrees: Int,
    val translateX: Float,
    val translateY: Float,
) {
    /** True when width and height swapped, i.e. a quarter turn either way. */
    val isQuarterTurned: Boolean get() = rotationDegrees == 90 || rotationDegrees == 270

    companion object {
        fun of(sourceWidth: Int, sourceHeight: Int, rotationDegrees: Int): UprightFrame {
            require(sourceWidth > 0 && sourceHeight > 0) {
                "frame is ${sourceWidth}x$sourceHeight"
            }
            val degrees = ((rotationDegrees % 360) + 360) % 360
            require(degrees % 90 == 0) {
                "rotation is $rotationDegrees; CameraX only reports quarter turns"
            }

            val quarterTurned = degrees == 90 || degrees == 270
            return UprightFrame(
                width = if (quarterTurned) sourceHeight else sourceWidth,
                height = if (quarterTurned) sourceWidth else sourceHeight,
                rotationDegrees = degrees,
                // Android rotates counter-clockwise in screen coordinates:
                // postRotate(90) maps (x, y) -> (-y, x). Each case below slides
                // the result out of its negative quadrant.
                translateX = when (degrees) {
                    90 -> sourceHeight.toFloat()
                    180 -> sourceWidth.toFloat()
                    else -> 0f
                },
                translateY = when (degrees) {
                    180 -> sourceHeight.toFloat()
                    270 -> sourceWidth.toFloat()
                    else -> 0f
                },
            )
        }
    }
}
