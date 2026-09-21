package com.ecosort.app.ui.scan

import android.graphics.Bitmap
import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeScanHistoryRepository
import com.ecosort.app.data.FakeUserRepository
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
import com.ecosort.app.model.GamificationTier
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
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

    /**
     * Pinned like every other day-boundary test in the suite: the fake ledger
     * folds a scan into the profile with this zone, and `ZoneId.systemDefault()`
     * would make the streak half of the profile depend on where CI happens to be.
     */
    private val zone = ZoneId.of("Asia/Kuala_Lumpur")

    private val userRepository = FakeUserRepository()

    // Wired the way RoomScanLedger is: recording a scan folds it into the
    // profile, which is the only thing that can move a level and therefore the
    // only thing that can raise a celebration.
    private val repository = FakeScanHistoryRepository(
        onRecorded = { scan -> userRepository.foldScan(scan, zone) },
    )

    private val detector = object : WasteDetector {
        override val modelVersion: String = "stub-v0"
        override suspend fun detect(image: Bitmap): List<Detection> = emptyList()
    }

    private fun viewModel() = ScanViewModel(
        repository = repository,
        detector = detector,
        userRepository = userRepository,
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

    // --- level-up celebration (SCRUM-62) --------------------------------------

    /**
     * Tier 1 ends at 100 XP, so a profile sitting ten short crosses into
     * Recycling Scout on the second scan and not the first. Asserting the empty
     * list in between is the point: an event that fires for XP movement rather
     * than for a tier change would celebrate every single scan.
     */
    @Test
    fun crossingATierBoundary_emitsTheNewTierOnce() = runTest {
        val viewModel = viewModel()
        val celebrations = mutableListOf<GamificationTier>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.levelUpEvents.toList(celebrations)
        }

        userRepository.upsertUserState(
            UserState(
                userId = userRepository.currentUserId,
                accumulatedXp = 90,
                currentLevel = 1,
            )
        )
        assertEquals(emptyList<GamificationTier>(), celebrations)

        // 100 XP: the last rung of Eco Novice, so still nothing to celebrate.
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        assertEquals(emptyList<GamificationTier>(), celebrations)

        clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
        viewModel.onDetections(listOf(detection("glass", confidence = 0.9f)))

        assertEquals(listOf(GamificationTier.RECYCLING_SCOUT), celebrations)
        assertEquals(110, userRepository.currentUserState().accumulatedXp)
    }

    /** The celebration must not become a per-scan popup. */
    @Test
    fun scanningWithoutCrossingATier_celebratesNothing() = runTest {
        val viewModel = viewModel()
        val celebrations = mutableListOf<GamificationTier>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.levelUpEvents.toList(celebrations)
        }

        repeat(3) { index ->
            if (index > 0) {
                clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
            }
            viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        }

        assertEquals(3 * UserState.XP_PER_SCAN, userRepository.currentUserState().accumulatedXp)
        assertEquals(GamificationTier.ECO_NOVICE, userRepository.currentUserState().tier)
        assertEquals(emptyList<GamificationTier>(), celebrations)
    }

    /**
     * Signing in swaps the profile under the stream. An account that is already a
     * Waste Warrior on another device has a level the user did not just earn
     * here, so it sets the baseline instead of popping a dialog on the Scan tab.
     */
    @Test
    fun switchingProfile_setsABaselineInsteadOfCelebrating() = runTest {
        val viewModel = viewModel()
        val celebrations = mutableListOf<GamificationTier>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.levelUpEvents.toList(celebrations)
        }

        userRepository.upsertUserState(
            UserState(userId = "uid-1", accumulatedXp = 500, currentLevel = 3)
        )
        userRepository.signIn("uid-1")

        assertEquals(500, userRepository.currentUserState().accumulatedXp)
        assertEquals(emptyList<GamificationTier>(), celebrations)

        // Only a promotion earned after the switch celebrates -- and 510 XP is
        // still inside Waste Warrior (301-700), so this one does not either.
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        assertEquals(GamificationTier.WASTE_WARRIOR, userRepository.currentUserState().tier)
        assertEquals(emptyList<GamificationTier>(), celebrations)
    }

    /**
     * One scan is worth [UserState.XP_PER_SCAN], so ten of them cross the whole
     * first tier: the ladder is reachable in a single session, which is what the
     * tier widths were retuned for.
     */
    @Test
    fun aFullFirstTier_isReachableInTenScans() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        repeat(10) { index ->
            if (index > 0) {
                clock.now = clock.now.plusSeconds(ScanViewModel.DEFAULT_COOLDOWN.inWholeSeconds + 1)
            }
            viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        }

        val profile = userRepository.currentUserState()
        assertEquals(100, profile.accumulatedXp)
        assertEquals(GamificationTier.ECO_NOVICE, profile.tier)
        assertEquals(1, profile.xpToNextLevel)
    }
}
