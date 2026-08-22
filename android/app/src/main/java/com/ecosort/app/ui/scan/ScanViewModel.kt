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
)

class ScanViewModel(
    private val repository: ScanHistoryRepository,
    private val detector: WasteDetector,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemUTC(),
    private val cooldown: Duration = DEFAULT_COOLDOWN,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

    /** Label -> epoch millis of the last auto-persisted record; drives de-duplication. */
    private val lastAutoSavedAt = mutableMapOf<String, Long>()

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
     * Entry point for the CameraX analyzer once it exists: push each analyzed
     * frame's detections here and the UI follows. High-confidence detections
     * are auto-persisted, subject to the per-label cooldown window.
     */
    fun onDetections(detections: List<Detection>) {
        _uiState.update { it.copy(detections = detections) }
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
