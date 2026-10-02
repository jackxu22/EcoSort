package com.ecosort.app.data

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.ecosort.app.R
import com.ecosort.app.data.sync.SyncScheduler
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Firebase-backed [AuthRepository].
 *
 * The class owns three responsibilities that are easy to conflate but are
 * deliberately kept separate:
 *
 * 1. **Reactive state** -- a `FirebaseAuth.AuthStateListener` pushes every
 *    session change into [authState], so the UI never polls.
 * 2. **Anonymous account linking** -- when a guest upgrades to a permanent
 *    account the existing UID is preserved via `linkWithCredential`, which is
 *    what keeps every Room row and Firestore document under `users/{uid}`
 *    intact. The collision fallback is the only place where the UID changes.
 * 3. **Sync coordination** -- a transition to [AuthState.Authenticated]
 *    enqueues an immediate sync so offline-pending records are uploaded and
 *    the remote profile is restored; a transition to
 *    [AuthState.Unauthenticated] cancels in-flight work so a worker enqueued
 *    for the previous user cannot run against the new identity.
 */
class FirebaseAuthRepository(
    context: Context,
    private val auth: FirebaseAuth,
    private val syncScheduler: SyncScheduler,
    private val clearCredentialState: suspend () -> Unit =
        credentialCleaner(context.applicationContext),
) : AuthRepository {

    /** Serialize session mutations, including sign-out's suspending cleanup. */
    private val sessionMutex = Mutex()

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    /**
     * Tracks the previous state so the listener can detect *transitions*
     * rather than re-emissions. FirebaseAuth invokes the listener once on
     * registration and again on every change. Operation completion also
     * publishes state, so repeated callbacks must not enqueue duplicate syncs.
     */
    private var previousState: AuthState = AuthState.Loading

    init {
        auth.addAuthStateListener { firebaseAuth ->
            publishAuthState(mapAuthState(firebaseAuth.currentUser))
        }
    }

    override val currentUser: EcoSortUser?
        get() = runCatching { auth.currentUser?.toEcoSortUser() }.getOrNull()

    // ------------------------------------------------------------------
    // Email / password
    // ------------------------------------------------------------------

    override suspend fun signInWithEmail(email: String, password: String): Result<EcoSortUser> =
        sessionOperation {
            val credential = EmailAuthProvider.getCredential(email, password)
            val user = linkOrSignIn(credential) {
                auth.signInWithEmailAndPassword(email, password).await().user
                    ?: throw IllegalStateException("signInWithEmailAndPassword returned no user")
            }
            user.toEcoSortUser()
        }

    override suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String,
    ): Result<EcoSortUser> =
        sessionOperation {
            val credential = EmailAuthProvider.getCredential(email, password)
            val user = linkOrSignIn(credential) {
                auth.createUserWithEmailAndPassword(email, password).await().user
                    ?: throw IllegalStateException("createUserWithEmailAndPassword returned no user")
            }
            // The account exists now; the username is a second, separable step.
            // A failure here surfaces as PROFILE_UPDATE_FAILED so the caller can
            // retry the rename without recreating the account.
            applyDisplayName(user, displayName)
        }

    override suspend fun updateDisplayName(
        displayName: String,
        expectedUid: String,
    ): Result<EcoSortUser> =
        sessionOperation {
            // Read the session inside the lock and bind it to the UID the caller
            // initiated against. The mutex serializes this rename with sign-in
            // and sign-out, but serialization alone is not enough: a rename
            // queued while account A was signed in could win the lock after A
            // signed out and B signed in, and then rename B. Re-checking the UID
            // under the lock closes that gap -- if the session moved on, or is
            // gone entirely, reject rather than rename whoever holds it now.
            val user = auth.currentUser
            if (user == null || user.uid != expectedUid) {
                throw AuthException(
                    AuthErrorType.SESSION_MISMATCH,
                    "Session no longer matches the rename target (expected $expectedUid)",
                )
            }
            applyDisplayName(user, displayName)
        }

    // ------------------------------------------------------------------
    // Anonymous
    // ------------------------------------------------------------------

    override suspend fun signInAnonymously(): Result<EcoSortUser> =
        sessionOperation {
            // Firebase reuses an existing anonymous user. Reset both Firebase
            // and our cached state before asking it to mint a fresh identity.
            // A failed detach must not fall through to anonymous sign-in.
            clearFirebaseSession()

            val result = auth.signInAnonymously().await()
            val user = result.user
                ?: throw IllegalStateException("signInAnonymously returned no user")
            user.toEcoSortUser()
        }

    // ------------------------------------------------------------------
    // Google (Credential Manager)
    // ------------------------------------------------------------------

    override suspend fun signInWithGoogle(context: Context): Result<EcoSortUser> =
        authResult {
            sessionMutex.withLock {
                // Wait for any previous credential cleanup before opening the
                // picker. The picker itself remains cancellable.
                val idToken = requestGoogleIdToken(context)
                completeSessionOperation {
                    val credential = GoogleAuthProvider.getCredential(idToken, null)
                    val user = linkOrSignIn(credential) {
                        auth.signInWithCredential(credential).await().user
                            ?: throw IllegalStateException("signInWithCredential returned no user")
                    }
                    user.toEcoSortUser()
                }.getOrThrow()
            }
        }

    /**
     * Drives the Credential Manager bottom-sheet and extracts the Google ID
     * token.
     *
     * `setFilterByAuthorizedAccounts(false)` is the detail that makes this
     * work for first-time users: with `true` the sheet only shows accounts
     * that have previously authorised the app, and a user who has never
     * signed in sees an empty list and cannot proceed.
     *
     * [GetCredentialCancellationException] is caught and rethrown as a
     * distinct [AuthException] so the UI can say "cancelled" rather than
     * "failed" -- dismissing a sheet is a user choice, not an error.
     */
    private suspend fun requestGoogleIdToken(context: Context): String {
        val credentialManager = CredentialManager.create(context)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setServerClientId(context.getString(R.string.default_web_client_id))
            .setFilterByAuthorizedAccounts(false)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        val result = try {
            credentialManager.getCredential(context, request)
        } catch (cancelled: GetCredentialCancellationException) {
            throw AuthException(
                type = AuthErrorType.GOOGLE_CANCELLED,
                message = "Google Sign-In cancelled",
                cause = cancelled,
            )
        } catch (error: GetCredentialException) {
            // The exception's `type` is the developer-facing signal: a
            // misconfigured `default_web_client_id`, a missing SHA-1 in the
            // Firebase console, or an unavailable Google Play services all
            // surface here, and without the type they are indistinguishable
            // from a transient failure. Log the whole thing before wrapping it
            // in the closed AuthErrorType the UI renders.
            Log.e(
                TAG,
                "GetCredentialException occurred: type=${error.type}, message=${error.message}",
                error,
            )
            throw AuthException(
                type = AuthErrorType.GOOGLE_FAILED,
                message = error.message ?: "Google Sign-In failed",
                cause = error,
            )
        }

        val credential = result.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            return googleIdTokenCredential.idToken
        }

        throw AuthException(
            type = AuthErrorType.GOOGLE_FAILED,
            message = "Unexpected credential type: ${credential.type}",
        )
    }

    // ------------------------------------------------------------------
    // Sign-out
    // ------------------------------------------------------------------

    override suspend fun signOut() {
        sessionMutex.withLock {
            // Navigation can cancel the caller as soon as Unauthenticated is
            // emitted. Finish cleanup, but bound the external provider's wait.
            withContext(NonCancellable) {
                runCatching { clearFirebaseSession() }
                    .onFailure { Log.w(TAG, "FirebaseAuth.signOut failed", it) }
                runCatching {
                    withTimeoutOrNull(CREDENTIAL_CLEAR_TIMEOUT_MS) {
                        clearCredentialState()
                    }
                }.onFailure { Log.w(TAG, "Failed to clear CredentialManager state", it) }
            }
        }
    }

    private fun clearFirebaseSession() {
        try {
            auth.signOut()
            check(auth.currentUser == null) { "Firebase session was not cleared" }
        } finally {
            // Do not depend on the timing (or delivery) of an auth callback.
            previousState = AuthState.Unauthenticated
            _authState.value = AuthState.Unauthenticated
            syncScheduler.cancelSync()
        }
    }

    private suspend fun sessionOperation(
        operation: suspend () -> EcoSortUser,
    ): Result<EcoSortUser> = sessionMutex.withLock {
        completeSessionOperation(operation)
    }

    private suspend fun completeSessionOperation(
        operation: suspend () -> EcoSortUser,
    ): Result<EcoSortUser> = withContext(NonCancellable) {
        // Cancelling Task.await does not cancel the Firebase request. Keep the
        // lock until it finishes so a late result cannot undo a later sign-out.
        authResult {
            operation().also { publishAuthState(AuthState.Authenticated(it)) }
        }
    }

    private suspend fun authResult(operation: suspend () -> EcoSortUser): Result<EcoSortUser> =
        try {
            Result.success(operation())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error.toAuthException())
        }

    private fun publishAuthState(newState: AuthState) {
        val oldState = previousState
        previousState = newState
        _authState.value = newState
        val oldUid = (oldState as? AuthState.Authenticated)?.user?.uid
        val newUid = (newState as? AuthState.Authenticated)?.user?.uid
        if (oldUid != null && oldUid != newUid) syncScheduler.cancelSync()
        if (newUid != null && oldState != newState) syncScheduler.requestSync()
    }

    // ------------------------------------------------------------------
    // Anonymous linking
    // ------------------------------------------------------------------

    /**
     * The linking decision, in one place.
     *
     * When the current session is anonymous, [AuthCredential] is *linked* to
     * it rather than used to sign in fresh. Linking preserves the Firebase
     * UID, which is the primary key for every `user_state` row in Room and
     * every `users/{uid}/...` document in Firestore. Signing in instead would
     * mint a new UID and orphan the guest's entire history.
     *
     * The one case where linking cannot succeed is
     * [FirebaseAuthUserCollisionException]: the credential belongs to an
     * account that already exists on the cloud (the guest typed an email they
     * had registered with on another device, say). There is no way to merge
     * two server-side accounts from the client, so the graceful fallback is
     * to sign in to the existing account. The guest's local rows stay under
     * the old UID and are not lost -- they simply are not uploaded until the
     * user signs back into the anonymous account, which is the correct
     * behaviour: two accounts, two histories.
     *
     * @param fallback the plain sign-in path, invoked only when linking
     *   collides.
     */
    private suspend fun linkOrSignIn(
        credential: AuthCredential,
        fallback: suspend () -> FirebaseUser,
    ): FirebaseUser {
        val current = auth.currentUser
        if (current != null && current.isAnonymous) {
            return try {
                val result = current.linkWithCredential(credential).await()
                result.user ?: fallback()
            } catch (collision: FirebaseAuthUserCollisionException) {
                Log.i(TAG, "Anonymous link collided with an existing account; signing in instead")
                fallback()
            }
        }
        return fallback()
    }

    // ------------------------------------------------------------------
    // Display name (username)
    // ------------------------------------------------------------------

    /**
     * Writes [displayName] to [user]'s Firebase Auth profile and returns the
     * refreshed [EcoSortUser].
     *
     * `updateProfile` alone updates the server and the local cache, but the
     * in-memory `FirebaseUser` is only guaranteed to reflect the new name after
     * a `reload`, so both are awaited before mapping. A failure is wrapped in
     * [AuthErrorType.PROFILE_UPDATE_FAILED] -- distinct from the account
     * creation that preceded it -- because the account already exists at this
     * point and the retry must not create it again.
     */
    private suspend fun applyDisplayName(
        user: FirebaseUser,
        displayName: String,
    ): EcoSortUser {
        val trimmed = displayName.trim()
        try {
            user.updateProfile(
                UserProfileChangeRequest.Builder().setDisplayName(trimmed).build(),
            ).await()
            user.reload().await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Display name update failed", error)
            throw AuthException(
                AuthErrorType.PROFILE_UPDATE_FAILED,
                error.message ?: "Display name update failed",
                error,
            )
        }
        // Prefer the post-reload current user so the mapped profile carries the
        // name Firebase now holds, falling back to the instance we updated.
        return (auth.currentUser ?: user).toEcoSortUser()
    }

    // ------------------------------------------------------------------
    // Mapping
    // ------------------------------------------------------------------

    private fun mapAuthState(user: FirebaseUser?): AuthState =
        if (user == null) AuthState.Unauthenticated
        else AuthState.Authenticated(user.toEcoSortUser())

    private fun FirebaseUser.toEcoSortUser() = EcoSortUser(
        uid = uid,
        email = email,
        displayName = displayName,
        isAnonymous = isAnonymous,
    )

    /**
     * Translates the Firebase exception hierarchy into the small set of
     * error types the UI can render.
     *
     * The order of the `when` branches matters: [FirebaseAuthWeakPasswordException]
     * extends [FirebaseAuthInvalidCredentialsException], so it must be matched
     * first or a weak password would be reported as "invalid credentials".
     */
    private fun Throwable.toAuthException(): AuthException = when (this) {
        is AuthException -> this
        is FirebaseAuthWeakPasswordException -> AuthException(
            AuthErrorType.WEAK_PASSWORD, message ?: "Weak password", this,
        )
        is FirebaseAuthUserCollisionException -> AuthException(
            AuthErrorType.USER_COLLISION, message ?: "Account already exists", this,
        )
        is FirebaseAuthInvalidUserException -> AuthException(
            AuthErrorType.USER_NOT_FOUND, message ?: "No such user", this,
        )
        is FirebaseAuthInvalidCredentialsException -> AuthException(
            AuthErrorType.INVALID_CREDENTIALS, message ?: "Invalid credentials", this,
        )
        is FirebaseNetworkException -> AuthException(
            AuthErrorType.NETWORK_ERROR, message ?: "Network error", this,
        )
        else -> AuthException(
            AuthErrorType.GENERIC, message ?: "Authentication failed", this,
        )
    }

    private companion object {
        const val TAG = "EcoSort"
        const val CREDENTIAL_CLEAR_TIMEOUT_MS = 5_000L

        // Capture only the application context for this process-lived repository.
        fun credentialCleaner(context: Context): suspend () -> Unit = {
            CredentialManager.create(context)
                .clearCredentialState(ClearCredentialStateRequest())
        }
    }
}

