package com.ecosort.app.data

import android.content.ContextWrapper
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The [AuthRepository] contract, tested against [FakeAuthRepository].
 *
 * The fake mirrors the production linking decision tree, so these tests cover
 * the three behaviours the ticket asks for: state mapping (Loading ->
 * Unauthenticated -> Authenticated), the anonymous-link path that preserves a
 * UID, the collision fallback that mints a new one, and the error envelope
 * every operation returns.
 *
 * [FirebaseAuthRepositoryTest] covers production session recovery with mocked
 * Firebase dependencies. This suite covers the contract the ViewModels and
 * sync engine depend on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthRepositoryTest {

    private lateinit var repository: FakeAuthRepository

    /**
     * [FakeAuthRepository.signInWithGoogle] ignores the [android.content.Context]
     * entirely -- it only exists to satisfy the interface signature. A
     * [ContextWrapper] with a null base is the lightest concrete Context the
     * JVM test classpath offers; every method would throw `Stub!` if called,
     * and none are.
     */
    private val testContext = ContextWrapper(null)

    @Before
    fun setUp() {
        repository = FakeAuthRepository()
    }

    // ------------------------------------------------------------------
    // State mapping
    // ------------------------------------------------------------------

    @Test
    fun `initial state is Loading`() {
        assertEquals(AuthState.Loading, repository.authState.value)
        assertNull(repository.currentUser)
    }

    @Test
    fun `unauthenticated state maps to null currentUser`() {
        repository.setUnauthenticated()

        assertEquals(AuthState.Unauthenticated, repository.authState.value)
        assertNull(repository.currentUser)
    }

    @Test
    fun `authenticated state exposes the mapped user`() {
        val user = EcoSortUser(
            uid = "uid-123",
            email = "test@ecosort.app",
            displayName = "Test User",
            isAnonymous = false,
        )
        repository.setAuthenticated(user)

        val state = repository.authState.value
        assertTrue(state is AuthState.Authenticated)
        assertEquals(user, (state as AuthState.Authenticated).user)
        assertEquals(user, repository.currentUser)
    }

    @Test
    fun `anonymous user is reflected in isAnonymous flag`() {
        repository.setAnonymous("anon-uid-42")

        val user = repository.currentUser
        assertNotNull(user)
        assertTrue(user!!.isAnonymous)
        assertEquals("anon-uid-42", user.uid)
        assertNull(user.email)
    }

    // ------------------------------------------------------------------
    // Anonymous linking -- the UID preservation contract
    // ------------------------------------------------------------------

    @Test
    fun `signing in with email while anonymous preserves the UID`() = runTest {
        repository.setAnonymous("anon-uid-7")

        val result = repository.signInWithEmail("user@ecosort.app", "password123")

        assertTrue(result.isSuccess)
        val user = result.getOrThrow()
        // The whole point of linking: the anonymous UID survives, so every
        // Room row and Firestore document keyed by it stays reachable.
        assertEquals("anon-uid-7", user.uid)
        assertFalse(user.isAnonymous)
        assertEquals("user@ecosort.app", user.email)
        assertEquals(listOf("signInWithEmail:link-success"), repository.operationLog)
    }

    @Test
    fun `signing up with email while anonymous preserves the UID`() = runTest {
        repository.setAnonymous("anon-uid-9")

        val result = repository.signUpWithEmail("new@ecosort.app", "password123", "New User")

        assertTrue(result.isSuccess)
        assertEquals("anon-uid-9", result.getOrThrow().uid)
        // The username is saved as the second step of registration.
        assertEquals("New User", result.getOrThrow().displayName)
        assertEquals(
            listOf("signUpWithEmail:link-success", "signUpWithEmail:profile-updated"),
            repository.operationLog,
        )
    }

    @Test
    fun `google sign-in while anonymous preserves the UID`() = runTest {
        repository.setAnonymous("anon-uid-11")

        val result = repository.signInWithGoogle(testContext)

        assertTrue(result.isSuccess)
        assertEquals("anon-uid-11", result.getOrThrow().uid)
        assertEquals(listOf("signInWithGoogle:link-success"), repository.operationLog)
    }

    // ------------------------------------------------------------------
    // Collision fallback -- the UID change contract
    // ------------------------------------------------------------------

    @Test
    fun `link collision falls back to a fresh sign-in with a new UID`() = runTest {
        repository.setAnonymous("anon-uid-3")
        repository.collisionOnLink = true
        repository.nextFallbackUid = "existing-cloud-uid"

        val result = repository.signInWithEmail("existing@ecosort.app", "password123")

        assertTrue(result.isSuccess)
        val user = result.getOrThrow()
        // The anonymous UID is gone: the cloud account already existed, so the
        // client cannot merge them. The user signs into the existing account.
        assertEquals("existing-cloud-uid", user.uid)
        assertFalse(user.isAnonymous)
        assertEquals(
            listOf("signInWithEmail:link-collision-fallback"),
            repository.operationLog,
        )
    }

    @Test
    fun `collision flag is consumed and does not affect the next operation`() = runTest {
        repository.setAnonymous("anon-uid-1")
        repository.collisionOnLink = true

        repository.signInWithEmail("a@b.com", "password123")
        // Second operation: the flag was consumed, so this links normally.
        repository.setAnonymous("anon-uid-2")
        val second = repository.signInWithEmail("c@d.com", "password123")

        assertEquals("anon-uid-2", second.getOrThrow().uid)
        assertEquals(
            listOf(
                "signInWithEmail:link-collision-fallback",
                "signInWithEmail:link-success",
            ),
            repository.operationLog,
        )
    }

    // ------------------------------------------------------------------
    // Non-anonymous sign-in
    // ------------------------------------------------------------------

    @Test
    fun `sign-in when not anonymous replaces the session without linking`() = runTest {
        repository.setUnauthenticated()

        val result = repository.signInWithEmail("fresh@ecosort.app", "password123")

        assertTrue(result.isSuccess)
        assertEquals("email-uid-1", result.getOrThrow().uid)
        assertEquals(listOf("signInWithEmail:sign-in"), repository.operationLog)
    }

    @Test
    fun `anonymous sign-in creates an anonymous session`() = runTest {
        repository.setUnauthenticated()

        val result = repository.signInAnonymously()

        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isAnonymous)
        assertTrue(repository.authState.value is AuthState.Authenticated)
    }

    /**
     * The guest-deadlock precondition: a session is still attached when
     * "Continue as Guest" runs (an interrupted sign-out, say). The recovery
     * must detach it and mint a *new* anonymous UID, never reuse the stale one.
     */
    @Test
    fun `anonymous sign-in recovers from a stale attached session`() = runTest {
        repository.setAnonymous("stale-uid")

        val result = repository.signInAnonymously()

        assertTrue(result.isSuccess)
        val user = result.getOrThrow()
        assertTrue(user.isAnonymous)
        assertNotEquals("stale-uid", user.uid)
        assertTrue(
            repository.operationLog.contains("signInAnonymously:recovered-stale-session"),
        )
    }

    /**
     * signInAnonymously is the standalone guest entry and must never take the
     * linking path -- linking belongs to permanent-account upgrades only. Even
     * from an existing anonymous session it mints a fresh UID rather than
     * preserving the old one.
     */
    @Test
    fun `anonymous sign-in never links, even from an existing anonymous session`() = runTest {
        repository.setAnonymous("existing-anon-uid")

        val result = repository.signInAnonymously()

        assertTrue(result.isSuccess)
        assertNotEquals("existing-anon-uid", result.getOrThrow().uid)
        assertFalse(repository.operationLog.any { it.contains("link") })
    }

    // ------------------------------------------------------------------
    // Error handling
    // ------------------------------------------------------------------

    @Test
    fun `invalid credentials error is surfaced as a failed Result`() = runTest {
        repository.nextOperationError = AuthException(
            type = AuthErrorType.INVALID_CREDENTIALS,
            message = "Wrong password",
        )

        val result = repository.signInWithEmail("user@ecosort.app", "wrong")

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is AuthException)
        assertEquals(AuthErrorType.INVALID_CREDENTIALS, (error as AuthException).type)
        assertEquals(
            listOf("signInWithEmail:error:INVALID_CREDENTIALS"),
            repository.operationLog,
        )
    }

    @Test
    fun `network error is surfaced with its own type`() = runTest {
        repository.nextOperationError = AuthException(
            type = AuthErrorType.NETWORK_ERROR,
            message = "No connection",
        )

        val result = repository.signInAnonymously()

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.NETWORK_ERROR,
            (result.exceptionOrNull() as AuthException).type,
        )
    }

    @Test
    fun `user collision on sign-up is surfaced`() = runTest {
        repository.nextOperationError = AuthException(
            type = AuthErrorType.USER_COLLISION,
            message = "Account exists",
        )

        val result = repository.signUpWithEmail("taken@ecosort.app", "password123", "Taken")

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.USER_COLLISION,
            (result.exceptionOrNull() as AuthException).type,
        )
    }

    @Test
    fun `google cancellation is a distinct error type, not a generic failure`() = runTest {
        repository.nextOperationError = AuthException(
            type = AuthErrorType.GOOGLE_CANCELLED,
            message = "User dismissed the sheet",
        )

        val result = repository.signInWithGoogle(testContext)

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.GOOGLE_CANCELLED,
            (result.exceptionOrNull() as AuthException).type,
        )
    }

    @Test
    fun `weak password error is surfaced`() = runTest {
        repository.nextOperationError = AuthException(
            type = AuthErrorType.WEAK_PASSWORD,
            message = "Password too short",
        )

        val result = repository.signUpWithEmail("user@ecosort.app", "123", "User")

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.WEAK_PASSWORD,
            (result.exceptionOrNull() as AuthException).type,
        )
    }

    // ------------------------------------------------------------------
    // Sign-out
    // ------------------------------------------------------------------

    @Test
    fun `sign-out clears the session and is logged`() = runTest {
        repository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = null, isAnonymous = false)
        )

        repository.signOut()

        assertEquals(AuthState.Unauthenticated, repository.authState.value)
        assertNull(repository.currentUser)
        assertEquals(listOf("signOut"), repository.operationLog)
    }

    @Test
    fun `sign-out from an anonymous session clears it too`() = runTest {
        repository.setAnonymous("anon-uid-5")

        repository.signOut()

        assertEquals(AuthState.Unauthenticated, repository.authState.value)
        assertNull(repository.currentUser)
    }

    /**
     * signOut must clear the Android Credential Manager's cached credential
     * state, not just the Firebase session -- otherwise the OS re-presents the
     * previous account on the next sign-in or guest fallback.
     */
    @Test
    fun `sign-out clears the Credential Manager state`() = runTest {
        repository.setAuthenticated(
            EcoSortUser(uid = "uid-1", email = "a@b.com", displayName = null, isAnonymous = false)
        )
        assertFalse(repository.credentialStateCleared)

        repository.signOut()

        assertTrue(repository.credentialStateCleared)
        assertEquals(AuthState.Unauthenticated, repository.authState.value)
    }

    // ------------------------------------------------------------------
    // Full lifecycle: sign in -> sign out -> continue as guest
    // ------------------------------------------------------------------

    /**
     * The exact sequence behind the reported deadlock. A permanent sign-in is
     * dropped by signOut, and "Continue as Guest" must then land on a clean,
     * brand-new anonymous identity rather than the stale permanent one.
     */
    @Test
    fun `sign-in then sign-out then guest yields a clean anonymous session`() = runTest {
        val signedIn = repository.signInWithEmail("user@ecosort.app", "password123")
        assertTrue(signedIn.isSuccess)
        assertTrue(repository.authState.value is AuthState.Authenticated)
        val permanentUid = signedIn.getOrThrow().uid

        repository.signOut()
        assertEquals(AuthState.Unauthenticated, repository.authState.value)
        assertNull(repository.currentUser)
        assertTrue(repository.credentialStateCleared)

        val guest = repository.signInAnonymously()
        assertTrue(guest.isSuccess)
        val guestUser = guest.getOrThrow()
        assertTrue(guestUser.isAnonymous)
        assertNotEquals(permanentUid, guestUser.uid)
        assertTrue(repository.authState.value is AuthState.Authenticated)
    }

    // ------------------------------------------------------------------
    // Display name (username) persistence and rename
    // ------------------------------------------------------------------

    @Test
    fun `sign-up persists the username while email and UID stay authoritative`() = runTest {
        repository.setUnauthenticated()

        val result = repository.signUpWithEmail("user@ecosort.app", "password123", "Recycler")

        val user = result.getOrThrow()
        assertEquals("Recycler", user.displayName)
        assertEquals("user@ecosort.app", user.email)
        assertEquals(user.uid, repository.currentUser?.uid)
    }

    @Test
    fun `profile-update failure after account creation is distinct and recoverable`() = runTest {
        repository.setUnauthenticated()
        repository.failNextProfileUpdate = true

        val result = repository.signUpWithEmail("user@ecosort.app", "password123", "Recycler")

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.PROFILE_UPDATE_FAILED,
            (result.exceptionOrNull() as AuthException).type,
        )
        // The account exists and is signed in; only the name is missing, so a
        // retry renames it rather than recreating it.
        val current = repository.currentUser
        assertNotNull(current)
        assertFalse(current!!.isAnonymous)
        assertNull(current.displayName)
    }

    @Test
    fun `updateDisplayName renames without changing UID or email and republishes authState`() = runTest {
        repository.setAuthenticated(
            EcoSortUser("uid-1", "user@ecosort.app", "Old Name", false)
        )

        val result = repository.updateDisplayName("  New Name  ", "uid-1")

        val user = result.getOrThrow()
        assertEquals("New Name", user.displayName)
        assertEquals("uid-1", user.uid)
        assertEquals("user@ecosort.app", user.email)
        // Published through authState so open screens refresh immediately.
        assertEquals(user, (repository.authState.value as AuthState.Authenticated).user)
        assertEquals("New Name", repository.currentUser?.displayName)
    }

    @Test
    fun `updateDisplayName after sign-out fails cleanly and resurrects nothing`() = runTest {
        repository.setAuthenticated(
            EcoSortUser("uid-1", "user@ecosort.app", "Name", false)
        )
        repository.signOut()

        val result = repository.updateDisplayName("Late Save", "uid-1")

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.SESSION_MISMATCH,
            (result.exceptionOrNull() as AuthException).type,
        )
        assertNull(repository.currentUser)
        assertEquals(AuthState.Unauthenticated, repository.authState.value)
    }

    @Test
    fun `updateDisplayName is rejected when the session switched to another account`() = runTest {
        // The rename was initiated against uid-1, but uid-2 holds the session by
        // the time it runs. Applying it would rename the wrong account, so the
        // repository rejects it and leaves uid-2 untouched.
        repository.setAuthenticated(EcoSortUser("uid-2", "other@ecosort.app", "Other", false))

        val result = repository.updateDisplayName("Hijacked", "uid-1")

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.SESSION_MISMATCH,
            (result.exceptionOrNull() as AuthException).type,
        )
        assertTrue(repository.operationLog.contains("updateDisplayName:uid-mismatch"))
        // The account that is actually signed in kept its own name.
        assertEquals("uid-2", repository.currentUser?.uid)
        assertEquals("Other", repository.currentUser?.displayName)
    }

    @Test
    fun `duplicate display names across accounts are accepted`() = runTest {
        repository.setAuthenticated(EcoSortUser("uid-1", "a@b.com", null, false))
        assertTrue(repository.updateDisplayName("Popular", "uid-1").isSuccess)

        repository.setAuthenticated(EcoSortUser("uid-2", "c@d.com", null, false))
        assertTrue(repository.updateDisplayName("Popular", "uid-2").isSuccess)

        assertEquals("Popular", repository.currentUser?.displayName)
        assertEquals("uid-2", repository.currentUser?.uid)
    }

    // ------------------------------------------------------------------
    // EcoSortUser.displayLabel
    // ------------------------------------------------------------------

    @Test
    fun `displayLabel prefers displayName over email over Guest`() {
        assertEquals(
            "Test User",
            EcoSortUser("uid", "test@example.com", "Test User", false).displayLabel,
        )
        assertEquals(
            "test@example.com",
            EcoSortUser("uid", "test@example.com", null, false).displayLabel,
        )
        assertEquals(
            "Guest",
            EcoSortUser("uid", null, null, true).displayLabel,
        )
        // Blank display name falls through to email.
        assertEquals(
            "test@example.com",
            EcoSortUser("uid", "test@example.com", "   ", false).displayLabel,
        )
    }
}
