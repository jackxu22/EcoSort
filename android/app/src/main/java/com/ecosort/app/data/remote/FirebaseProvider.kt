package com.ecosort.app.data.remote

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings

/**
 * Single entry point for Firebase clients, so the rest of the app depends on
 * this object rather than on the static Firebase getters directly. That
 * indirection is what lets [com.ecosort.app.di.AppContainer] expose the cloud
 * surface alongside the local Room repositories without leaking Firebase
 * imports into every ViewModel factory.
 *
 * Lazy on purpose: touching [FirebaseAuth.getInstance] forces the
 * `FirebaseApp` initialised by the ContentProvider shipped with firebase-common
 * to be visible. Anything earlier (e.g. `Application.attachBaseContext`) races
 * that provider and throws `IllegalStateException`.
 */
object FirebaseProvider {

    /** Email/password + federated sign-in entry point for the auth flow. */
    val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }

    /**
     * Firestore with an explicitly-configured persistent disk cache.
     *
     * Persistent cache is already Firestore's Android default, but declaring
     * it here keeps the choice visible -- and gives us one place to tune the
     * cache size once offline-first scan history sync needs it -- instead of
     * relying on an implicit default that could change underneath the app.
     *
     * `firestoreSettings` must be assigned before any other call on the
     * instance; Firestore throws `IllegalStateException` once it has been
     * "used". Wrapping the assignment inside the `lazy` block guarantees the
     * ordering for every caller of [FirebaseProvider.firestore].
     */
    val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance().apply {
            firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
                .build()
        }
    }
}
