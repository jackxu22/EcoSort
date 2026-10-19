package com.ecosort.app.ui.scan

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.data.TrashpediaRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
import com.ecosort.app.model.GamificationTier
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.TrackedDetection
import com.ecosort.app.model.UserState
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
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

/**
 * A frozen scene and the questions being asked about it (SCRUM-102).
 *
 * Learn Mode used to ask about one object over a live preview, which meant the
 * scene moved under the question and the box was pinned to a position the
 * object had already left. Now the user taps Freeze, and everything that was
 * confidently detected at that instant becomes a question in turn -- the same
 * still image each time, with a different box emphasised.
 *
 * [targets] are the smoothed boxes [BoxTracker] had settled on rather than
 * whatever the detector emitted on the tap frame, which is what "freezes the
 * bounding box coordinates cleanly" asks for.
 *
 * [image] lives here, with the quiz, rather than in the composition. It was
 * held in the composition first, on the grounds that which pixels are on
 * screen is a fact about the screen -- and rotating the device proved that
 * wrong. The activity is recreated, the composition's `remember` goes with it,
 * and the ViewModel survives; the quiz came back without its picture and the
 * frozen boxes were left sitting over a live camera. The picture and the
 * questions are one piece of state and have to survive together.
 *
 * Nullable so the rules in this type -- ordering, advancing, finishing -- stay
 * testable on the JVM, where constructing a real `ImageBitmap` reaches
 * `android.graphics.Bitmap` and there is no Android. Null is also a real
 * runtime case: the preview can fail to yield a frame. The screen draws the
 * still only when there is one.
 */
data class LearnSnapshot(
    val image: ImageBitmap?,
    val frameWidth: Int,
    val frameHeight: Int,
    val targets: List<TrackedDetection>,
    /** Which of [targets] is being asked about. */
    val index: Int = 0,
    /** Non-null for exactly as long as the reveal for the current target shows. */
    val reveal: LearnGuessResult? = null,
) {
    val current: TrackedDetection? get() = targets.getOrNull(index)

    /** True once every target has been answered and dismissed. */
    val isFinished: Boolean get() = index >= targets.size

    val questionNumber: Int get() = index + 1
    val questionCount: Int get() = targets.size
}

/**
 * A frozen Sort/Quick Mode scene (WBS 2.6.x): the same still-picture idea as
 * [LearnSnapshot], minus the quiz's question-by-question state, since Sort
 * Mode's Freeze button exists so the user can hold a busy scene steady and
 * pick through it -- not to ask them anything.
 *
 * Unlike [LearnSnapshot]'s [LearnSnapshot.targets], [detections] is every
 * currently tracked object, not only the ones confident enough to
 * auto-log -- freezing is exactly the move a user reaches for on something
 * *not* sure of yet, and the frozen scene should answer for it too.
 */
data class ScanSnapshot(
    val image: ImageBitmap?,
    val frameWidth: Int,
    val frameHeight: Int,
    val detections: List<TrackedDetection>,
)

/**
 * One scan worth celebrating (WBS 2.5.4): what it paid, and where on the
 * analysed frame it happened so the payout can be shown on the object that
 * earned it rather than somewhere generic.
 *
 * [boundingBox] is a snapshot taken at the moment of the write, not a live
 * reference to the track. The object keeps moving and the track keeps
 * updating; the reward belongs to where the object *was* when it scored, and
 * chasing it afterwards would turn a flourish into a distraction.
 */
data class ScanAward(
    val trackId: Int,
    val boundingBox: NormalizedBox,
    val points: Int,
)

