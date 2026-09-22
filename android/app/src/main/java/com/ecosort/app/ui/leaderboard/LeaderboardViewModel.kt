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
 */
class LeaderboardViewModel(
    private val leaderboardRepository: LeaderboardRepository,
    userRepository: UserRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(LeaderboardUiState())
    val uiState: StateFlow<LeaderboardUiState> = _uiState.asStateFlow()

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
        _uiState.update { it.copy(period = period, isLoading = true, isError = false) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val entries = leaderboardRepository.fetchLeaderboard(
                    period = period,
                    nowEpochMs = clock.millis(),
                    zone = clock.zone,
                )
                _uiState.update { it.copy(entries = entries, isLoading = false) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _uiState.update { it.copy(isLoading = false, isError = true) }
            }
        }
    }

    companion object {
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
