package com.ecosort.app.data

import android.content.Context
import android.util.Log
import com.ecosort.app.data.sync.SyncScheduler
import com.ecosort.app.model.AuthState
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.MockedStatic
import org.mockito.Mockito.*

/** Exercises the production repository with controlled Firebase callback timing. */
@OptIn(ExperimentalCoroutinesApi::class)
class FirebaseAuthRepositoryTest {
    private lateinit var auth: FirebaseAuth
    private lateinit var scheduler: SyncScheduler
    private lateinit var repository: FirebaseAuthRepository
    private lateinit var listener: FirebaseAuth.AuthStateListener
    private lateinit var logs: MockedStatic<Log>
    private var firebaseUser: FirebaseUser? = null
    private var clearCredentials: suspend () -> Unit = {}
    private var guestNumber = 0

    @Before
    fun setUp() {
        logs = mockStatic(Log::class.java)
        auth = mock(FirebaseAuth::class.java)
        scheduler = mock(SyncScheduler::class.java)
        `when`(auth.currentUser).thenAnswer { firebaseUser }
        doAnswer {
            listener = it.getArgument(0)
            null
        }.`when`(auth).addAuthStateListener(any(FirebaseAuth.AuthStateListener::class.java))
        doAnswer { firebaseUser = null; null }.`when`(auth).signOut()
        `when`(auth.signInAnonymously()).thenAnswer {
            // Match Firebase's reuse behavior: a missed sign-out returns the old UID.
            val user = firebaseUser?.takeIf { it.isAnonymous }
                ?: user("guest-${++guestNumber}", anonymous = true)
            firebaseUser = user
            Tasks.forResult(result(user))
        }
        repository = FirebaseAuthRepository(mock(Context::class.java), auth, scheduler) {
            clearCredentials()
        }
    }

    @After
    fun tearDown() {
        logs.close()
    }

    @Test
    fun `guest works before and after permanent user logout without listener callbacks`() = runTest {
        val first = repository.signInAnonymously().getOrThrow()
        assertTrue(first.isAnonymous)
        setSession(user("permanent"))

        repository.signOut()
        assertNull(repository.currentUser)
        assertEquals(AuthState.Unauthenticated, repository.authState.value)

        val second = repository.signInAnonymously().getOrThrow()
        assertTrue(second.isAnonymous)
        assertNotEquals(first.uid, second.uid)
        assertNotEquals("permanent", second.uid)
        assertEquals(AuthState.Authenticated(second), repository.authState.value)
        assertEquals(second, repository.currentUser)
    }

    @Test
    fun `stale anonymous identity is replaced and delayed callbacks do not duplicate sync`() = runTest {
        setSession(user("stale-guest", anonymous = true))
        clearInvocations(scheduler)

        val guest = repository.signInAnonymously().getOrThrow()
        listener.onAuthStateChanged(auth)
        listener.onAuthStateChanged(auth)

        assertNotEquals("stale-guest", guest.uid)
        verify(scheduler).cancelSync()
        verify(scheduler).requestSync()
        assertEquals(AuthState.Authenticated(guest), repository.authState.value)
    }

    @Test
    fun `logout detaches immediately and queued guest waits for credential cleanup`() = runTest {
        setSession(user("permanent"))
        val clearing = CompletableDeferred<Unit>()
        clearCredentials = { clearing.await() }
        val logout = launch { repository.signOut() }
        runCurrent()
        assertNull(repository.currentUser)
        assertEquals(AuthState.Unauthenticated, repository.authState.value)

        val guest = async { repository.signInAnonymously() }
        runCurrent()
        assertFalse(guest.isCompleted)
        verify(auth, never()).signInAnonymously()

        clearing.complete(Unit)
        logout.join()
        val signedIn = guest.await().getOrThrow()
        assertEquals(signedIn, repository.currentUser)
        assertEquals(AuthState.Authenticated(signedIn), repository.authState.value)
    }

    @Test
    fun `hung credential provider times out and releases guest sign-in`() = runTest {
        setSession(user("permanent"))
        clearCredentials = { awaitCancellation() }
        val logout = launch { repository.signOut() }
        runCurrent()
        val guest = async { repository.signInAnonymously() }
        runCurrent()

        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(logout.isCompleted)
        assertTrue(guest.await().getOrThrow().isAnonymous)
    }

    @Test
    fun `credential provider failure does not block logout or next guest`() = runTest {
        setSession(user("permanent"))
        clearCredentials = { throw IllegalStateException("provider unavailable") }

        repository.signOut()

        assertNull(repository.currentUser)
        assertEquals(AuthState.Unauthenticated, repository.authState.value)
        assertTrue(repository.signInAnonymously().getOrThrow().isAnonymous)
    }

