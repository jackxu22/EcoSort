package com.ecosort.app.ui.scan

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.R
import com.ecosort.app.model.GamificationTier
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.TrackedDetection
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.markerColor
import kotlin.math.roundToInt

import androidx.compose.runtime.LaunchedEffect
import com.ecosort.app.ui.common.CameraPermissionFallback
import com.ecosort.app.ui.common.CameraPermissionStatus
import com.ecosort.app.ui.common.rememberCameraPermissionState
import com.ecosort.app.ui.theme.Spacing
import com.ecosort.app.ui.theme.Elevation
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap

@Composable
fun ScanScreen(
    modifier: Modifier = Modifier,
    viewModel: ScanViewModel = viewModel(factory = ScanViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Same route the ViewModel's Factory takes to the container; the detector
    // is application-scoped, so the analyzer and the ViewModel share one.
    val context = LocalContext.current
    val detector = remember(context) {
        (context.applicationContext as EcoSortApplication).container.wasteDetector
    }

    val permissionState = rememberCameraPermissionState()

    // The tier just reached, or null while nothing is being celebrated. Held in
    // the composition rather than in the ViewModel so dismissing the dialog is a
    // local state change and cannot re-enter the event channel.
    var celebratedTier by remember { mutableStateOf<GamificationTier?>(null) }

    // Collected before the permission gate below: an event that arrives while
    // the fallback is showing still has to be waiting when the user grants
    // access, and a collector placed after an early `return` would never start.
    LaunchedEffect(Unit) {
        viewModel.levelUpEvents.collect { tier -> celebratedTier = tier }
    }

    // Rewards currently animating (WBS 2.5.4). Held here rather than in the
    // ViewModel because when an animation has finished is a fact about the
    // composition, not about the scan -- and each is removed by its own
    // sequence number so two rewards running at once cannot cancel each other.
    // Bumped by the Freeze button; CameraPreview answers with the pixels
    // currently on screen (SCRUM-102).
    var snapshotRequest by remember { mutableIntStateOf(0) }


    var awards by remember { mutableStateOf(emptyList<SequencedAward>()) }
    var nextAwardSequence by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        viewModel.scanAwards.collect { award ->
            awards = awards + SequencedAward(nextAwardSequence++, award)
        }
    }

    // Ask once per cold launch, not on every recomposition — LaunchedEffect(Unit) runs a single
    // time and re-runs only if ScanScreen itself leaves and re-enters composition.
    LaunchedEffect(Unit) {
        if (permissionState.status == CameraPermissionStatus.UNKNOWN) {
            permissionState.request()
        }
    }

    // The correct-guess payoff for Learn Mode (WBS 2.4.3): fires once per
    // reveal that turns out correct. Keyed on the reveal itself (not just
    // "correct == true") so dismissing and getting a fresh correct reveal
    // later re-fires it rather than being seen as the same key.
    LaunchedEffect(uiState.learnSnapshot?.reveal) {
        if (uiState.learnSnapshot?.reveal?.correct == true) {
            playLearnCorrectFeedback(context)
        }
    }

    celebratedTier?.let { tier ->
        LevelUpDialog(tier = tier, onDismiss = { celebratedTier = null })
    }

    // Bail out before building any camera-dependent UI. CameraPreview binds the
    // camera the moment it enters composition, and binding without permission
    // fails at the far end of CameraX rather than anywhere useful.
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
            .padding(Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        // Mounted once, outside the mode branch below (SCRUM-54): CameraPreview
        // binds CameraX and the LiteRT detector in a DisposableEffect keyed on
        // the detector instance, not on the mode, so switching Quick<->Learn no
        // longer tears the camera down and rebuilds it. What changes per mode is
        // only how the overlay draws what the camera already found --
        // concealLabel hides the category in Learn Mode, where the guess is the
        // point.
        // The viewfinder still takes `weight(1f)`, but what is below it no
        // longer grows (SCRUM-104).
        //
        // The bug was never the weight itself: it was that every detection
        // card, undo row and "saved" line pushed up from underneath, so
        // finding something shrank the camera and putting the item away grew
        // it back, letterboxing by a different amount each time. Giving the
        // results area a fixed height freezes the only term that was moving,
        // so the leftover the camera receives is the same on every frame.
        //
        // Pinning the *camera* to its aspect ratio was tried first and is the
        // wrong end of the problem: at 3:4 it wants around 500dp of the 674dp
        // a phone actually offers, which left roughly 30dp for the results and
        // made the detection cards effectively invisible. Better to let the
        // preview letterbox a fixed amount than to have nowhere to show what
        // it found.
        //
        // Deliberately *not* the ticket's suggested `FILL_CENTER`. Filling
        // crops the frame to the view, so the preview would show less than was
        // analysed and every box would be drawn against a different field of
        // view than it was measured in -- see the note in [CameraPreview] and
        // [PreviewFit].
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            CameraPreview(
                detector = detector,
                onDetections = viewModel::onDetections,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(MaterialTheme.shapes.extraLarge),
                onPreviewFps = viewModel::onPreviewFps,
                snapshotRequest = snapshotRequest,
                onSnapshot = viewModel::freezeScene,
            )
            // While a Learn Mode scene is frozen, the still covers the live
            // preview (SCRUM-102). The camera keeps running underneath --
            // stopping and rebinding it is what SCRUM-54 removed -- but what
            // the user sees, and what the boxes are drawn against, is the one
            // scene the questions are about.
            val snapshot = uiState.learnSnapshot
            val still = snapshot?.image
            if (still != null) {
                Image(
                    bitmap = still,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(MaterialTheme.shapes.extraLarge),
                )
            }
            DetectionOverlay(
                detections = snapshot?.targets ?: uiState.detections,
                frameWidth = snapshot?.frameWidth ?: uiState.frameWidth,
                frameHeight = snapshot?.frameHeight ?: uiState.frameHeight,
                concealLabel = uiState.mode == ScanMode.LEARN,
                emphasisedTrackId = snapshot?.current?.trackId,
                modifier = Modifier.fillMaxSize(),
            )
            // Above the boxes so the points are never drawn under one, below
            // the status chips so a reward cannot obscure the instruments.
            ScanAwardOverlay(
                awards = awards,
                frameWidth = uiState.frameWidth,
                frameHeight = uiState.frameHeight,
                onAwardFinished = { sequence ->
                    awards = awards.filterNot { it.sequence == sequence }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (uiState.frameWidth == 0) {
                Viewfinder(modifier = Modifier.fillMaxSize())
            }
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
                    .padding(Spacing.md),
            )
            // Along the bottom rather than the top. These three pills used to
            // share the top band with the saved-items chip, which worked while
            // there were two of them; SCRUM-49 added the preview rate and they
            // began overlapping it, leaving "N in view" unreadable. They are
            // also instruments rather than content, so the bottom edge is
            // where they belong once the two compete for room.
            ScanStatusRow(
                previewFps = uiState.previewFps,
                inferenceFps = uiState.inferenceFps,
                detectionCount = uiState.detectionCount,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(Spacing.md),
            )
        }

        // A fixed height, scrolling inside it. This is the change that stops
        // the squeezing: five detections are five cards inside a container
        // that is exactly as tall as it was with none, so the camera above
        // never has to give anything up. SCRUM-100 made five objects five
        // rows, and until now that was what made the squeezing worst.
        //
        // Tall enough for one card plus a glimpse of the next, so it is
        // visibly scrollable rather than looking truncated.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(DETECTION_AREA_HEIGHT)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
        when (uiState.mode) {
            ScanMode.QUICK -> {
                uiState.detections.forEach { tracked ->
                    DetectionCard(
                        detection = tracked,
                        onSave = { viewModel.saveDetection(tracked) },
                    )
                }

                // Oldest first, each with its own 5-second window
                // (ScanViewModel.expirePendingUndoAfterWindow) -- several
                // detections logged in quick succession get independent rows
                // and independent timers rather than sharing one.
                uiState.pendingUndos.forEach { record ->
                    UndoRow(
                        record = record,
                        onUndo = { viewModel.undoSave(record) },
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
            }
            ScanMode.LEARN -> {
                LearnModeContent(
                    snapshot = uiState.learnSnapshot,
                    canFreeze = uiState.canFreezeScene,
                    onFreeze = { snapshotRequest++ },
                    onGuess = viewModel::submitLearnGuess,
                    onDismissReveal = viewModel::dismissLearnReveal,
                    onExit = viewModel::exitSnapshot,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        }

        // Outside the scrolling area: the mode switch and the dev button are
        // controls, not results, and they have to stay reachable however many
        // cards are stacked above them.
        ScanModeSwitcher(
            mode = uiState.mode,
            onModeChange = viewModel::setMode,
        )

        // Useful as a dev/QA tool in either mode now -- Learn Mode's
        // guess-before-reveal loop is otherwise only exercisable by pointing
        // a real camera at a real object.
        Button(
            onClick = viewModel::simulateDetection,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.scan_simulate))
        }
    }
}

/**
 * Both frame rates and how many boxes are on screen, over the preview.
 *
 * These are instruments, not decoration. Between them they separate three
 * failures that look identical from the viewfinder: the camera itself running
 * slow (CAM below 30), the model failing to keep up with it (AI below 15), and
 * the detector finding things the overlay fails to draw (count above 0, no
 * boxes). The two rates are the whole of NFR2, and SCRUM-49 deliberately
 * decouples them -- reading either alone cannot tell a slow model apart from a
 * slow camera, which is the entire reason both are here rather than one.
 *
 * All three readouts are monospaced with a floor on their width, so a value
 * crossing 9 to 10 does not shift what sits beside it.
 */
@Composable
private fun ScanStatusRow(
    previewFps: Int,
    inferenceFps: Int,
    detectionCount: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusPill(text = stringResource(R.string.scan_preview_fps, previewFps), minWidth = 62.dp)
        StatusPill(text = stringResource(R.string.scan_inference_fps, inferenceFps), minWidth = 62.dp)
        StatusPill(text = stringResource(R.string.scan_detection_count, detectionCount), minWidth = 62.dp)
    }
}

@Composable
private fun StatusPill(
    text: String,
    minWidth: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            // A scrim rather than a theme colour: this sits on live camera
            // output, which can be any brightness.
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = Spacing.xs)
            .widthIn(min = minWidth),
    )
}

