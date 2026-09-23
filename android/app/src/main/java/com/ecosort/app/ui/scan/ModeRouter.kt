package com.ecosort.app.ui.scan

import com.ecosort.app.model.Detection
import com.ecosort.app.model.ScanMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Directs the single CameraX detection stream to whichever mode is active
 * (SCRUM-54), so [CameraPreview] and [WasteImageAnalyzer] can stay bound for
 * as long as the Scan tab is open and never need to know a mode switch
 * happened. Before this, [ScanScreen] composed `CameraPreview` inside an
 * `if (mode == QUICK)` branch, which tore the camera and the detector down on
 * every switch -- exactly what SCRUM-54's "no camera re-init" criterion rules
 * out.
 *
 * The mode itself lives here rather than directly in [ScanViewModel.uiState],
 * so this class is unit-testable alone: feed it two fake consumers and no
 * ViewModel, Context or DataStore is needed to see that a switch mid-stream
 * lands the very next frame on the new consumer and never on both.
 *
 * Persistence (SCRUM-61) is a side effect of [setMode], not this class's own
 * concern -- [persist] is injected so a test can assert routing behaviour
 * without a real DataStore, while [ScanViewModel] wires it to
 * [ScanModePreferences.setMode].
 */
class ModeRouter(
    private val scope: CoroutineScope,
    initialMode: ScanMode = ScanMode.QUICK,
    private val persist: suspend (ScanMode) -> Unit = {},
) {
    private val _mode = MutableStateFlow(initialMode)
    val mode: StateFlow<ScanMode> = _mode.asStateFlow()

    /**
     * Sets the mode without persisting it. Called once, from the DataStore
     * read [ScanViewModel] performs at startup -- that read must not turn
     * around and write the same value straight back.
     */
    fun restore(mode: ScanMode) {
        _mode.value = mode
    }

    /** User-initiated switch (the toggle in [ScanScreen]): updates and persists. */
    fun setMode(mode: ScanMode) {
        if (_mode.value == mode) return
        _mode.value = mode
        scope.launch { persist(mode) }
    }

    /**
     * Called once per analysed frame with that frame's detections. Dispatches
     * to whichever consumer matches the *current* mode, read fresh on every
     * call -- a switch takes effect on the very next frame, not the next
     * recomposition.
     *
     * Both consumers still receive every frame regardless of mode; what
     * differs is what each mode's consumer is allowed to do with it. Quick
     * Mode auto-persists high-confidence detections, Learn Mode (SCRUM-58/59)
     * does not -- a real camera feed running in the background of Learn Mode
     * must never silently write Quick-style records.
     */
    fun route(
        detections: List<Detection>,
        frameWidth: Int,
        frameHeight: Int,
        onQuick: (List<Detection>, Int, Int) -> Unit,
        onLearn: (List<Detection>, Int, Int) -> Unit,
    ) {
        when (_mode.value) {
            ScanMode.QUICK -> onQuick(detections, frameWidth, frameHeight)
            ScanMode.LEARN -> onLearn(detections, frameWidth, frameHeight)
        }
    }
}
