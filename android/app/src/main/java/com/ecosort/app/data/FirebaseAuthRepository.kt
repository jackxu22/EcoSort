package com.ecosort.app.data

import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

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
) : AuthRepository {

    /**
     * Application context only. The repository lives as long as the process, so
     * capturing an [android.app.Activity] here would leak it for the whole
     * session; [signOut] needs a context solely to reach the Android Credential
     * Manager, and the application context is the correct, leak-free handle.
     */
    private val context: Context = context.applicationContext

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    /**
     * Tracks the previous state so the listener can detect *transitions*
     * rather than re-emissions. FirebaseAuth invokes the listener once on
     * registration and again on every change; without this guard a cold start
     * with a persisted session would trigger a sync that `MainActivity.onStart`
     * already requested, and a sign-out would cancel work twice.
     */
    private var previousState: AuthState = AuthState.Loading

    init {
        auth.addAuthStateListener { firebaseAuth ->
            val newState = mapAuthState(firebaseAuth.currentUser)
            val oldState = previousState
            previousState = newState
            _authState.value = newState

            when {
                newState is AuthState.Authenticated && oldState !is AuthState.Authenticated -> {
                    // A session just appeared (cold start with a persisted token,
                    // a fresh sign-in, or an anonymous account that was linked).
                    // Upload anything that accumulated offline and pull the
                    // remote profile down.
                    syncScheduler.requestSync()
                }

                newState is AuthState.Unauthenticated && oldState is AuthState.Authenticated -> {
                    // The previous user's immediate sync chain must not run
                    // against the new (absent) identity.
                    syncScheduler.cancelSync()
                }
            }
        }
    }

    override val currentUser: EcoSortUser?
        get() = runCatching { auth.currentUser?.toEcoSortUser() }.getOrNull()

    // ------------------------------------------------------------------
    // Email / password
    // ------------------------------------------------------------------

    override suspend fun signInWithEmail(email: String, password: String): Result<EcoSortUser> =
        runCatching {
            val credential = EmailAuthProvider.getCredential(email, password)
            val user = linkOrSignIn(credential) {
                auth.signInWithEmailAndPassword(email, password).await().user
                    ?: throw IllegalStateException("signInWithEmailAndPassword returned no user")
            }
            user.toEcoSortUser()
        }.recoverCatching { throw it.toAuthException() }

    override suspend fun signUpWithEmail(email: String, password: String): Result<EcoSortUser> =
        runCatching {
            val credential = EmailAuthProvider.getCredential(email, password)
            val user = linkOrSignIn(credential) {
                auth.createUserWithEmailAndPassword(email, password).await().user
                    ?: throw IllegalStateException("createUserWithEmailAndPassword returned no user")
            }
            user.toEcoSortUser()
        }.recoverCatching { throw it.toAuthException() }

    // ------------------------------------------------------------------
    // Anonymous
    // ------------------------------------------------------------------

    override suspend fun signInAnonymously(): Result<EcoSortUser> =
        runCatching {
            // Guest-deadlock recovery. "Continue as Guest" is reachable straight
            // after a sign-out, and if that sign-out left a stale or partially
            // detached user on FirebaseAuth -- the Credential Manager state and
            // the Firebase session clear on different schedules -- a bare
            // signInAnonymously can resolve against the lingering identity or
            // fail to mint a fresh one, stranding the caller on a UID it cannot
            // use. Detach whatever is there first so the anonymous sign-in below
            // always starts clean and returns a brand-new UID.
            //
            // This path never links: linkOrSignIn is reserved for permanent
            // account upgrades, and folding it in here is what would turn a
            // fresh guest session into a reuse of the stale one.
            if (auth.currentUser != null) {
                Log.i(TAG, "Stale session present before anonymous sign-in; signing out first")
                runCatching { auth.signOut() }
                    .onFailure { Log.w(TAG, "signOut before anonymous sign-in failed", it) }
                syncScheduler.cancelSync()
            }

            val result = auth.signInAnonymously().await()
            val user = result.user
                ?: throw IllegalStateException("signInAnonymously returned no user")
            user.toEcoSortUser()
        }.recoverCatching { throw it.toAuthException() }

    // ------------------------------------------------------------------
    // Google (Credential Manager)
    // ------------------------------------------------------------------

    override suspend fun signInWithGoogle(context: Context): Result<EcoSortUser> =
        runCatching {
            val idToken = requestGoogleIdToken(context)
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val user = linkOrSignIn(credential) {
                auth.signInWithCredential(credential).await().user
                    ?: throw IllegalStateException("signInWithCredential returned no user")
            }
            user.toEcoSortUser()
        }.recoverCatching { throw it.toAuthException() }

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
        // Clear the Android Credential Manager's cached state first, and
        // separately from Firebase. The two are independent: FirebaseAuth.signOut
        // ends the Firebase session but leaves the OS-level credential (the
        // Google account the picker last returned) in place, so switching
        // accounts or dropping back to guest mode can silently re-present the
        // previous user. Best-effort -- a failure here must never block the
        // sign-out that follows.
        runCatching {
            CredentialManager.create(context)
                .clearCredentialState(ClearCredentialStateRequest())
        }.onFailure { Log.w(TAG, "Failed to clear CredentialManager state", it) }

        runCatching { auth.signOut() }
            .onFailure { Log.w(TAG, "FirebaseAuth.signOut failed", it) }

        // The auth state listener fires synchronously inside auth.signOut() and
        // already cancels the sync chain; this is the belt-and-braces call for
        // the case where the listener was never registered (a test double).
        syncScheduler.cancelSync()

        // Guarantee the terminal state. The listener normally flips _authState
        // to Unauthenticated, but if it never fired -- no listener attached, or
        // signOut threw before detaching -- a lingering Authenticated here is
        // exactly the stale state that deadlocks the next guest sign-in. Setting
        // it explicitly makes the transition unconditional.
        if (_authState.value !is AuthState.Unauthenticated) {
            previousState = AuthState.Unauthenticated
            _authState.value = AuthState.Unauthenticated
        }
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
