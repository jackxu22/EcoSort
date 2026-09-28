package com.ecosort.app.ui.dailyquiz

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.data.DailyQuizLoadException
import com.ecosort.app.data.DailyQuizRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.model.DailyQuizLeaderboardEntry
import java.io.IOException
import java.time.Clock
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One load of today's Daily Quiz leaderboard (WBS 2.4.4, SCRUM-60). */
data class DailyQuizLeaderboardUiState(
    val entries: List<DailyQuizLeaderboardEntry> = emptyList(),
    /** Whoever is looking at the screen, so it can highlight their own row. */
    val currentUserId: String? = null,
    val isLoading: Boolean = true,
    val isError: Boolean = false,
    val failure: DailyQuizFailure? = null,
)

/**
 * Loads today's Daily Quiz leaderboard, adapted from the retired
 * [com.ecosort.app.ui.leaderboard.LeaderboardViewModel] minus its
 * Daily/Weekly/All-time period switch: there is exactly one leaderboard here,
 * today's, so there is nothing to select between.
 *
 * The retry-with-backoff shape is kept as-is, since the failure classes it
 * reasons about ([DailyQuizFailure]) mirror the retired
 * [com.ecosort.app.data.LeaderboardFailure] one-for-one.
 */
class DailyQuizLeaderboardViewModel(
    private val dailyQuizRepository: DailyQuizRepository,
    userRepository: UserRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val retryBackoffMillis: Long = DEFAULT_RETRY_BACKOFF_MILLIS,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DailyQuizLeaderboardUiState())
    val uiState: StateFlow<DailyQuizLeaderboardUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var cachedEntries: List<DailyQuizLeaderboardEntry>? = null

    init {
        viewModelScope.launch(ioDispatcher) {
            val userId = userRepository.currentIdentity().id
            _uiState.update { it.copy(currentUserId = userId) }
        }
        load()
    }

    fun retry() = load()

    private fun load() {
        loadJob?.cancel()
        val cached = cachedEntries
        _uiState.update {
            it.copy(entries = cached.orEmpty(), isLoading = cached == null, isError = false, failure = null)
        }
        loadJob = viewModelScope.launch {
            val result = withContext(ioDispatcher) { fetchWithRetry() }
            coroutineContext.ensureActive()
            val error = result.exceptionOrNull()
            if (error != null) {
                val useCache = cached != null && isRetryable(error)
                _uiState.update {
                    it.copy(
                        entries = if (useCache) cached.orEmpty() else emptyList(),
                        isLoading = false,
                        isError = !useCache,
                        failure = if (useCache) null else failureOf(error),
                    )
                }
            } else {
                val entries = result.getOrThrow()
                cachedEntries = entries
                _uiState.update { it.copy(entries = entries, isLoading = false, isError = false) }
            }
        }
    }

    private suspend fun fetchWithRetry(): Result<List<DailyQuizLeaderboardEntry>> {
        var attempt = 0
        while (true) {
            try {
                return Result.success(dailyQuizRepository.fetchLeaderboard(nowEpochMs = clock.millis()))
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
        (error as? DailyQuizLoadException)?.retryable ?: (error is IOException)

    private fun failureOf(error: Throwable): DailyQuizFailure =
        (error as? DailyQuizLoadException)?.failure
            ?: if (error is IOException) DailyQuizFailure.NETWORK else DailyQuizFailure.UNKNOWN

    companion object {
        const val DEFAULT_MAX_RETRIES = 2
        const val DEFAULT_RETRY_BACKOFF_MILLIS = 500L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                DailyQuizLeaderboardViewModel(
                    dailyQuizRepository = app.container.dailyQuizRepository,
                    userRepository = app.container.userRepository,
                )
            }
        }
    }
}
