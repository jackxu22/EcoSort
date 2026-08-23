package com.ecosort.app.ml

import kotlin.math.min

/**
 * How a camera frame is fitted into the model's square input, and how to undo
 * that for the boxes that come back.
 *
 * The frame is scaled to fit -- never stretched -- and centred on a grey field.
 * That is what ultralytics does when it trains and when it validates, so it is
 * the only preprocessing this model has ever seen; feeding it a 4:3 frame
 * squashed into a square asks it to recognise objects at proportions that were
 * not in its training distribution, and costs accuracy in a way no test here
 * would catch.
 *
 * Note that `ai/scripts/09_export_litert.py` deliberately does *not* letterbox:
 * its probe calls `Image.resize((imgsz, imgsz))`. That probe only has to decide
 * whether the output rows hold pixels or normalized coordinates, and a squashed
 * frame answers that just as well. It is not a reference preprocessor, and
 * matching it here would be the wrong kind of consistency.
 */
data class Letterbox(
    /** Frame pixels per model pixel. */
    val scale: Float,
    val padLeft: Float,
    val padTop: Float,
    val scaledWidth: Float,
    val scaledHeight: Float,
) {
    val padRight: Float get() = padLeft + scaledWidth
    val padBottom: Float get() = padTop + scaledHeight

    /**
     * Model-space x, in pixels of the square input, back to a fraction of the
     * original frame's width. Values outside [0, 1] mean the box ran into the
     * padding, which is normal for an object touching the frame edge.
     */
    fun toSourceX(modelX: Float): Float = (modelX - padLeft) / scaledWidth

    /** The vertical counterpart of [toSourceX]. */
    fun toSourceY(modelY: Float): Float = (modelY - padTop) / scaledHeight

    companion object {
        /**
         * The grey ultralytics pads with. Anything else -- black especially --
         * is a high-contrast border the model was never trained to ignore.
         */
        const val PAD_GREY: Int = 114

        fun fit(sourceWidth: Int, sourceHeight: Int, side: Int): Letterbox {
            require(sourceWidth > 0 && sourceHeight > 0) {
                "frame is ${sourceWidth}x$sourceHeight"
            }
            require(side > 0) { "model input side is $side" }
            val scale = min(side.toFloat() / sourceWidth, side.toFloat() / sourceHeight)
            val scaledWidth = sourceWidth * scale
            val scaledHeight = sourceHeight * scale
            return Letterbox(
                scale = scale,
                padLeft = (side - scaledWidth) / 2f,
                padTop = (side - scaledHeight) / 2f,
                scaledWidth = scaledWidth,
                scaledHeight = scaledHeight,
            )
        }
    }
}
