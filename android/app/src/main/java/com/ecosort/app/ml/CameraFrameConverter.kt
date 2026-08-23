package com.ecosort.app.ml

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.camera.core.ImageProxy
import androidx.core.graphics.createBitmap

/**
 * Turns an analysed CameraX frame into the upright bitmap [WasteDetector] wants.
 *
 * `ImageProxy.toBitmap()` does the format work -- it handles RGBA row stride,
 * which is the part that is easy to get subtly wrong -- and deliberately does
 * *not* apply `imageInfo.rotationDegrees`; it dispatches on pixel format alone.
 * So the rotation is ours to apply, and applying it twice would be just as
 * wrong as not applying it at all.
 *
 * Not thread-safe, and the bitmap it returns is reused: it stays valid only
 * until the next [toUpright]. [WasteImageAnalyzer] is what guarantees that,
 * by not converting another frame until detection has finished with this one.
 */
class CameraFrameConverter {

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val source = Rect()
    private val destination = RectF()

    private var upright: Bitmap? = null
    private var canvas: Canvas? = null

    fun toUpright(image: ImageProxy): Bitmap {
        val frame = UprightFrame.of(image.width, image.height, image.imageInfo.rotationDegrees)
        val target = target(frame)

        // One allocation per frame, which toBitmap() imposes. Everything after
        // this point draws into the reused target.
        val raw = image.toBitmap()

        matrix.reset()
        matrix.postRotate(frame.rotationDegrees.toFloat())
        matrix.postTranslate(frame.translateX, frame.translateY)

        source.set(0, 0, image.width, image.height)
        destination.set(0f, 0f, image.width.toFloat(), image.height.toFloat())

        val canvas = checkNotNull(canvas)
        // setMatrix rather than concat: the canvas is reused across frames and
        // a leftover transform would compound.
        canvas.setMatrix(matrix)
        canvas.drawBitmap(raw, source, destination, paint)
        return target
    }

    /** Releases the reused bitmap. Safe to call more than once. */
    fun release() {
        upright?.recycle()
        upright = null
        canvas = null
    }

    private fun target(frame: UprightFrame): Bitmap {
        val existing = upright
        if (existing != null && !existing.isRecycled &&
            existing.width == frame.width && existing.height == frame.height
        ) {
            return existing
        }
        existing?.recycle()
        val created = createBitmap(frame.width, frame.height)
        upright = created
        canvas = Canvas(created)
        return created
    }
}
