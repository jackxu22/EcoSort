package com.ecosort.app.data

import android.content.Context
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import kotlinx.coroutines.flow.StateFlow

/**
 * Session management seam between the UI and Firebase Auth.
 *
 * The interface is deliberately Android-aware only where it has to be:
 * [signInWithGoogle] needs a [Context] to drive the Credential Manager
 * bottom-sheet, and that is the single method that takes one. Everything
 * else is pure Kotlin, so ViewModels and tests can depend on this without
 * importing Firebase types.
 *
 * Implementations must guarantee that [authState] emits [AuthState.Loading]
 * before the first FirebaseAuth callback resolves, so a cold start never
 * flashes "Unauthenticated" for a user who is already signed in.
 */
interface AuthRepository {

    /**
     * Reactive session state. Driven by `FirebaseAuth.AuthStateListener` in
     * the production implementation; a fake can back it with a
     * [kotlinx.coroutines.flow.MutableStateFlow].
     */
    val authState: StateFlow<AuthState>

    /**
     * The current user, or `null` when nobody is signed in.
     *
     * A synchronous read rather than a suspending one: callers on the main
     * thread (the ledger resolving an identity, the Impact screen reading a
     * display name) must not block, and FirebaseAuth already caches the
     * current user in memory.
     */
    val currentUser: EcoSortUser?

    /**
     * Signs in with an existing email/password account.
     *
     * When the current session is anonymous, the implementation first attempts
     * to *link* the credential so the anonymous UID -- and every local Room
     * row and Firestore document keyed by it -- survives the upgrade. Only if
     * linking fails because the account already exists on the cloud does it
     * fall back to a plain sign-in.
     */
    suspend fun signInWithEmail(email: String, password: String): Result<EcoSortUser>

    /**
     * Creates a new email/password account, or upgrades the current anonymous
     * one, and saves [displayName] as the account's username.
     * Same anonymous-linking behaviour as [signInWithEmail]: a guest who
     * registers keeps their UID and their scan history.
     *
     * This is a two-step operation: the credential is created/linked first,
     * then the display name is written to the Firebase Auth profile. The steps
     * can straddle a failure -- the account can exist while the profile write
     * does not. Implementations must therefore report a profile-write failure
     * distinctly ([AuthErrorType.PROFILE_UPDATE_FAILED]) rather than as a
     * generic error, so the caller can offer a retry that renames the
     * already-created account instead of trying to create it again. On success
     * the returned [EcoSortUser.displayName] reflects the saved username.
     *
     * [displayName] is a label only: it is never a login credential and never
     * an ownership key, and duplicates across accounts are allowed.
     */
    suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String,
    ): Result<EcoSortUser>

    /**
     * Renames the signed-in account identified by [expectedUid], persisting
     * [displayName] to the Firebase Auth profile.
     *
     * The identity is untouched: the UID, email, credentials, and every record
     * keyed by the UID stay exactly as they were -- only the display label
     * changes. On success implementations must publish the updated user through
     * [authState] so open screens refresh immediately without waiting for an
     * auth-state callback or a restart.
     *
     * The rename is *bound* to [expectedUid]: the UID of the account the caller
     * intended to rename when it initiated the operation. Serializing with
     * sign-in and sign-out is not sufficient on its own -- a rename queued while
     * account A was signed in could otherwise acquire the lock after A signed
     * out and B signed in, and silently rename B. Implementations must therefore
     * re-check the session under the lock and reject ([AuthErrorType
     * .SESSION_MISMATCH]) when the signed-in UID is no longer [expectedUid],
     * including when nobody is signed in at all, rather than rename whoever
     * holds the session now. Callers keep the previous name on any failure.
     */
    suspend fun updateDisplayName(displayName: String, expectedUid: String): Result<EcoSortUser>

    /**
     * Creates an anonymous Firebase session.
     *
     * The soft-gate entry point: a user who taps "Continue as Guest" gets a
     * real Firebase UID, so the sync engine can upload their scans, while
     * the account can later be linked to
     * a permanent credential without moving any data.
     *
     * Implementations must return a *fresh* anonymous identity even when a
     * stale session is still attached on entry -- reaching this straight after
     * [signOut] is the normal path, and reusing a lingering identity is what
     * deadlocks the guest flow. This method never links an existing session;
     * linking is reserved for the permanent-account upgrades above.
     * If the existing Firebase session cannot be cleared, return a failure
     * rather than silently reuse it. Concurrent session changes are serialized.
     */
    suspend fun signInAnonymously(): Result<EcoSortUser>

    /**
     * Google Sign-In via Android Credential Manager.
     *
     * Requests a Google ID token using the `default_web_client_id` string
     * resource, converts it into a Firebase credential, and then follows the
     * same anonymous-linking path as the email flows.
     *
     * A user dismissing the Credential Manager sheet is not an error: the
     * implementation catches `GetCredentialCancellationException` and returns
     * a failure whose message the UI can show as "cancelled" rather than as a
     * crash.
     */
    suspend fun signInWithGoogle(context: Context): Result<EcoSortUser>

    /**
     * Ends the current Firebase session.
     *
     * Implementations must also cancel any in-flight sync work and reset
     * in-memory caches, so the next session starts clean rather than
     * uploading the previous user's pending rows under a new UID.
     *
     * The Android Credential Manager's cached credential state must be cleared
     * as part of this too: ending the Firebase session alone leaves the
     * OS-level credential in place, which otherwise re-presents the previous
     * account on the next Google sign-in. Provider cleanup is best-effort and
     * bounded; it must not prevent Firebase session cleanup. On return, [authState]
     * must be [AuthState.Unauthenticated] -- unconditionally, even if the
     * underlying auth listener never fired.
     */
    suspend fun signOut()
}