/**
 * Quick versus Learn -- the control [ModeRouter] acts on (SCRUM-54/61).
 *
 * Each segment carries its own icon in addition to M3's built-in
 * selected/unselected styling, so the two modes read apart at a glance and
 * not only once a user notices which segment is highlighted -- SCRUM-61's
 * "unambiguous visual cues". [ScanRecord.correctness][com.ecosort.app.model.ScanRecord.correctness]
 * is where the outcome this gates (SCRUM-58/59) gets recorded.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanModeSwitcher(
    mode: ScanMode,
    onModeChange: (ScanMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        ScanMode.entries.forEachIndexed { index, entry ->
            SegmentedButton(
                selected = mode == entry,
                onClick = { onModeChange(entry) },
                shape = SegmentedButtonDefaults.itemShape(index, ScanMode.entries.size),
                icon = {
                    Icon(
                        imageVector = when (entry) {
                            ScanMode.QUICK -> Icons.Filled.PhotoCamera
                            ScanMode.LEARN -> Icons.AutoMirrored.Filled.MenuBook
                        },
                        contentDescription = null,
                        modifier = Modifier.size(SegmentedButtonDefaults.IconSize),
                    )
                },
            ) {
                Text(
                    stringResource(
                        when (entry) {
                            ScanMode.QUICK -> R.string.scan_mode_quick
                            ScanMode.LEARN -> R.string.scan_mode_learn
                        }
                    )
                )
            }
        }
    }
}

/**
 * Shown until the first analysed frame arrives, and for as long as none does.
 * Also reused by Learn Mode's mock viewfinder (SCRUM-93) with its own text,
 * since Learn Mode never analyses a frame at all in this pass.
 */
