package com.ecosort.app.ui.scan

import android.content.pm.ApplicationInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.R
import com.ecosort.app.model.GamificationTier
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.TrackedDetection
import com.ecosort.app.model.UserState
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.CameraPermissionFallback
import com.ecosort.app.ui.common.CameraPermissionStatus
import com.ecosort.app.ui.common.CategoryDisc
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.ScanTargetIllustration
import com.ecosort.app.ui.common.SproutMark
import com.ecosort.app.ui.common.TrophyIllustration
import com.ecosort.app.ui.common.disposalBin
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.common.rememberCameraPermissionState
import com.ecosort.app.ui.common.streamColors
import com.ecosort.app.ui.common.toDisplayLabel
import com.ecosort.app.ui.theme.EcoSortTheme
import com.ecosort.app.ui.theme.Spacing
import kotlin.math.roundToInt

/**
 * The Scan tab: the camera, and under it the answer.
 *
 * The screen is built around one question -- *which bin does this go in?* --
 * and gives the answer the most room after the camera itself. It used to show a
 * category, a confidence bar and a Save button, with the bin as a 30dp glyph on
 * the box and the disposal instruction nowhere on this tab at all.
 *
 * **Layout.** The camera runs edge to edge at the analysed frame's own 3:4, from
 * under the status bar down. CameraX asks for 4:3 (`CameraPreview`) and the
 * preview is FIT_CENTER, so at 3:4 the view *is* the frame: no letterbox, and
 * boxes line up exactly. Its height is a function of the screen's width alone,
 * so nothing below it -- one object or five, a pending undo or none -- can ever
 * resize it, which is the invariant SCRUM-104 fixed with a 168dp results well.
 * The well is gone; the answer panel simply takes whatever is left, and the
 * camera only gives up height on a screen too short to leave [PanelMinHeight].
 *
 * **Logging** is unchanged and hybrid: at or above
 * [ScanViewModel.CONFIDENCE_THRESHOLD] an object logs itself; below it, the user
 * decides. What changed is that the two are visible -- solid brackets and a
 * "logged" line for one, a dashed outline and a "Log it" button for the other --
 * and that one log now makes one signal (the line in the panel, the +XP on the
 * object, a haptic tick) instead of five.
 */
