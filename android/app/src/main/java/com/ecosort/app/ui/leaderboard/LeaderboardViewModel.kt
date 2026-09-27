package com.ecosort.app.ui.leaderboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.LeaderboardRepository
import com.ecosort.app.data.LeaderboardFailure
import com.ecosort.app.data.LeaderboardLoadException
import com.ecosort.app.data.remote.LeaderboardTimeWindows
import com.ecosort.app.data.UserRepository
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.Clock
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One load of the global Multi-Sort Challenge leaderboard (WBS 2.4.5, SCRUM-99). */
data class LeaderboardUiState(
    val period: LeaderboardPeriod = LeaderboardPeriod.DAILY,
    val entries: List<LeaderboardEntry> = emptyList(),
    /** Whoever is looking at the screen, so it can highlight their own row. */
    val currentUserId: String? = null,
    val isLoading: Boolean = true,
    val isError: Boolean = false,
    val failure: LeaderboardFailure? = null,
)

/**
 * Loads and reloads the global leaderboard as the user switches between the
 * Daily/Weekly/All-time tabs.
 *
 * Global scope only -- there is no per-tab identity filter beyond the period
 * itself, matching [LeaderboardRepository]'s single global collection. A
 * failed load is classified so permission and query errors are not presented
 * as connection failures. Cached rows are scoped to the selected UTC window
 * and can survive a transient refresh failure.
 *
 * Two things keep that error honest rather than jumpy:
 *
 * - Each load runs in a tracked [loadJob] that the next load cancels first, so
 *   switching tabs (or retrying) can never let a slower, now-stale request
 *   overwrite the result of the one the user is actually waiting on.
 * - [fetchWithRetry] retries only transient failures up to [maxRetries] times.
 *   Access and configuration failures are surfaced immediately, since sending
 *   the same rejected request again cannot repair them.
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
    private data class CacheKey(val period: LeaderboardPeriod, val windowStart: Long)
    private val cachedEntries = mutableMapOf<CacheKey, List<LeaderboardEntry>>()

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
        val now = clock.millis()
        val key = CacheKey(period, when (period) {
            LeaderboardPeriod.DAILY -> LeaderboardTimeWindows.dailyStartMs(now)
            LeaderboardPeriod.WEEKLY -> LeaderboardTimeWindows.weeklyStartMs(now)
            LeaderboardPeriod.ALL_TIME -> 0L
        })
        val cached = cachedEntries[key]
        _uiState.update {
            it.copy(period = period, entries = cached.orEmpty(), isLoading = cached == null,
                isError = false, failure = null)
        }
        loadJob = viewModelScope.launch {
            val result = withContext(ioDispatcher) { fetchWithRetry(period, now) }
            coroutineContext.ensureActive()
            val error = result.exceptionOrNull()
            if (error != null) {
                val useCache = cached != null && isRetryable(error)
                _uiState.update {
                    it.copy(entries = if (useCache) cached.orEmpty() else emptyList(),
                        isLoading = false, isError = !useCache,
                        failure = if (useCache) null else failureOf(error))
                }
            } else {
                val entries = result.getOrThrow()
                // Keep at most one window per period, not an unbounded history.
                cachedEntries.keys.removeAll { it.period == period }
                cachedEntries[key] = entries
                _uiState.update { it.copy(entries = entries, isLoading = false, isError = false) }
            }
        }
    }

    /**
     * Fetches [period]'s rows, retrying transient failures up to [maxRetries]
     * times with a linear backoff ([retryBackoffMillis] * attempt number).
     * Returns the rows on success or the final failure after retryable attempts
     * have been exhausted. [CancellationException] is
     * always rethrown so cancelling [loadJob] short-circuits the retry loop
     * instead of being swallowed as just another failure.
     */
    private suspend fun fetchWithRetry(
        period: LeaderboardPeriod,
        nowEpochMs: Long,
    ): Result<List<LeaderboardEntry>> {
        var attempt = 0
        while (true) {
            try {
                return Result.success(leaderboardRepository.fetchLeaderboard(
                    period = period,
                    nowEpochMs = nowEpochMs,
                    zone = clock.zone,
                ))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                if (!isRetryable(error) || attempt >= maxRetries) return Result.failure(error)
                attempt++
                delay(retryBackoffMillis * attempt)
            }
        }
    }

    private fun isRetryable(error: Throwable): Boolean =
        (error as? LeaderboardLoadException)?.retryable ?: (error is IOException)

    private fun failureOf(error: Throwable): LeaderboardFailure =
        (error as? LeaderboardLoadException)?.failure
            ?: if (error is IOException) LeaderboardFailure.NETWORK else LeaderboardFailure.UNKNOWN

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
