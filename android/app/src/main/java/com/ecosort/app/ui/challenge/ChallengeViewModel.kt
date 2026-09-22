package com.ecosort.app.ui.challenge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.data.LeaderboardRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.util.Locale
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where a Multi-Sort Challenge run currently is. */
enum class ChallengePhase { READY, PLAYING, FINISHED }

/**
 * State for one Multi-Sort Challenge run (WBS 2.4.4, SCRUM-60).
 *
 * [target] is only meaningful in [ChallengePhase.PLAYING] -- a random category
 * each round, not a real detection (per the ticket's scope: this challenge is
 * a quiz against the clock, not a second camera pipeline). [itemLabel] is what
 * the player actually sees and guesses *from*: a specific example item (e.g.
 * "Plastic Bottle") drawn from [target]'s real model labels, never the bare
 * category name -- showing the category itself would just hand over the
 * answer. [combo] is the multiplier the *next* correct guess will score at, so
 * it starts at 1 rather than 0.
 */
data class ChallengeUiState(
    val phase: ChallengePhase = ChallengePhase.READY,
    val secondsRemaining: Int = ChallengeViewModel.CHALLENGE_DURATION_SECONDS,
    val target: WasteCategory? = null,
    val itemLabel: String? = null,
    val score: Int = 0,
    val combo: Int = 1,
    val isNewPersonalBest: Boolean = false,
    /**
     * True for the device-local guest identity, which has no Firebase session
     * behind it (see [com.ecosort.app.data.sync.UserIdentity.Guest]) and so
     * cannot write to the global leaderboard at all -- the same constraint
     * the sync engine already enforces for scan history. The UI uses this to
     * explain why a guest's score never shows up rather than leaving them to
     * wonder whether something is broken.
     */
    val isGuest: Boolean = false,
)

/**
 * Drives the 30-second Multi-Sort Challenge: a countdown, a random-category
 * guess loop with a combo multiplier, and a personal-best submission to the
 * global [LeaderboardRepository] once time runs out.
 *
 * Deliberately does not touch [com.ecosort.app.ui.scan.ScanViewModel] or the
 * camera -- per the confirmed scope, this challenge quizzes against randomly
 * chosen categories, the same shape as the original Sprint 1 mock
 * (`ChallengeHeader`/`MOCK_COMBO`, removed from `LearnMode.kt` in WBS 2.4.3),
 * just wired to real state and a real score this time.
 *
 * [randomCategory] and [randomModelLabel] are injected so a test can drive
 * the round sequence deterministically instead of asserting against real
 * randomness. [randomModelLabel] picks which of [WasteCategory.modelLabels]
 * is shown for a round's target -- the fine-grained label the on-device
 * model would actually emit, not the coarse category.
 */
