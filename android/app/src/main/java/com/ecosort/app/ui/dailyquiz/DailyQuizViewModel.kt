package com.ecosort.app.ui.dailyquiz

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.data.DailyQuizLoadException
import com.ecosort.app.data.DailyQuizRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.model.DailyQuizQuestion
import com.ecosort.app.model.UserState
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where a Daily Quiz run currently is. */
enum class DailyQuizPhase { LOADING, READY, PLAYING, RESULT, ERROR }

/** The guess just made on the current question, and whether it was right. */
data class DailyQuizReveal(val guess: WasteCategory, val correct: Boolean)

/**
 * State for one Daily Quiz session (WBS 2.4.4, SCRUM-60).
 *
 * [questions] is the whole set fetched once at load time; [currentIndex] is
 * only meaningful in [DailyQuizPhase.PLAYING]. [reveal] holds the just-made
 * guess for the current question until [DailyQuizViewModel.advance] moves on
 * -- unlike the Multi-Sort Challenge this replaces, the Daily Quiz shows each
 * answer before the next question, the same reveal-then-advance shape as the
 * Scan tab's own Quiz mode ([com.ecosort.app.ui.scan.LearnModeContent]).
 */
data class DailyQuizUiState(
    val phase: DailyQuizPhase = DailyQuizPhase.LOADING,
    val questions: List<DailyQuizQuestion> = emptyList(),
    val currentIndex: Int = 0,
    val reveal: DailyQuizReveal? = null,
    val correctCount: Int = 0,
    val score: Int = 0,
    val xpEarned: Int = 0,
    val streak: Int = 0,
    val failure: DailyQuizFailure? = null,
    /**
     * True for the device-local guest identity (see
     * [com.ecosort.app.data.sync.UserIdentity.Guest]), which has no Firebase
     * session and so cannot write to the cloud leaderboard -- the same
     * constraint the retired Challenge enforced. A guest can still play; the
     * result screen just explains why their score never reaches the board.
     */
    val isGuest: Boolean = false,
) {
    val currentQuestion: DailyQuizQuestion? get() = questions.getOrNull(currentIndex)
    val isLastQuestion: Boolean get() = currentIndex >= questions.lastIndex
    val questionNumber: Int get() = currentIndex + 1
    val questionCount: Int get() = questions.size
}

/**
 * Loads today's cloud-synced question set, drives the guess-then-reveal loop,
 * and folds each answer through [UserState.afterScan] for XP and streak
 * before a single [UserRepository.upsertUserState] call at the end of the
 * run.
 *
 * Deliberately bypasses [com.ecosort.app.data.ScanLedger]: a quiz guess is not
 * a camera detection, and routing it through the ledger would create a fake
 * `scan_records` row for an item the camera never saw. [UserState.afterScan]
 * has no camera-specific coupling -- it is a pure function of
 * `(category, correctness, now, zone)` -- so it is reused as-is for both.
 */
