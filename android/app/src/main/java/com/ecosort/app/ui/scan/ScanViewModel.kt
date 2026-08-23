package com.ecosort.app.ui.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ScanUiState(
    val detections: List<Detection> = emptyList(),
    val lastSaved: ScanRecord? = null,
    /** Total number of scan records persisted to the local database. */
    val savedCount: Int = 0,
    /**
     * Size of the analysed camera frame the current [detections] were measured
     * in. Zero until the first frame arrives, which is also how the Scan screen
     * knows the camera has not produced anything yet.
     */
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
)

class ScanViewModel(
    private val repository: ScanHistoryRepository,
    private val detector: WasteDetector,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemUTC(),
    private val cooldown: Duration = DEFAULT_COOLDOWN,
    private val detectionHold: Duration = DEFAULT_DETECTION_HOLD,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

    /** Label -> epoch millis of the last auto-persisted record; drives de-duplication. */
    private val lastAutoSavedAt = mutableMapOf<String, Long>()

    /** Epoch millis of the last frame that found anything; 0 before the first. */
    private var lastSightingAt = 0L

    init {
        // Live persisted row count, derived from the repository's record stream.
        viewModelScope.launch {
            repository.records
                .map { it.size }
                .distinctUntilChanged()
                .collect { count -> _uiState.update { it.copy(savedCount = count) } }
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
        if (detections.isNotEmpty()) lastSightingAt = now
        val holdingLastSighting = detections.isEmpty() &&
            now - lastSightingAt < detectionHold.inWholeMilliseconds

        _uiState.update {
            it.copy(
                detections = if (holdingLastSighting) it.detections else detections,
                frameWidth = if (frameWidth > 0) frameWidth else it.frameWidth,
                frameHeight = if (frameHeight > 0) frameHeight else it.frameHeight,
            )
        }
        detections
            .filter { it.confidence >= CONFIDENCE_THRESHOLD }
            .forEach { autoSave(it) }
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
            _uiState.update { it.copy(lastSaved = record.copy(id = id)) }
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

        /** Per-label window during which repeat detections are not re-persisted. */
        val DEFAULT_COOLDOWN: Duration = 4.seconds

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
                )
            }
        }
    }
}
