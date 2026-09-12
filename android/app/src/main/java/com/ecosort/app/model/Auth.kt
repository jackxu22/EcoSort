package com.ecosort.app.model

/**
 * The authenticated user as the rest of the app sees it.
 *
 * Deliberately a plain data class rather than a Firebase `FirebaseUser`
 * wrapper: the UI and ViewModels must not import Firebase types, and the
 * mapping from `FirebaseUser` to [EcoSortUser] is the single place where
 * anonymous-vs-permanent and display-name-vs-email are decided.
 *
 * @param isAnonymous `true` when the session was created by
 *   [com.google.firebase.auth.FirebaseAuth.signInAnonymously] and has not yet
 *   been linked to a permanent credential. The Impact screen uses this to show
 *   the "Guest Account" tag and the sign-in prompt.
 */
data class EcoSortUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val isAnonymous: Boolean,
) {
    /** Best available label for the user: display name, then email, then "Guest". */
    val displayLabel: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: email?.takeIf { it.isNotBlank() }
            ?: "Guest"
}

/**
 * Reactive session state exposed by [com.ecosort.app.data.AuthRepository].
 *
 * Three states rather than two because the first emission from
 * `FirebaseAuth.AuthStateListener` arrives asynchronously: a screen that
 * collected [Loading] must not flash "Unauthenticated" and then "Authenticated"
 * on a cold start where the user is already signed in.
 */
sealed interface AuthState {

    /** Initial state before FirebaseAuth has resolved the persisted session. */
    data object Loading : AuthState

    /** No Firebase session at all -- not even an anonymous one. */
    data object Unauthenticated : AuthState

    /** A Firebase session exists; [user] carries the mapped profile. */
    data class Authenticated(val user: EcoSortUser) : AuthState
}
