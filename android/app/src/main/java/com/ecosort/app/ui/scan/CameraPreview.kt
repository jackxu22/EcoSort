package com.ecosort.app.ui.scan

import android.content.Context
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.LaunchedEffect

/**
 * Live preview with detection running over the analysed frames.
 *
 * Two decisions here keep the overlay honest, and both look like the wrong
 * choice at a glance:
 *
 * - **`FIT_CENTER`, not `FILL_CENTER`.** Filling crops the frame to the view,
 *   so the preview would show less than was analysed and every box would be
 *   drawn against a different field of view than it was measured in. Fitting
 *   letterboxes instead: the user sees exactly what the model sees, which for a
 *   detection demo is a feature rather than a compromise.
 * - **One [ResolutionSelector] shared by both use cases.** Left to itself
 *   CameraX may hand the preview 16:9 and the analyzer 4:3, and then the two
 *   disagree about what "the frame" is. Nothing raises; boxes just sit slightly
 *   off their objects.
 *
 * See [PreviewFit] for the other half of that contract.
 */
@Composable
fun CameraPreview(
    detector: WasteDetector,
    onDetections: (List<Detection>, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    onPreviewFps: (Int) -> Unit = {},
    /**
     * Incremented by the caller to ask for a still of what is on screen
     * (SCRUM-102). A counter rather than a boolean so two requests in a row
     * are two captures; a flag would need resetting and could be missed.
     */
    snapshotRequest: Int = 0,
    /**
     * Called with the preview's own pixels, or null if the camera has not
     * produced a frame yet. View-sized, so [PreviewFit] maps detection boxes
     * onto it exactly as it does onto the live preview.
     */
    onSnapshot: (ImageBitmap?) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    val cameraProvider by produceState<ProcessCameraProvider?>(null, context) {
        value = try {
            context.awaitCameraProvider()
        } catch (error: Throwable) {
            Log.e(TAG, "camera provider unavailable", error)
            null
        }
    }

    DisposableEffect(cameraProvider, lifecycleOwner, detector) {
        val provider = cameraProvider
        val executor = Executors.newSingleThreadExecutor()
        var analyzer: WasteImageAnalyzer? = null
        var analysis: ImageAnalysis? = null

        if (provider != null) {
            val resolution = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resolution)
                .build()
                .apply { setSurfaceProvider(previewView.surfaceProvider) }

            val imageAnalysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolution)
                // Drop while busy: a frame from half a second ago describes a
                // scene the user has already moved on from.
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                // RGBA rather than YUV so ImageProxy.toBitmap() does the
                // stride handling instead of us.
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()

            val frameAnalyzer = WasteImageAnalyzer(detector, scope, onDetections, onPreviewFps)
            imageAnalysis.setAnalyzer(executor, frameAnalyzer)
            analyzer = frameAnalyzer
            analysis = imageAnalysis

            try {
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalysis,
                )
            } catch (error: Throwable) {
                // No camera, or another process holds it. The permission gate
                // has already passed by this point, so this is not the user's
                // doing and the screen stays usable without a preview.
                Log.e(TAG, "could not bind the camera use cases", error)
            }
        }

        onDispose {
            analysis?.clearAnalyzer()
            provider?.unbindAll()
            analyzer?.release()
            executor.shutdown()
        }
    }

    // Skips the first composition: `snapshotRequest` starts at 0 and a
    // LaunchedEffect runs on its initial key, which would fire a capture
    // nobody asked for the moment the screen appears.
    LaunchedEffect(snapshotRequest) {
        if (snapshotRequest > 0) onSnapshot(previewView.bitmap?.asImageBitmap())
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}

private const val TAG = "EcoSort"

/** [ProcessCameraProvider.getInstance] is a future; this is the suspending view of it. */
private suspend fun Context.awaitCameraProvider(): ProcessCameraProvider =
    suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                try {
                    continuation.resume(future.get())
                } catch (error: Throwable) {
                    continuation.resumeWithException(error)
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }
