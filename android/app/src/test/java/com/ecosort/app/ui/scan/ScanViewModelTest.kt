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
        onUndone = { scan -> userRepository.unfoldScan(scan) },
    )

    private val detector = object : WasteDetector {
        override val modelVersion: String = "stub-v0"
        override suspend fun detect(image: Bitmap): List<Detection> = emptyList()
    }

    private val scanModePreferences = FakeScanModePreferences()

    private fun viewModel(ioDispatcher: CoroutineDispatcher = UnconfinedTestDispatcher()) = ScanViewModel(
        repository = repository,
        detector = detector,
        userRepository = userRepository,
        scanModePreferences = scanModePreferences,
        ioDispatcher = ioDispatcher,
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
     */
    @Test
    fun emptyFrameWithinHold_keepsTheLastBoxes() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        clock.now = clock.now.plusMillis(100)
        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(listOf("glass"), viewModel.uiState.value.detections.map { it.label })
    }

    /** Held, not pinned: point the camera away and the boxes have to go. */
    @Test
    fun emptyFrameAfterHold_clearsTheBoxes() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        clock.now = clock.now.plusMillis(
            ScanViewModel.DEFAULT_DETECTION_HOLD.inWholeMilliseconds + 1
        )
        viewModel.onDetections(emptyList(), 640, 480)

        assertEquals(emptyList<String>(), viewModel.uiState.value.detections.map { it.label })
    }

    @Test
    fun aNewSightingReplacesTheHeldBoxesImmediately() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)), 640, 480)
        clock.now = clock.now.plusMillis(100)
        viewModel.onDetections(emptyList(), 640, 480)
        viewModel.onDetections(listOf(detection("metal", confidence = 0.5f)), 640, 480)

        assertEquals(listOf("metal"), viewModel.uiState.value.detections.map { it.label })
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

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        clock.now = clock.now.plusMillis(50)
        viewModel.onDetections(listOf(detection("glass", confidence = 0.9f)))
        clock.now = clock.now.plusMillis(50)
        viewModel.onDetections(listOf(detection("metal", confidence = 0.9f)))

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

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        clock.now = clock.now.plusMillis(50)
        viewModel.onDetections(listOf(detection("glass", confidence = 0.9f)))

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

    /** Independent timers: undoing one row before its window closes must not affect another's clock. */
    @Test
    fun eachPendingRow_hasItsOwnIndependentExpiryTimer() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        advanceTimeBy(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2)
        clock.now = clock.now.plusMillis(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2)
        viewModel.onDetections(listOf(detection("glass", confidence = 0.9f)))

        // Halfway through glass's window, plastic's has fully elapsed and closed.
        advanceTimeBy(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2 + 1)
        assertEquals(listOf("glass"), viewModel.uiState.value.pendingUndos.map { it.label })

        // Now glass's window closes too.
        advanceTimeBy(ScanViewModel.UNDO_WINDOW.inWholeMilliseconds / 2 + 1)
        assertEquals(emptyList<ScanRecord>(), viewModel.uiState.value.pendingUndos)
    }
    // --- guess-before-reveal Learn Mode (WBS 2.4.3) -------------------------

    /**
     * The first confident frame after entering Learn Mode becomes the
     * question -- [ScanViewModel.onDetections]'s `onLearn` branch locks it
     * onto [ScanUiState.learnTarget] rather than auto-saving it.
     */
    @Test
    fun learnMode_confidentDetection_locksTarget() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.setMode(ScanMode.LEARN)

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        assertEquals("plastic", viewModel.uiState.value.learnTarget?.label)
        // Locking a question is not persisting one.
        assertEquals(emptyList<ScanRecord>(), repository.records.first())
    }

    /**
     * A below-threshold frame must not become the question either -- same
     * [ScanViewModel.CONFIDENCE_THRESHOLD] gate Quick Mode's auto-save uses.
     */
    @Test
    fun learnMode_lowConfidenceDetection_doesNotLockTarget() = runTest {
        val viewModel = viewModel()
        viewModel.setMode(ScanMode.LEARN)

        viewModel.onDetections(listOf(detection("glass", confidence = 0.5f)))

        assertNull(viewModel.uiState.value.learnTarget)
    }

    /**
     * Once a target is locked it must not be silently swapped out from under
     * an in-flight guess or reveal by the next frame -- only
     * [ScanViewModel.dismissLearnReveal] unlocks it.
     */
    @Test
    fun learnMode_targetStaysLockedWhileActive() = runTest {
        val viewModel = viewModel()
        viewModel.setMode(ScanMode.LEARN)

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        val firstTarget = viewModel.uiState.value.learnTarget

        // A different, equally confident detection arrives on the next frame.
        viewModel.onDetections(listOf(detection("glass", confidence = 0.95f)))

        assertEquals(firstTarget, viewModel.uiState.value.learnTarget)
    }

    /**
     * A correct guess reveals as correct and persists a [ScanRecord] with
     * `correctness = true`, which is what makes
     * [com.ecosort.app.model.UserState.afterScan]'s existing correct-answer
     * bonus apply -- no XP math is special-cased in the ViewModel itself.
     */
    @Test
    fun submitLearnGuess_correctGuess_revealsCorrectAndAwardsBonusXp() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.setMode(ScanMode.LEARN)
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        viewModel.submitLearnGuess(WasteCategory.PLASTIC)

        assertEquals(true, viewModel.uiState.value.learnReveal?.correct)
        val saved = repository.records.first().single()
        assertEquals("plastic", saved.label)
        assertEquals(true, saved.correctness)

        val profile = userRepository.observeUserState(userRepository.currentUserId).first()
        assertEquals(UserState.XP_PER_SCAN + UserState.XP_PER_CORRECT_ANSWER, profile.accumulatedXp)
    }

    /**
     * A wrong guess still reveals (so the user sees the right answer) but
     * persists `correctness = false`, earning only the base per-scan XP.
     */
    @Test
    fun submitLearnGuess_incorrectGuess_revealsIncorrectAndAwardsBaseXpOnly() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.setMode(ScanMode.LEARN)
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))

        viewModel.submitLearnGuess(WasteCategory.GLASS)

        assertEquals(false, viewModel.uiState.value.learnReveal?.correct)
        val saved = repository.records.first().single()
        assertEquals(false, saved.correctness)

        val profile = userRepository.observeUserState(userRepository.currentUserId).first()
        assertEquals(UserState.XP_PER_SCAN, profile.accumulatedXp)
    }

    /** No question locked yet -- the grid is disabled, and a stray tap must be a no-op. */
    @Test
    fun submitLearnGuess_withNoTargetLocked_isNoOp() = runTest {
        val viewModel = viewModel()
        viewModel.setMode(ScanMode.LEARN)

        viewModel.submitLearnGuess(WasteCategory.PLASTIC)

        assertNull(viewModel.uiState.value.learnReveal)
        assertEquals(emptyList<ScanRecord>(), repository.records.first())
    }

    /**
     * The grid is disabled once a reveal is showing, but this guard is what
     * actually stops a double-submit race from persisting a second record
     * for the same question.
     */
    @Test
    fun submitLearnGuess_whileRevealAlreadyShowing_isNoOp() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.setMode(ScanMode.LEARN)
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        viewModel.submitLearnGuess(WasteCategory.PLASTIC)

        // A second tap while the reveal for the first guess is still showing.
        viewModel.submitLearnGuess(WasteCategory.GLASS)

        assertEquals(WasteCategory.PLASTIC, viewModel.uiState.value.learnReveal?.guess)
        assertEquals(1, repository.records.first().size)
    }

    /** Dismissing the reveal unlocks the target so the next confident frame becomes the next question. */
    @Test
    fun dismissLearnReveal_clearsStateAndUnlocksNextTarget() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.setMode(ScanMode.LEARN)
        viewModel.onDetections(listOf(detection("plastic", confidence = 0.9f)))
        viewModel.submitLearnGuess(WasteCategory.PLASTIC)

        viewModel.dismissLearnReveal()

        assertNull(viewModel.uiState.value.learnTarget)
        assertNull(viewModel.uiState.value.learnReveal)

        viewModel.onDetections(listOf(detection("glass", confidence = 0.9f)))
        assertEquals("glass", viewModel.uiState.value.learnTarget?.label)
    }

    /**
     * Mode isolation the other way round from
     * [learnMode_suppressesAutoSaveButQuickModeStillWorksAfterSwitchingBack]:
     * Quick Mode must never populate Learn Mode's question state, confident
     * detection or not.
     */
    @Test
    fun quickMode_neverPopulatesLearnState() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.onDetections(listOf(detection("plastic", confidence = 0.95f)))

        assertNull(viewModel.uiState.value.learnTarget)
        assertNull(viewModel.uiState.value.learnReveal)
    }
}
