package com.ecosort.app.ui.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
import com.ecosort.app.model.GamificationTier
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * How the Scan tab behaves once something is recognised.
 *
 * QUICK reports and gets out of the way; LEARN conceals the label and runs a
 * guess-before-reveal loop instead (WBS 2.4.3) -- see
 * [ScanUiState.learnTarget], [ScanUiState.learnReveal] and
 * [ScanViewModel.submitLearnGuess]. Both write [ScanRecord.correctness];
 * Quick Mode's auto-saves just leave it null.
 */
enum class ScanMode { QUICK, LEARN }

/**
 * One completed guess in Learn Mode (WBS 2.4.3): what the camera actually
 * found, and what the user picked. Held in [ScanUiState.learnReveal] for
 * exactly as long as the reveal dialog is showing.
 */
data class LearnGuessResult(
    val target: Detection,
    val guess: WasteCategory,
) {
    val correct: Boolean get() = guess == target.category
}

data class ScanUiState(
    val detections: List<Detection> = emptyList(),
    val lastSaved: ScanRecord? = null,
    /** Total number of scan records persisted to the local database. */
    val savedCount: Int = 0,
    val mode: ScanMode = ScanMode.QUICK,
    /**
     * How often the detector actually produced a result, averaged over the last
     * second. This is the **inference** half of NFR2 (>=15 FPS); the preview
     * half is measured further up, in the analyzer, and is not this number.
     *
     * Zero until a full window has elapsed.
     */
    val inferenceFps: Int = 0,
    /**
     * Size of the analysed camera frame the current [detections] were measured
     * in. Zero until the first frame arrives, which is also how the Scan screen
     * knows the camera has not produced anything yet.
     */
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    /**
     * Auto-saved records still inside their undo window (WBS 2.4.2), oldest
     * first. Each entry gets its own [ScanViewModel.UNDO_WINDOW]-long timer
     * started the moment it is auto-saved, so several detections logged in
     * quick succession expire independently rather than sharing one clock.
     */
    val pendingUndos: List<ScanRecord> = emptyList(),
    /**
     * The detection Learn Mode's guess grid is currently asking about
     * (WBS 2.4.3), concealed on screen behind its bounding box. Locked in
     * place once picked -- see [ScanViewModel.onDetections] -- so the
     * question doesn't change out from under the user mid-guess. Null means
     * there is nothing confident enough in frame to guess on yet.
     */
    val learnTarget: Detection? = null,
    /** Non-null for exactly as long as the reveal dialog for [learnTarget] is showing. */
    val learnReveal: LearnGuessResult? = null,
) {
    /** Boxes currently on screen, which is what the badge reports. */
    val detectionCount: Int get() = detections.size
}

