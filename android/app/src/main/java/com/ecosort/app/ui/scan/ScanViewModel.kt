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
import com.ecosort.app.model.TrackedDetection
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * How the Scan tab behaves once something is recognised.
 *
 * QUICK reports and gets out of the way; LEARN is the guess-then-reveal loop
 * that [ScanRecord.correctness] already has a column for. Only the mode itself
 * lives here -- the Learn interaction is SCRUM-93.
 */
enum class ScanMode { QUICK, LEARN }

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
) {
    /** Boxes currently on screen, which is what the badge reports. */
    val detectionCount: Int get() = detections.size
}

class ScanViewModel(
    private val repository: ScanHistoryRepository,
    private val detector: WasteDetector,
    private val userRepository: UserRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemUTC(),
    private val tracker: BoxTracker = BoxTracker(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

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

    // Inference rate is counted over a whole second rather than from the gap
    // between two results. The gap swings far too much to read: sampling, the
    // busy-drop and thermal throttling all move it frame to frame.
    private var fpsWindowStartAt = 0L
    private var resultsInWindow = 0

    init {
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
        loggedTrackIds.retainAll(
            tracked.filterNot { it.hasLeftFrame }.mapTo(HashSet()) { it.trackId },
        )

        // Persisted before the state update, so the very frame that logs an
        // object also draws it as logged. The reverse order would show a bare
        // box for one frame and then the badge -- a flicker on every scan.
        tracked
            .filterNot { it.isHeld }
            .filter { it.confidence >= CONFIDENCE_THRESHOLD }
            .filterNot { it.trackId in loggedTrackIds }
            .forEach { persist(it) }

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
        _uiState.update { it.copy(mode = mode) }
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
        viewModelScope.launch(ioDispatcher) {
            val record = buildRecord(tracked)
            val id = repository.record(record)
            _uiState.update { it.copy(lastSaved = record.copy(id = id)) }
        }
    }

    private fun List<TrackedDetection>.stampLogged(): List<TrackedDetection> =
        map { it.copy(isLogged = it.trackId in loggedTrackIds) }

    private fun buildRecord(tracked: TrackedDetection) = ScanRecord(
        label = tracked.label,
        confidence = tracked.confidence,
        capturedAt = Instant.now(clock),
        modelVersion = detector.modelVersion,
    )

    companion object {
        /** Minimum confidence for a detection to be persisted automatically. */
        const val CONFIDENCE_THRESHOLD = 0.85f

        /** Averaging window for the inference-rate readout. */
        const val FPS_WINDOW_MILLIS = 1000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                ScanViewModel(
                    repository = app.container.scanHistoryRepository,
                    detector = app.container.wasteDetector,
                    userRepository = app.container.userRepository,
                )
            }
        }
    }
}
