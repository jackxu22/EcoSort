package com.ecosort.app.ui.auth

import android.content.Context
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import com.ecosort.app.R
import com.ecosort.app.data.AuthErrorType
import com.ecosort.app.data.AuthException
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** Real auth screens and back-stack transitions; no Firebase or Google account changes. */
class GuestUpgradeNavigationTest {
    @get:Rule
    val compose = createComposeRule()

    private val repository = NavigationAuthRepository()

    @Test
    fun guestCanReopenLoginFromBackupAndChooseGoogle() {
        showFlow()
        click(R.string.auth_guest_button)
        assertDisplayed(R.string.auth_sign_in_backup)
        click(R.string.auth_sign_in_backup)

        assertDisplayed(R.string.auth_login_title)
        assertDisplayed(R.string.auth_google_button)
        click(R.string.auth_google_button)

        assertDisplayed(R.string.auth_sign_in_backup)
        compose.runOnIdle {
            assertEquals("guest-1", repository.currentUser?.uid)
            assertEquals(false, repository.currentUser?.isAnonymous)
            assertEquals(1, repository.googleCalls)
        }
    }

    @Test
    fun existingGuestCanOpenRegistrationAndUpgrade() {
        repository.setGuest()
        showFlow()
        assertDisplayed(R.string.auth_login_title)
        click(R.string.auth_switch_to_register)

        assertDisplayed(R.string.auth_register_title)
        click(R.string.auth_google_button)

        assertDisplayed(R.string.auth_sign_in_backup)
        compose.runOnIdle { assertEquals(false, repository.currentUser?.isAnonymous) }
    }

    @Test
    fun continuingAsExistingGuestPreservesUidAndCanReopenLoginAgain() {
        repository.setGuest()
        showFlow()
        click(R.string.auth_guest_button)
        click(R.string.auth_sign_in_backup)

        assertDisplayed(R.string.auth_login_title)
        compose.runOnIdle {
            assertEquals("guest-1", repository.currentUser?.uid)
            assertEquals(0, repository.anonymousCalls)
        }
    }

    @Test
    fun cancelledGoogleUpgradeStaysOnLoginAndCanRetry() {
        repository.setGuest()
        repository.cancelNextGoogle = true
        showFlow()
        click(R.string.auth_google_button)

        assertDisplayed(R.string.auth_login_title)
        assertDisplayed(R.string.auth_error_google_cancelled)
        compose.runOnIdle { assertEquals(true, repository.currentUser?.isAnonymous) }

        click(R.string.auth_google_button)
        assertDisplayed(R.string.auth_sign_in_backup)
        compose.runOnIdle { assertFalse(repository.currentUser!!.isAnonymous) }
    }

    private fun showFlow() {
        compose.setContent {
            MaterialTheme {
                val navController = rememberNavController()
                val factory = viewModelFactory { initializer { AuthViewModel(repository) } }
                NavHost(navController, startDestination = "home") {
                    composable("home") {
                        Button(onClick = { navController.navigate("login") }) {
                            Text(stringResource(R.string.auth_sign_in_backup))
                        }
                    }
                    composable("login") {
                        LoginScreen(
                            onNavigateToRegister = {
                                navController.navigate("register") {
                                    popUpTo("login") { inclusive = true }
                                }
                            },
                            onAuthSuccess = { navController.popBackStack() },
                            viewModel = viewModel(factory = factory),
                        )
                    }
                    composable("register") {
                        RegisterScreen(
                            onNavigateToLogin = {
                                navController.navigate("login") {
                                    popUpTo("register") { inclusive = true }
                                }
                            },
                            onAuthSuccess = { navController.popBackStack() },
                            viewModel = viewModel(factory = factory),
                        )
                    }
                }
            }
        }
        click(R.string.auth_sign_in_backup)
    }

    private fun text(resource: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resource)

    private fun click(resource: Int) {
        val node = compose.onNodeWithText(text(resource))
        if (resource != R.string.auth_sign_in_backup) node.performScrollTo()
        node.performClick()
        compose.waitForIdle()
    }

    private fun assertDisplayed(resource: Int) {
        val node = compose.onNodeWithText(text(resource))
        if (resource != R.string.auth_sign_in_backup) node.performScrollTo()
        node.assertIsDisplayed()
    }

    private class NavigationAuthRepository : AuthRepository {
        override val authState = MutableStateFlow<AuthState>(AuthState.Unauthenticated)
        override val currentUser: EcoSortUser?
            get() = (authState.value as? AuthState.Authenticated)?.user
        var anonymousCalls = 0
        var googleCalls = 0
        var cancelNextGoogle = false

        fun setGuest() {
            authState.value = AuthState.Authenticated(EcoSortUser("guest-1", null, null, true))
        }

        override suspend fun signInAnonymously(): Result<EcoSortUser> {
            anonymousCalls++
            setGuest()
            return Result.success(currentUser!!)
        }

        override suspend fun signInWithGoogle(context: Context): Result<EcoSortUser> {
            googleCalls++
            if (cancelNextGoogle) {
                cancelNextGoogle = false
                return Result.failure(AuthException(AuthErrorType.GOOGLE_CANCELLED, "Dismissed"))
            }
            val user = currentUser!!.copy(isAnonymous = false, email = "test@example.com")
            authState.value = AuthState.Authenticated(user)
            return Result.success(user)
        }

        override suspend fun signInWithEmail(email: String, password: String): Result<EcoSortUser> =
            error("Not used by this navigation test")

        override suspend fun signUpWithEmail(
            email: String,
            password: String,
            displayName: String,
        ): Result<EcoSortUser> =
            error("Not used by this navigation test")

        override suspend fun updateDisplayName(displayName: String, expectedUid: String): Result<EcoSortUser> =
            error("Not used by this navigation test")

        override suspend fun signOut() {
            authState.value = AuthState.Unauthenticated
        }
    }
}
