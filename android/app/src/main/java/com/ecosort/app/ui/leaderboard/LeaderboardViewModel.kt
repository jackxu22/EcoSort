package com.ecosort.app.ui.leaderboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.LeaderboardRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.Clock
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

/** One load of the global Multi-Sort Challenge leaderboard (WBS 2.4.5, SCRUM-99). */
data class LeaderboardUiState(
    val period: LeaderboardPeriod = LeaderboardPeriod.DAILY,
    val entries: List<LeaderboardEntry> = emptyList(),
    /** Whoever is looking at the screen, so it can highlight their own row. */
    val currentUserId: String? = null,
    val isLoading: Boolean = true,
    val isError: Boolean = false,
)

/**
 * Loads and reloads the global leaderboard as the user switches between the
 * Daily/Weekly/All-time tabs.
 *
 * Global scope only -- there is no per-tab identity filter beyond the period
 * itself, matching [LeaderboardRepository]'s single global collection. A
 * failed load (most likely offline with nothing cached yet for this exact
 * query) surfaces as [LeaderboardUiState.isError] rather than a crash: per
 * [LeaderboardRepository.fetchLeaderboard]'s doc, Firestore already serves a
 * cached result silently when one exists, so an error here specifically means
 * there was nothing to fall back to.
 *
 * Two things keep that error honest rather than jumpy:
 *
 * - Each load runs in a tracked [loadJob] that the next load cancels first, so
 *   switching tabs (or retrying) can never let a slower, now-stale request
 *   overwrite the result of the one the user is actually waiting on.
 * - A single failed attempt is treated as transient, not terminal: [fetchWithRetry]
 *   retries up to [maxRetries] times with a linear backoff before giving up. Only
 *   once every attempt has failed does [LeaderboardUiState.isError] flip, so a
 *   momentary blip does not cost the user the screen.
 */
class LeaderboardViewModel(
    private val leaderboardRepository: LeaderboardRepository,
    userRepository: UserRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val retryBackoffMillis: Long = DEFAULT_RETRY_BACKOFF_MILLIS,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LeaderboardUiState())
    val uiState: StateFlow<LeaderboardUiState> = _uiState.asStateFlow()

    /** The in-flight load, cancelled and replaced whenever a new one starts. */
    private var loadJob: Job? = null

    init {
        viewModelScope.launch(ioDispatcher) {
            val userId = userRepository.currentIdentity().id
            _uiState.update { it.copy(currentUserId = userId) }
        }
        load(LeaderboardPeriod.DAILY)
    }

    fun selectPeriod(period: LeaderboardPeriod) {
        if (period == _uiState.value.period) return
        load(period)
    }

    fun retry() {
        load(_uiState.value.period)
    }

    private fun load(period: LeaderboardPeriod) {
        // Cancel any obsolete in-flight request before starting the new one, so a
        // superseded load can never race back and clobber the current period's state.
        loadJob?.cancel()
        _uiState.update { it.copy(period = period, isLoading = true, isError = false) }
        loadJob = viewModelScope.launch(ioDispatcher) {
            val entries = fetchWithRetry(period)
            if (entries == null) {
                // Every attempt failed: this is a genuine transient-failure state,
                // distinct from the routine isLoading==true loading state above.
                _uiState.update { it.copy(isLoading = false, isError = true) }
            } else {
                _uiState.update { it.copy(entries = entries, isLoading = false, isError = false) }
            }
        }
    }

    /**
     * Fetches [period]'s rows, retrying transient failures up to [maxRetries]
     * times with a linear backoff ([retryBackoffMillis] * attempt number).
     * Returns the rows on the first success, or `null` once every attempt --
     * the initial one plus all retries -- has failed. [CancellationException] is
     * always rethrown so cancelling [loadJob] short-circuits the retry loop
     * instead of being swallowed as just another failure.
     */
    private suspend fun fetchWithRetry(period: LeaderboardPeriod): List<LeaderboardEntry>? {
        var attempt = 0
        while (true) {
            try {
                return leaderboardRepository.fetchLeaderboard(
                    period = period,
                    nowEpochMs = clock.millis(),
                    zone = clock.zone,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                if (attempt >= maxRetries) return null
                attempt++
                delay(retryBackoffMillis * attempt)
            }
        }
    }

    companion object {
        /** Initial attempt plus this many retries before isError surfaces. */
        const val DEFAULT_MAX_RETRIES = 2
        const val DEFAULT_RETRY_BACKOFF_MILLIS = 500L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                LeaderboardViewModel(
                    leaderboardRepository = app.container.leaderboardRepository,
                    userRepository = app.container.userRepository,
                )
            }
        }
    }
}