@Composable
fun ScanScreen(
    onNavigateToTrashpedia: (String) -> Unit = {},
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
    val haptics = LocalHapticFeedback.current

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
    // Every award is one log, auto or by hand, so it is also where the haptic
    // tick belongs.
    var awards by remember { mutableStateOf(emptyList<SequencedAward>()) }
    var nextAwardSequence by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        viewModel.scanAwards.collect { award ->
            awards = awards + SequencedAward(nextAwardSequence++, award)
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }

    // Ask once per cold launch, not on every recomposition — LaunchedEffect(Unit) runs a single
    // time and re-runs only if ScanScreen itself leaves and re-enters composition.
    LaunchedEffect(Unit) {
        if (permissionState.status == CameraPermissionStatus.UNKNOWN) {
            permissionState.request()
        }
    }

    // The correct-guess payoff for the Quiz (WBS 2.4.3): fires once per reveal
    // that turns out correct. Keyed on the reveal itself (not just
    // "correct == true") so a fresh correct reveal later re-fires it.
    LaunchedEffect(uiState.learnSnapshot?.reveal) {
        if (uiState.learnSnapshot?.reveal?.correct == true) {
            playLearnCorrectFeedback(context)
        }
    }

    celebratedTier?.let { tier ->
        LevelUpDialog(tier = tier, onDismiss = { celebratedTier = null })
    }

    // One-shot: a resolved detection pushes its item id onto the nav graph
    // rather than opening a dialog in place, so the full detail screen gets
    // its own back-stack entry (WBS 2.6.x).
    LaunchedEffect(Unit) {
        viewModel.trashpediaNavigationEvents.collect { itemId -> onNavigateToTrashpedia(itemId) }
    }

    // Bail out before building any camera-dependent UI. CameraPreview binds the
    // camera the moment it enters composition, and binding without permission
    // fails at the far end of CameraX rather than anywhere useful.
    if (permissionState.status != CameraPermissionStatus.GRANTED) {
        CameraPermissionFallback(
            status = permissionState.status,
            onRequestPermission = permissionState.request,
            modifier = modifier
                .fillMaxSize()
                .statusBarsPadding(),
        )
        return
    }

    LightStatusBarIcons()

    val debuggable = remember(context) {
        context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    }
    var showDebugHud by rememberSaveable { mutableStateOf(false) }
    // Debug HUD only: stop feeding camera results to the ViewModel, so a
    // simulated detection stays on screen long enough to inspect the panel --
    // at 15 FPS the next real frame would clear it within 70ms.
    var holdDetections by remember { mutableStateOf(false) }
    val held by rememberUpdatedState(holdDetections)
    // One stable lambda: CameraPreview hands it to the analyzer once, at bind
    // time, so it has to read the flag rather than be swapped for another.
    val onCameraDetections = remember(viewModel) {
        { detections: List<com.ecosort.app.model.Detection>, width: Int, height: Int ->
            if (!held) viewModel.onDetections(detections, width, height)
        }
    }
    // The object the user tapped. Only a preference: see focusOf.
    var chosenTrackId by remember { mutableStateOf<Int?>(null) }

    val quiz = uiState.mode == ScanMode.LEARN

    // Bumped by Freeze & Quiz; CameraPreview answers with the pixels on screen
    // and the ViewModel freezes the scene around them (SCRUM-102). A counter,
    // not a flag, so two requests in a row are two captures.
    var snapshotRequest by remember { mutableIntStateOf(0) }
    // The frozen Quiz scene, if there is one. While there is, the still covers
    // the live preview and the boxes are the scene's, not the camera's.
    val snapshot = if (quiz) uiState.learnSnapshot else null
    // Sort/Quick Mode's own freeze (WBS 2.6.x): same idea, no questions --
    // see ScanSnapshot's doc for why it carries every tracked object rather
    // than only the confident ones.
    val sortSnapshot = if (quiz) null else uiState.scanSnapshot
    // What Sort Mode actually shows: the frozen set while held, the live one
    // otherwise. Both FocusChooser's chip row and the tap target below read
    // this rather than uiState.detections directly, so a frozen scene stays
    // exactly as it was even though the camera keeps running underneath.
    val sortDetections = sortSnapshot?.detections ?: uiState.detections
    val focused = if (quiz) null else focusOf(sortDetections, chosenTrackId)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val cameraHeight = min(maxWidth * 4f / 3f, maxHeight - PanelMinHeight)

        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cameraHeight)
                    .clip(CameraShape)
                    .background(Color.Black),
            ) {
                // Mounted once, outside any mode branch (SCRUM-54): switching
                // Sort <-> Quiz changes only how the overlay draws, never the
                // camera binding.
                CameraPreview(
                    detector = detector,
                    onDetections = onCameraDetections,
                    modifier = Modifier.fillMaxSize(),
                    onPreviewFps = viewModel::onPreviewFps,
                    snapshotRequest = snapshotRequest,
                    onSnapshot = { image ->
                        if (quiz) viewModel.freezeScene(image) else viewModel.freezeSortScene(image)
                    },
                )
                // The camera keeps running underneath -- rebinding it is what
                // SCRUM-54 removed -- but what the user sees, and what the boxes
                // are drawn against, is the one scene that was frozen, Quiz
                // question or plain Sort Mode hold alike.
                val stillImage = snapshot?.image ?: sortSnapshot?.image
                stillImage?.let { still ->
                    Image(
                        bitmap = still,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // Under the boxes, not over them: a simulated detection before
                // the first frame used to be drawn beneath this placeholder.
                if (uiState.frameWidth == 0) {
                    CameraStarting(modifier = Modifier.fillMaxSize())
                }
                DetectionOverlay(
                    detections = snapshot?.targets ?: sortSnapshot?.detections ?: uiState.detections,
                    frameWidth = snapshot?.frameWidth ?: sortSnapshot?.frameWidth ?: uiState.frameWidth,
                    frameHeight = snapshot?.frameHeight ?: sortSnapshot?.frameHeight ?: uiState.frameHeight,
                    concealLabel = quiz,
                    focusedTrackId = snapshot?.current?.trackId ?: focused?.trackId,
                    revealedTrackId = snapshot?.takeIf { it.reveal != null }?.current?.trackId,
                    onTapTrack = if (quiz) null else { id -> chosenTrackId = id },
                    modifier = Modifier.fillMaxSize(),
                )
                ScanAwardOverlay(
                    awards = awards,
                    frameWidth = uiState.frameWidth,
                    frameHeight = uiState.frameHeight,
                    onAwardFinished = { sequence ->
                        awards = awards.filterNot { it.sequence == sequence }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                // Scrim under the status bar and the top row, so both stay
                // legible over a bright scene.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(TopScrimHeight)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent))),
                )
                Column(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Wordmark(
                            // A hidden developer gesture, and only in debuggable
                            // builds: the frame rates are NFR2's instruments,
                            // not something a user should be reading.
                            onLongPress = if (debuggable) {
                                { showDebugHud = !showDebugHud }
                            } else {
                                null
                            },
                        )
                        Spacer(Modifier.weight(1f))
                        Pill(
                            text = stringResource(R.string.scan_total_logged, uiState.savedCount),
                            icon = Icons.Filled.CheckCircle,
                            containerColor = Color.Black.copy(alpha = 0.45f),
                            contentColor = Color.White,
                        )
                    }
                    if (showDebugHud) {
                        DebugHud(
                            previewFps = uiState.previewFps,
                            inferenceFps = uiState.inferenceFps,
                            detectionCount = uiState.detectionCount,
                            onSimulate = viewModel::simulateDetection,
                            held = holdDetections,
                            onToggleHold = { holdDetections = !holdDetections },
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = Spacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    ModeSwitch(
                        mode = uiState.mode,
                        onModeChange = viewModel::setMode,
                    )
                    // Next to the mode switch rather than up with the logged
                    // count (WBS 2.6.x): same thumb reach as the button the
                    // user is already tapping to flip Sort <-> Quiz. Quiz
                    // keeps its own Freeze, down in LearnModeContent, since
                    // that one starts a question flow rather than a plain
                    // toggle.
                    if (!quiz) {
                        FreezeToggleButton(
                            frozen = sortSnapshot != null,
                            enabled = sortSnapshot != null || uiState.canFreezeSortScene,
                            onClick = {
                                if (sortSnapshot != null) {
                                    viewModel.unfreezeSortScene()
                                } else {
                                    snapshotRequest++
                                }
                            },
                        )
                    }
                }
            }

            // No verticalScroll here on purpose (WBS 2.6.x): everything below the
            // camera -- the bin answer, the confidence meter, the Log it line --
            // has to fit in whatever is left of the screen without scrolling,
            // so AnswerPanel and LearnModeContent are both sized to the worst
            // case that this box actually offers them.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            ) {
                if (quiz) {
                    LearnModeContent(
                        snapshot = snapshot,
                        canFreeze = uiState.canFreezeScene,
                        onFreeze = { snapshotRequest++ },
                        onGuess = viewModel::submitLearnGuess,
                        onDismissReveal = viewModel::dismissLearnReveal,
                        onExit = viewModel::exitSnapshot,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(),
                    )
                } else {
                    AnswerPanel(
                        focused = focused,
                        detections = sortDetections,
                        pendingUndo = uiState.pendingUndos.lastOrNull(),
                        minConfidence = uiState.minConfidence,
                        onChoose = { chosenTrackId = it },
                        onLog = viewModel::saveDetection,
                        onUndo = viewModel::undoSave,
                        onLearnMore = { subject -> viewModel.showTrashpediaGuidance(subject.label, subject.category) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

/**
 * Light status-bar icons while the camera is behind them.
 *
 * The rest of the app draws dark icons on a light surface in light mode; over
 * a camera feed those vanish. Restored on the way out, so the next tab gets
 * whatever the theme asked for.
 */
@Composable
private fun LightStatusBarIcons() {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val controller = WindowCompat.getInsetsController(activity.window, view)
        val previous = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = false
        onDispose { controller.isAppearanceLightStatusBars = previous }
    }
}

/** The brand, top left of the camera. Long-press toggles the debug HUD where allowed. */
@Composable
private fun Wordmark(onLongPress: (() -> Unit)?) {
    val gesture = if (onLongPress == null) {
        Modifier
    } else {
        Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) }
    }
    Row(
        modifier = gesture,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        SproutMark(size = 24.dp, color = Color.White)
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
        )
    }
}

/**
 * Sort versus Quiz -- the control [ModeRouter] acts on (SCRUM-54/61).
 *
 * On the camera rather than under it: it changes what the camera is *for*, and
 * a floating pill costs the answer panel nothing. Each segment keeps its icon,
 * so the two read apart at a glance (SCRUM-61's "unambiguous visual cues").
 */
@Composable
private fun ModeSwitch(
    mode: ScanMode,
    onModeChange: (ScanMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.55f),
    ) {
        Row(modifier = Modifier.padding(Spacing.xs)) {
            ScanMode.entries.forEach { entry ->
                val selected = entry == mode
                Surface(
                    selected = selected,
                    onClick = { onModeChange(entry) },
                    shape = CircleShape,
                    color = if (selected) Color.White else Color.Transparent,
                    contentColor = if (selected) OnWhite else Color.White,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Icon(
                            imageVector = when (entry) {
                                ScanMode.QUICK -> Icons.Filled.PhotoCamera
                                ScanMode.LEARN -> Icons.Filled.Quiz
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                when (entry) {
                                    ScanMode.QUICK -> R.string.scan_mode_quick
                                    ScanMode.LEARN -> R.string.scan_mode_learn
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Sort/Quick Mode's Freeze button (WBS 2.6.x): floats over the camera, right
 * next to the Sort/Quiz mode switch at the bottom -- the same thumb reach as
 * the button the user is already tapping -- rather than living in the answer
 * panel below, where holding a busy scene steady would cost the panel some of
 * its already-tight vertical budget (see `PanelMinHeight`).
 *
 * A plain toggle, unlike the Quiz's own Freeze (`LearnModeContent`'s
 * `LivePrompt`): that one starts a question-by-question flow with its own
 * Exit, where this one just holds the current scene and the same tap lets go
 * of it again.
 */
@Composable
private fun FreezeToggleButton(
    frozen: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.45f),
        contentColor = Color.White,
    ) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(
                imageVector = if (frozen) Icons.Filled.PlayCircle else Icons.Filled.PauseCircle,
                contentDescription = stringResource(
                    if (frozen) R.string.scan_unfreeze else R.string.scan_freeze,
                ),
                tint = if (enabled) Color.White else Color.White.copy(alpha = 0.4f),
            )
        }
    }
}

/**
 * Both frame rates and how many boxes are on screen, plus the simulated
 * detection -- the developer's instruments, behind a hidden gesture.
 *
 * The rates separate three failures that look identical from the viewfinder:
 * the camera running slow (CAM below 30), the model failing to keep up (AI
 * below 15), and the detector finding things the overlay fails to draw (count
 * above 0, no boxes). They are the whole of NFR2, which is why they survive --
 * just not in front of users.
 */
@Composable
private fun DebugHud(
    previewFps: Int,
    inferenceFps: Int,
    detectionCount: Int,
    onSimulate: () -> Unit,
    held: Boolean,
    onToggleHold: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            StatusPill(stringResource(R.string.scan_preview_fps, previewFps))
            StatusPill(stringResource(R.string.scan_inference_fps, inferenceFps))
            StatusPill(stringResource(R.string.scan_detection_count, detectionCount))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            HudButton(text = stringResource(R.string.scan_simulate), onClick = onSimulate)
            HudButton(
                text = stringResource(if (held) R.string.scan_debug_unfreeze else R.string.scan_debug_freeze),
                onClick = onToggleHold,
            )
        }
    }
}

@Composable
private fun HudButton(text: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = Color.Black.copy(alpha = 0.7f), contentColor = Color.White) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
        )
    }
}

