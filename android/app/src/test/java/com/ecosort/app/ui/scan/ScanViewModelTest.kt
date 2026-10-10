package com.ecosort.app.ui.scan

import android.graphics.Bitmap
import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeScanHistoryRepository
import com.ecosort.app.data.FakeUserRepository
import com.ecosort.app.data.TrashpediaRepository
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.model.Detection
import com.ecosort.app.model.GamificationTier
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScanViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Controllable clock so the frame-rate windows can be advanced deterministically. */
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
        onUndone = { scan -> userRepository.unfoldScan(scan) },
    )

    private val detector = object : WasteDetector {
        override val modelVersion: String = "stub-v0"
        override suspend fun detect(image: Bitmap): List<Detection> = emptyList()
    }

    private val scanModePreferences = FakeScanModePreferences()

    // Returns null for every lookup: no test in this file exercises the
    // Trashpedia navigation event itself (that is
    // RoomTrashpediaRepositoryTest's job) -- this just satisfies the
    // constructor.
    private val trashpediaRepository = object : TrashpediaRepository {
        override suspend fun findForDetection(modelLabel: String, category: WasteCategory) = null
        override suspend fun findById(id: String) = null
        override suspend fun findAllDetectable() = emptyList<com.ecosort.app.model.TrashpediaItem>()
    }

    private fun viewModel(
        ioDispatcher: CoroutineDispatcher = UnconfinedTestDispatcher(),
        tracker: BoxTracker = BoxTracker(),
    ) = ScanViewModel(
        repository = repository,
        detector = detector,
        userRepository = userRepository,
        scanModePreferences = scanModePreferences,
        trashpediaRepository = trashpediaRepository,
        ioDispatcher = ioDispatcher,
        clock = clock,
        tracker = tracker,
    )

    /** One object, always in the same place: consecutive calls are the same track. */
    private fun detection(
        label: String,
        confidence: Float,
        box: NormalizedBox = NormalizedBox(0.25f, 0.25f, 0.75f, 0.75f),
    ) = Detection(label = label, confidence = confidence, boundingBox = box)

    /**
     * Three mutually non-overlapping boxes, for tests that need two or three
     * genuinely *distinct* objects in frame.
     *
     * Position is what makes objects distinct now (SCRUM-100), not the label:
     * two sightings in the same place are one object the detector has changed
     * its mind about, however different their labels. Tests that want separate
     * rows therefore have to put their objects in separate places.
     */
    private val elsewhere = NormalizedBox(0.8f, 0.8f, 0.95f, 0.95f)
    private val elsewhereAgain = NormalizedBox(0.05f, 0.8f, 0.2f, 0.95f)

    /**
     * Takes every object out of view for long enough that the tracker drops
     * it, so the next sighting is a new object with a new id. This is how the
     * tests say "a different scan" now that nothing is keyed on the clock.
     */
    private fun ScanViewModel.clearView() {
        repeat(BoxTracker.DEFAULT_MAX_MISSED_FRAMES + 1) { onDetections(emptyList()) }
    }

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
        // A Quick Mode auto-scan answers no quiz, so it is stamped QUICK and
        // leaves correctness null -- the pair that distinguishes it from a
        // Learn Mode guess once the row is read back (WBS 2.6 / FR8).
        assertEquals(ScanMode.QUICK, records.single().mode)
        assertNull(records.single().correctness)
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
        assertFalse(viewModel.uiState.value.detections.single().isLogged)
        assertEquals(emptyList<ScanRecord>(), repository.records.first())
        assertNull(viewModel.uiState.value.lastSaved)
    }

    // --- de-duplication by track (SCRUM-100) -----------------------------------

    /**
     * The headline acceptance criterion: a bottle held in front of the camera
     * for ten seconds at fifteen analysed frames a second is one row, not a
     * hundred and fifty. Confidence is jittered so the test cannot pass by
     * accident on value equality.
     */
    @Test
    fun aSteadyObjectIsPersistedExactlyOnce() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        repeat(150) { frame ->
            val confidence = 0.86f + (frame % 10) / 100f
            viewModel.onDetections(listOf(detection("metal", confidence = confidence)))
        }

        assertEquals(1, repository.records.first().size)
    }

    /**
     * The label cooldown this replaces had a bug this test would have caught:
     * two bottles side by side share a label, so it logged one of them and
     * silently swallowed the other. Objects are identified by where they are,
     * not by what they are.
     */
    @Test
    fun twoObjectsWithTheSameLabelAreBothPersisted() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(
            listOf(
                detection("plastic", confidence = 0.9f),
                detection("plastic", confidence = 0.9f, box = elsewhere),
            ),
        )

        assertEquals(2, repository.records.first().size)
    }

    /** Second acceptance criterion: take it away, bring it back, it scans again. */
    @Test
    fun anObjectThatLeavesAndReturnsIsPersistedAgain() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f)))
        assertEquals(1, repository.records.first().size)

        viewModel.clearView()
        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f)))

        assertEquals(2, repository.records.first().size)
    }

    /**
     * Briefly lost is not gone. Five missed frames is a third of a second of
     * the detector blinking, and the object is still there: it must not be
     * logged a second time when the detector picks it back up.
     */
    @Test
    fun anObjectBrieflyLostIsNotPersistedAgain() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f)))
        repeat(BoxTracker.DEFAULT_MAX_MISSED_FRAMES) { viewModel.onDetections(emptyList()) }
        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f)))

        assertEquals(1, repository.records.first().size)
    }

    /**
     * The "viewfinder exit" half of the release rule. The tracker carries a
     * moving object past the frame edge; once the whole box is outside, the
     * object has left and its id is released even though the tracker still
     * holds the track. A generous miss budget keeps expiry out of the picture
     * so this exercises the exit rule alone -- in practice the two usually
     * agree within a few frames, since nothing the detector returns can
     * overlap a box that is entirely off-screen.
     */
    @Test
    fun anObjectCarriedOutOfFrameIsReleased() = runTest {
        val viewModel = viewModel(tracker = BoxTracker(maxMissedFrames = 50, smoothing = 1f))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Moving right at 0.2 of the frame per analysed frame.
        viewModel.onDetections(listOf(detection("metal", 0.9f, NormalizedBox(0.3f, 0.3f, 0.9f, 0.7f))))
        viewModel.onDetections(listOf(detection("metal", 0.9f, NormalizedBox(0.5f, 0.3f, 1.0f, 0.7f))))
        assertEquals(1, repository.records.first().size)
        assertTrue(viewModel.uiState.value.detections.single().isLogged)

        // Coasts to left = 0.7, 0.9, 1.1: fully outside on the third frame,
        // and released on that same frame while the track itself lives on.
        repeat(3) { viewModel.onDetections(emptyList()) }
        val gone = viewModel.uiState.value.detections.single()
        assertTrue(gone.hasLeftFrame)
        assertFalse(gone.isLogged)

        // Back in frame from the same side. It cannot overlap the off-screen
        // box, so it is a new object -- and it logs.
        viewModel.onDetections(listOf(detection("metal", 0.9f, NormalizedBox(0.6f, 0.3f, 1.0f, 0.7f))))
        assertEquals(2, repository.records.first().size)
    }

    // --- immediate reward (WBS 2.5.4, SCRUM-67) -------------------------------

    /**
     * Goal G2's premise: the payout lands on the object that earned it, at the
     * moment it earns it. The box travels with the event because the track
     * keeps moving afterwards and the reward belongs where the scan happened.
     */
    @Test
    fun aLoggedObject_emitsAnAwardAtItsOwnBox() = runTest {
        val viewModel = viewModel()
        val awards = mutableListOf<ScanAward>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.scanAwards.toList(awards)
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f, box = elsewhere)))

        val award = awards.single()
        assertEquals(elsewhere, award.boundingBox)
        assertEquals(UserState.XP_PER_SCAN, award.points)
        assertEquals(viewModel.uiState.value.detections.single().trackId, award.trackId)
    }

    /**
     * One object, one reward -- the de-duplication and the celebration have to
     * agree. A reward per frame would be a hundred and fifty of them for one
     * bottle, which is the bug SCRUM-100 exists to prevent wearing a costume.
     */
    @Test
    fun aSteadyObject_isRewardedExactlyOnce() = runTest {
        val viewModel = viewModel()
        val awards = mutableListOf<ScanAward>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.scanAwards.toList(awards)
        }

        repeat(30) { viewModel.onDetections(listOf(detection("metal", confidence = 0.9f))) }

        assertEquals(1, awards.size)
    }

    /** Two objects logged in one frame are two rewards, not one. */
    @Test
    fun twoObjectsLoggedTogether_areRewardedSeparately() = runTest {
        val viewModel = viewModel()
        val awards = mutableListOf<ScanAward>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.scanAwards.toList(awards)
        }

        viewModel.onDetections(
            listOf(
                detection("plastic", confidence = 0.9f),
                detection("glass", confidence = 0.9f, box = elsewhere),
            ),
        )

        assertEquals(2, awards.size)
        assertEquals(2, awards.map { it.trackId }.distinct().size)
    }

    /** A manual save of a low-confidence object is still a scan, and still pays. */
    @Test
    fun aManualSave_isRewardedToo() = runTest {
        val viewModel = viewModel()
        val awards = mutableListOf<ScanAward>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.scanAwards.toList(awards)
        }

        viewModel.onDetections(listOf(detection("paper", confidence = 0.5f)))
        assertEquals(emptyList<ScanAward>(), awards)

        viewModel.saveDetection(viewModel.uiState.value.detections.single())

        assertEquals(UserState.XP_PER_SCAN, awards.single().points)
    }

    /** The AR badge is drawn off this flag, so it has to be set on the frame that logs. */
    @Test
    fun theLoggedStateReachesTheUiOnTheSameFrame() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        assertTrue(viewModel.uiState.value.detections.single().isLogged)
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

        viewModel.clearView()
        viewModel.onDetections(listOf(detection("glass", confidence = 0.88f)))
        assertEquals(2, viewModel.uiState.value.savedCount)
    }

    @Test
    fun manualSaveOfALoggedObject_doesNothing() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        assertEquals(1, repository.records.first().size)

        // The card button for a logged object must not duplicate the row,
        // however many times it is pressed.
        val tracked = viewModel.uiState.value.detections.single()
        viewModel.saveDetection(tracked)
        viewModel.saveDetection(tracked)
        assertEquals(1, repository.records.first().size)
    }

    @Test
    fun manualSave_persistsLowConfidenceAndLocksTheTrack() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Below the threshold nothing auto-saves; the manual path persists it.
        viewModel.onDetections(listOf(detection("paper", confidence = 0.5f)))
        assertEquals(0, repository.records.first().size)
        viewModel.saveDetection(viewModel.uiState.value.detections.single())
        assertEquals(0.5f, repository.records.first().single().confidence)
        assertEquals("paper", viewModel.uiState.value.lastSaved?.label)
        // And the card flips to "Logged" without waiting for the next frame.
        assertTrue(viewModel.uiState.value.detections.single().isLogged)

        // The manual save locked the track: the detector gaining confidence in
        // the same object must not insert a second row.
        viewModel.onDetections(listOf(detection("paper", confidence = 0.9f)))
        assertEquals(1, repository.records.first().size)

        // A new object of the same label is a new row.
        viewModel.clearView()
        viewModel.onDetections(listOf(detection("paper", confidence = 0.9f)))
        assertEquals(2, repository.records.first().size)
    }

    /**
     * The manual save path shares [ScanViewModel.buildRecord] with auto-save,
     * so it must stamp QUICK and leave correctness null just the same -- a
     * low-confidence object the user chose to keep is still a Quick Mode scan,
     * not a Learn Mode guess (WBS 2.6 / FR8).
     */
    @Test
    fun manualSave_stampsQuickModeWithNullCorrectness() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("paper", confidence = 0.5f)))
        viewModel.saveDetection(viewModel.uiState.value.detections.single())

        val saved = repository.records.first().single()
        assertEquals(ScanMode.QUICK, saved.mode)
        assertNull(saved.correctness)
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

        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(1, repository.records.first().size)
        // Still drawn, still marked logged: the badge must not blink off on a
        // frame the detector merely missed.
        assertTrue(viewModel.uiState.value.detections.single().isLogged)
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

        // Two separate places, so two objects. Two boxes in the same place are
        // now one object the detector reported twice -- see [elsewhere].
        viewModel.onDetections(
            listOf(detection("glass", 0.4f), detection("paper", 0.4f, box = elsewhere)),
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

    /** SCRUM-61: a cold start reopens on whichever mode was last chosen. */
    @Test
    fun mode_restoresWhateverWasPersisted() = runTest {
        scanModePreferences.setMode(ScanMode.LEARN)

        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        assertEquals(ScanMode.LEARN, viewModel.uiState.value.mode)
    }

    /** SCRUM-61: a user-initiated switch writes through so the next cold start finds it. */
    @Test
    fun setMode_writesThroughToPreferences() = runTest {
        val viewModel = viewModel()

        viewModel.setMode(ScanMode.LEARN)

        assertEquals(ScanMode.LEARN, scanModePreferences.stored.value)
    }

    /**
     * SCRUM-54's whole point: a real camera feed left running behind Learn
     * Mode must not silently write Quick-style auto-saved records. Quick Mode
     * right after must still work -- proving the router recovers cleanly
     * rather than latching into a broken state.
     */
    @Test
    fun learnMode_suppressesAutoSaveButQuickModeStillWorksAfterSwitchingBack() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.setMode(ScanMode.LEARN)
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.95f)))
        assertEquals(0, repository.records.first().size)
        // The overlay still reflects what the camera found -- only persistence
        // is withheld in Learn Mode.
        assertEquals(listOf("plastic"), viewModel.uiState.value.detections.map { it.label })

        viewModel.setMode(ScanMode.QUICK)
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.95f)))
        assertEquals(1, repository.records.first().size)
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

        viewModel.clearView()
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
                viewModel.clearView()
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
                viewModel.clearView()
            }
            viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        }

        val profile = userRepository.currentUserState()
        assertEquals(100, profile.accumulatedXp)
        assertEquals(GamificationTier.ECO_NOVICE, profile.tier)
        assertEquals(1, profile.xpToNextLevel)
    }

    // --- zero-friction auto-log undo (WBS 2.4.2) ------------------------------

    @Test
    fun autoSavedRecord_entersPendingUndosImmediately() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        assertEquals(listOf("plastic"), viewModel.uiState.value.pendingUndos.map { it.label })
    }

    /** Several detections logged in quick succession each get their own row. */
    @Test
    fun severalDetectionsInQuickSuccession_eachGetsItsOwnPendingUndoRow() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Three separate objects, so three separate places -- see [elsewhere].
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        clock.now = clock.now.plusMillis(50)
        viewModel.onDetections(
            listOf(
                detection("plastic", confidence = 0.9f),
                detection("glass", confidence = 0.9f, box = elsewhere),
            ),
        )
        clock.now = clock.now.plusMillis(50)
        viewModel.onDetections(
            listOf(
                detection("plastic", confidence = 0.9f),
                detection("glass", confidence = 0.9f, box = elsewhere),
                detection("metal", confidence = 0.9f, box = elsewhereAgain),
            ),
        )

        assertEquals(
            listOf("plastic", "glass", "metal"),
            viewModel.uiState.value.pendingUndos.map { it.label },
        )
    }

    @Test
    fun undo_removesTheRowDeletesTheRecordAndReversesTheProfile() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        val xpAfterSave = userRepository.currentUserState().accumulatedXp
        val pending = viewModel.uiState.value.pendingUndos.single()

        viewModel.undoSave(pending)

        assertEquals(emptyList<ScanRecord>(), viewModel.uiState.value.pendingUndos)
        assertEquals(emptyList<ScanRecord>(), repository.records.first())
        assertEquals(
            xpAfterSave - UserState.XP_PER_SCAN,
            userRepository.currentUserState().accumulatedXp,
        )
    }

    /** Undo must work correctly when several items are logged in quick succession. */
    @Test
    fun undoingOneOfSeveralPendingRows_leavesTheOthersAloneAndPersisted() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Two separate objects, so two separate places -- see [elsewhere].
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        clock.now = clock.now.plusMillis(50)
        viewModel.onDetections(
            listOf(
                detection("plastic", confidence = 0.9f),
                detection("glass", confidence = 0.9f, box = elsewhere),
            ),
        )

        val plasticRecord = viewModel.uiState.value.pendingUndos.first { it.label == "plastic" }
        viewModel.undoSave(plasticRecord)

        assertEquals(listOf("glass"), viewModel.uiState.value.pendingUndos.map { it.label })
        assertEquals(listOf("glass"), repository.records.first().map { it.label })
    }

    /**
     * The undo affordance is only good for [ScanViewModel.UNDO_WINDOW]; past
     * that the row leaves [ScanUiState.pendingUndos] on its own, and a tap
     * arriving after that must not undo an already-settled record.
     */
    @Test
    fun pendingUndo_expiresOnItsOwnAfterTheWindowAndAStaleTapIsANoOp() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        val saved = repository.records.first().single()

        advanceTimeBy(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds + 1)

        assertEquals(emptyList<ScanRecord>(), viewModel.uiState.value.pendingUndos)

        viewModel.undoSave(saved)

        // Still there: the stale tap did not reach the repository.
        assertEquals(listOf("plastic"), repository.records.first().map { it.label })
    }

    /**
     * Undo and de-duplication have to agree about what is logged.
     *
     * The track lock exists because the row exists; undoing takes the row away,
     * so the lock has to go with it. Without the release, the object would sit
     * in frame still marked logged and refuse to be scanned again -- the user
     * would have to physically move it out of view and back to undo their undo.
     */
    @Test
    fun undoingReleasesTheTrackSoTheObjectCanBeLoggedAgain() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        val saved = repository.records.first().single()
        viewModel.undoSave(saved)

        assertEquals(emptyList<ScanRecord>(), repository.records.first())
        assertFalse(viewModel.uiState.value.detections.single().isLogged)

        // The very same object, never having left the frame, logs again.
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        assertEquals(1, repository.records.first().size)
        assertTrue(viewModel.uiState.value.detections.single().isLogged)
    }

    /** Independent timers: undoing one row before its window closes must not affect another's clock. */
    @Test
    fun eachPendingRow_hasItsOwnIndependentExpiryTimer() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Two separate objects, so two separate places -- see [elsewhere].
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        advanceTimeBy(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2)
        clock.now = clock.now.plusMillis(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2)
        viewModel.onDetections(
            listOf(
                detection("plastic", confidence = 0.9f),
                detection("glass", confidence = 0.9f, box = elsewhere),
            ),
        )

        // Halfway through glass's window, plastic's has fully elapsed and closed.
        advanceTimeBy(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2 + 1)
        assertEquals(listOf("glass"), viewModel.uiState.value.pendingUndos.map { it.label })

        // Now glass's window closes too.
        advanceTimeBy(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2 + 1)
        assertEquals(emptyList<ScanRecord>(), viewModel.uiState.value.pendingUndos)
    }
    // --- snapshot quiz Learn Mode (WBS 2.4.3, SCRUM-102) -------------------

    private fun ScanViewModel.enterLearn() = setMode(ScanMode.LEARN)

    /**
     * Frames no longer pick the question. All a confident frame does is make
     * the Freeze button available -- the user decides when to ask.
     */
    @Test
    fun learnMode_confidentDetection_enablesFreezing() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        assertFalse(viewModel.uiState.value.canFreezeScene)

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)

        assertTrue(viewModel.uiState.value.canFreezeScene)
        assertNull(viewModel.uiState.value.learnSnapshot)
    }

    /** Below the threshold there is nothing worth asking about. */
    @Test
    fun learnMode_lowConfidenceDetection_doesNotEnableFreezing() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.5f)), 640, 480)

        assertFalse(viewModel.uiState.value.canFreezeScene)
    }

    /**
     * Eligibility is sticky per object, not per frame.
     *
     * The detector's confidence wobbles either side of the threshold on a
     * steady object, and a Freeze button recomputed from the current frame
     * alone would blink on and off under the user's thumb.
     */
    @Test
    fun learnMode_freezingStaysAvailableWhenConfidenceDips() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        assertTrue(viewModel.uiState.value.canFreezeScene)

        // Same object, same place, the detector merely less sure this frame.
        viewModel.onDetections(listOf(detection("plastic", 0.4f)), 640, 480)

        assertTrue(viewModel.uiState.value.canFreezeScene)
    }

    /** An object that leaves takes its eligibility with it. */
    @Test
    fun learnMode_freezingStopsBeingAvailableOnceTheObjectLeaves() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        viewModel.clearView()

        assertFalse(viewModel.uiState.value.canFreezeScene)
    }

    /**
     * Everything confident in the scene becomes a question, in track order.
     * Three objects are three questions over one image, not three images.
     */
    @Test
    fun freezeScene_turnsEveryConfidentObjectIntoAQuestion() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(
            listOf(
                detection("plastic", 0.9f),
                detection("glass", 0.9f, box = elsewhere),
                detection("metal", 0.9f, box = elsewhereAgain),
            ),
            640,
            480,
        )
        viewModel.freezeScene(null)

        val snapshot = viewModel.uiState.value.learnSnapshot!!
        assertEquals(3, snapshot.questionCount)
        assertEquals(1, snapshot.questionNumber)
        assertEquals(listOf("plastic", "glass", "metal"), snapshot.targets.map { it.label })
    }

    /** Objects the detector was never sure about are not asked about. */
    @Test
    fun freezeScene_leavesOutTheObjectsItWasNeverSureOf() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(
            listOf(detection("plastic", 0.9f), detection("glass", 0.3f, box = elsewhere)),
            640,
            480,
        )
        viewModel.freezeScene(null)

        assertEquals(
            listOf("plastic"),
            viewModel.uiState.value.learnSnapshot!!.targets.map { it.label },
        )
    }

    /** Nothing eligible, nothing to freeze -- the button is disabled, this is the backstop. */
    @Test
    fun freezeScene_withNothingEligible_isNoOp() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.4f)), 640, 480)
        viewModel.freezeScene(null)

        assertNull(viewModel.uiState.value.learnSnapshot)
    }

    /**
     * A frozen scene is not disturbed by the camera still running underneath.
     * The whole point is that the questions are about one moment.
     */
    @Test
    fun freezeScene_isNotDisturbedByLaterFrames() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        viewModel.freezeScene(null)
        val frozen = viewModel.uiState.value.learnSnapshot!!

        viewModel.onDetections(listOf(detection("metal", 0.9f, box = elsewhere)), 640, 480)

        val still = viewModel.uiState.value.learnSnapshot!!
        assertEquals(frozen.targets.map { it.trackId }, still.targets.map { it.trackId })
        assertEquals(0, still.index)
    }

    /**
     * Regression test for the bug where freezing Sort/Quick Mode's scene only
     * froze what was drawn on screen: the analyzer keeps running underneath
     * by design (SCRUM-54, see ScanScreen's CameraPreview comment), but
     * before this guard existed that meant a confident object walking past
     * the camera while the still was showing got auto-saved and awarded XP
     * for a scan the user never saw happen -- the award overlay flashed over
     * what looked like a paused screen. A frozen Sort scene must be exactly
     * as undisturbed as a frozen Quiz one.
     */
    @Test
    fun freezeSortScene_isNotAutoSavedOrAwardedByLaterFrames() = runTest {
        val viewModel = viewModel()
        val awards = mutableListOf<ScanAward>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.scanAwards.toList(awards)
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        viewModel.freezeSortScene(null)
        assertEquals(1, repository.records.first().size)
        assertEquals(1, awards.size)

        // A different, equally confident object passes by while frozen.
        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f, box = elsewhere)))

        assertEquals(1, repository.records.first().size)
        assertEquals(1, awards.size)

        // Unfreezing restores the normal auto-save behaviour.
        viewModel.unfreezeSortScene()
        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f, box = elsewhere)))

        assertEquals(2, repository.records.first().size)
        assertEquals(2, awards.size)
    }

    /**
     * A correct guess persists a ScanRecord with correctness = true, which is
     * what makes UserState.afterScan's bonus apply -- no XP math is
     * special-cased in the ViewModel.
     */
    @Test
    fun submitLearnGuess_correctGuess_revealsCorrectAndAwardsBonusXp() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        viewModel.freezeScene(null)
        viewModel.submitLearnGuess(WasteCategory.PLASTIC)

        val reveal = viewModel.uiState.value.learnSnapshot!!.reveal!!
        assertTrue(reveal.correct)
        val record = repository.records.first().single()
        assertEquals(true, record.correctness)
        assertEquals(ScanMode.LEARN, record.mode)
        assertEquals(
            UserState.XP_PER_SCAN + UserState.XP_PER_CORRECT_ANSWER,
            userRepository.currentUserState().accumulatedXp,
        )
    }

    /** A wrong guess still reveals the answer, but earns only the base XP. */
    @Test
    fun submitLearnGuess_incorrectGuess_revealsIncorrectAndAwardsBaseXpOnly() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        viewModel.freezeScene(null)
        viewModel.submitLearnGuess(WasteCategory.GLASS)

        assertFalse(viewModel.uiState.value.learnSnapshot!!.reveal!!.correct)
        assertEquals(false, repository.records.first().single().correctness)
        assertEquals(UserState.XP_PER_SCAN, userRepository.currentUserState().accumulatedXp)
    }

    /** Nothing frozen, so a stray tap on the grid must do nothing. */
    @Test
    fun submitLearnGuess_withNothingFrozen_isNoOp() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.submitLearnGuess(WasteCategory.PLASTIC)

        assertEquals(emptyList<ScanRecord>(), repository.records.first())
    }

    /**
     * The grid is disabled once a reveal shows, but this guard is what
     * actually stops a double-submit persisting a second record for one
     * question.
     */
    @Test
    fun submitLearnGuess_whileRevealAlreadyShowing_isNoOp() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        viewModel.freezeScene(null)
        viewModel.submitLearnGuess(WasteCategory.PLASTIC)
        viewModel.submitLearnGuess(WasteCategory.GLASS)

        assertEquals(1, repository.records.first().size)
    }

    /** Dismissing moves to the next object in the same frozen scene. */
    @Test
    fun dismissLearnReveal_advancesToTheNextObject() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(
            listOf(detection("plastic", 0.9f), detection("glass", 0.9f, box = elsewhere)),
            640,
            480,
        )
        viewModel.freezeScene(null)
        viewModel.submitLearnGuess(WasteCategory.PLASTIC)
        viewModel.dismissLearnReveal()

        val snapshot = viewModel.uiState.value.learnSnapshot!!
        assertEquals(2, snapshot.questionNumber)
        assertEquals("glass", snapshot.current!!.label)
        assertNull(snapshot.reveal)
    }

    /** Answering the last object returns to the live camera. */
    @Test
    fun dismissLearnReveal_afterTheLastObject_returnsToLive() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        viewModel.freezeScene(null)
        viewModel.submitLearnGuess(WasteCategory.PLASTIC)
        viewModel.dismissLearnReveal()

        assertNull(viewModel.uiState.value.learnSnapshot)
    }

    /** Three objects pay the bonus three times -- one question, one record, each. */
    @Test
    fun answeringEveryObject_recordsAndPaysForEachOne() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(
            listOf(
                detection("plastic", 0.9f),
                detection("glass", 0.9f, box = elsewhere),
                detection("metal", 0.9f, box = elsewhereAgain),
            ),
            640,
            480,
        )
        viewModel.freezeScene(null)

        for (answer in listOf(WasteCategory.PLASTIC, WasteCategory.GLASS, WasteCategory.METAL)) {
            viewModel.submitLearnGuess(answer)
            viewModel.dismissLearnReveal()
        }

        assertNull(viewModel.uiState.value.learnSnapshot)
        assertEquals(3, repository.records.first().size)
        assertEquals(
            3 * (UserState.XP_PER_SCAN + UserState.XP_PER_CORRECT_ANSWER),
            userRepository.currentUserState().accumulatedXp,
        )
    }

    /**
     * The screen draws the frozen still over the camera whenever a snapshot
     * exists. Left behind by a switch to Sort it would cover the live preview
     * there, so leaving the Quiz drops it, as Back to camera does.
     */
    @Test
    fun leavingLearnMode_dropsTheFrozenScene() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()
        viewModel.onDetections(listOf(detection("plastic", 0.9f)), 640, 480)
        viewModel.freezeScene(null)
        assertNotNull(viewModel.uiState.value.learnSnapshot)

        viewModel.setMode(ScanMode.QUICK)

        assertNull(viewModel.uiState.value.learnSnapshot)
    }

    /** Backing out abandons the scene without answering the rest. */
    @Test
    fun exitSnapshot_returnsToLiveWithoutAnsweringTheRest() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.enterLearn()

        viewModel.onDetections(
            listOf(detection("plastic", 0.9f), detection("glass", 0.9f, box = elsewhere)),
            640,
            480,
        )
        viewModel.freezeScene(null)
        viewModel.exitSnapshot()

        assertNull(viewModel.uiState.value.learnSnapshot)
        assertEquals(emptyList<ScanRecord>(), repository.records.first())
    }

}
