package com.ecosort.app.ui.dailyquiz

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.data.DailyQuizLoadException
import com.ecosort.app.data.FakeAuthRepository
import com.ecosort.app.data.FakeDailyQuizRepository
import com.ecosort.app.data.FakeUserRepository
import com.ecosort.app.model.DailyQuizPayload
import com.ecosort.app.model.DailyQuizQuestion
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DailyQuizViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class MutableClock(start: Instant) : Clock() {
        var now: Instant = start
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val clock = MutableClock(Instant.parse("2026-09-29T10:00:00Z"))
    private val dailyQuizRepository = FakeDailyQuizRepository()
    private val userRepository = FakeUserRepository()
    private val authRepository = FakeAuthRepository()

    private fun question(id: String, category: WasteCategory) = DailyQuizQuestion(
        id = id,
        imageUrl = "https://example.com/$id.jpg",
        category = category,
        boundingBox = NormalizedBox(0.1f, 0.1f, 0.9f, 0.9f),
    )

    private fun seedTodaysQuiz(vararg categories: WasteCategory) {
        dailyQuizRepository.payload = DailyQuizPayload(
            dateKey = "2026-09-29",
            questions = categories.mapIndexed { index, category -> question("q$index", category) },
        )
    }

    private fun viewModel() = DailyQuizViewModel(
        dailyQuizRepository = dailyQuizRepository,
        userRepository = userRepository,
        authRepository = authRepository,
        ioDispatcher = UnconfinedTestDispatcher(),
        clock = clock,
    )

    @Test
    fun loadsTodaysQuizOnCreationAndEntersReady() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC, WasteCategory.PAPER)

        val state = viewModel().uiState.value

        assertEquals(DailyQuizPhase.READY, state.phase)
        assertEquals(2, state.questions.size)
    }

    @Test
    fun missingTodaysQuizEntersErrorWithNotAvailable() = runTest {
        // No payload seeded: the fake throws NOT_AVAILABLE, matching an
        // un-published day against the real Firestore repository.
        val state = viewModel().uiState.value

        assertEquals(DailyQuizPhase.ERROR, state.phase)
        assertEquals(DailyQuizFailure.NOT_AVAILABLE, state.failure)
    }

    @Test
    fun aNetworkFailureIsClassifiedRatherThanShownAsNotAvailable() = runTest {
        dailyQuizRepository.persistentFetchError = DailyQuizLoadException(
            failure = DailyQuizFailure.NETWORK,
            retryable = true,
            cause = IllegalStateException("offline"),
        )

        val state = viewModel().uiState.value

        assertEquals(DailyQuizFailure.NETWORK, state.failure)
    }

    @Test
    fun startingTheQuizEntersPlayingAtTheFirstQuestion() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC, WasteCategory.PAPER)
        val viewModel = viewModel()

        viewModel.startQuiz()

        val state = viewModel.uiState.value
        assertEquals(DailyQuizPhase.PLAYING, state.phase)
        assertEquals(0, state.currentIndex)
        assertNull(state.reveal)
        assertEquals(0, state.score)
    }

    @Test
    fun correctGuessScoresAndShowsTheReveal() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC, WasteCategory.PAPER)
        val viewModel = viewModel()
        viewModel.startQuiz()

        viewModel.submitGuess(WasteCategory.PLASTIC)

        val state = viewModel.uiState.value
        assertEquals(DailyQuizViewModel.POINTS_PER_CORRECT, state.score)
        assertEquals(1, state.correctCount)
        assertEquals(WasteCategory.PLASTIC, state.reveal?.guess)
        assertTrue(state.reveal?.correct == true)
    }

    @Test
    fun wrongGuessRevealsWithoutScoring() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC)
        val viewModel = viewModel()
        viewModel.startQuiz()

        viewModel.submitGuess(WasteCategory.GLASS)

        val state = viewModel.uiState.value
        assertEquals(0, state.score)
        assertEquals(0, state.correctCount)
        assertFalse(state.reveal!!.correct)
    }

    @Test
    fun aSecondGuessWhileARevealIsShowingIsANoOp() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC, WasteCategory.PAPER)
        val viewModel = viewModel()
        viewModel.startQuiz()
        viewModel.submitGuess(WasteCategory.PLASTIC)

        viewModel.submitGuess(WasteCategory.GLASS)

        // The first guess's reveal must stand -- a second tap must not
        // overwrite it or double the score.
        val state = viewModel.uiState.value
        assertEquals(WasteCategory.PLASTIC, state.reveal?.guess)
        assertEquals(DailyQuizViewModel.POINTS_PER_CORRECT, state.score)
    }

    @Test
    fun advanceMovesToTheNextQuestionAndClearsTheReveal() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC, WasteCategory.PAPER)
        val viewModel = viewModel()
        viewModel.startQuiz()
        viewModel.submitGuess(WasteCategory.PLASTIC)

        viewModel.advance()

        val state = viewModel.uiState.value
        assertEquals(DailyQuizPhase.PLAYING, state.phase)
        assertEquals(1, state.currentIndex)
        assertNull(state.reveal)
    }

    @Test
    fun advancingPastTheLastQuestionFinishesTheRunAndFoldsUserState() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC, WasteCategory.PAPER)
        val viewModel = viewModel()
        viewModel.startQuiz()
        viewModel.submitGuess(WasteCategory.PLASTIC) // correct
        viewModel.advance()
        viewModel.submitGuess(WasteCategory.PLASTIC) // wrong for the PAPER question

        viewModel.advance()

        val state = viewModel.uiState.value
        assertEquals(DailyQuizPhase.RESULT, state.phase)
        assertEquals(DailyQuizViewModel.POINTS_PER_CORRECT, state.score)
        assertEquals(1, state.correctCount)
        // One correct + one wrong scan, both through UserState.afterScan:
        // 10 (scan) + 20 (correct bonus) + 10 (scan) = 40 XP.
        assertEquals(40, state.xpEarned)
        assertEquals(1, state.streak)
        assertEquals(40, userRepository.currentUserState().accumulatedXp)
    }

    @Test
    fun finishingSubmitsScoreToTheCloudLeaderboardWhenSignedIn() = runTest {
        authRepository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = "Ada", isAnonymous = false),
        )
        userRepository.signIn("uid-1")
        seedTodaysQuiz(WasteCategory.PLASTIC)
        val viewModel = viewModel()
        viewModel.startQuiz()
        viewModel.submitGuess(WasteCategory.PLASTIC)

        viewModel.advance()

        assertEquals(listOf(DailyQuizViewModel.POINTS_PER_CORRECT), dailyQuizRepository.submittedScores)
    }

    @Test
    fun finishingAsAGuestSkipsTheLeaderboardWriteEntirely() = runTest {
        seedTodaysQuiz(WasteCategory.PLASTIC)
        val viewModel = viewModel()
        viewModel.startQuiz()
        viewModel.submitGuess(WasteCategory.PLASTIC)

        viewModel.advance()

        assertTrue(dailyQuizRepository.submittedScores.isEmpty())
        assertEquals(DailyQuizPhase.RESULT, viewModel.uiState.value.phase)
    }

    @Test
    fun aFailedLeaderboardWriteStillReachesTheResultScreen() = runTest {
        authRepository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = "Ada", isAnonymous = false),
        )
        userRepository.signIn("uid-1")
        seedTodaysQuiz(WasteCategory.PLASTIC)
        val viewModel = viewModel()
        viewModel.startQuiz()
        viewModel.submitGuess(WasteCategory.PLASTIC)
        // Set only now, not before construction: nextError is one-shot, and
        // the constructor's own loadTodayQuiz() call would otherwise consume
        // it first, leaving nothing to fail the submitScore call below.
        dailyQuizRepository.nextError = IllegalStateException("PERMISSION_DENIED")

        viewModel.advance()

        assertEquals(DailyQuizPhase.RESULT, viewModel.uiState.value.phase)
    }
}
