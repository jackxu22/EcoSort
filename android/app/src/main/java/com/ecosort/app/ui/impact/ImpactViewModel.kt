package com.ecosort.app.ui.impact

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.UserState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Everything the Impact dashboard needs, combined from two sources.
 *
 * [UserRepository.observeCurrentUserState] follows the identity (Firebase UID
 * or guest id) and emits the gamification profile behind it.
 * [AuthRepository.authState] carries the session, which decides whether the
 * header shows a real name, a "Guest Account" tag, or a sign-in prompt.
 *
 * Combining them in one ViewModel rather than in the composable means the
 * screen never has to reason about two independent streams that can disagree
 * during a sign-in transition.
 */
class ImpactViewModel(
    userRepository: UserRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    val uiState: StateFlow<ImpactUiState> = combine(
        userRepository.observeCurrentUserState(),
        authRepository.authState,
    ) { userState, authState ->
        ImpactUiState(
            userState = userState,
            authState = authState,
            user = (authState as? AuthState.Authenticated)?.user,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ImpactUiState(),
    )

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                ImpactViewModel(
                    userRepository = app.container.userRepository,
                    authRepository = app.container.authRepository,
                )
            }
        }
    }
}

/**
 * Snapshot of the Impact dashboard.
 *
 * [userState] is always present (a zeroed profile before the first scan), so
 * the level/XP/streak section never has to render a "loading" placeholder.
 * [user] is `null` when nobody is signed in -- not even anonymously -- which
 * is the signal for the header to show the sign-in prompt.
 */
data class ImpactUiState(
    val userState: UserState = UserState.empty(""),
    val authState: AuthState = AuthState.Loading,
    val user: EcoSortUser? = null,
)
