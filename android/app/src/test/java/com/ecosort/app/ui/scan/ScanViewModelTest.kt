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

    /**
     * The model runs over every second frame and misses the odd one between,
     * so an empty frame is usually a gap rather than news. Clearing on the
     * first one makes a steady object flicker.
     *
     * The hold is counted in frames rather than milliseconds, because the gap
     * being bridged is a sampling gap -- see [BoxTracker].
     */
    @Test
    fun aMissedFrameKeepsTheLastBoxes() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(listOf("glass"), viewModel.uiState.value.detections.map { it.label })
    }

    /** Held, not pinned: point the camera away and the boxes have to go. */
    @Test
    fun enoughMissedFramesClearTheBoxes() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        repeat(BoxTracker.DEFAULT_MAX_MISSED_FRAMES + 1) {
            viewModel.onDetections(emptyList(), 640, 480)
        }

        assertEquals(emptyList<String>(), viewModel.uiState.value.detections.map { it.label })
    }

    /**
     * The tracker is what the Scan screen now draws from, so the id has to
     * reach the UI and stay put while the object does.
     */
    @Test
    fun aSteadyObjectKeepsOneTrackIdAcrossFrames() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        val first = viewModel.uiState.value.detections.single().trackId
        repeat(10) {
            viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        }

        assertEquals(1, viewModel.uiState.value.detections.size)
        assertEquals(first, viewModel.uiState.value.detections.single().trackId)
    }

    /**
     * Same position, new label: the model changed its mind about one object
     * rather than the object being swapped, so the box is relabelled in place.
     */
    @Test
    fun aNewLabelInTheSamePlaceRelabelsTheTrack() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        val trackId = viewModel.uiState.value.detections.single().trackId
        viewModel.onDetections(emptyList(), 640, 480)
        viewModel.onDetections(listOf(detection("metal", confidence = 0.5f)), 640, 480)

        assertEquals(listOf("metal"), viewModel.uiState.value.detections.map { it.label })
        assertEquals(trackId, viewModel.uiState.value.detections.single().trackId)
    }

    /**
     * The hold is a drawing decision. Persisting a record for a frame that
     * detected nothing would be inventing data.
     */
    @Test
    fun heldBoxesAreNotPersistedAgain() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.9f)), 640, 480)
        assertEquals(1, repository.records.first().size)

        // Well past the auto-save cooldown, so a second insert would be allowed
        // if the held box were being treated as a fresh sighting.
        clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(1, repository.records.first().size)
    }

    /** The analysed frame size has to survive a frame that found nothing. */
    @Test
    fun emptyFrameStillReportsItsSize() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(640, viewModel.uiState.value.frameWidth)
        assertEquals(480, viewModel.uiState.value.frameHeight)
    }

    /**
     * The inference rate is the >=15 FPS half of NFR2, so it has to be a real
     * count over a real window rather than a smoothed guess.
     */
    @Test
    fun inferenceRate_isReportedOnceAWindowHasElapsed() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Fifteen results inside the same millisecond: the window has not
        // closed, so there is nothing honest to report yet.
        repeat(15) { viewModel.onDetections(emptyList(), 640, 480) }
        assertEquals(0, viewModel.uiState.value.inferenceFps)

        clock.now = clock.now.plusMillis(ScanViewModel.FPS_WINDOW_MILLIS)
        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(16, viewModel.uiState.value.inferenceFps)
    }

    /**
     * The preview rate is the >=30 FPS half of NFR2 and is measured in the
     * analyzer, before sampling drops anything. It has to reach the UI as its
     * own number: folded into [ScanUiState.inferenceFps] there would be no way
     * to tell a slow camera apart from a slow model.
     */
    @Test
    fun previewRate_isReportedSeparatelyFromTheInferenceRate() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onPreviewFps(30)

        assertEquals(30, viewModel.uiState.value.previewFps)
        assertEquals(0, viewModel.uiState.value.inferenceFps)
    }

    /** Analysed frames move the inference rate and must leave the camera's alone. */
    @Test
    fun analysedFrames_doNotChangeThePreviewRate() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onPreviewFps(30)
        repeat(15) { viewModel.onDetections(emptyList(), 640, 480) }
        clock.now = clock.now.plusMillis(ScanViewModel.FPS_WINDOW_MILLIS)
        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(30, viewModel.uiState.value.previewFps)
        assertEquals(16, viewModel.uiState.value.inferenceFps)
    }

    /** simulateDetection() is a button press, not a frame; it must not show up as a frame rate. */
    @Test
    fun simulatedDetections_doNotCountTowardsTheInferenceRate() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        repeat(5) { viewModel.simulateDetection() }
        clock.now = clock.now.plusMillis(ScanViewModel.FPS_WINDOW_MILLIS)
        viewModel.simulateDetection()

        assertEquals(0, viewModel.uiState.value.inferenceFps)
    }

    @Test
    fun detectionCount_followsWhatTheOverlayDraws() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(
            listOf(detection("glass", 0.4f), detection("paper", 0.4f)),
            640,
            480,
        )

        assertEquals(2, viewModel.uiState.value.detectionCount)
    }

    @Test
    fun mode_startsQuickAndSwitchesToLearn() = runTest {
        val viewModel = viewModel()

        assertEquals(ScanMode.QUICK, viewModel.uiState.value.mode)

        viewModel.setMode(ScanMode.LEARN)

        assertEquals(ScanMode.LEARN, viewModel.uiState.value.mode)
    }
}
