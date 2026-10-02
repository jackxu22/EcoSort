package com.ecosort.app.ui.impact

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.R
import com.ecosort.app.data.FakeAuthRepository
import com.ecosort.app.data.FakeStatsRepository
import com.ecosort.app.data.FakeUserRepository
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
 * [ImpactViewModel] username-editing behaviour against [FakeAuthRepository].
 *
 * The dashboard's [ImpactViewModel.uiState] is a `WhileSubscribed` StateFlow, so
 * a `backgroundScope` collector keeps it hot -- the same convention the other
 * ViewModel suites use -- and lets a test assert that a successful rename flows
 * straight back into the header without the ViewModel being rebuilt.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImpactViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun signedInViewModel(
        displayName: String? = "Old Name",
    ): Pair<ImpactViewModel, FakeAuthRepository> {
        val auth = FakeAuthRepository().apply {
            setAuthenticated(
                EcoSortUser("uid-1", "user@ecosort.app", displayName, false),
            )
        }
        val viewModel = ImpactViewModel(FakeUserRepository(), FakeStatsRepository(), auth)
        return viewModel to auth
    }

    // ------------------------------------------------------------------
    // Successful edit
    // ------------------------------------------------------------------

    @Test
    fun `a successful edit updates the header immediately and keeps UID and email`() = runTest {
        val (viewModel, _) = signedInViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.updateDisplayName("  New Name  ")

        // Reactive update: the header reads the renamed user without a restart.
        assertEquals("New Name", viewModel.uiState.value.user?.displayName)
        assertEquals("New Name", viewModel.profileEdit.value.savedName)
        assertFalse(viewModel.profileEdit.value.isSaving)
        assertNull(viewModel.profileEdit.value.errorMessageRes)
        // Identity is untouched -- a rename is never a re-key.
        assertEquals("uid-1", viewModel.uiState.value.user?.uid)
        assertEquals("user@ecosort.app", viewModel.uiState.value.user?.email)
    }

    @Test
    fun `the trimmed username is what gets persisted`() = runTest {
        val (viewModel, auth) = signedInViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.updateDisplayName("  Recycler  ")

        assertEquals("Recycler", auth.currentUser?.displayName)
    }

    // ------------------------------------------------------------------
    // Validation
    // ------------------------------------------------------------------

    @Test
    fun `a blank username is rejected without touching the repository`() = runTest {
        val (viewModel, auth) = signedInViewModel()

        viewModel.updateDisplayName("    ")

        assertEquals(R.string.auth_error_blank_username, viewModel.profileEdit.value.errorMessageRes)
        assertTrue(auth.operationLog.isEmpty())
        // The previous name is untouched.
        assertEquals("Old Name", auth.currentUser?.displayName)
    }

    // ------------------------------------------------------------------
    // Failure and recovery
    // ------------------------------------------------------------------

    @Test
    fun `a failed edit keeps the previous name and surfaces a recoverable error`() = runTest {
        val (viewModel, auth) = signedInViewModel()
        auth.failNextProfileUpdate = true
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.updateDisplayName("New Name")

        assertEquals(
            R.string.auth_error_profile_update,
            viewModel.profileEdit.value.errorMessageRes,
        )
        assertNull(viewModel.profileEdit.value.savedName)
        assertFalse(viewModel.profileEdit.value.isSaving)
        // The header still shows the old name because nothing was published.
        assertEquals("Old Name", viewModel.uiState.value.user?.displayName)
    }

    @Test
    fun `a failed edit can be retried and then succeeds`() = runTest {
        val (viewModel, auth) = signedInViewModel()
        auth.failNextProfileUpdate = true
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.updateDisplayName("New Name")
        assertEquals("Old Name", viewModel.uiState.value.user?.displayName)

        viewModel.updateDisplayName("New Name")

        assertEquals("New Name", viewModel.uiState.value.user?.displayName)
        assertNull(viewModel.profileEdit.value.errorMessageRes)
    }

    // ------------------------------------------------------------------
    // Session-change race
    // ------------------------------------------------------------------

    @Test
    fun `a save that lands after sign-out renames nothing`() = runTest {
        val (viewModel, auth) = signedInViewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }

        viewModel.signOut()
        viewModel.updateDisplayName("Late Save")

        assertTrue(auth.operationLog.contains("updateDisplayName:no-user"))
        assertEquals(AuthState.Unauthenticated, auth.authState.value)
        assertNull(viewModel.profileEdit.value.savedName)
    }
}