/** Monospaced with a floor on its width, so 9 -> 10 does not shift its neighbours. */
@Composable
private fun StatusPill(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs)
            .widthIn(min = 62.dp),
    )
}

/** Shown until the first analysed frame arrives, and for as long as none does. */
@Composable
private fun CameraStarting(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.CenterVertically),
    ) {
        CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
        Text(
            text = stringResource(R.string.scan_camera_placeholder),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.8f),
        )
    }
}

/** What the answer panel is about: stable across frames, so it animates only on a real change. */
private data class PanelSubject(val trackId: Int, val label: String, val category: WasteCategory)

/**
 * Sort mode's answer: where the focused object goes, then one line saying what
 * happened to it.
 */
@Composable
private fun AnswerPanel(
    focused: TrackedDetection?,
    detections: List<TrackedDetection>,
    pendingUndo: ScanRecord?,
    minConfidence: Float,
    onChoose: (Int) -> Unit,
    onLog: (TrackedDetection) -> Unit,
    onUndo: (ScanRecord) -> Unit,
    onLearnMore: (PanelSubject) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Idle sits in the middle of the panel; an answer starts at the top, so a
    // status line appearing under it does not push it around.
    val idle = focused == null && pendingUndo == null
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        if (detections.size > 1) {
            FocusChooser(detections = detections, focusedTrackId = focused?.trackId, onChoose = onChoose)
        }

        // The one part of this panel with genuinely variable height -- a long
        // disposal hint, or just a wider device font -- gets the weighted,
        // scrollable share (WBS 2.6.x bug fix); everything below it keeps its
        // natural size and is never weighted, so the confidence meter and the
        // Log it / status line can never be pushed out of frame by it, with
        // or without a scrollbar ever appearing.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            contentAlignment = if (idle) Alignment.Center else Alignment.TopStart,
        ) {
            AnimatedContent(
                targetState = focused?.let { PanelSubject(it.trackId, it.label, it.category) },
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 8 }) togetherWith fadeOut(tween(120))
                },
                label = "answer",
                modifier = Modifier.fillMaxWidth(),
            ) { subject ->
                if (subject == null) IdleAnswer() else BinAnswer(subject, onLearnMore = { onLearnMore(subject) })
            }
        }

        // Outside the animated block: the number moves every frame, and the
        // block should only animate when the object itself changes.
        if (focused != null) {
            ConfidenceMeter(
                confidence = focused.confidence,
                boxThreshold = minConfidence,
                autoLogThreshold = ScanViewModel.CONFIDENCE_THRESHOLD,
                accent = focused.category.streamColors().accent,
            )
        }

        if (pendingUndo != null) {
            StatusLine(
                text = stringResource(
                    R.string.scan_logged_xp,
                    pendingUndo.label.toDisplayLabel(),
                    UserState.XP_PER_SCAN,
                ),
                action = {
                    TextButton(onClick = { onUndo(pendingUndo) }) { Text(stringResource(R.string.scan_undo)) }
                },
            )
        }
        if (focused != null) {
            val sure = focused.confidence >= ScanViewModel.CONFIDENCE_THRESHOLD
            when {
                focused.isLogged -> if (pendingUndo == null) {
                    StatusLine(text = stringResource(R.string.scan_logged))
                }
                !sure -> NotSureLine(onLog = { onLog(focused) })
                else -> StatusLine(text = stringResource(R.string.scan_hold_steady), icon = false)
            }
        }
    }
}

