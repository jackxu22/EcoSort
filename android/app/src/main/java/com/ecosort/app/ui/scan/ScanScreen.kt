package com.ecosort.app.ui.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.model.Detection
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.markerColor
import kotlin.math.roundToInt

import androidx.compose.runtime.LaunchedEffect
import com.ecosort.app.ui.common.CameraPermissionFallback
import com.ecosort.app.ui.common.CameraPermissionStatus
import com.ecosort.app.ui.common.rememberCameraPermissionState

@Composable
fun ScanScreen(
    modifier: Modifier = Modifier,
    viewModel: ScanViewModel = viewModel(factory = ScanViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val permissionState = rememberCameraPermissionState()

    // Ask once per cold launch, not on every recomposition — LaunchedEffect(Unit) runs a single
    // time and re-runs only if ScanScreen itself leaves and re-enters composition.
    LaunchedEffect(Unit) {
        if (permissionState.status == CameraPermissionStatus.UNKNOWN) {
            permissionState.request()
        }
    }

    // Bail out before building any camera-dependent UI — the placeholder Viewfinder below is
    // harmless without permission today, but the real CameraX preview (WBS 2.2.1) is not.
    if (permissionState.status != CameraPermissionStatus.GRANTED) {
        CameraPermissionFallback(
            status = permissionState.status,
            onRequestPermission = permissionState.request,
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Viewfinder(modifier = Modifier.fillMaxSize())
            AssistChip(
                onClick = {},
                label = { Text(stringResource(R.string.scan_saved_count, uiState.savedCount)) },
                leadingIcon = {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
            )
        }

        uiState.detections.forEach { detection ->
            DetectionCard(
                detection = detection,
                autoSaved = detection.confidence >= ScanViewModel.CONFIDENCE_THRESHOLD,
                onSave = { viewModel.saveDetection(detection) },
            )
        }

        uiState.lastSaved?.let { record ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(
                        R.string.scan_last_saved,
                        stringResource(record.category.displayNameRes()),
                        (record.confidence * 100).roundToInt(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Button(
            onClick = viewModel::simulateDetection,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.scan_simulate))
        }
    }
}

/** Placeholder for the CameraX preview + overlay; the dashed frame marks the spot. */
@Composable
private fun Viewfinder(modifier: Modifier = Modifier) {
    val frameColor = MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .drawBehind {
                // Inset by half the stroke so the clip doesn't shave the outer half.
                val stroke = 2.dp.toPx()
                drawRoundRect(
                    color = frameColor,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(
                        width = stroke,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(24f, 18f)),
                    ),
                    cornerRadius = CornerRadius(28.dp.toPx() - stroke / 2),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PhotoCamera,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.scan_placeholder_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.scan_camera_placeholder),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DetectionCard(
    detection: Detection,
    autoSaved: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CategoryDisc(category = detection.category, size = 44.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(detection.category.displayNameRes()),
                    style = MaterialTheme.typography.titleMedium,
                )
                LinearProgressIndicator(
                    progress = { detection.confidence },
                    color = detection.category.markerColor(),
                    trackColor = detection.category.markerColor().copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        R.string.confidence_percent,
                        (detection.confidence * 100).roundToInt(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (autoSaved) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.scan_auto_saved),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                FilledTonalButton(onClick = onSave) {
                    Text(stringResource(R.string.scan_save))
                }
            }
        }
    }
}
