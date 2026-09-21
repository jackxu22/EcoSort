package com.ecosort.app

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ecosort.app.data.remote.FirebaseProvider
import com.ecosort.app.di.AppContainer
import com.ecosort.app.ui.EcoSortApp
import com.ecosort.app.ui.theme.EcoSortTheme

class MainActivity : ComponentActivity() {

    private val container: AppContainer
        get() = (application as EcoSortApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logFirebaseStatus()
        enableEdgeToEdge()
        setContent {
            EcoSortTheme {
                EcoSortApp()
            }
        }
    }

    /**
     * Foreground sync trigger (SCRUM-98).
     *
     * Saving a scan already asks for an upload; this catches everything else --
     * a backlog built up while offline, a run cancelled by process death, a
     * profile that was merged from another device and never pushed back.
     *
     * `onStart` rather than `onResume`: once per time the app comes to the front,
     * not once per permission dialog dismissed. Enqueueing is unique work with
     * an append policy, so even a rapid rotate cannot build up a queue.
     */
    override fun onStart() {
        super.onStart()
        container.syncScheduler.requestSync()
    }

    /**
     * Sanity check that the google-services Gradle plugin picked up
     * `app/google-services.json` at build time and that `FirebaseApp`
     * auto-initialised before this Activity resumed.
     *
     * A missing or malformed JSON surfaces as `IllegalStateException` from
     * `FirebaseAuth.getInstance()`, so the whole probe is wrapped in
     * `runCatching` -- we log the failure at WARN and let the app continue,
     * because the on-device scan pipeline must still work when the cloud
     * half is misconfigured.
     */
    private fun logFirebaseStatus() {
        runCatching {
            val auth = FirebaseProvider.auth
            // Touching `firestore` here as well proves the PersistentCacheSettings
            // path in FirebaseProvider does not throw on first access.
            val firestore = FirebaseProvider.firestore
            Log.i(
                TAG,
                "Firebase ready: appName=${auth.app.name}, " +
                    "projectId=${firestore.app.options.projectId}, " +
                    "signedIn=${auth.currentUser?.uid ?: "anonymous"}"
            )
        }.onFailure { error ->
            Log.w(TAG, "Firebase sanity check failed", error)
        }
    }

    private companion object {
        const val TAG = "EcoSort"
    }
}