class ChallengeViewModel(
    private val leaderboardRepository: LeaderboardRepository,
    private val userRepository: UserRepository,
    private val authRepository: AuthRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val randomCategory: () -> WasteCategory = { WasteCategory.detectable.random() },
    private val randomModelLabel: (WasteCategory) -> String = { it.modelLabels.randomOrNull() ?: it.label },
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ChallengeUiState(isGuest = authRepository.currentUser == null),
    )
    val uiState: StateFlow<ChallengeUiState> = _uiState.asStateFlow()

    private var countdownJob: Job? = null

    /** Starts (or restarts) a run: fresh score, fresh combo, a live countdown. */
    fun startChallenge() {
        countdownJob?.cancel()
        val firstTarget = randomCategory()
        _uiState.value = ChallengeUiState(
            phase = ChallengePhase.PLAYING,
            secondsRemaining = CHALLENGE_DURATION_SECONDS,
            target = firstTarget,
            itemLabel = itemLabelFor(firstTarget),
            isGuest = authRepository.currentUser == null,
        )
        countdownJob = viewModelScope.launch(ioDispatcher) {
            repeat(CHALLENGE_DURATION_SECONDS) {
                delay(1.seconds)
                _uiState.update { it.copy(secondsRemaining = it.secondsRemaining - 1) }
            }
            finishChallenge()
        }
    }

    /**
     * Scores one guess against the locked [ChallengeUiState.target] and moves
     * straight to the next round -- there is no reveal dialog mid-run, unlike
     * Learn Mode: the clock is the whole point, so a correct or wrong guess
     * both just continue the loop. A guess outside [ChallengePhase.PLAYING]
     * (the ready screen, the result screen) is a no-op.
     */
    fun submitGuess(guess: WasteCategory) {
        val current = _uiState.value
        if (current.phase != ChallengePhase.PLAYING) return
        val target = current.target ?: return

        val next = nextTarget(exclude = target)
        _uiState.update {
            if (guess == target) {
                it.copy(
                    score = it.score + BASE_POINTS_PER_CORRECT * it.combo,
                    combo = (it.combo + 1).coerceAtMost(MAX_COMBO),
                    target = next,
                    itemLabel = itemLabelFor(next),
                )
            } else {
                it.copy(combo = 1, target = next, itemLabel = itemLabelFor(next))
            }
        }
    }

    /** A different category from the one just answered, so back-to-back rounds don't repeat. */
    private fun nextTarget(exclude: WasteCategory): WasteCategory {
        if (WasteCategory.detectable.size <= 1) return randomCategory()
        var candidate = randomCategory()
        while (candidate == exclude) candidate = randomCategory()
        return candidate
    }

    /** "plastic_bottle" -> "Plastic Bottle"; a bare category label passes through unchanged. */
    private fun itemLabelFor(category: WasteCategory): String =
        randomModelLabel(category)
            .split('_', ' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            }

    /**
     * Submits the run's score, but only if [LeaderboardRepository.submitScore]
     * says it beat the stored personal best -- the confirmed design: most
     * runs write nothing at all.
     *
     * The submission is wrapped rather than left to propagate: a Firestore
     * write can fail for reasons that have nothing to do with the finished
     * round -- no network, security rules rejecting a brand new document,
     * anything [LeaderboardViewModel]'s own load path already treats as
     * recoverable. The result screen is the payoff for playing a full round,
     * so a leaderboard hiccup must not cost the player that screen; it just
     * means this run didn't get to compete for a personal best.
     */
    private suspend fun finishChallenge() {
        val finalScore = _uiState.value.score
        val currentUser = authRepository.currentUser
        // A guest has no Firebase session, so there is no identity Firestore
        // security rules could ever accept here -- attempting the write would
        // just fail every time. Skipping it outright avoids a doomed network
        // round trip on top of the try/catch below, which is there for the
        // failures that *are* worth attempting and can still happen anyway
        // (offline, a rejected write for a signed-in user, etc).
        val isNewBest = if (currentUser == null) {
            false
        } else {
            try {
                leaderboardRepository.submitScore(
                    userId = userRepository.currentIdentity().id,
                    displayName = currentUser.displayLabel,
                    score = finalScore,
                    nowEpochMs = clock.millis(),
                    zone = clock.zone,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                false
            }
        }
        _uiState.update {
            it.copy(
                phase = ChallengePhase.FINISHED,
                secondsRemaining = 0,
                target = null,
                itemLabel = null,
                isNewPersonalBest = isNewBest,
            )
        }
    }

    /** Back to the ready screen -- cancels a still-running countdown if the user backs out early. */
    fun reset() {
        countdownJob?.cancel()
        _uiState.value = ChallengeUiState(isGuest = authRepository.currentUser == null)
    }

    override fun onCleared() {
        countdownJob?.cancel()
    }

    companion object {
        const val CHALLENGE_DURATION_SECONDS = 30
        const val BASE_POINTS_PER_CORRECT = 10
        const val MAX_COMBO = 5

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                ChallengeViewModel(
                    leaderboardRepository = app.container.leaderboardRepository,
                    userRepository = app.container.userRepository,
                    authRepository = app.container.authRepository,
                )
            }
        }
    }
}
