package com.ecosort.app.di

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import androidx.work.WorkManager
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.data.FirebaseAuthRepository
import com.ecosort.app.data.DailyQuizRepository
import com.ecosort.app.data.LocalDataOwnership
import com.ecosort.app.data.RecyclePointRepository
import com.ecosort.app.data.RoomScanHistoryRepository
import com.ecosort.app.data.RoomScanLedger
import com.ecosort.app.data.RoomStatsRepository
import com.ecosort.app.data.RoomUserRepository
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.data.ScanLedger
import com.ecosort.app.data.StatsRepository
import com.ecosort.app.data.RoomTrashpediaRepository
import com.ecosort.app.data.TrashpediaRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.data.local.EcoSortDatabase
import com.ecosort.app.data.location.FusedLocationProvider
import com.ecosort.app.data.location.LocationProvider
import com.ecosort.app.data.remote.FirebaseProvider
import com.ecosort.app.data.remote.FirebaseUserIdentityProvider
import com.ecosort.app.data.remote.FirestoreDailyQuizRepository
import com.ecosort.app.data.remote.FirestoreRecyclePointRepository
import com.ecosort.app.data.remote.FirestoreSyncApi
import com.ecosort.app.data.remote.GuestIdentityStore
import com.ecosort.app.data.sync.DefaultSyncEngine
import com.ecosort.app.data.sync.NoOpSyncScheduler
import com.ecosort.app.data.sync.SharedPreferencesRestoreLog
import com.ecosort.app.data.sync.SyncApi
import com.ecosort.app.data.sync.SyncEngine
import com.ecosort.app.data.sync.SyncScheduler
import com.ecosort.app.data.sync.UserIdentityProvider
import com.ecosort.app.data.sync.WorkManagerSyncScheduler
import com.ecosort.app.ml.LiteRtWasteDetector
import com.ecosort.app.ml.StubWasteDetector
import com.ecosort.app.ml.WasteDetector
import com.ecosort.app.ui.scan.DataStoreScanModePreferences
import com.ecosort.app.ui.scan.ScanModePreferences
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Hand-rolled dependency container; ViewModels reach it through
 * [com.ecosort.app.EcoSortApplication] in their `Factory`.
 */
interface AppContainer {
    val scanHistoryRepository: ScanHistoryRepository
    val statsRepository: StatsRepository
    val userRepository: UserRepository
    val wasteDetector: WasteDetector

    /** The cloud-synced Daily Quiz and its leaderboard (WBS 2.4.4, SCRUM-60). */
    val dailyQuizRepository: DailyQuizRepository

    /**
     * The offline Trashpedia guidance popup's lookup -- entirely local, no
     * Firestore involved, since disposal guidance has to work with the phone
     * in airplane mode standing in front of the bins.
     */
    val trashpediaRepository: TrashpediaRepository

    /** The recycle map's shared, cloud-only points and community submissions. */
    val recyclePointRepository: RecyclePointRepository

    /** The device's position, for the recycle map's "nearest" origin. */
    val locationProvider: LocationProvider

    /**
     * Session management. The UI collects [AuthRepository.authState] to gate
     * the profile header and the sign-in prompt; the data layer reads
     * [AuthRepository.currentUser] to resolve the active UID.
     */
    val authRepository: AuthRepository

    /**
     * The sync engine and its scheduler are separate because they have separate
     * callers: [SyncWorker] runs the engine, while the repository and the
     * activity only ever ask the scheduler to enqueue one.
     */
    val syncEngine: SyncEngine
    val syncScheduler: SyncScheduler

    /** Where the Scan tab's Quick/Learn toggle survives a restart (SCRUM-61). */
    val scanModePreferences: ScanModePreferences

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