class DailyQuizViewModel(
    private val dailyQuizRepository: DailyQuizRepository,
    private val userRepository: UserRepository,
    private val authRepository: AuthRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DailyQuizUiState(isGuest = authRepository.currentUser == null),
    )
    val uiState: StateFlow<DailyQuizUiState> = _uiState.asStateFlow()

    /** Folded in memory across the run, one [UserState.afterScan] call per question. */
    private var pendingUserState: UserState? = null
    private var startingXp: Int = 0

    init {
        loadTodayQuiz()
    }

    fun loadTodayQuiz() {
        _uiState.update {
            DailyQuizUiState(phase = DailyQuizPhase.LOADING, isGuest = authRepository.currentUser == null)
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val payload = dailyQuizRepository.fetchTodayQuiz(clock.millis())
                _uiState.update {
                    it.copy(phase = DailyQuizPhase.READY, questions = payload.questions, failure = null)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _uiState.update { it.copy(phase = DailyQuizPhase.ERROR, failure = failureOf(error)) }
            }
        }
    }

    /** Starts the run: resets the loop to the first question with a clean score. */
    fun startQuiz() {
        val current = _uiState.value
        if (current.questions.isEmpty()) return
        viewModelScope.launch(ioDispatcher) {
            val startState = userRepository.currentUserState()
            pendingUserState = startState
            startingXp = startState.accumulatedXp
            _uiState.update {
                it.copy(
                    phase = DailyQuizPhase.PLAYING,
                    currentIndex = 0,
                    reveal = null,
                    correctCount = 0,
                    score = 0,
                    xpEarned = 0,
                )
            }
        }
    }

    /**
     * Scores one guess against the current question and folds it through
     * [UserState.afterScan] immediately, then shows the reveal. A guess
     * outside [DailyQuizPhase.PLAYING], or while a reveal is already showing,
     * is a no-op.
     */
    fun submitGuess(guess: WasteCategory) {
        val current = _uiState.value
        if (current.phase != DailyQuizPhase.PLAYING || current.reveal != null) return
        val question = current.currentQuestion ?: return
        val correct = guess == question.category
        val nowMs = clock.millis()

        pendingUserState = pendingUserState?.afterScan(
            category = question.category,
            correctness = correct,
            nowEpochMs = nowMs,
            zone = clock.zone,
        )

        _uiState.update {
            it.copy(
                reveal = DailyQuizReveal(guess = guess, correct = correct),
                correctCount = it.correctCount + if (correct) 1 else 0,
                score = it.score + if (correct) POINTS_PER_CORRECT else 0,
            )
        }
    }

    /** Moves past the current reveal: to the next question, or to the result screen. */
    fun advance() {
        val current = _uiState.value
        if (current.phase != DailyQuizPhase.PLAYING || current.reveal == null) return
        if (current.isLastQuestion) {
            finishQuiz()
        } else {
            _uiState.update { it.copy(currentIndex = it.currentIndex + 1, reveal = null) }
        }
    }

    /**
     * Persists the folded [pendingUserState] and submits the run's score to
     * the cloud leaderboard, then shows the result screen.
     *
     * The leaderboard submission is wrapped rather than left to propagate --
     * a Firestore write failing (offline, a rejected write) must not cost the
     * player the result screen they just earned, the same reasoning the
     * retired [com.ecosort.app.ui.challenge.ChallengeViewModel] used. A guest
     * has no Firebase session at all, so the write is skipped outright rather
     * than attempted and caught.
     */
    private fun finishQuiz() {
        val finalState = pendingUserState
        val current = _uiState.value
        viewModelScope.launch(ioDispatcher) {
            if (finalState != null) {
                userRepository.upsertUserState(finalState)
            }
            val currentUser = authRepository.currentUser
            if (currentUser != null && finalState != null) {
                try {
                    dailyQuizRepository.submitScore(
                        userId = userRepository.currentIdentity().id,
                        displayName = currentUser.displayLabel,
                        score = current.score,
                        correctCount = current.correctCount,
                        totalQuestions = current.questionCount,
                        nowEpochMs = clock.millis(),
                    )
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    // Best-effort: the result screen below is the payoff for
                    // finishing the run, and must show regardless.
                }
            }
            val streak = finalState?.effectiveStreak(clock.millis(), clock.zone) ?: 0
            val xpEarned = (finalState?.accumulatedXp ?: startingXp) - startingXp
            _uiState.update {
                it.copy(
                    phase = DailyQuizPhase.RESULT,
                    reveal = null,
                    xpEarned = xpEarned,
                    streak = streak,
                )
            }
        }
    }

    /** Back to the ready screen for another look at today's set, without refetching it. */
    fun reset() {
        pendingUserState = null
        _uiState.update {
            it.copy(
                phase = DailyQuizPhase.READY,
                currentIndex = 0,
                reveal = null,
                correctCount = 0,
                score = 0,
                xpEarned = 0,
            )
        }
    }

    private fun failureOf(error: Exception): DailyQuizFailure =
        (error as? DailyQuizLoadException)?.failure ?: DailyQuizFailure.UNKNOWN

    companion object {
        /** Points per correct guess; five questions makes a perfect run 100. */
        const val POINTS_PER_CORRECT = 20

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                DailyQuizViewModel(
                    dailyQuizRepository = app.container.dailyQuizRepository,
                    userRepository = app.container.userRepository,
                    authRepository = app.container.authRepository,
                )
            }
        }
    }
}
