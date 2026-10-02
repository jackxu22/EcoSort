package com.ecosort.app.data

import android.content.Context
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory [AuthRepository] for ViewModel and integration unit tests.
 *
 * Mirrors the production linking semantics so the tests exercise the same
 * decision tree [FirebaseAuthRepository] does:
 *
 * - An anonymous user who signs in with a credential *keeps* their UID
 *   (link), unless [collisionOnLink] is set, in which case the link fails
 *   with [AuthErrorType.USER_COLLISION] and the fake falls back to a fresh
 *   sign-in that mints a new UID -- exactly the production fallback.
 * - A non-anonymous user who signs in simply replaces the session.
 * - [signInAnonymously] never links: like production it always mints a *fresh*
 *   anonymous UID, recovering first if a stale session is still attached.
 * - [signOut] clears the session, records the call so a test can assert the
 *   sync scheduler was asked to cancel, and mirrors production by clearing the
 *   Credential Manager state (see [credentialStateCleared]).
 *
 * Every operation is recorded in [operationLog] so a test can assert not just
 * the resulting state but *which path* the repository took to get there.
 */
class FakeAuthRepository : AuthRepository {

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    override val currentUser: EcoSortUser?
        get() = (_authState.value as? AuthState.Authenticated)?.user

    /** When `true`, the next link attempt fails with [AuthErrorType.USER_COLLISION]. */
    var collisionOnLink: Boolean = false

    /**
     * When `true`, the *account* step of the next sign-up (or the next
     * [updateDisplayName]) succeeds but the profile write fails with
     * [AuthErrorType.PROFILE_UPDATE_FAILED], mirroring the production two-step
     * registration where the account exists before the username is saved.
     */
    var failNextProfileUpdate: Boolean = false

    /** When set, the next operation fails with this exception instead of succeeding. */
    var nextOperationError: AuthException? = null

    /** Ordered log of every operation the fake performed, for path assertions. */
    val operationLog = mutableListOf<String>()

    /** UIDs minted by fallback sign-ins, so a test can assert the UID changed. */
    var nextFallbackUid: String = "fallback-uid-1"

    /**
     * Mirrors production [signOut] clearing the Android Credential Manager's
     * cached credential state. Set once [signOut] runs so a test can assert the
     * cleanup fired, not just that the session ended.
     */
    var credentialStateCleared: Boolean = false
        private set

    /** Monotonic so every [signInAnonymously] mints a distinct, fresh UID. */
    private var anonymousCounter: Int = 0

    // ------------------------------------------------------------------
    // Session setup helpers
    // ------------------------------------------------------------------

    fun setAuthenticated(user: EcoSortUser) {
        _authState.value = AuthState.Authenticated(user)
    }

    fun setAnonymous(uid: String = "anon-uid-1") {
        setAuthenticated(
            EcoSortUser(uid = uid, email = null, displayName = null, isAnonymous = true)
        )
    }

    fun setUnauthenticated() {
        _authState.value = AuthState.Unauthenticated
    }

    fun setLoading() {
        _authState.value = AuthState.Loading
    }

    // ------------------------------------------------------------------
    // AuthRepository
    // ------------------------------------------------------------------

    override suspend fun signInWithEmail(email: String, password: String): Result<EcoSortUser> =
        performOperation("signInWithEmail") { currentUid ->
            EcoSortUser(
                uid = currentUid ?: "email-uid-1",
                email = email,
                displayName = null,
                isAnonymous = false,
            )
        }

