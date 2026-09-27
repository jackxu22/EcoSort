package com.ecosort.app.ui.auth

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.R
import com.ecosort.app.data.AuthErrorType
import com.ecosort.app.data.AuthException
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.model.AuthState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Transient UI state for the Login and Register screens.
 *
 * [authState] is the repository's reactive session stream, surfaced here so
 * both screens and the Impact header collect one source. [isLoading] and
 * [errorMessage] are screen-local: they reset on navigation and are never
 * persisted, because a loading spinner that survives a process death is a
 * spinner that lies.
 */
data class AuthUiState(
    val authState: AuthState = AuthState.Loading,
    val isLoading: Boolean = false,
    @StringRes val errorMessageRes: Int? = null,
    val signInCompleted: Boolean = false,
) {
    // A restored guest session must stay on this screen to upgrade its account.
    // Only a permanent session or an explicit successful action should leave it.
    val shouldCloseAuthScreen: Boolean
        get() = signInCompleted ||
            (authState as? AuthState.Authenticated)?.user?.isAnonymous == false
}

/**
 * Drives the Login and Register screens.
 *
 * One ViewModel for both rather than two: the operations are the same
 * (sign in, sign up, Google, guest), the error surface is the same, and the
 * only difference is which button label and which validation rule the screen
 * renders. Splitting them would duplicate the repository plumbing for no
 * behavioural gain.
 */
class AuthViewModel(private val repository: AuthRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.authState.collect { state ->
                _uiState.update { it.copy(authState = state) }
            }
        }
    }

    fun signInWithEmail(email: String, password: String) {
        if (!validateInputs(email, password)) return
        executeOperation { repository.signInWithEmail(email.trim(), password) }
    }

    fun signUpWithEmail(email: String, password: String) {
        if (!validateInputs(email, password)) return
        executeOperation { repository.signUpWithEmail(email.trim(), password) }
    }

    fun signInWithGoogle(context: Context) {
        executeOperation { repository.signInWithGoogle(context) }
    }

    fun signInAnonymously() {
        executeOperation {
            // Returning from the upgrade screen as a guest must keep the UID
            // that owns this guest's scans, rather than create another account.
            val guest = repository.currentUser?.takeIf { it.isAnonymous }
            if (guest != null) Result.success(guest) else repository.signInAnonymously()
        }
    }

    fun signOut() {
        viewModelScope.launch { repository.signOut() }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessageRes = null) }
    }

    /**
     * Client-side validation before any network call.
     *
     * The email regex is deliberately permissive -- it checks for the shape
     * `something@something.something` rather than RFC 5322, because a strict
     * regex rejects addresses that Firebase would happily accept and the
     * resulting error message confuses users more than the loose check.
     *
     * Password length is the Firebase minimum (6). Checking it here saves a
     * round trip and gives an inline field error rather than a banner.
     */
    private fun validateInputs(email: String, password: String): Boolean {
        val emailError = if (!EMAIL_REGEX.matches(email.trim())) {
            R.string.auth_error_invalid_email
        } else {
            null
        }
        val passwordError = if (password.length < MIN_PASSWORD_LENGTH) {
            R.string.auth_error_short_password
        } else {
            null
        }
        val error = emailError ?: passwordError
        if (error != null) {
            _uiState.update { it.copy(errorMessageRes = error) }
            return false
        }
        return true
    }

    /**
     * Runs one repository operation with the loading/error envelope every
     * button on both screens shares.
     *
     * The error mapping is exhaustive over [AuthErrorType] so adding a new
     * failure mode is a compile error here rather than a silent fallthrough
     * to "something went wrong" in production.
     */
    private fun executeOperation(operation: suspend () -> Result<*>) {
        _uiState.update {
            it.copy(isLoading = true, errorMessageRes = null, signInCompleted = false)
        }
        viewModelScope.launch {
            try {
                val result = operation()
                _uiState.update {
                    it.copy(
                        signInCompleted = result.isSuccess,
                        errorMessageRes = result.exceptionOrNull()?.let { error ->
                            mapErrorToMessage(error)
                        },
                    )
                }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    private fun mapErrorToMessage(error: Throwable): Int = when {
        error is AuthException -> when (error.type) {
            AuthErrorType.INVALID_EMAIL -> R.string.auth_error_invalid_email
            AuthErrorType.INVALID_CREDENTIALS -> R.string.auth_error_invalid_credentials
            AuthErrorType.USER_COLLISION -> R.string.auth_error_user_collision
            AuthErrorType.USER_NOT_FOUND -> R.string.auth_error_user_not_found
            AuthErrorType.WEAK_PASSWORD -> R.string.auth_error_weak_password
            AuthErrorType.NETWORK_ERROR -> R.string.auth_error_network
            AuthErrorType.GOOGLE_CANCELLED -> R.string.auth_error_google_cancelled
            AuthErrorType.GOOGLE_FAILED -> R.string.auth_error_google_failed
            AuthErrorType.GENERIC -> R.string.auth_error_generic
        }

        else -> R.string.auth_error_generic
    }

    companion object {
        /** Firebase's own floor; anything shorter is rejected server-side anyway. */
        const val MIN_PASSWORD_LENGTH = 6

        /** Shape check, not RFC 5322. See [validateInputs]. */
        val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                AuthViewModel(app.container.authRepository)
            }
        }
    }
}