data class ScanUiState(
    val detections: List<TrackedDetection> = emptyList(),
    val lastSaved: ScanRecord? = null,
    /** Total number of scan records persisted to the local database. */
    val savedCount: Int = 0,
    val mode: ScanMode = ScanMode.QUICK,
    /**
     * How often the detector actually produced a result, averaged over the last
     * second. This is the **inference** half of NFR2 (>=15 FPS).
     *
     * Zero until a full window has elapsed.
     */
    val inferenceFps: Int = 0,
    /**
     * How fast CameraX delivers frames, averaged over the last second and
     * measured before sampling drops any of them. This is the **preview** half
     * of NFR2 (>=30 FPS), and it is a different number from [inferenceFps] by
     * design -- SCRUM-49 decouples the two, so each can fail while the other
     * looks healthy. Reading only one of them cannot tell "the model is slow"
     * apart from "the camera is slow".
     *
     * Zero until a full window has elapsed.
     */
    val previewFps: Int = 0,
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
    /**
     * The frozen scene and its questions, or null while the camera is live
     * (SCRUM-102).
     */
    val learnSnapshot: LearnSnapshot? = null,
    /**
     * Whether the Freeze button has anything to freeze.
     *
     * Sticky per track: an object that has ever crossed [CONFIDENCE_THRESHOLD]
     * keeps the button enabled for as long as it stays in view, even when the
     * detector's confidence dips back under on a later frame. Recomputing this
     * from the current frame alone made the button flicker between enabled and
     * disabled as confidence wobbled around the threshold.
     */
    val canFreezeScene: Boolean = false,
    /**
     * The frozen Sort/Quick Mode scene, or null while the camera is live
     * (WBS 2.6.x). Independent of [learnSnapshot]: the two modes' freezes
     * never coexist, but they are cleared separately in [setMode] so leaving
     * one mode never has to know the other's state shape.
     */
    val scanSnapshot: ScanSnapshot? = null,
    /**
     * Whether Sort/Quick Mode's Freeze button has anything to freeze --
     * simply whether anything is currently tracked, unlike
     * [canFreezeScene]'s confidence-gated, sticky-per-track rule. Freeze here
     * is a "hold this steady" convenience available to any visible object,
     * not an eligibility gate for a question.
     */
    val canFreezeSortScene: Boolean = false,
    /**
     * The detector's confidence floor -- where a box first appears. Fixed for
     * the life of the detector; carried here so the screen can draw it next to
     * [ScanViewModel.CONFIDENCE_THRESHOLD] without reaching for the detector.
     */
    val minConfidence: Float = 0f,
) {
    /** Boxes currently on screen, which is what the badge reports. */
    val detectionCount: Int get() = detections.size
}