    /**
     * One identity for the whole app: the ledger attributes writes with it, the
     * repositories read the rows behind it, and the sync engine uses it to
     * decide whether a cloud path exists at all. A fresh instance per caller
     * would risk two components disagreeing about who is signed in mid-session.
     *
     * Wrapped in [LocalDataOwnership], so nothing can learn the current id
     * before the rows that should follow it there have been moved.
     */
    private val userIdentityProvider: UserIdentityProvider by lazy {
        val guestIds = GuestIdentityStore(appContext)
        LocalDataOwnership(
            delegate = FirebaseUserIdentityProvider(FirebaseProvider.auth, guestIds),
            guestId = guestIds::guestId,
            scanRecordDao = database.scanRecordDao(),
            dailyStatsDao = database.dailyStatsDao(),
            userStateDao = database.userStateDao(),
            inTransaction = { block -> database.withTransaction { block() } },
        )
    }

    private val syncApi: SyncApi by lazy { FirestoreSyncApi(FirebaseProvider.firestore) }

    private val scanLedger: ScanLedger by lazy {
        RoomScanLedger(
            database = database,
            scanRecordDao = database.scanRecordDao(),
            dailyStatsDao = database.dailyStatsDao(),
            userStateDao = database.userStateDao(),
            identityProvider = userIdentityProvider,
        )
    }

    override val scanHistoryRepository: ScanHistoryRepository by lazy {
        RoomScanHistoryRepository(
            dao = database.scanRecordDao(),
            ledger = scanLedger,
            syncScheduler = syncScheduler,
            identityProvider = userIdentityProvider,
            syncApi = syncApi,
        )
    }

    override val statsRepository: StatsRepository by lazy {
        RoomStatsRepository(database.dailyStatsDao(), userIdentityProvider)
    }

    override val userRepository: UserRepository by lazy {
        RoomUserRepository(database.userStateDao(), userIdentityProvider)
    }

    override val dailyQuizRepository: DailyQuizRepository by lazy {
        FirestoreDailyQuizRepository(FirebaseProvider.firestore)
    }

    override val trashpediaRepository: TrashpediaRepository by lazy {
        RoomTrashpediaRepository(database.trashpediaDao())
    }

    override val recyclePointRepository: RecyclePointRepository by lazy {
        FirestoreRecyclePointRepository(FirebaseProvider.firestore)
    }

    override val locationProvider: LocationProvider by lazy { FusedLocationProvider(appContext) }

    /**
     * Created before [syncScheduler] is first read, because the repository
     * registers a `FirebaseAuth.AuthStateListener` in its `init` block that
     * calls [SyncScheduler.requestSync] and [SyncScheduler.cancelSync] on
     * session transitions. Both are lazy, so the order of first *access*
     * decides the order of construction -- and the listener must not fire
     * into a scheduler that does not exist yet.
     */
    override val authRepository: AuthRepository by lazy {
        FirebaseAuthRepository(
            context = appContext,
            auth = FirebaseProvider.auth,
            syncScheduler = syncScheduler,
        )
    }

    override val syncEngine: SyncEngine by lazy {
        DefaultSyncEngine(
            identityProvider = userIdentityProvider,
            syncApi = syncApi,
            scanRecordDao = database.scanRecordDao(),
            dailyStatsDao = database.dailyStatsDao(),
            userStateDao = database.userStateDao(),
            restoreLog = SharedPreferencesRestoreLog(appContext),
        )
    }

    /**
     * Degrades to [NoOpSyncScheduler] instead of throwing.
     *
     * The scheduler sits on the scan write path, so a WorkManager that cannot be
     * reached -- an instrumented test, a device where the initializer was
     * disabled -- must cost the app its uploads and nothing else. Scans keep
     * being saved, and every row stays flagged unsynced for whenever a scheduler
     * does exist.
     */
    override val syncScheduler: SyncScheduler by lazy {
        runCatching { WorkManagerSyncScheduler(WorkManager.getInstance(appContext)) }
            .getOrElse { error ->
                Log.w(TAG, "WorkManager unavailable; cloud sync scheduling disabled", error)
                NoOpSyncScheduler
            }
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

    override val scanModePreferences: ScanModePreferences by lazy {
        DataStoreScanModePreferences(appContext)
    }

    private companion object {
        const val TAG = "EcoSort"
    }
}
