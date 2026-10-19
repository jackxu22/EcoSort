package com.ecosort.app.data.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Whose rows a piece of local data belongs to.
 *
 * The app is offline-first and has no sign-in gate, so there is always an
 * identity: a Firebase UID when somebody is signed in, and a stable
 * device-local guest id otherwise. Every scan, day and profile row is filed
 * under one of them, and [com.ecosort.app.data.LocalDataOwnership] moves a
 * guest's rows to the account that signs in, which is what lets a guest keep
 * their streak and then sign in without the numbers moving underneath them.
 *
 * The distinction is not cosmetic. Only [Firebase] may reach the cloud: writing
 * a guest profile to `users/{guestId}` would create documents nobody can ever
 * authenticate to again, and Firestore security rules that require an
 * authenticated uid would reject them anyway. [Guest] therefore keeps the sync
 * engine local-only, which is the whole point of the sealed type -- the rule is
 * enforced by a type check rather than by remembering to compare a boolean.
 */
sealed interface UserIdentity {

    /** Primary key used for `user_state` and, for [Firebase], the Firestore path. */
    val id: String

    /**
     * Signed in; [id] is the Firebase UID.
     *
     * @param isAnonymous a "Continue as Guest" session. It syncs like any other
     *   account, but it can never be signed in to a second time, so once it is
     *   replaced its rows are handed on rather than left behind.
     */
    data class Firebase(override val id: String, val isAnonymous: Boolean = false) : UserIdentity

    /** Not signed in; [id] is a UUID generated once per install and never uploaded. */
    data class Guest(override val id: String) : UserIdentity
}

/**
 * Resolves the identity the local database should attribute writes to.
 *
 * `suspend` because an implementation may have to read it from disk or from an
 * auth token; callers are already off the main thread.
 */
interface UserIdentityProvider {
    suspend fun currentIdentity(): UserIdentity

    /**
     * The identity as a stream, so a profile on screen follows a sign-in or
     * sign-out instead of showing the previous account's numbers.
     *
     * The default emits once per collection, which is all an identity that
     * cannot change (a guest id, a test double) needs; implementations backed
     * by FirebaseAuth override it to also emit when the session changes.
     */
    fun observeIdentity(): Flow<UserIdentity> = flow { emit(currentIdentity()) }
}
