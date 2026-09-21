package com.ecosort.app.ui.auth

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.R
import com.ecosort.app.data.AuthErrorType
import com.ecosort.app.data.AuthException
import com.ecosort.app.data.FakeAuthRepository
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * [AuthViewModel] behaviour against [FakeAuthRepository].
 *
 * Covers the three things the ViewModel adds on top of the repository:
 * client-side validation (so a malformed email never reaches Firebase),
 * the loading envelope (so the UI can disable buttons during a round trip),
 * and the exhaustive [AuthErrorType] -> string-resource mapping (so a new
 * failure mode is a compile error rather than a silent "something went wrong").
 *
 * Following the project's ViewModel-test convention (see HistoryViewModelTest),
 * the ViewModel is created *inside* each `runTest` block so its `init` collector
 * runs against the test Main dispatcher installed by [MainDispatcherRule], and a
 * `backgroundScope` collector keeps the `WhileSubscribed` StateFlow hot so the
 * repository's synchronous `update` calls are visible to the assertions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // ------------------------------------------------------------------
    // Validation
    // ------------------------------------------------------------------

    @Test
    fun `invalid email is rejected before reaching the repository`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signInWithEmail("not-an-email", "password123")

        assertEquals(R.string.auth_error_invalid_email, viewModel.uiState.value.errorMessageRes)
        assertFalse(viewModel.uiState.value.isLoading)
        // The repository was never called.
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `short password is rejected before reaching the repository`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signInWithEmail("user@ecosort.app", "12345")

        assertEquals(R.string.auth_error_short_password, viewModel.uiState.value.errorMessageRes)
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `valid inputs pass validation and reach the repository`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signInWithEmail("user@ecosort.app", "password123")

        assertNull(viewModel.uiState.value.errorMessageRes)
        assertEquals(listOf("signInWithEmail:sign-in"), repository.operationLog)
    }

    @Test
    fun `email is trimmed before validation`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signInWithEmail("  user@ecosort.app  ", "password123")

        assertNull(viewModel.uiState.value.errorMessageRes)
        assertTrue(repository.operationLog.isNotEmpty())
    }

    // ------------------------------------------------------------------
    // Loading state
    // ------------------------------------------------------------------

    @Test
    fun `loading is cleared and session established after a successful operation`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // The fake completes synchronously, so by the time the call returns
        // the loading flag is already cleared. What we assert is the *final*
        // state: not loading, no error, session established.
        viewModel.signInAnonymously()

        assertFalse(viewModel.uiState.value.isLoading)
        assertTrue(viewModel.uiState.value.authState is AuthState.Authenticated)
    }

    // ------------------------------------------------------------------
    // Error mapping
    // ------------------------------------------------------------------

    @Test
    fun `invalid credentials maps to the correct string resource`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(
            AuthErrorType.INVALID_CREDENTIALS, "Wrong password"
        )

        viewModel.signInWithEmail("user@ecosort.app", "wrongpass")

        assertEquals(R.string.auth_error_invalid_credentials, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun `user collision maps to the correct string resource`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(
            AuthErrorType.USER_COLLISION, "Account exists"
        )

        viewModel.signUpWithEmail("taken@ecosort.app", "password123")

        assertEquals(R.string.auth_error_user_collision, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun `network error maps to the correct string resource`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(
            AuthErrorType.NETWORK_ERROR, "No connection"
        )

        viewModel.signInAnonymously()

        assertEquals(R.string.auth_error_network, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun `google cancellation maps to the cancelled string, not the generic failure`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(
            AuthErrorType.GOOGLE_CANCELLED, "Dismissed"
        )

        viewModel.signInWithGoogle(android.content.ContextWrapper(null))

        assertEquals(R.string.auth_error_google_cancelled, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun `weak password maps to the correct string resource`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(
            AuthErrorType.WEAK_PASSWORD, "Too short"
        )

        viewModel.signUpWithEmail("user@ecosort.app", "password123")

        assertEquals(R.string.auth_error_weak_password, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun `user not found maps to the correct string resource`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(
            AuthErrorType.USER_NOT_FOUND, "No such user"
        )

        viewModel.signInWithEmail("ghost@ecosort.app", "password123")

        assertEquals(R.string.auth_error_user_not_found, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun `generic error maps to the fallback string resource`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(
            AuthErrorType.GENERIC, "Unknown"
        )

        viewModel.signInAnonymously()

        assertEquals(R.string.auth_error_generic, viewModel.uiState.value.errorMessageRes)
    }

    @Test
    fun `clearError resets the error banner`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.nextOperationError = AuthException(AuthErrorType.GENERIC, "fail")
        viewModel.signInAnonymously()
        assertEquals(R.string.auth_error_generic, viewModel.uiState.value.errorMessageRes)

        viewModel.clearError()

        assertNull(viewModel.uiState.value.errorMessageRes)
    }

    // ------------------------------------------------------------------
    // Auth state propagation
    // ------------------------------------------------------------------

    @Test
    fun `authState from the repository is surfaced in the UI state`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        val user = EcoSortUser("uid-1", "a@b.com", "A B", false)
        repository.setAuthenticated(user)

        val state = viewModel.uiState.value.authState
        assertTrue(state is AuthState.Authenticated)
        assertEquals(user, (state as AuthState.Authenticated).user)
    }

    @Test
    fun `sign-out moves the UI state to Unauthenticated`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        repository.setAuthenticated(
            EcoSortUser("uid-1", "a@b.com", null, false)
        )

        viewModel.signOut()

        assertEquals(AuthState.Unauthenticated, viewModel.uiState.value.authState)
    }
}