/** Nothing in view: say what the screen is for. */
@Composable
private fun IdleAnswer() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        ScanTargetIllustration(size = 96.dp)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(text = stringResource(R.string.scan_idle_title), style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(R.string.scan_idle_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The answer itself: a single thin row -- icon, bin/category label, and
 * "Learn more" -- so it always fits without pushing the row below it into
 * a scroll to reach "Learn more". Anything beyond the bin name (what the
 * item is, disposal tips) lives on the Trashpedia detail screen behind
 * "Learn more" rather than in this card.
 */
@Composable
private fun BinAnswer(subject: PanelSubject, onLearnMore: () -> Unit) {
    val colors = subject.category.streamColors()
    val bin = subject.category.disposalBin()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.container,
        contentColor = colors.onContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = bin.icon(),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = stringResource(bin.labelRes),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onLearnMore, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                Text(stringResource(R.string.trashpedia_learn_more), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * How sure the model is, and where that sits between the two thresholds that
 * decide what the app does: a box appears from [boxThreshold] (the model
 * card's floor), and the object logs itself from [autoLogThreshold]. Between
 * the two the box is dashed and logging is the user's call.
 *
 * Secondary to the bin on purpose -- small type under the answer, not a
 * headline -- but always there, so the hybrid rule can be seen and not only
 * felt.
 *
 * The two thresholds used to also get a floating numeric label under the bar
 * (WBS 2.6.x removed it): the tick marks on the bar itself still show where
 * they sit, and dropping the label row is one of several trims that keep this
 * whole panel fitting under the camera without scrolling.
 */
@Composable
private fun ConfidenceMeter(
    confidence: Float,
    boxThreshold: Float,
    autoLogThreshold: Float,
    accent: Color,
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val tick = MaterialTheme.colorScheme.onSurfaceVariant
    val shown by animateFloatAsState(confidence, tween(150), label = "confidence")
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.scan_confidence_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.scan_percent, (confidence * 100).roundToInt()),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp),
        ) {
            val barHeight = 6.dp.toPx()
            val top = (size.height - barHeight) / 2f
            val radius = CornerRadius(barHeight / 2f)
            drawRoundRect(track, Offset(0f, top), Size(size.width, barHeight), radius)
            drawRoundRect(accent, Offset(0f, top), Size(size.width * shown.coerceIn(0f, 1f), barHeight), radius)
            for (threshold in listOf(boxThreshold, autoLogThreshold)) {
                if (threshold <= 0f) continue
                val x = size.width * threshold
                drawLine(tick, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            }
        }
    }
}

/** Several objects in view: one chip each, the focused one filled. */
@Composable
private fun FocusChooser(
    detections: List<TrackedDetection>,
    focusedTrackId: Int?,
    onChoose: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        detections.forEach { detection ->
            val selected = detection.trackId == focusedTrackId
            val colors = detection.category.streamColors()
            Surface(
                selected = selected,
                onClick = { onChoose(detection.trackId) },
                shape = CircleShape,
                color = if (selected) colors.container else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (selected) colors.onContainer else MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    modifier = Modifier.padding(start = Spacing.xs, end = Spacing.md, top = Spacing.xs, bottom = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    CategoryDisc(category = detection.category, size = 28.dp)
                    Text(
                        text = detection.label.toDisplayLabel(),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(
    text: String,
    icon: Boolean = true,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        if (icon) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        action?.invoke()
    }
}

/** Below the auto-log threshold: say so, and let the user decide. */
@Composable
private fun NotSureLine(onLog: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            text = stringResource(R.string.scan_not_sure),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onLog) {
            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(Spacing.xs))
            Text(stringResource(R.string.scan_log_it))
        }
    }
}

/**
 * The level-up celebration (SCRUM-62).
 *
 * A modal rather than a snackbar: crossing a tier is the payoff the whole ladder
 * exists to deliver, and a snackbar sliding in while the camera keeps running
 * is easy to miss -- the one thing a reward must not be. In the reward accent,
 * which nothing else on this tab uses, so it cannot be mistaken for a bin.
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
    val colors = EcoSortTheme.colors

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        icon = {
            TrophyIllustration(
                size = 112.dp,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            )
        },
        title = {
            Text(
                text = stringResource(R.string.level_up_title),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(
                        R.string.level_up_body,
                        tier.level,
                        stringResource(tier.titleRes),
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Spacing.lg))
                TierLadder(reachedLevel = tier.level)
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.reward,
                    contentColor = colors.onReward,
                ),
            ) {
                Text(stringResource(R.string.level_up_confirm))
            }
        },
    )
}

/**
 * The five rungs as dots, lit up to [reachedLevel].
 *
 * Says where on the ladder the user landed, not only that they moved -- showing
 * the rungs still dark is what makes the next promotion worth chasing.
 */
@Composable
private fun TierLadder(reachedLevel: Int, modifier: Modifier = Modifier) {
    val reward = EcoSortTheme.colors.reward
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GamificationTier.entries.forEach { entry ->
            Box(
                modifier = Modifier
                    // The rung just reached is the largest, so the row has a
                    // single obvious focus instead of five equal marks.
                    .size(if (entry.level == reachedLevel) 16.dp else 10.dp)
                    .clip(CircleShape)
                    .background(
                        if (entry.level <= reachedLevel) reward else MaterialTheme.colorScheme.surfaceContainerHighest,
                    ),
            )
        }
    }
}

/** Rounded only where the camera meets the panel; the top runs under the status bar. */
private val CameraShape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)

/** Enough for the answer block and one status line without scrolling. */
private val PanelMinHeight: Dp = 232.dp

private val TopScrimHeight: Dp = 140.dp

/** Text and icons on the white selected segment and the white debug button. */
private val OnWhite = Color(0xFF1A1C1A)