class ScanViewModel(
    private val repository: ScanHistoryRepository,
    private val detector: WasteDetector,
    private val userRepository: UserRepository,
    private val scanModePreferences: ScanModePreferences,
    private val trashpediaRepository: TrashpediaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemUTC(),
    private val tracker: BoxTracker = BoxTracker(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState(minConfidence = detector.minConfidence))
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

    /**
     * One-shot navigation to the Trashpedia detail screen (WBS 2.6.x): an id
     * into [TrashpediaRepository.findById], not the item itself, so the
     * detail screen (opened fresh from the nav graph, possibly after process
     * death) always loads its own current copy rather than carrying a stale
     * snapshot across the back stack. A [Channel] for the same reason
     * [levelUpChannel] is one -- this is an event, and a state flow would
     * re-navigate on every later collector (e.g. after a configuration change).
     */
    private val trashpediaNavigationChannel = Channel<String>(Channel.BUFFERED)
    val trashpediaNavigationEvents: Flow<String> = trashpediaNavigationChannel.receiveAsFlow()

    /**
     * Immediate reward for a logged scan (WBS 2.5.4) -- the "+points" the Scan
     * screen floats off the object.
     *
     * An event stream for the same reason [levelUpEvents] is one: a reward has
     * a beginning and an end, and replaying the last one to a new collector
     * would re-congratulate the user for a scan they made an hour ago every
     * time they came back to the tab.
     */
    private val awardChannel = Channel<ScanAward>(Channel.BUFFERED)
    val scanAwards: Flow<ScanAward> = awardChannel.receiveAsFlow()

    /** Whose profile the stream is showing, and the level last seen for them. */
    private var observedUserId: String? = null
    private var observedLevel: Int = 0

    /**
     * Objects already written to the database and still in view, by track id.
     *
     * This is what stops a bottle held up for ten seconds becoming a hundred
     * and fifty rows. It used to be a four-second window keyed by *label*, and
     * that was wrong in both directions: one bottle was re-logged every four
     * seconds, and two bottles side by side were logged once between them
     * because they share a label. A track id is the identity that separates
     * those cases -- one per physical object, for as long as it stays in view.
     *
     * Ids leave the set when their object leaves: [onDetections] drops any id
     * the tracker no longer reports, or whose box has been carried clean out
     * of the frame. Take the bottle away and bring it back and it is a new
     * object with a new id, and it logs again. That is the intended reading of
     * "scan it again", and it is why nothing here is time-based.
     */
    private val loggedTrackIds = mutableSetOf<Int>()

    /**
     * Objects that have been confident enough to be worth asking about, and
     * are still in view (SCRUM-102).
     *
     * Same shape and same reason as [loggedTrackIds]: a decision about an
     * object, keyed on the object rather than on the frame. Confidence
     * wobbles frame to frame, and a Freeze button that appeared and vanished
     * with it would be unusable.
     */
    private val learnEligibleTrackIds = mutableSetOf<Int>()

    /**
     * Row id -> the track that wrote it, for as long as that row can still be
     * undone (WBS 2.4.2). [undoSave] needs to release the lock its row took,
     * and a [ScanRecord] carries no track id -- it is a database row, and has
     * no business knowing about the camera.
     *
     * Concurrent because it is the one piece of this state written from the IO
     * coroutine: the row id it is keyed on does not exist until the insert
     * returns. Everything else here is touched only on the caller's thread.
     */
    private val undoableTracks = ConcurrentHashMap<Long, Int>()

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
     * detections here and the UI follows. A high-confidence detection is
     * persisted the first time its track is seen and never again for that
     * track -- see [loggedTrackIds].
     *
     * [frameWidth] and [frameHeight] are the analysed frame's size, which the
     * overlay needs to place boxes. Zero means "unknown" and leaves the last
     * known size alone rather than overwriting it -- [simulateDetection] has no
     * frame, and must not make the screen forget it has a camera.
     *
     * Everything passes through [BoxTracker] on the way in, so what reaches the
     * UI is *objects* rather than sightings. That is also why a frame finding
     * **nothing** does not immediately clear the boxes: the model runs over
     * every second frame ([FrameSampler]) and misses the odd one in between, so
     * the tracker coasts each unmatched box along its last velocity for a few
     * frames before dropping it. Clearing on the first empty result would make
     * a perfectly steady object flicker.
     *
     * Auto-save deliberately does not get the same treatment: coasted boxes are
     * a drawing decision, and persisting a record for a frame that detected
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
        val tracked = tracker.track(detections)

        // An id the tracker has stopped reporting, or whose box has been carried
        // clean off the frame, is an object that has left. Forgetting it here is
        // the whole of "take it away and it can be scanned again".
        val stillHere = tracked.filterNot { it.hasLeftFrame }.mapTo(HashSet()) { it.trackId }
        loggedTrackIds.retainAll(stillHere)
        // Learn Mode's eligibility is released on exactly the same signal: an
        // object that has left is no longer something to ask a question about.
        learnEligibleTrackIds.retainAll(stillHere)

        // Routed before the state update, so the very frame that logs an object
        // also draws it as logged. The reverse order would show a bare box for
        // one frame and then the badge -- a flicker on every scan.
        //
        // The overlay reflects every frame in either mode -- Learn Mode still
        // needs live boxes, just concealed ones (ScanScreen handles the
        // concealment), which is why tracking happens above the router rather
        // than inside a branch of it. Persisting is the part that must not
        // cross modes: only Quick Mode's consumer writes anything here.
        //
        // Both consumers read [tracked] rather than the raw detections the
        // router hands them: de-duplication needs track ids, and Learn Mode's
        // question should be asked about the smoothed box the user can see.
        modeRouter.route(
            detections = detections,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            onQuick = { _, _, _ ->
                // A frozen Sort scene must be exactly as undisturbed as a frozen
                // Quiz one (see onLearn below) -- but unlike Learn Mode, Quick
                // Mode auto-saves, so "undisturbed" has to be said explicitly
                // here: without this guard the analyzer kept running underneath
                // the still image (by design, SCRUM-54) and silently auto-saved
                // and awarded XP for whatever walked past the camera while the
                // user was looking at a paused screen, flashing the award
                // overlay for scans they could not see happen.
                if (_uiState.value.scanSnapshot == null) {
                    tracked
                        .filterNot { it.isHeld }
                        .filter { it.confidence >= CONFIDENCE_THRESHOLD }
                        .filterNot { it.trackId in loggedTrackIds }
                        .forEach { persist(it) }
                }

                val canFreeze = tracked.isNotEmpty()
                if (_uiState.value.canFreezeSortScene != canFreeze) {
                    _uiState.update { it.copy(canFreezeSortScene = canFreeze) }
                }
            },
            onLearn = { _, _, _ ->
                // Nothing is chosen here any more (SCRUM-102). Frames only
                // decide what *could* be asked about; the user decides when,
                // by tapping Freeze. All this does is keep the eligible set
                // current -- a state read plus at most one update, no
                // suspending work, so it never stalls camera analysis.
                //
                // A frozen scene is not disturbed: once a snapshot exists the
                // live stream has no say over it until the quiz is done.
                tracked
                    .filterNot { it.isHeld }
                    .filter { it.confidence >= CONFIDENCE_THRESHOLD }
                    .forEach { learnEligibleTrackIds += it.trackId }

                val canFreeze = tracked.any { it.trackId in learnEligibleTrackIds }
                if (_uiState.value.canFreezeScene != canFreeze) {
                    _uiState.update { it.copy(canFreezeScene = canFreeze) }
                }
            },
        )

        _uiState.update {
            it.copy(
                detections = tracked.stampLogged(),
                frameWidth = if (frameWidth > 0) frameWidth else it.frameWidth,
                frameHeight = if (frameHeight > 0) frameHeight else it.frameHeight,
                inferenceFps = measuredFps ?: it.inferenceFps,
            )
        }
    }

    /**
     * The camera's own delivery rate, reported once a second by the analyzer.
     *
     * Called on the CameraX analyzer thread rather than the main one, which is
     * safe here only because a [MutableStateFlow] update is atomic; do not grow
     * this into anything that reads state and then writes it.
     */
    fun onPreviewFps(fps: Int) {
        _uiState.update { it.copy(previewFps = fps) }
    }

    fun setMode(mode: ScanMode) {
        modeRouter.setMode(mode)
        _uiState.update {
            if (mode == ScanMode.LEARN) {
                // Entering the Quiz abandons a frozen Sort scene for the same
                // reason the reverse does below: whichever still is left
                // behind would cover the other mode's live preview on return.
                it.copy(mode = mode, scanSnapshot = null)
            } else {
                // Leaving the Quiz abandons a frozen scene, as Back to camera
                // does. The screen draws the still over the camera whenever a
                // snapshot exists, so one left behind would cover Sort's live
                // preview -- and come back stale on the next visit.
                it.copy(mode = mode, learnSnapshot = null)
            }
        }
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
    /**
     * Freezes the scene and turns everything confidently in it into a question
     * (SCRUM-102).
     *
     * The boxes come from the tracker, so they are the settled positions
     * rather than one frame's raw output. [image] is captured by the screen
     * from its own preview and handed over -- the ViewModel has no view to
     * read -- and is kept here so it survives a rotation alongside the
     * questions it belongs to.
     *
     * A tap with nothing eligible does nothing; the button is disabled in that
     * state, and this is the second line of defence rather than the first.
     */
    fun freezeScene(image: ImageBitmap?) {
        if (_uiState.value.learnSnapshot != null) return

        val state = _uiState.value
        val targets = state.detections.filter { it.trackId in learnEligibleTrackIds }
        if (targets.isEmpty() || state.frameWidth <= 0 || state.frameHeight <= 0) return

        _uiState.update {
            it.copy(
                learnSnapshot = LearnSnapshot(
                    image = image,
                    frameWidth = it.frameWidth,
                    frameHeight = it.frameHeight,
                    targets = targets,
                ),
            )
        }
    }

    /** Abandons the frozen scene and returns to the live camera. */
    fun exitSnapshot() {
        _uiState.update { it.copy(learnSnapshot = null) }
    }

    /**
     * Freezes Sort/Quick Mode's current scene (WBS 2.6.x): every object
     * currently tracked, not only the confident ones -- see [ScanSnapshot]'s
     * doc for why that differs from the Quiz's [freezeScene]. A tap with
     * nothing in view does nothing; the button is disabled in that state,
     * and this is the second line of defence rather than the first.
     */
    fun freezeSortScene(image: ImageBitmap?) {
        if (_uiState.value.scanSnapshot != null) return

        val state = _uiState.value
        if (state.detections.isEmpty() || state.frameWidth <= 0 || state.frameHeight <= 0) return

        _uiState.update {
            it.copy(
                scanSnapshot = ScanSnapshot(
                    image = image,
                    frameWidth = it.frameWidth,
                    frameHeight = it.frameHeight,
                    detections = it.detections,
                ),
            )
        }
    }

    /** The Freeze button's other half: drops the frozen scene and returns to the live camera. */
    fun unfreezeSortScene() {
        _uiState.update { it.copy(scanSnapshot = null) }
    }

    fun submitLearnGuess(guess: WasteCategory) {
        val snapshot = _uiState.value.learnSnapshot ?: return
        if (snapshot.reveal != null) return
        val target = snapshot.current?.asDetection() ?: return

        val result = LearnGuessResult(target = target, guess = guess)
        _uiState.update { it.copy(learnSnapshot = snapshot.copy(reveal = result)) }

        viewModelScope.launch(ioDispatcher) {
            repository.record(
                ScanRecord(
                    label = target.label,
                    confidence = target.confidence,
                    capturedAt = Instant.now(clock),
                    modelVersion = detector.modelVersion,
                    // A Learn Mode record is the one case where the user guessed,
                    // so it carries the outcome and is stamped LEARN to keep it
                    // distinguishable from a Quick Mode auto-scan (WBS 2.6 / FR8).
                    mode = ScanMode.LEARN,
                    correctness = result.correct,
                )
            )
        }
    }

    /**
     * Dismisses the reveal and unlocks the target, so the next confident
     * detection becomes the following question.
     */
    /**
     * Closes the guidance and moves to the next object in the frozen scene,
     * or back to the live camera once they have all been answered.
     */
    fun dismissLearnReveal() {
        val snapshot = _uiState.value.learnSnapshot ?: return
        val advanced = snapshot.copy(index = snapshot.index + 1, reveal = null)
        _uiState.update {
            it.copy(learnSnapshot = if (advanced.isFinished) null else advanced)
        }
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
     * Manual save from the detection card, for an object the auto-save left
     * alone because its confidence was too low. Locks the track exactly as
     * auto-save does, so a later high-confidence frame of the same object
     * cannot add a second row -- and a second press does nothing.
     *
     * The boxes are left on screen. They used to be cleared here to dismiss the
     * card, but the card now reads the logged state instead, and the next frame
     * would have redrawn the boxes ~66ms later anyway.
     */
    /**
     * Navigates to the Trashpedia detail screen for one detection (WBS 2.6.x):
     * an exact match on [label] (the raw model label) if the offline lookup
     * has one, else its coarse-category fallback, else nothing happens --
     * there is nothing wrong with the scan, the seed data just has nothing
     * filed for that category yet.
     */
    fun showTrashpediaGuidance(label: String, category: WasteCategory) {
        viewModelScope.launch(ioDispatcher) {
            val guidance = trashpediaRepository.findForDetection(label, category)
            if (guidance != null) {
                trashpediaNavigationChannel.send(guidance.id)
            }
        }
    }

    fun saveDetection(tracked: TrackedDetection) {
        if (tracked.trackId in loggedTrackIds) return
        persist(tracked)
        _uiState.update { it.copy(detections = it.detections.stampLogged()) }
    }

    /**
     * Dev-only stand-in until the camera pipeline feeds real frames through
     * [WasteDetector]. Every press lands on the same box, so the tracker sees
     * one object however many times it is pressed: the first press logs, the
     * rest do not. That is the de-duplication doing its job, not a bug.
     */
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
     * Writes one object to the database and locks its track. Shared by the
     * auto and manual paths so neither can duplicate the other.
     *
     * The lock is taken **synchronously, before the write is scheduled**. The
     * next analysed frame is ~66ms away and will ask about this same id; if the
     * lock waited for the IO coroutine it would lose that race and the second
     * frame would insert a second row.
     */
    private fun persist(tracked: TrackedDetection) {
        loggedTrackIds += tracked.trackId
        // Emitted here rather than after the insert: G2's whole premise is that
        // the reward lands at the moment of the action. Waiting for the row id
        // would put a disk write between the user's action and their feedback,
        // and a scan the database later rejected is not a scan the user should
        // have been congratulated for -- but that failure is already loud
        // elsewhere, and a flourish arriving 40ms late is the worse trade.
        awardChannel.trySend(
            ScanAward(
                trackId = tracked.trackId,
                boundingBox = tracked.boundingBox,
                points = UserState.XP_PER_SCAN,
            )
        )
        viewModelScope.launch(ioDispatcher) {
            val record = buildRecord(tracked)
            val id = repository.record(record)
            val saved = record.copy(id = id)
            undoableTracks[id] = tracked.trackId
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
            undoableTracks.remove(saved.id)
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

        // Undoing takes the row away, so the lock that row justified has to go
        // with it. Without this the object would sit in front of the camera
        // still marked logged and refuse to be scanned again -- the user would
        // have to physically move it out of frame and back to undo their undo.
        undoableTracks.remove(record.id)?.let { trackId -> loggedTrackIds -= trackId }

        _uiState.update {
            it.copy(
                pendingUndos = it.pendingUndos.filterNot { pending -> pending.id == record.id },
                lastSaved = it.lastSaved?.takeUnless { last -> last.id == record.id },
                detections = it.detections.stampLogged(),
            )
        }
        viewModelScope.launch(ioDispatcher) {
            repository.undo(record)
        }
    }

    private fun List<TrackedDetection>.stampLogged(): List<TrackedDetection> =
        map { it.copy(isLogged = it.trackId in loggedTrackIds) }

    private fun buildRecord(tracked: TrackedDetection) = ScanRecord(
        label = tracked.label,
        confidence = tracked.confidence,
        capturedAt = Instant.now(clock),
        modelVersion = detector.modelVersion,
        // Quick Mode never asks the user anything, so it stamps QUICK and leaves
        // correctness null -- the pair that distinguishes an auto-scan from a
        // Learn Mode guess once the row is read back (WBS 2.6 / FR8).
        mode = ScanMode.QUICK,
        correctness = null,
    )

    companion object {
        /** Minimum confidence for a detection to be persisted automatically. */
        const val CONFIDENCE_THRESHOLD = 0.85f

        /** Averaging window for the inference-rate readout. */
        const val FPS_WINDOW_MILLIS = 1000L

        /**
         * How long an auto-saved record stays undoable (WBS 2.4.2's
         * "5-second undo affordance").
         */
        val UNDO_WINDOW: Duration = 5.seconds

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                ScanViewModel(
                    repository = app.container.scanHistoryRepository,
                    detector = app.container.wasteDetector,
                    userRepository = app.container.userRepository,
                    scanModePreferences = app.container.scanModePreferences,
                    trashpediaRepository = app.container.trashpediaRepository,
                )
            }
        }
    }
}
