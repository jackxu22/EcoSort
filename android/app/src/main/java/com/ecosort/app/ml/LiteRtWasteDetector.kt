package com.ecosort.app.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import com.ecosort.app.model.Detection
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

/**
 * [WasteDetector] backed by the LiteRT model in `assets/ecosort/`, which
 * `app/build.gradle.kts` copies out of `models/<version>/` at build time.
 *
 * The contract is the model card's, not this class's: shapes, coordinate
 * space, normalization and the class list all come from `model_card.json`, and
 * [ModelCardParser] plus [ModelCard.disagreements] refuse the model rather than
 * adapt to it. Construction therefore either yields a detector that matches the
 * card, or throws with every reason it does not.
 *
 * Frames are expected upright: rotation belongs to the CameraX analyzer, and a
 * sideways bitmap will simply score badly here rather than fail.
 */
class LiteRtWasteDetector private constructor(
    private val interpreter: Interpreter,
    private val card: ModelCard,
    private val decoder: DetectionDecoder,
    private val dispatcher: CoroutineDispatcher,
    override val minConfidence: Float,
) : WasteDetector {

    override val modelVersion: String = card.version

    private val side = card.inputSide

    /** One interpreter and one set of buffers, so frames run one at a time. */
    private val mutex = Mutex()

    // All reused. detect() runs per analysed frame; allocating a 1.2 MB input
    // buffer and a 320x320 bitmap each time is a garbage-collection problem,
    // and on a live preview it shows up as dropped frames.
    private val square = createBitmap(side, side)
    private val canvas = Canvas(square)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()
    private val pixels = IntArray(side * side)
    private val input: ByteBuffer = ByteBuffer
        .allocateDirect(side * side * CHANNELS * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
    private val output = Array(1) { Array(card.maxDetections) { FloatArray(ModelCard.ROW_WIDTH) } }

    override suspend fun detect(image: Bitmap): List<Detection> = withContext(dispatcher) {
        val letterbox = Letterbox.fit(image.width, image.height, side)
        mutex.withLock {
            writeInput(image, letterbox)
            interpreter.run(input, output)
            decoder.decode(output[0], letterbox)
        }
    }

    override fun close() {
        interpreter.close()
        square.recycle()
    }

    /** Letterboxes [image] into [square], then writes it to [input] as NHWC RGB/255. */
    private fun writeInput(image: Bitmap, letterbox: Letterbox) {
        canvas.drawColor(PAD_COLOR)
        destination.set(
            letterbox.padLeft,
            letterbox.padTop,
            letterbox.padRight,
            letterbox.padBottom,
        )
        canvas.drawBitmap(image, null, destination, paint)
        square.getPixels(pixels, 0, side, 0, 0, side, side)

        input.rewind()
        for (pixel in pixels) {
            // RGB, matching the PIL-based probe in 10_export_litert.py. Android
            // packs pixels as ARGB, so the channels come out of the int in this
            // order; swapping two of them costs accuracy without ever raising.
            input.putFloat(((pixel shr 16) and 0xFF) / 255f)
            input.putFloat(((pixel shr 8) and 0xFF) / 255f)
            input.putFloat((pixel and 0xFF) / 255f)
        }
        input.rewind()
    }

    companion object {
        /** Where build.gradle.kts stages `models/<version>/`. */
        const val ASSET_DIR = "ecosort"
        const val WEIGHTS_FILE = "ecosort.tflite"
        const val LABELS_FILE = "labels.txt"
        const val CARD_FILE = "model_card.json"

        private const val CHANNELS = 3
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private val PAD_COLOR =
            Color.rgb(Letterbox.PAD_GREY, Letterbox.PAD_GREY, Letterbox.PAD_GREY)

        /** Threads for the CPU delegate; more than four buys nothing at 320x320. */
        private const val MAX_THREADS = 4

        /**
         * Loads the model, the labels and the card out of assets, then checks
         * the three against each other and against the interpreter.
         *
         * @param confidenceThreshold overrides the card's `conf_threshold`.
         *   The graph already applies the card's value, so only a stricter one
         *   has any effect.
         * @throws IllegalStateException when the assets do not honour the
         *   models/ contract. Fatal to this detector by design: a model whose
         *   card cannot be trusted still returns boxes, just wrong ones.
         */
        fun fromAssets(
            context: Context,
            assetDir: String = ASSET_DIR,
            confidenceThreshold: Float? = null,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): LiteRtWasteDetector {
            val assets = context.applicationContext.assets

            val card = ModelCardParser.parse(
                assets.open("$assetDir/$CARD_FILE")
                    .use { it.readBytes().toString(Charsets.UTF_8) }
                    .removePrefix(BYTE_ORDER_MARK)
            )
            val labels = assets.open("$assetDir/$LABELS_FILE").use { stream ->
                stream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }
            }

            val interpreter = Interpreter(
                mapModel(context, "$assetDir/$WEIGHTS_FILE"),
                Interpreter.Options().setNumThreads(
                    Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS)
                ),
            )

            val problems = try {
                inspect(interpreter, card, labels)
            } catch (error: Throwable) {
                interpreter.close()
                throw error
            }
            if (problems.isNotEmpty()) {
                interpreter.close()
                error(
                    "assets/$assetDir does not honour the models/ handoff contract:\n" +
                        problems.joinToString("\n") { "  - $it" }
                )
            }

            val decoderThreshold = confidenceThreshold ?: card.output.confThreshold
            return LiteRtWasteDetector(
                interpreter = interpreter,
                card = card,
                decoder = DetectionDecoder(
                    labels = labels,
                    confidenceThreshold = decoderThreshold,
                ),
                dispatcher = dispatcher,
                // The graph drops everything under the card's value and the
                // decoder everything under its own, so the stricter one wins.
                minConfidence = maxOf(card.output.confThreshold, decoderThreshold),
            )
        }

        private fun inspect(
            interpreter: Interpreter,
            card: ModelCard,
            labels: List<String>,
        ): List<String> {
            if (interpreter.inputTensorCount != 1 || interpreter.outputTensorCount != 1) {
                // The shape checks below index tensor 0. Describing one tensor
                // out of several would read like the model was understood.
                return listOf(
                    "the .tflite has ${interpreter.inputTensorCount} input(s) and " +
                        "${interpreter.outputTensorCount} output(s); expected one of each"
                )
            }
            val inputTensor = interpreter.getInputTensor(0)
            val outputTensor = interpreter.getOutputTensor(0)
            return buildList {
                addAll(card.disagreements(labels, inputTensor.shape(), outputTensor.shape()))
                if (inputTensor.dataType() != DataType.FLOAT32) {
                    add("the .tflite takes ${inputTensor.dataType()} input, not FLOAT32")
                }
                if (outputTensor.dataType() != DataType.FLOAT32) {
                    add("the .tflite emits ${outputTensor.dataType()} output, not FLOAT32")
                }
            }
        }

        /**
         * Maps the weights straight out of the APK, which requires the asset to
         * be stored uncompressed -- see `noCompress` in app/build.gradle.kts.
         */
        private fun mapModel(context: Context, path: String): MappedByteBuffer =
            context.applicationContext.assets.openFd(path).use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { stream ->
                    stream.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        descriptor.startOffset,
                        descriptor.declaredLength,
                    )
                }
            }
    }
}