/**
 * The small, closed set of authentication failures the UI can render.
 *
 * A sealed enum rather than raw Firebase exception types so the ViewModel
 * never imports `com.google.firebase.auth.*` and the mapping from error to
 * string resource is exhaustive at compile time.
 */
enum class AuthErrorType {
    /** The email field did not parse as an address. Caught client-side. */
    INVALID_EMAIL,

    /** Wrong password, or a malformed credential. */
    INVALID_CREDENTIALS,

    /** The email is already registered to another account. */
    USER_COLLISION,

    /** No account exists for the supplied email. */
    USER_NOT_FOUND,

    /** Firebase rejected the password as too weak. */
    WEAK_PASSWORD,

    /** The device could not reach Firebase. */
    NETWORK_ERROR,

    /** The user dismissed the Credential Manager sheet. Not an error. */
    GOOGLE_CANCELLED,

    /** Credential Manager or Google returned a failure. */
    GOOGLE_FAILED,

    /**
     * The account exists but writing the display name to its Firebase Auth
     * profile failed. Distinct from the other types because the recovery is a
     * rename of the already-created account, not a fresh sign-up.
     */
    PROFILE_UPDATE_FAILED,

    /**
     * The signed-in session no longer matches the UID an operation was initiated
     * against -- the account was switched, or signed out, while the operation
     * was queued. The operation is rejected rather than applied to whichever
     * account happens to hold the session now.
     */
    SESSION_MISMATCH,