    @Test
    fun `failed detach never reuses stale guest and a later attempt can recover`() = runTest {
        setSession(user("stale", anonymous = true))
        doThrow(IllegalStateException("detach failed")).`when`(auth).signOut()

        assertTrue(repository.signInAnonymously().isFailure)
        verify(auth, never()).signInAnonymously()

        doAnswer { firebaseUser = null; null }.`when`(auth).signOut()
        assertNotEquals("stale", repository.signInAnonymously().getOrThrow().uid)
    }

    @Test
    fun `failed anonymous request leaves signed-out state and supports retry`() = runTest {
        setSession(user("permanent"))
        val freshGuest = user("new-guest", anonymous = true)
        `when`(auth.signInAnonymously())
            .thenReturn(Tasks.forException(IllegalStateException("offline")))
            .thenAnswer {
                firebaseUser = freshGuest
                Tasks.forResult(result(freshGuest))
            }

        assertTrue(repository.signInAnonymously().isFailure)
        assertNull(repository.currentUser)
        assertEquals(AuthState.Unauthenticated, repository.authState.value)
        assertEquals("new-guest", repository.signInAnonymously().getOrThrow().uid)
    }

    @Test
    fun `navigation cancellation still finishes logout cleanup`() = runTest {
        setSession(user("permanent"))
        val clearing = CompletableDeferred<Unit>()
        clearCredentials = { clearing.await() }
        val logout = launch { repository.signOut() }
        runCurrent()
        logout.cancel()
        val guest = async { repository.signInAnonymously() }
        runCurrent()
        assertFalse(guest.isCompleted)

        clearing.complete(Unit)
        logout.join()
        assertTrue(guest.await().getOrThrow().isAnonymous)
    }

    @Test
    fun `cancelled sign-in cannot finish after logout and restore its session`() = runTest {
        val pending = TaskCompletionSource<AuthResult>()
        `when`(auth.signInAnonymously()).thenReturn(pending.task)
        val signIn = launch { repository.signInAnonymously() }
        runCurrent()
        signIn.cancel()
        val logout = launch { repository.signOut() }
        runCurrent()
        assertFalse(logout.isCompleted)

        val lateGuest = user("late-guest", anonymous = true)
        firebaseUser = lateGuest
        pending.setResult(result(lateGuest))
        signIn.join()
        logout.join()

        assertNull(repository.currentUser)
        assertEquals(AuthState.Unauthenticated, repository.authState.value)
    }

    @Test
    fun `switching between authenticated identities cancels old sync and requests new sync`() {
        setSession(user("old-user"))
        clearInvocations(scheduler)

        setSession(user("new-user"))
        listener.onAuthStateChanged(auth)

        val order = inOrder(scheduler)
        order.verify(scheduler).cancelSync()
        order.verify(scheduler).requestSync()
        verifyNoMoreInteractions(scheduler)
    }

    @Test
    fun `rename is rejected when the session switched to a different UID`() = runTest {
        // The rename was initiated against account-a, but account-b holds the
        // session by the time it runs. The mutex alone would rename account-b;
        // the UID check rejects instead.
        setSession(user("account-b"))

        val result = repository.updateDisplayName("Hijacked", expectedUid = "account-a")

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.SESSION_MISMATCH,
            (result.exceptionOrNull() as AuthException).type,
        )
        // The account that is actually signed in was never renamed.
        assertEquals("account-b", repository.currentUser?.uid)
    }

    @Test
    fun `rename is rejected when nobody is signed in`() = runTest {
        // No session: currentUser is null, so there is nothing to bind to.
        val result = repository.updateDisplayName("Ghost", expectedUid = "account-a")

        assertTrue(result.isFailure)
        assertEquals(
            AuthErrorType.SESSION_MISMATCH,
            (result.exceptionOrNull() as AuthException).type,
        )
    }

    private fun setSession(user: FirebaseUser) {
        firebaseUser = user
        listener.onAuthStateChanged(auth)
    }

    private fun user(uid: String, anonymous: Boolean = false): FirebaseUser =
        mock(FirebaseUser::class.java).also {
            `when`(it.uid).thenReturn(uid)
            `when`(it.isAnonymous).thenReturn(anonymous)
        }

    private fun result(user: FirebaseUser): AuthResult = mock(AuthResult::class.java).also {
        `when`(it.user).thenReturn(user)
    }
}
