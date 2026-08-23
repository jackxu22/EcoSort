package com.ecosort.app.ui.scan

import android.graphics.Bitmap
import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeScanHistoryRepository
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.ScanRecord
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScanViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Controllable clock so cooldown windows can be advanced deterministically. */
    private class MutableClock(start: Instant) : Clock() {
        var now: Instant = start
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val clock = MutableClock(Instant.parse("2026-08-22T10:00:00Z"))
    private val repository = FakeScanHistoryRepository()
    private val detector = object : WasteDetector {
        override val modelVersion: String = "stub-v0"
        override suspend fun detect(image: Bitmap): List<Detection> = emptyList()
    }

    private fun viewModel() = ScanViewModel(
        repository = repository,
        detector = detector,
        ioDispatcher = UnconfinedTestDispatcher(),
        clock = clock,
    )

    private fun detection(label: String, confidence: Float) = Detection(
        label = label,
        confidence = confidence,
        boundingBox = NormalizedBox(0.25f, 0.25f, 0.75f, 0.75f),
    )

    @Test
    fun highConfidenceDetection_isAutoPersisted() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        val records = repository.records.first()
        assertEquals(1, records.size)
        assertEquals("plastic", records.single().label)
        assertEquals("stub-v0", records.single().modelVersion)
        assertEquals("plastic", viewModel.uiState.value.lastSaved?.label)
    }

    @Test
    fun lowConfidenceDetection_isIgnored() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)))

        // UI still shows the detection box, but nothing reaches the repository.
        assertEquals(listOf("glass"), viewModel.uiState.value.detections.map { it.label })
        assertEquals(emptyList<ScanRecord>(), repository.records.first())
        assertNull(viewModel.uiState.value.lastSaved)
    }

    @Test
    fun duplicateDetectionWithinCooldown_insertsOnlyOnce() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f)))
        // Consecutive frames of the same object fall inside the cooldown window.
        viewModel.onDetections(listOf(detection("metal", confidence = 0.92f)))
        viewModel.onDetections(listOf(detection("metal", confidence = 0.95f)))

        assertEquals(1, repository.records.first().size)

        // After the cooldown expires the same label is persisted again.
        clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f)))

        assertEquals(2, repository.records.first().size)
    }

    @Test
    fun savedCount_tracksPersistedRecords() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        assertEquals(0, viewModel.uiState.value.savedCount)

        viewModel.onDetections(listOf(detection("paper", confidence = 0.9f)))
        assertEquals(1, viewModel.uiState.value.savedCount)

        clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
        viewModel.onDetections(listOf(detection("glass", confidence = 0.88f)))
        assertEquals(2, viewModel.uiState.value.savedCount)
    }

    @Test
    fun manualSaveAfterAutoSave_doesNotInsertDuplicate() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val autoSavedDetection = detection("plastic", confidence = 0.9f)
        viewModel.onDetections(listOf(autoSavedDetection))
        assertEquals(1, repository.records.first().size)

        // The card button for an auto-saved detection must not duplicate the row.
        viewModel.saveDetection(autoSavedDetection)
        assertEquals(1, repository.records.first().size)

        // Once the cooldown expires, a manual save of the same label is allowed again.
        clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
        viewModel.saveDetection(autoSavedDetection)
        assertEquals(2, repository.records.first().size)
    }

    @Test
    fun manualSave_persistsLowConfidenceAndReservesCooldown() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Below the threshold nothing auto-saves; the manual path persists it.
        viewModel.onDetections(listOf(detection("paper", confidence = 0.5f)))
        assertEquals(0, repository.records.first().size)
        viewModel.saveDetection(detection("paper", confidence = 0.5f))
        assertEquals(0.5f, repository.records.first().single().confidence)
        assertEquals("paper", viewModel.uiState.value.lastSaved?.label)

        // The manual save reserved the label: an immediate high-confidence frame
        // of the same label must not insert a second row.
        viewModel.onDetections(listOf(detection("paper", confidence = 0.9f)))
        assertEquals(1, repository.records.first().size)

        // After the cooldown the label can be persisted again.
        clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
        viewModel.onDetections(listOf(detection("paper", confidence = 0.9f)))
        assertEquals(2, repository.records.first().size)
    }
}
