package com.ecosort.app.ui.auth

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.R
import com.ecosort.app.data.AuthErrorType
import com.ecosort.app.data.AuthException
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.data.FakeAuthRepository
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.UsernamePolicy
import kotlinx.coroutines.CancellationException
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

    @Test
    fun `cancelled guest request clears loading and allows retry`() = runTest {
        val fake = FakeAuthRepository()
        var cancelNextRequest = true
        val repository = object : AuthRepository by fake {
            override suspend fun signInAnonymously(): Result<EcoSortUser> {
                if (cancelNextRequest) {
                    cancelNextRequest = false
                    throw CancellationException("Request cancelled")
                }
                return fake.signInAnonymously()
            }
        }
        val viewModel = AuthViewModel(repository)

        viewModel.signInAnonymously()
        assertFalse(viewModel.uiState.value.isLoading)
        assertNull(viewModel.uiState.value.errorMessageRes)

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

        viewModel.signUpWithEmail("taken@ecosort.app", "Taken User", "password123", "password123")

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

        viewModel.signUpWithEmail("user@ecosort.app", "User", "password123", "password123")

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
    fun `opening auth with an existing guest does not close the screen`() = runTest {
        val repository = FakeAuthRepository().apply { setAnonymous("guest-with-scans") }
        val viewModel = AuthViewModel(repository)

        assertFalse(viewModel.uiState.value.shouldCloseAuthScreen)
        assertEquals("guest-with-scans", repository.currentUser?.uid)
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `continue as guest closes the screen but reopening for backup stays open`() = runTest {
        val repository = FakeAuthRepository().apply { setUnauthenticated() }
        val firstScreen = AuthViewModel(repository)
        firstScreen.signInAnonymously()
        assertTrue(firstScreen.uiState.value.shouldCloseAuthScreen)
        val guestUid = repository.currentUser?.uid

        val backupScreen = AuthViewModel(repository)
        assertFalse(backupScreen.uiState.value.shouldCloseAuthScreen)
        repository.operationLog.clear()
        backupScreen.signInAnonymously()

        assertTrue(backupScreen.uiState.value.shouldCloseAuthScreen)
        assertEquals(guestUid, repository.currentUser?.uid)
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `guest Google upgrade closes screen and links the existing identity`() = runTest {
        val repository = FakeAuthRepository().apply { setAnonymous("guest-with-scans") }
        val viewModel = AuthViewModel(repository)
        assertFalse(viewModel.uiState.value.shouldCloseAuthScreen)

        viewModel.signInWithGoogle(android.content.ContextWrapper(null))

        assertTrue(viewModel.uiState.value.shouldCloseAuthScreen)
        assertEquals("guest-with-scans", repository.currentUser?.uid)
        assertEquals(false, repository.currentUser?.isAnonymous)
        assertEquals(listOf("signInWithGoogle:link-success"), repository.operationLog)
    }

    @Test
    fun `cancelled Google upgrade keeps guest on screen and retry can succeed`() = runTest {
        val repository = FakeAuthRepository().apply {
            setAnonymous("guest-with-scans")
            nextOperationError = AuthException(AuthErrorType.GOOGLE_CANCELLED, "Dismissed")
        }
        val viewModel = AuthViewModel(repository)

        viewModel.signInWithGoogle(android.content.ContextWrapper(null))

        assertFalse(viewModel.uiState.value.shouldCloseAuthScreen)
        assertFalse(viewModel.uiState.value.isLoading)
        assertEquals("guest-with-scans", repository.currentUser?.uid)
        assertEquals(true, repository.currentUser?.isAnonymous)

        viewModel.signInWithGoogle(android.content.ContextWrapper(null))
        assertTrue(viewModel.uiState.value.shouldCloseAuthScreen)
    }

    @Test
    fun `restored permanent account still closes auth screen`() = runTest {
        val repository = FakeAuthRepository().apply {
            setAuthenticated(EcoSortUser("permanent", "user@example.com", null, false))
        }

        assertTrue(AuthViewModel(repository).uiState.value.shouldCloseAuthScreen)
    }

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

    // ------------------------------------------------------------------
    // Registration validation (four-field form)
    // ------------------------------------------------------------------

    @Test
    fun `blank username is rejected before reaching the repository`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signUpWithEmail("user@ecosort.app", "   ", "password123", "password123")

        assertEquals(R.string.auth_error_blank_username, viewModel.uiState.value.errorMessageRes)
        assertFalse(viewModel.uiState.value.isLoading)
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `over-long username is rejected before reaching the repository`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        val tooLong = "a".repeat(UsernamePolicy.MAX_LENGTH + 1)

        viewModel.signUpWithEmail("user@ecosort.app", tooLong, "password123", "password123")

        assertEquals(R.string.auth_error_username_too_long, viewModel.uiState.value.errorMessageRes)
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `mismatched passwords are rejected before reaching the repository`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signUpWithEmail("user@ecosort.app", "User", "password123", "password124")

        assertEquals(R.string.auth_error_password_mismatch, viewModel.uiState.value.errorMessageRes)
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `passwords are compared exactly and not trimmed`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        // Same visible characters, but a trailing space makes them differ; the
        // mismatch must be reported rather than trimmed away.
        viewModel.signUpWithEmail("user@ecosort.app", "User", "password123", "password123 ")

        assertEquals(R.string.auth_error_password_mismatch, viewModel.uiState.value.errorMessageRes)
        assertTrue(repository.operationLog.isEmpty())
    }

    @Test
    fun `duplicate usernames are allowed because a username is a label`() = runTest {
        val repository = FakeAuthRepository()
        val first = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            first.uiState.collect()
        }
        first.signUpWithEmail("a@ecosort.app", "Shared Name", "password123", "password123")
        assertTrue(first.uiState.value.signInCompleted)

        // A second account reusing the same username validates and succeeds.
        repository.setUnauthenticated()
        val second = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            second.uiState.collect()
        }
        second.signUpWithEmail("b@ecosort.app", "Shared Name", "password123", "password123")

        assertNull(second.uiState.value.errorMessageRes)
        assertTrue(second.uiState.value.signInCompleted)
        assertEquals("Shared Name", repository.currentUser?.displayName)
    }

    // ------------------------------------------------------------------
    // Username persistence
    // ------------------------------------------------------------------

    @Test
    fun `registration persists the trimmed username and closes the screen`() = runTest {
        val repository = FakeAuthRepository()
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signUpWithEmail("  user@ecosort.app  ", "  New User  ", "password123", "password123")

        assertTrue(viewModel.uiState.value.signInCompleted)
        assertEquals("New User", repository.currentUser?.displayName)
        assertTrue(viewModel.uiState.value.shouldCloseAuthScreen)
    }

    @Test
    fun `anonymous upgrade preserves the UID and saves the username`() = runTest {
        val repository = FakeAuthRepository().apply { setAnonymous("guest-uid") }
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signUpWithEmail("user@ecosort.app", "Upgraded", "password123", "password123")

        assertEquals("guest-uid", repository.currentUser?.uid)
        assertEquals(false, repository.currentUser?.isAnonymous)
        assertEquals("Upgraded", repository.currentUser?.displayName)
    }

    // ------------------------------------------------------------------
    // Multi-step registration: intermediate callback + profile-write retry
    // ------------------------------------------------------------------

    @Test
    fun `a permanent session appearing mid-registration does not close the screen`() = runTest {
        val repository = FakeAuthRepository().apply { failNextProfileUpdate = true }
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signUpWithEmail("user@ecosort.app", "Saved Later", "password123", "password123")

        // The account was created, so a non-anonymous session is now published...
        val authState = viewModel.uiState.value.authState
        assertTrue(authState is AuthState.Authenticated)
        assertFalse((authState as AuthState.Authenticated).user.isAnonymous)
        // ...but the username is still owed, so the screen must stay put.
        assertFalse(viewModel.uiState.value.shouldCloseAuthScreen)
        assertEquals("Saved Later", viewModel.uiState.value.pendingDisplayName)
        assertEquals(R.string.auth_error_profile_update, viewModel.uiState.value.errorMessageRes)
        assertFalse(viewModel.uiState.value.isLoading)
    }

    @Test
    fun `retry saves the pending username without recreating the account`() = runTest {
        val repository = FakeAuthRepository().apply { failNextProfileUpdate = true }
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.signUpWithEmail("user@ecosort.app", "Saved Later", "password123", "password123")
        val uidAfterFailure = repository.currentUser?.uid
        repository.operationLog.clear()

        viewModel.retryPendingDisplayName()

        assertEquals("Saved Later", repository.currentUser?.displayName)
        assertEquals(uidAfterFailure, repository.currentUser?.uid)
        // Only the rename ran; signUpWithEmail was not attempted a second time.
        assertEquals(listOf("updateDisplayName:profile-updated"), repository.operationLog)
        assertNull(viewModel.uiState.value.pendingDisplayName)
        assertTrue(viewModel.uiState.value.shouldCloseAuthScreen)
    }

    @Test
    fun `a retry that fails again keeps the pending name for another attempt`() = runTest {
        val repository = FakeAuthRepository().apply { failNextProfileUpdate = true }
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.signUpWithEmail("user@ecosort.app", "Saved Later", "password123", "password123")

        repository.failNextProfileUpdate = true
        viewModel.retryPendingDisplayName()

        assertEquals("Saved Later", viewModel.uiState.value.pendingDisplayName)
        assertFalse(viewModel.uiState.value.shouldCloseAuthScreen)
        assertFalse(viewModel.uiState.value.isLoading)
    }

    @Test
    fun `a second submit while the username is pending retries instead of creating another account`() =
        runTest {
            val repository = FakeAuthRepository().apply { failNextProfileUpdate = true }
            val viewModel = AuthViewModel(repository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect()
            }
            viewModel.signUpWithEmail("user@ecosort.app", "Saved Later", "password123", "password123")
            val uidAfterFailure = repository.currentUser?.uid
            repository.operationLog.clear()

            // A second Create Account tap while the name is still owed must not
            // mint another account; it routes to the pending retry.
            viewModel.signUpWithEmail("user@ecosort.app", "Saved Later", "password123", "password123")

            assertEquals(uidAfterFailure, repository.currentUser?.uid)
            assertEquals("Saved Later", repository.currentUser?.displayName)
            // Only the rename ran -- signUpWithEmail was not attempted again.
            assertEquals(listOf("updateDisplayName:profile-updated"), repository.operationLog)
            assertNull(viewModel.uiState.value.pendingDisplayName)
            assertTrue(viewModel.uiState.value.shouldCloseAuthScreen)
        }

    @Test
    fun `a pending retry is rejected if a different account signed in meanwhile`() = runTest {
        val repository = FakeAuthRepository().apply { failNextProfileUpdate = true }
        val viewModel = AuthViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        viewModel.signUpWithEmail("user@ecosort.app", "Saved Later", "password123", "password123")
        // The retry is bound to the account that was created...
        assertEquals("new-uid-1", viewModel.uiState.value.pendingDisplayNameUid)

        // ...but a different account takes the session before the retry runs.
        repository.setAuthenticated(EcoSortUser("other-uid", "other@ecosort.app", null, false))
        repository.operationLog.clear()

        viewModel.retryPendingDisplayName()

        // The rename was rejected rather than applied to the other account.
        assertTrue(repository.operationLog.contains("updateDisplayName:uid-mismatch"))
        assertEquals("other-uid", repository.currentUser?.uid)
        assertNull(repository.currentUser?.displayName)
        // Still owed, so the user can retry once the right account is back.
        assertEquals("Saved Later", viewModel.uiState.value.pendingDisplayName)
        assertEquals(
            R.string.auth_error_session_changed,
            viewModel.uiState.value.errorMessageRes,
        )
    }
}