class ScanViewModel(
    private val repository: ScanHistoryRepository,
    private val detector: WasteDetector,
    private val userRepository: UserRepository,
    private val scanModePreferences: ScanModePreferences,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemUTC(),
    private val cooldown: Duration = DEFAULT_COOLDOWN,
    private val detectionHold: Duration = DEFAULT_DETECTION_HOLD,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

    /**
     * Owns which mode is active and dispatches each frame's detections
     * accordingly (SCRUM-54). Starts on QUICK and is corrected to whatever
     * was persisted the moment the DataStore read in [init] completes; see
     * [ModeRouter.restore].
     */
    private val modeRouter = ModeRouter(
        scope = viewModelScope,
        persist = { mode -> scanModePreferences.setMode(mode) },
    )

    /**
     * One-shot level-up celebrations (SCRUM-62).
     *
     * A [Channel] rather than a [MutableStateFlow]: a celebration is an event
     * with a beginning and an end, and a state flow would replay its last value
     * to every new collector -- leaving the Scan tab and coming back would pop
     * the same dialog again for a level reached an hour ago. `receiveAsFlow`
     * hands each tier to exactly one collector exactly once, and the buffer
     * covers a promotion that lands while the screen is mid-recomposition.
     */
    private val levelUpChannel = Channel<GamificationTier>(Channel.BUFFERED)
    val levelUpEvents: Flow<GamificationTier> = levelUpChannel.receiveAsFlow()

    /** Whose profile the stream is showing, and the level last seen for them. */
    private var observedUserId: String? = null
    private var observedLevel: Int = 0

    /** Label -> epoch millis of the last auto-persisted record; drives de-duplication. */
    private val lastAutoSavedAt = mutableMapOf<String, Long>()

    /** Epoch millis of the last frame that found anything; 0 before the first. */
    private var lastSightingAt = 0L

    // Inference rate is counted over a whole second rather than from the gap
    // between two results. The gap swings far too much to read: sampling, the
    // busy-drop and thermal throttling all move it frame to frame.
    private var fpsWindowStartAt = 0L
    private var resultsInWindow = 0

    init {
        // Restores the persisted mode once, without re-persisting it -- see
        // ModeRouter.restore. Until this completes, both the router and
        // uiState read QUICK -- ScanUiState()'s own default, and also the
        // mode a fresh install would show, so there is nothing to reconcile
        // if a frame is analysed before this finishes.
        //
        // uiState is updated right here rather than via an ongoing collector
        // on modeRouter.mode: setMode() below already updates uiState
        // synchronously the moment the user acts, and a collector would make
        // that update depend on a coroutine actually getting scheduled --
        // true in production, but not guaranteed the instant a test dispatcher
        // expects it.
        viewModelScope.launch {
            val persisted = scanModePreferences.mode.first()
            modeRouter.restore(persisted)
            _uiState.update { it.copy(mode = persisted) }
        }

        // Live persisted row count, derived from the repository's record stream.
        viewModelScope.launch {
            repository.records
                .map { it.size }
                .distinctUntilChanged()
                .collect { count -> _uiState.update { it.copy(savedCount = count) } }
        }

        // The ladder is watched on the profile stream rather than recomputed
        // here. RoomScanLedger owns how a scan moves XP, and a second copy of
        // that arithmetic in the ViewModel would be a second place for it to be
        // wrong; when the ledger's write lands, this emission is the receipt.
        viewModelScope.launch {
            userRepository.observeCurrentUserState().collect { state ->
                val tier = state.tier
                // A sign-in or sign-out swaps the profile underneath this stream
                // (RoomUserRepository flat-maps over the identity). The new
                // account's level is a baseline the user did not just earn on
                // this device, so it must set the reference and not celebrate.
                val leveledUp = state.userId == observedUserId && tier.level > observedLevel
                observedUserId = state.userId
                observedLevel = tier.level
                if (leveledUp) levelUpChannel.trySend(tier)
            }
        }
    }

    /**
     * Entry point for the CameraX analyzer: push each analysed frame's
     * detections here and the UI follows. High-confidence detections are
     * auto-persisted, subject to the per-label cooldown window.
     *
     * [frameWidth] and [frameHeight] are the analysed frame's size, which the
     * overlay needs to place boxes. Zero means "unknown" and leaves the last
     * known size alone rather than overwriting it -- [simulateDetection] has no
     * frame, and must not make the screen forget it has a camera.
     *
     * A frame that finds **nothing** does not immediately clear the boxes. The
     * model is run over every second frame ([FrameSampler]) and misses the odd
     * one in between, so clearing on the first empty result makes a perfectly
     * steady object flicker. Instead the last sighting is held for
     * [detectionHold], which is short enough that boxes still disappear when
     * the camera is pointed away, and long enough to bridge a miss or two.
     *
     * Auto-save deliberately does not get the same treatment: held boxes are a
     * drawing decision, and persisting a record for a frame that detected
     * nothing would be inventing data.
     */
    fun onDetections(
        detections: List<Detection>,
        frameWidth: Int = 0,
        frameHeight: Int = 0,
    ) {
        val now = clock.millis()
        // Only real camera frames carry a size, and only they should count
        // towards the rate -- simulateDetection() would otherwise report a
        // frame rate for a button press.
        val measuredFps = if (frameWidth > 0) recordInferenceTick(now) else null
        if (detections.isNotEmpty()) lastSightingAt = now
        val holdingLastSighting = detections.isEmpty() &&
            now - lastSightingAt < detectionHold.inWholeMilliseconds

        _uiState.update {
            it.copy(
                detections = if (holdingLastSighting) it.detections else detections,
                frameWidth = if (frameWidth > 0) frameWidth else it.frameWidth,
                frameHeight = if (frameHeight > 0) frameHeight else it.frameHeight,
                inferenceFps = measuredFps ?: it.inferenceFps,
            )
        }

        // The overlay above reflects every frame in either mode -- Learn Mode
        // still needs live boxes, just concealed ones (ScanScreen handles the
        // concealment). Auto-save is the part that must not cross modes: only
        // Quick Mode's consumer persists anything here.
        modeRouter.route(
            detections = detections,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            onQuick = { quickDetections, _, _ ->
                quickDetections
                    .filter { it.confidence >= CONFIDENCE_THRESHOLD }
                    .forEach { autoSave(it) }
            },
            onLearn = { learnDetections, _, _ ->
                // The target stays locked once picked (WBS 2.4.3): an active
                // guess or reveal must not be silently swapped out from under
                // the user by the next frame. Only when there's nothing to
                // guess on yet does a confident detection become the question.
                // This is a state read plus at most one update -- no
                // suspending work -- so it never stalls camera analysis.
                if (_uiState.value.learnTarget == null) {
                    learnDetections
                        .filter { it.confidence >= CONFIDENCE_THRESHOLD }
                        .maxByOrNull { it.confidence }
                        ?.let { candidate -> _uiState.update { it.copy(learnTarget = candidate) } }
                }
            },
        )
    }

    fun setMode(mode: ScanMode) {
        modeRouter.setMode(mode)
        _uiState.update { it.copy(mode = mode) }
    }

    /**
     * Records the user's guess against the currently locked
     * [ScanUiState.learnTarget] and shows the reveal (WBS 2.4.3). A tap with
     * no target locked yet, or a second tap while a reveal is already
     * showing, is a no-op -- the guess grid is disabled in the UI for both
     * cases, but this guard is what actually prevents a double-submit race.
     *
     * Persists the same way Quick Mode does, through [ScanHistoryRepository],
     * with [ScanRecord.correctness] set from the comparison: the XP bonus for
     * a correct guess is [com.ecosort.app.model.UserState.afterScan]'s
     * existing behavior, not anything special-cased here.
     */
    fun submitLearnGuess(guess: WasteCategory) {
        val current = _uiState.value
        val target = current.learnTarget ?: return
        if (current.learnReveal != null) return

        val result = LearnGuessResult(target = target, guess = guess)
        _uiState.update { it.copy(learnReveal = result) }

        viewModelScope.launch(ioDispatcher) {
            repository.record(
                ScanRecord(
                    label = target.label,
                    confidence = target.confidence,
                    capturedAt = Instant.now(clock),
                    modelVersion = detector.modelVersion,
                    correctness = result.correct,
                )
            )
        }
    }

    /**
     * Dismisses the reveal and unlocks the target, so the next confident
     * detection becomes the following question.
     */
    fun dismissLearnReveal() {
        _uiState.update { it.copy(learnTarget = null, learnReveal = null) }
    }

    /**
     * Counts one detector result and returns a new rate once a full window has
     * elapsed, or null while the window is still filling.
     *
     * The window restarts from [now] rather than from the old start, so a
     * stalled second cannot leave a backlog that inflates the next reading.
     */
    private fun recordInferenceTick(now: Long): Int? {
        if (fpsWindowStartAt == 0L) fpsWindowStartAt = now
        resultsInWindow++

        val elapsed = now - fpsWindowStartAt
        if (elapsed < FPS_WINDOW_MILLIS) return null

        val fps = (resultsInWindow * 1000L / elapsed).toInt()
        fpsWindowStartAt = now
        resultsInWindow = 0
        return fps
    }

    /**
     * Manual save from the detection card. Persists the detection unless its
     * label was already persisted (auto or manual) within the cooldown window,
     * and reserves the label so a follow-up auto-save cannot duplicate it.
     */
    fun saveDetection(detection: Detection) {
        if (!reserveLabelForPersistence(detection)) return

        viewModelScope.launch(ioDispatcher) {
            val record = buildRecord(detection)
            val id = repository.record(record)
            _uiState.update {
                it.copy(lastSaved = record.copy(id = id), detections = emptyList())
            }
        }
    }

    /** Dev-only stand-in until the camera pipeline feeds real frames through [WasteDetector]. */
    fun simulateDetection() {
        val category = WasteCategory.detectable.random()
        onDetections(
            listOf(
                Detection(
                    label = category.label,
                    confidence = (60..99).random() / 100f,
                    boundingBox = NormalizedBox(0.25f, 0.25f, 0.75f, 0.75f),
                )
            )
        )
    }

    /**
     * Persists a detection unless the same label was already auto-saved within
     * the cooldown window; UI boxes refresh every frame regardless.
     */
    private fun autoSave(detection: Detection) {
        if (!reserveLabelForPersistence(detection)) return

        viewModelScope.launch(ioDispatcher) {
            val record = buildRecord(detection)
            val id = repository.record(record)
            val saved = record.copy(id = id)
            _uiState.update {
                it.copy(lastSaved = saved, pendingUndos = it.pendingUndos + saved)
            }
            expirePendingUndoAfterWindow(saved)
        }
    }

    /**
     * Drops [saved] from [ScanUiState.pendingUndos] once its undo window
     * closes, unless [undoSave] already removed it. This only hides the undo
     * affordance -- the record itself was already durable the moment
     * [autoSave] persisted it, so there is nothing left to do to the row.
     */
    private fun expirePendingUndoAfterWindow(saved: ScanRecord) {
        viewModelScope.launch(ioDispatcher) {
            delay(UNDO_WINDOW)
            _uiState.update {
                it.copy(pendingUndos = it.pendingUndos.filterNot { pending -> pending.id == saved.id })
            }
        }
    }

    /**
     * Undoes an auto-saved record while its undo affordance is still showing
     * (WBS 2.4.2). A tap that loses the race with [expirePendingUndoAfterWindow]
     * -- the row already left [ScanUiState.pendingUndos] -- is a no-op rather
     * than an undo of something the user was no longer being offered.
     */
    fun undoSave(record: ScanRecord) {
        val stillPending = _uiState.value.pendingUndos.any { it.id == record.id }
        if (!stillPending) return

        _uiState.update {
            it.copy(
                pendingUndos = it.pendingUndos.filterNot { pending -> pending.id == record.id },
                lastSaved = it.lastSaved?.takeUnless { last -> last.id == record.id },
            )
        }
        viewModelScope.launch(ioDispatcher) {
            repository.undo(record)
        }
    }

    /**
     * Reserves the label for persistence: returns `false` when the label was
     * already persisted within the cooldown window, otherwise stamps it now.
     * Shared by auto-save and manual save so neither path can duplicate the other.
     */
    private fun reserveLabelForPersistence(detection: Detection): Boolean {
        val now = clock.millis()
        val lastSavedAt = lastAutoSavedAt[detection.label]
        if (lastSavedAt != null && now - lastSavedAt < cooldown.inWholeMilliseconds) return false
        lastAutoSavedAt[detection.label] = now
        return true
    }

    private fun buildRecord(detection: Detection) = ScanRecord(
        label = detection.label,
        confidence = detection.confidence,
        capturedAt = Instant.now(clock),
        modelVersion = detector.modelVersion,
    )

    companion object {
        /** Minimum confidence for a detection to be persisted automatically. */
        const val CONFIDENCE_THRESHOLD = 0.85f

        /** Averaging window for the inference-rate readout. */
        const val FPS_WINDOW_MILLIS = 1000L

        /** Per-label window during which repeat detections are not re-persisted. */
        val DEFAULT_COOLDOWN: Duration = 4.seconds

        /**
         * How long an auto-saved record stays undoable (WBS 2.4.2's
         * "5-second undo affordance").
         */
        val UNDO_WINDOW: Duration = 5.seconds

        /**
         * How long the overlay keeps drawing the last sighting after a frame
         * that found nothing. Bridges the gaps that frame sampling opens up,
         * without letting a box sit on empty space long enough to be a lie.
         */
        val DEFAULT_DETECTION_HOLD: Duration = 600.milliseconds

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                ScanViewModel(
                    repository = app.container.scanHistoryRepository,
                    detector = app.container.wasteDetector,
                    userRepository = app.container.userRepository,
                    scanModePreferences = app.container.scanModePreferences,
                )
            }
        }
    }
}