@Composable
internal fun Viewfinder(
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.scan_placeholder_title),
    subtitle: String = stringResource(R.string.scan_camera_placeholder),
) {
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
            modifier = Modifier.padding(Spacing.xl),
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

/**
 * One row per object in view. The right-hand side reads the object's actual
 * logged state rather than guessing it from the confidence: a low-confidence
 * object the user saved by hand is logged, and a high-confidence one the
 * de-duplication declined is not. Guessing showed "Auto-saved" for both.
 */
@Composable
private fun DetectionCard(
    detection: TrackedDetection,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(Elevation.level2),
    ) {
        Row(
            modifier = Modifier.padding(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            CategoryDisc(category = detection.category, size = 44.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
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
            if (detection.isLogged) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.scan_logged),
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

/**
 * One row per record still inside its undo window (WBS 2.4.2). Tapping Undo
 * removes the row immediately -- the ViewModel treats a stale tap (the window
 * already closed) as a no-op, so there is no error state to show here.
 */
@Composable
private fun UndoRow(
    record: ScanRecord,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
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
                    R.string.scan_undo_row_label,
                    stringResource(record.category.displayNameRes()),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onUndo) {
            Text(stringResource(R.string.scan_undo))
        }
    }
}

/**
 * The level-up celebration (SCRUM-62).
 *
 * A modal rather than a snackbar: crossing a tier is the payoff the whole ladder
 * exists to deliver, and a snackbar sliding in under the bottom bar while the
 * camera keeps running is easy to miss -- the one thing a reward must not be. It
 * is also the only dialog on the Scan tab, so it never competes for attention.
 *
 * The trophy scales in instead of arriving with the dialog's default fade,
 * because the movement is what reads as a celebration.
 */
@Composable
private fun LevelUpDialog(
    tier: GamificationTier,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var settled by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (settled) 1f else 0.4f,
        animationSpec = tween(durationMillis = 360),
        label = "levelUpTrophyScale",
    )
    // Flipped from an effect rather than at composition so the first frame is
    // drawn at the small value; setting it inline would leave nothing to animate.
    LaunchedEffect(tier) { settled = true }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        icon = {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.EmojiEvents,
                    contentDescription = stringResource(R.string.level_up_icon_desc),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(36.dp),
                )
            }
        },
        title = {
            Text(
                text = stringResource(R.string.level_up_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(
                        R.string.level_up_body,
                        tier.level,
                        stringResource(tier.titleRes),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                TierLadder(reachedLevel = tier.level)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.level_up_confirm))
            }
        },
    )
}

/**
 * The five rungs as dots, lit up to [reachedLevel].
 *
 * Says where on the ladder the user landed, not only that they moved -- showing
 * the two rungs still dark is what makes the next promotion worth chasing.
 */
@Composable
private fun TierLadder(reachedLevel: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GamificationTier.entries.forEach { entry ->
            Box(
                modifier = Modifier
                    // The rung just reached is the largest, so the row has a
                    // single obvious focus instead of five equal marks.
                    .size(if (entry.level == reachedLevel) 12.dp else 8.dp)
                    .clip(CircleShape)
                    .background(
                        if (entry.level <= reachedLevel) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    ),
            )
        }
    }
}



/**
 * Height of the results area under the viewfinder.
 *
 * Fixed, not derived from how many detections there are -- that is the
 * whole point (SCRUM-104). One detection card is about 130dp, so this shows
 * one comfortably and the top of the next, which is what makes it read as a
 * scrollable list rather than as content cut off.
 */
private val DETECTION_AREA_HEIGHT = 168.dp
