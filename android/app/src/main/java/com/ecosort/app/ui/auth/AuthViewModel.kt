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
import com.ecosort.app.data.authErrorMessageRes
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.UsernameError
import com.ecosort.app.model.UsernamePolicy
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
 * [errorMessageRes] are screen-local: they reset on navigation and are never
 * persisted, because a loading spinner that survives a process death is a
 * spinner that lies.
 *
 * [pendingDisplayName] is non-null only while a registration owes a username
 * save: it is set the moment sign-up starts and cleared once the name is
 * confirmed saved (or the attempt fails for a reason other than the profile
 * write). It doubles as the retry target -- see [AuthViewModel.retryPendingDisplayName].
 * [pendingDisplayNameUid] records *which* account owes that name, so the retry is
 * bound to the freshly created UID and is rejected rather than applied if a
 * different account signs in before the retry runs.
 */
data class AuthUiState(
    val authState: AuthState = AuthState.Loading,
    val isLoading: Boolean = false,
    @StringRes val errorMessageRes: Int? = null,
    val signInCompleted: Boolean = false,
    val pendingDisplayName: String? = null,
    val pendingDisplayNameUid: String? = null,
) {
    // A restored guest session must stay on this screen to upgrade its account.
    // Only a permanent session or an explicit successful action should leave it.
    //
    // Registration creates the account *before* the username is saved, so the
    // intermediate Firebase auth callback would otherwise report a permanent
    // session and navigate away mid-flow. While a username save is pending the
    // screen stays put; only [signInCompleted] -- set once the name is confirmed
    // -- is allowed to close it. Restored sessions, Google sign-in and guest
    // access never set [pendingDisplayName], so their behaviour is unchanged.
    val shouldCloseAuthScreen: Boolean
        get() = signInCompleted ||
            (pendingDisplayName == null &&
                (authState as? AuthState.Authenticated)?.user?.isAnonymous == false)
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

    fun signUpWithEmail(
        email: String,
        username: String,
        password: String,
        confirmPassword: String,
    ) {
        // The account was already created by an earlier submit and only the
        // username save is still owed. Never create a second account: route this
        // submit to the pending retry instead. The Create Account button is
        // disabled in this state, so this guard is defence in depth against a
        // double-tap or a stale caller.
        if (_uiState.value.pendingDisplayName != null) {
            retryPendingDisplayName()
            return
        }
        val trimmedEmail = email.trim()
        val trimmedUsername = username.trim()
        val validationError = validateRegistration(
            trimmedEmail, trimmedUsername, password, confirmPassword,
        )
        if (validationError != null) {
            _uiState.update { it.copy(errorMessageRes = validationError) }
            return
        }
        // Mark the username as owed *before* the account is created: the
        // intermediate Firebase callback flips authState to a permanent session,
        // and this flag is what keeps shouldCloseAuthScreen false until the name
        // is confirmed saved.
        _uiState.update {
            it.copy(
                isLoading = true,
                errorMessageRes = null,
                signInCompleted = false,
                pendingDisplayName = trimmedUsername,
            )
        }
        viewModelScope.launch {
            try {
                repository.signUpWithEmail(trimmedEmail, password, trimmedUsername)
                    .onSuccess {
                        _uiState.update {
                            it.copy(signInCompleted = true, pendingDisplayName = null)
                        }
                    }
                    .onFailure { error -> onRegistrationFailed(error, trimmedUsername) }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    /**
     * Retries only the username save after a registration whose account was
     * created but whose profile write failed. It never recreates the account:
     * the session already exists, so this is a plain rename of it, bound to the
     * UID captured when the account was created so it cannot land on a different
     * account that signed in afterwards.
     */
    fun retryPendingDisplayName() {
        val state = _uiState.value
        val pending = state.pendingDisplayName ?: return
        if (state.isLoading) return
        // The account that owes the name. Fall back to the current session only
        // if the UID was never captured (it always is on a profile-write failure).
        val expectedUid = state.pendingDisplayNameUid ?: repository.currentUser?.uid
        _uiState.update { it.copy(isLoading = true, errorMessageRes = null) }
        viewModelScope.launch {
            try {
                if (expectedUid == null) {
                    // No account to rename and none to bind to: drop the pending
                    // name rather than retry forever against a missing session.
                    _uiState.update {
                        it.copy(
                            pendingDisplayName = null,
                            pendingDisplayNameUid = null,
                            errorMessageRes = R.string.auth_error_generic,
                        )
                    }
                    return@launch
                }
                repository.updateDisplayName(pending, expectedUid)
                    .onSuccess {
                        _uiState.update {
                            it.copy(
                                signInCompleted = true,
                                pendingDisplayName = null,
                                pendingDisplayNameUid = null,
                            )
                        }
                    }
                    .onFailure { error ->
                        // Still owed: keep the pending name (and its UID) so the
                        // user can retry against the same account.
                        _uiState.update { it.copy(errorMessageRes = authErrorMessageRes(error)) }
                    }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    /**
     * Resolves a failed registration. Only a profile-write failure leaves the
     * username pending for retry -- the account exists in that case, so its UID
     * is captured to bind the retry. Every other failure means no usable session
     * was established, so the pending name is dropped and the screen stays open
     * on the error.
     */
    private fun onRegistrationFailed(error: Throwable, trimmedUsername: String) {
        val profileWriteFailed =
            (error as? AuthException)?.type == AuthErrorType.PROFILE_UPDATE_FAILED
        _uiState.update {
            it.copy(
                errorMessageRes = authErrorMessageRes(error),
                pendingDisplayName = if (profileWriteFailed) trimmedUsername else null,
                pendingDisplayNameUid =
                    if (profileWriteFailed) repository.currentUser?.uid else null,
            )
        }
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
     * Client-side validation for sign-in, before any network call.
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
     * Client-side validation for registration, checked in field order so the
     * first problem the user sees is the first field they filled in wrong.
     *
     * [email] and [username] arrive already trimmed by the caller; the username
     * rule is the shared [UsernamePolicy] so registration and the Impact rename
     * dialog cannot drift. Passwords are compared exactly and never trimmed --
     * surrounding whitespace is a legitimate part of a password. Duplicate
     * usernames are allowed: a username is a label, not an identifier.
     *
     * @return the string resource for the first failed rule, or `null` when the
     *   form is valid and the request may proceed.
     */
    @StringRes
    private fun validateRegistration(
        email: String,
        username: String,
        password: String,
        confirmPassword: String,
    ): Int? = when {
        !EMAIL_REGEX.matches(email) -> R.string.auth_error_invalid_email
        else -> when (val usernameError = UsernamePolicy.validate(username)) {
            UsernameError.BLANK -> R.string.auth_error_blank_username
            UsernameError.TOO_LONG -> R.string.auth_error_username_too_long
            null -> when {
                password.length < MIN_PASSWORD_LENGTH -> R.string.auth_error_short_password
                password != confirmPassword -> R.string.auth_error_password_mismatch
                else -> null
            }
        }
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

    private fun mapErrorToMessage(error: Throwable): Int = authErrorMessageRes(error)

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