    override suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String,
    ): Result<EcoSortUser> {
        // Step 1: create/link the account. This establishes the session (and,
        // for an anonymous upgrade, preserves the UID) *before* the name exists.
        val created = performOperation("signUpWithEmail") { currentUid ->
            EcoSortUser(
                uid = currentUid ?: "new-uid-1",
                email = email,
                displayName = null,
                isAnonymous = false,
            )
        }
        if (created.isFailure) return created

        // Step 2: save the username to the profile. A failure here leaves the
        // account signed in but unnamed, exactly the recoverable-retry case.
        return applyDisplayName(created.getOrThrow(), displayName, "signUpWithEmail")
    }

    override suspend fun updateDisplayName(
        displayName: String,
        expectedUid: String,
    ): Result<EcoSortUser> {
        val current = currentUser
        if (current == null) {
            // Serialized behind a sign-out: nobody to rename, fail cleanly.
            operationLog += "updateDisplayName:no-user"
            return Result.failure(
                AuthException(AuthErrorType.SESSION_MISMATCH, "No signed-in user to rename"),
            )
        }
        if (current.uid != expectedUid) {
            // The session moved to a different account after this rename was
            // initiated. Reject rather than rename the wrong account -- this is
            // the race the UID binding exists to close.
            operationLog += "updateDisplayName:uid-mismatch"
            return Result.failure(
                AuthException(AuthErrorType.SESSION_MISMATCH, "Session changed"),
            )
        }
        return applyDisplayName(current, displayName, "updateDisplayName")
    }

    /**
     * The shared profile-write step. Publishes the renamed user through
     * [authState] on success so collectors refresh immediately, and returns a
     * [AuthErrorType.PROFILE_UPDATE_FAILED] failure -- leaving the session and
     * the previous name intact -- when [failNextProfileUpdate] is set.
     */
    private fun applyDisplayName(
        user: EcoSortUser,
        displayName: String,
        operation: String,
    ): Result<EcoSortUser> {
        if (failNextProfileUpdate) {
            failNextProfileUpdate = false
            operationLog += "$operation:profile-update-failed"
            return Result.failure(
                AuthException(AuthErrorType.PROFILE_UPDATE_FAILED, "profile write failed"),
            )
        }
        val renamed = user.copy(displayName = displayName.trim())
        operationLog += "$operation:profile-updated"
        _authState.value = AuthState.Authenticated(renamed)
        return Result.success(renamed)
    }

    override suspend fun signInAnonymously(): Result<EcoSortUser> {
        nextOperationError?.let { error ->
            nextOperationError = null
            operationLog += "signInAnonymously:error:${error.type}"
            return Result.failure(error)
        }

        // Standalone guest entry, mirroring production: signInAnonymously never
        // links (that path is reserved for permanent-account upgrades) and
        // always mints a fresh anonymous UID. If a session is still attached --
        // the stale state behind the guest deadlock -- recover from it first
        // rather than reusing the lingering identity.
        if (currentUser != null) {
            operationLog += "signInAnonymously:recovered-stale-session"
        }
        operationLog += "signInAnonymously:fresh-session"
        val user = EcoSortUser(
            uid = "anon-uid-${anonymousCounter++}",
            email = null,
            displayName = null,
            isAnonymous = true,
        )
        _authState.value = AuthState.Authenticated(user)
        return Result.success(user)
    }

    override suspend fun signInWithGoogle(context: Context): Result<EcoSortUser> =
        performOperation("signInWithGoogle") { currentUid ->
            EcoSortUser(
                uid = currentUid ?: "google-uid-1",
                email = "user@gmail.com",
                displayName = "Google User",
                isAnonymous = false,
            )
        }

    override suspend fun signOut() {
        // Production clears the Credential Manager's cached state as part of
        // sign-out; mirror that so the contract is testable, then end the
        // session unconditionally.
        credentialStateCleared = true
        operationLog += "signOut"
        _authState.value = AuthState.Unauthenticated
    }

    // ------------------------------------------------------------------
    // Linking simulation
    // ------------------------------------------------------------------

    /**
     * The shared operation envelope.
     *
     * [buildUser] receives the UID that a *link* would preserve (the current
     * anonymous UID), or `null` when there is nothing to link. The fake then
     * decides whether to link, fall back, or fail -- the same three branches
     * [FirebaseAuthRepository.linkOrSignIn] takes.
     */
    private suspend fun performOperation(
        name: String,
        buildUser: (currentUid: String?) -> EcoSortUser,
    ): Result<EcoSortUser> {
        nextOperationError?.let { error ->
            nextOperationError = null
            operationLog += "$name:error:${error.type}"
            return Result.failure(error)
        }

        val current = currentUser
        val isAnonymous = current?.isAnonymous == true

        return if (isAnonymous && collisionOnLink) {
            // Link collides: the account already exists on the cloud. The
            // production fallback signs in fresh, which mints a new UID and
            // orphans the anonymous history -- the correct behaviour, because
            // two server-side accounts cannot be merged from the client.
            collisionOnLink = false
            operationLog += "$name:link-collision-fallback"
            val user = buildUser(null).copy(uid = nextFallbackUid)
            _authState.value = AuthState.Authenticated(user)
            Result.success(user)
        } else if (isAnonymous) {
            // Link succeeds: the anonymous UID is preserved.
            operationLog += "$name:link-success"
            val user = buildUser(current?.uid)
            _authState.value = AuthState.Authenticated(user)
            Result.success(user)
        } else {
            // No anonymous session to link; plain sign-in.
            operationLog += "$name:sign-in"
            val user = buildUser(null)
            _authState.value = AuthState.Authenticated(user)
            Result.success(user)
        }
    }
}