    /** Anything else. */
    GENERIC,
}

/**
 * Carries an [AuthErrorType] so the ViewModel can map to a string resource
 * without inspecting Firebase exception classes.
 */
class AuthException(
    val type: AuthErrorType,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Maps an authentication failure to the string resource the UI renders.
 *
 * Shared by every screen that surfaces auth failures (Login/Register and the
 * Impact rename dialog) so the mapping stays exhaustive in one place: adding an
 * [AuthErrorType] is a compile error here rather than a silent "something went
 * wrong" on one screen and a correct message on another.
 */
@StringRes
fun authErrorMessageRes(error: Throwable): Int = when {
    error is AuthException -> when (error.type) {
        AuthErrorType.INVALID_EMAIL -> R.string.auth_error_invalid_email
        AuthErrorType.INVALID_CREDENTIALS -> R.string.auth_error_invalid_credentials
        AuthErrorType.USER_COLLISION -> R.string.auth_error_user_collision
        AuthErrorType.USER_NOT_FOUND -> R.string.auth_error_user_not_found
        AuthErrorType.WEAK_PASSWORD -> R.string.auth_error_weak_password
        AuthErrorType.NETWORK_ERROR -> R.string.auth_error_network
        AuthErrorType.GOOGLE_CANCELLED -> R.string.auth_error_google_cancelled
        AuthErrorType.GOOGLE_FAILED -> R.string.auth_error_google_failed
        AuthErrorType.PROFILE_UPDATE_FAILED -> R.string.auth_error_profile_update
        AuthErrorType.SESSION_MISMATCH -> R.string.auth_error_session_changed
        AuthErrorType.GENERIC -> R.string.auth_error_generic
    }

    else -> R.string.auth_error_generic
}
