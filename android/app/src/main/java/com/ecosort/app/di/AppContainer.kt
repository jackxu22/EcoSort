package com.ecosort.app.di

import android.content.Context
import android.util.Log
import com.ecosort.app.data.RoomScanHistoryRepository
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.data.local.EcoSortDatabase
import com.ecosort.app.data.remote.FirebaseProvider
import com.ecosort.app.ml.LiteRtWasteDetector
import com.ecosort.app.ml.StubWasteDetector
import com.ecosort.app.ml.WasteDetector
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Hand-rolled dependency container; ViewModels reach it through
 * [com.ecosort.app.EcoSortApplication] in their `Factory`.
 */
interface AppContainer {
    val scanHistoryRepository: ScanHistoryRepository
    val wasteDetector: WasteDetector

    /**
     * Firebase clients are surfaced here rather than imported directly by
     * feature code, so a ViewModel only ever sees the AppContainer seam and
     * tests can swap the cloud half without stubbing Firebase statically.
     */
    val auth: FirebaseAuth
    val firestore: FirebaseFirestore
}

class DefaultAppContainer(context: Context) : AppContainer {

    private val appContext = context.applicationContext

    private val database: EcoSortDatabase by lazy { EcoSortDatabase.getInstance(appContext) }

    override val scanHistoryRepository: ScanHistoryRepository by lazy {
        RoomScanHistoryRepository(database.scanRecordDao())
    }

    /**
     * The real detector when `assets/ecosort/` holds a model that honours the
     * card, the stub otherwise.
     *
     * The fallback is not silent, and deliberately not only a log line: the
     * stub reports `modelVersion = "stub"`, and every scan it produces is
     * persisted with that string. So a build that quietly lost its model shows
     * up in History and in `scan_records`, not just in a logcat nobody was
     * watching during the demo.
     *
     * `Throwable` rather than `Exception` because a missing LiteRT native
     * library arrives as `UnsatisfiedLinkError`, which is neither.
     */
    override val wasteDetector: WasteDetector by lazy {
        try {
            LiteRtWasteDetector.fromAssets(appContext)
        } catch (error: Throwable) {
            Log.e(TAG, "LiteRT detector unavailable; falling back to the stub", error)
            StubWasteDetector()
        }
    }

    // FirebaseProvider is itself lazy, so this only binds the container's
    // surface to the singleton -- no FirebaseApp access happens until a
    // caller actually reads `container.auth` / `container.firestore`.
    override val auth: FirebaseAuth by lazy { FirebaseProvider.auth }
    override val firestore: FirebaseFirestore by lazy { FirebaseProvider.firestore }

    private companion object {
        const val TAG = "EcoSort"
    }
}
