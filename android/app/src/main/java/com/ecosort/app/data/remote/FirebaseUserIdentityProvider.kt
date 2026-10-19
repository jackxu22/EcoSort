package com.ecosort.app.data.remote

import android.content.Context
import android.content.SharedPreferences
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.data.sync.UserIdentityProvider
import com.google.firebase.auth.FirebaseAuth
import java.util.UUID
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import androidx.core.content.edit

/**
 * Identity backed by FirebaseAuth, with a device-local guest fallback.
 *
 * The app has no sign-in gate and must not grow one for the sake of the sync
 * engine, so "who is this" always has an answer: the Firebase UID when there is
 * a session, and a UUID minted once per install otherwise. This class only
 * reports which; moving a guest's rows to the account that signs in is
 * [com.ecosort.app.data.LocalDataOwnership], which wraps it.
 */
class FirebaseUserIdentityProvider(
    private val auth: FirebaseAuth,
    private val guestIds: GuestIdentityStore,
) : UserIdentityProvider {

    override suspend fun currentIdentity(): UserIdentity = resolve()

    /**
     * Re-resolves on every auth state change, so signing in or out moves the
     * profile stream onto the right row without a screen having to be rebuilt.
     * FirebaseAuth invokes the listener once on registration, which supplies the
     * initial emission.
     */
    override fun observeIdentity(): Flow<UserIdentity> = callbackFlow {
        val authListener = FirebaseAuth.AuthStateListener { trySend(resolve()) }
        // Linking a guest session to a credential keeps its UID, so FirebaseAuth
        // does not count it as an auth-state change. It does mint a new token,
        // and that is the only signal that the session stopped being anonymous.
        val tokenListener = object : FirebaseAuth.IdTokenListener {
            override fun onIdTokenChanged(changed: FirebaseAuth) {
                trySend(resolve())
            }
        }
        auth.addAuthStateListener(authListener)
        auth.addIdTokenListener(tokenListener)
        awaitClose {
            auth.removeAuthStateListener(authListener)
            auth.removeIdTokenListener(tokenListener)
        }
    }

    private fun resolve(): UserIdentity {
        // `auth.currentUser` throws IllegalStateException when FirebaseApp never
        // initialised -- a debug build without a valid google-services.json, say.
        // That is a reason not to sync, never a reason to refuse to save a scan.
        val user = runCatching { auth.currentUser }.getOrNull()
        val uid = user?.uid
        return if (user == null || uid.isNullOrBlank()) {
            UserIdentity.Guest(guestIds.guestId())
        } else {
            UserIdentity.Firebase(uid, isAnonymous = user.isAnonymous)
        }
    }
}

/**
 * The stable id for a device with no signed-in user.
 *
 * Generated on first use and then read from preferences forever: a fresh UUID on
 * every launch would give every session its own empty profile, and a streak
 * would reset each morning for reasons that have nothing to do with sorting.
 *
 * `synchronized` because two coroutines can ask during the same cold start --
 * the ledger resolving a scan while a screen collects the profile -- and both
 * must get the same id.
 */
class GuestIdentityStore(context: Context) {

    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)

    fun guestId(): String = synchronized(this) {
        preferences.getString(KEY_GUEST_ID, null)
            ?: "$GUEST_ID_PREFIX${UUID.randomUUID()}".also { generated ->
                // apply() is asynchronous on disk but immediate in memory, so
                // every later read in this process sees the same id.
                preferences.edit { putString(KEY_GUEST_ID, generated) }
            }
    }

    private companion object {
        const val PREFERENCES_FILE = "ecosort_identity"
        const val KEY_GUEST_ID = "guest_user_id"

        /** Prefix so a guest row is recognisable next to a 28-character UID. */
        const val GUEST_ID_PREFIX = "guest-"
    }
}
