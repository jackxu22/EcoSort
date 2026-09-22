package com.ecosort.app.ui.challenge

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeAuthRepository
import com.ecosort.app.data.FakeLeaderboardRepository
import com.ecosort.app.data.FakeUserRepository
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChallengeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class MutableClock(start: Instant) : Clock() {
        var now: Instant = start
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val clock = MutableClock(Instant.parse("2026-09-22T10:00:00Z"))
    private val leaderboardRepository = FakeLeaderboardRepository()
    private val userRepository = FakeUserRepository()
    private val authRepository = FakeAuthRepository()

    /**
     * Cycles the five detectable categories in a fixed order with no immediate
     * repeat, so [ChallengeViewModel.submitGuess]'s "never repeat the last
     * target" guard never has to loop past one call and every test can assert
     * against a known sequence instead of real randomness.
     */
    private val categorySequence = WasteCategory.detectable.toList()
    private var sequenceIndex = 0
    private fun nextFakeCategory(): WasteCategory =
        categorySequence[sequenceIndex++ % categorySequence.size]

    private fun viewModel(
        ioDispatcher: CoroutineDispatcher = UnconfinedTestDispatcher(),
        randomModelLabel: (WasteCategory) -> String = { "raw_model_label" },
    ) = ChallengeViewModel(
        leaderboardRepository = leaderboardRepository,
        userRepository = userRepository,
        authRepository = authRepository,
        ioDispatcher = ioDispatcher,
        clock = clock,
        randomCategory = ::nextFakeCategory,
        randomModelLabel = randomModelLabel,
    )

    @Test
    fun startChallenge_entersPlayingWithAFullClockAndALockedTarget() = runTest {
        val viewModel = viewModel()

        viewModel.startChallenge()

        val state = viewModel.uiState.value
        assertEquals(ChallengePhase.PLAYING, state.phase)
        assertEquals(ChallengeViewModel.CHALLENGE_DURATION_SECONDS, state.secondsRemaining)
        assertEquals(categorySequence[0], state.target)
        assertEquals(0, state.score)
        assertEquals(1, state.combo)
        assertFalse(state.isNewPersonalBest)
    }

    @Test
    fun itemLabel_showsASpecificModelLabelRatherThanTheBareCategory() = runTest {
        val viewModel = viewModel(randomModelLabel = { "plastic_bottle" })

        viewModel.startChallenge()

        assertEquals("Plastic Bottle", viewModel.uiState.value.itemLabel)
    }

    @Test
    fun itemLabel_isNullBeforeStartingAndClearedOnceFinished() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        assertNull(viewModel.uiState.value.itemLabel)

        viewModel.startChallenge()
        assertEquals("Raw Model Label", viewModel.uiState.value.itemLabel)

        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())
        assertNull(viewModel.uiState.value.itemLabel)
    }

    @Test
    fun correctGuess_scoresWithTheCurrentComboAndThenIncrementsIt() = runTest {
        val viewModel = viewModel()
        viewModel.startChallenge()
        val target = viewModel.uiState.value.target!!

        viewModel.submitGuess(target)

        val state = viewModel.uiState.value
        assertEquals(ChallengeViewModel.BASE_POINTS_PER_CORRECT, state.score)
        assertEquals(2, state.combo)
        // The guard against repeating the last target.
        assertTrue(state.target != target)
    }

    @Test
    fun comboMultiplierAppliesToEachSubsequentCorrectGuess() = runTest {
        val viewModel = viewModel()
        viewModel.startChallenge()

        // Three correct guesses in a row: 10*1 + 10*2 + 10*3 = 60, combo now 4.
        repeat(3) {
            val target = viewModel.uiState.value.target!!
            viewModel.submitGuess(target)
        }

        val state = viewModel.uiState.value
        assertEquals(60, state.score)
        assertEquals(4, state.combo)
    }

    @Test
    fun comboMultiplierIsCappedAtMaxCombo() = runTest {
        val viewModel = viewModel()
        viewModel.startChallenge()

        repeat(ChallengeViewModel.MAX_COMBO + 5) {
            val target = viewModel.uiState.value.target!!
            viewModel.submitGuess(target)
        }

        assertEquals(ChallengeViewModel.MAX_COMBO, viewModel.uiState.value.combo)
    }

    @Test
    fun wrongGuess_resetsComboWithoutChangingScore() = runTest {
        val viewModel = viewModel()
        viewModel.startChallenge()
        val target = viewModel.uiState.value.target!!
        viewModel.submitGuess(target) // one correct guess first, combo -> 2

        val newTarget = viewModel.uiState.value.target!!
        val wrongGuess = WasteCategory.detectable.first { it != newTarget }
        viewModel.submitGuess(wrongGuess)

        val state = viewModel.uiState.value
        assertEquals(ChallengeViewModel.BASE_POINTS_PER_CORRECT, state.score) // unchanged
        assertEquals(1, state.combo)
    }

    @Test
    fun submitGuess_beforeStarting_isNoOp() = runTest {
        val viewModel = viewModel()

        viewModel.submitGuess(WasteCategory.PLASTIC)

        assertEquals(ChallengePhase.READY, viewModel.uiState.value.phase)
        assertEquals(0, viewModel.uiState.value.score)
    }

    @Test
    fun submitGuess_afterFinishing_isNoOp() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        viewModel.startChallenge()
        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())

        val scoreAtFinish = viewModel.uiState.value.score
        viewModel.submitGuess(WasteCategory.PLASTIC)

        assertEquals(scoreAtFinish, viewModel.uiState.value.score)
    }

    @Test
    fun countdown_reachesZeroAndFinishesTheRun() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }

        viewModel.startChallenge()
        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())

        val state = viewModel.uiState.value
        assertEquals(ChallengePhase.FINISHED, state.phase)
        assertEquals(0, state.secondsRemaining)
        assertNull(state.target)
    }

    @Test
    fun finishing_submitsTheFinalScoreAndFlagsANewPersonalBest() = runTest {
        authRepository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = "Ada", isAnonymous = false)
        )
        userRepository.signIn("uid-1")
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        viewModel.startChallenge()
        viewModel.submitGuess(viewModel.uiState.value.target!!) // score = 10

        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())

        assertEquals(listOf(10), leaderboardRepository.submitCalls)
        assertTrue(viewModel.uiState.value.isNewPersonalBest)
    }

    @Test
    fun finishing_withAScoreThatDoesNotBeatThePersonalBest_doesNotFlagANewBest() = runTest {
        authRepository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = "Ada", isAnonymous = false)
        )
        userRepository.signIn("uid-1")
        leaderboardRepository.seed(
            entry = LeaderboardEntry(
                userId = userRepository.currentUserId,
                displayName = "Ada",
                bestScore = 1_000,
                achievedAtMs = clock.millis(),
            ),
            nowEpochMs = clock.millis(),
            zone = clock.zone,
        )
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        viewModel.startChallenge()

        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())

        assertFalse(viewModel.uiState.value.isNewPersonalBest)
    }

    @Test
    fun finishing_usesTheSignedInDisplayName() = runTest {
        authRepository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = "Ada", isAnonymous = false)
        )
        userRepository.signIn("uid-1")
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }

        viewModel.startChallenge()
        viewModel.submitGuess(viewModel.uiState.value.target!!)
        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())

        assertEquals("Ada", leaderboardRepository.submittedDisplayNames.single())
    }

    @Test
    fun finishing_whenTheLeaderboardWriteFails_stillReachesTheResultScreen() = runTest {
        authRepository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = "Ada", isAnonymous = false)
        )
        userRepository.signIn("uid-1")
        leaderboardRepository.nextError = IllegalStateException("PERMISSION_DENIED")
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        viewModel.startChallenge()
        viewModel.submitGuess(viewModel.uiState.value.target!!)

        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())

        // A failed submission must not crash the run -- it just means this
        // score never got a chance to compete for a personal best.
        val state = viewModel.uiState.value
        assertEquals(ChallengePhase.FINISHED, state.phase)
        assertFalse(state.isNewPersonalBest)
    }

    @Test
    fun finishing_asAGuest_skipsTheLeaderboardWriteEntirely() = runTest {
        // Default authRepository state (no setAuthenticated call) has no
        // Firebase session at all -- exactly the guest case this guard
        // exists for. Attempting the write would just fail every time
        // (see UserIdentity.Guest's doc comment on cloud sync), so it must
        // never even be attempted.
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        viewModel.startChallenge()
        viewModel.submitGuess(viewModel.uiState.value.target!!) // score = 10

        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())

        assertTrue(leaderboardRepository.submitCalls.isEmpty())
        val state = viewModel.uiState.value
        assertEquals(ChallengePhase.FINISHED, state.phase)
        assertFalse(state.isNewPersonalBest)
    }

    @Test
    fun isGuest_reflectsTheCurrentAuthStateAndSurvivesUntilTheNextRoundOrReset() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        assertTrue(viewModel.uiState.value.isGuest)

        viewModel.startChallenge()
        assertTrue(viewModel.uiState.value.isGuest)
        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())
        // isGuest must still describe the run that was just played, not reset
        // back to a default, so the result screen can explain the missing
        // submission.
        assertTrue(viewModel.uiState.value.isGuest)

        authRepository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = "Ada", isAnonymous = false)
        )
        userRepository.signIn("uid-1")
        viewModel.reset()
        assertFalse(viewModel.uiState.value.isGuest)
    }

    @Test
    fun reset_cancelsTheCountdownAndReturnsToReady() = runTest {
        val viewModel = viewModel(ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
        viewModel.startChallenge()
        advanceTimeBy(5_000)

        viewModel.reset()

        val state = viewModel.uiState.value
        assertEquals(ChallengePhase.READY, state.phase)
        assertEquals(ChallengeViewModel.CHALLENGE_DURATION_SECONDS, state.secondsRemaining)
        assertEquals(0, state.score)

        // The cancelled countdown must not keep ticking into the reset state.
        advanceTimeBy((ChallengeViewModel.CHALLENGE_DURATION_SECONDS * 1_000 + 1).toLong())
        assertEquals(ChallengePhase.READY, viewModel.uiState.value.phase)
    }
}
