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
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ScanUiState(
    val detections: List<Detection> = emptyList(),
    val lastSaved: ScanRecord? = null,
)

class ScanViewModel(
    private val repository: ScanHistoryRepository,
    private val detector: WasteDetector,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

    /**
     * Entry point for the CameraX analyzer once it exists: push each analyzed
     * frame's detections here and the UI follows.
     */
    fun onDetections(detections: List<Detection>) {
        _uiState.update { it.copy(detections = detections) }
    }

    fun saveDetection(detection: Detection) {
        viewModelScope.launch {
            val record = ScanRecord(
                label = detection.label,
                confidence = detection.confidence,
                capturedAt = Instant.now(),
                modelVersion = detector.modelVersion,
            )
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

    companion object {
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
