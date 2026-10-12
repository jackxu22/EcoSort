package com.ecosort.app.data.remote

import android.util.Log
import com.ecosort.app.data.sync.SyncApi
import com.ecosort.app.data.sync.SyncApiException
import com.ecosort.app.data.sync.UploadBatch
import com.ecosort.app.data.sync.syncKey
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import java.time.Instant
import kotlinx.coroutines.tasks.await

/**
 * The Firestore document layout behind [SyncApi].
 *
 * ```
 * users/{uid}/scan_history/{syncKey}      one document per saved scan
 * users/{uid}/profile/state               the single gamification profile
 * users/{uid}/daily_stats/{YYYY-MM-DD}    one document per local day
 * ```
 *
 * Two choices worth stating, because both are the kind of thing that is
 * expensive to change once documents exist:
 *
 * - **Timestamps are epoch millis, not Firestore `Timestamp`s.** They round-trip
 *   to the exact `Long` Room stores, so a synced row and a local row compare
 *   equal without a conversion step deciding what a sub-second difference
 *   means. The console shows a number instead of a date; the field name says
 *   `_ms` so that is not a surprise.
 * - **Scan documents are keyed by [syncKey]**, which is built from the scan
 *   itself. An upload stays idempotent -- resending a row whose `is_synced`
 *   flag never got set overwrites the same document instead of adding a second
 *   copy -- and two installs can no longer collide. They were keyed by the
 *   local auto-increment row id until scan history started being restored;
 *   that id restarts at 1 with every install, so each reinstall overwrote the
 *   oldest documents of the history before it. Documents written that way are
 *   still in the collection under their numeric ids. Nothing rewrites them:
 *   [fetchScans] reads the fields, not the id, and [requestScanDeletion] looks
 *   them up by timestamp.
 *
 * Every write goes through [SetOptions.merge] so a partial document can never
 * erase a field this client did not send.
 */
class FirestoreSyncApi(private val firestore: FirebaseFirestore) : SyncApi {

    override suspend fun upload(userId: String, batch: UploadBatch) {
        if (batch.isEmpty) return

        val writes: WriteBatch = firestore.batch()
        batch.scans.forEach { record ->
            writes.set(scanDocument(userId, record), record.toDocument(), SetOptions.merge())
        }
        batch.userState?.let { state ->
            writes.set(profileDocument(userId), state.toDocument(), SetOptions.merge())
        }
        batch.dailyStats.forEach { stats ->
            writes.set(dailyStatsDocument(userId, stats.date), stats.toDocument(), SetOptions.merge())
        }
        // One commit for the whole run: the engine flags the scans it sent as
        // synced on the strength of this call, which is only safe because the
        // batch cannot land half-applied.
        writes.commit().awaitSafely()
    }

    override suspend fun fetchUserState(userId: String): UserState? =
        profileDocument(userId).get().awaitSafely().toUserState(userId)

    override suspend fun fetchDailyStats(
        userId: String,
        startDate: String,
        endDate: String,
    ): List<DailyStats> {
        val snapshot = firestore.collection(dailyStatsPath(userId))
            // Both bounds are on the same field, which Firestore serves from the
            // automatic single-field index -- no composite index to provision.
            .whereGreaterThanOrEqualTo(FIELD_DATE, startDate)
            .whereLessThanOrEqualTo(FIELD_DATE, endDate)
            .orderBy(FIELD_DATE, Query.Direction.ASCENDING)
            .get()
            .awaitSafely()
        return snapshot.documents.mapNotNull { it.toDailyStats() }
    }

    override suspend fun fetchScans(userId: String, limit: Int): List<ScanRecord> {
        val snapshot = firestore.collection(scanHistoryPath(userId))
            // One field, so the automatic single-field index serves it.
            .orderBy(FIELD_CAPTURED_AT_MS, Query.Direction.DESCENDING)
            .limit(limit.toLong())
            .get()
            .awaitSafely()
        return snapshot.documents.mapNotNull { scanRecordFromFields(it.data.orEmpty()) }
    }

    /**
     * Not awaited, on purpose: [SyncApi.requestScanDeletion] promises to return
     * at once. Firestore keeps the delete in its own persistent write queue, so
     * it survives being offline and the process dying before it is sent.
     *
     * The second half is for documents from before [syncKey], which sit under
     * a numeric id nobody can derive any more. They are found by their
     * timestamp instead, which needs a round trip, so that part only happens
     * when the query can be answered.
     */
    override fun requestScanDeletion(userId: String, scan: ScanRecord) {
        val keyed = scanDocument(userId, scan)
        keyed.delete().addOnFailureListener { error ->
            Log.w(TAG, "Could not delete the cloud copy of scan ${scan.syncKey}", error)
        }
        firestore.collection(scanHistoryPath(userId))
            .whereEqualTo(FIELD_CAPTURED_AT_MS, scan.capturedAt.toEpochMilli())
            .get()
            .addOnSuccessListener { snapshot ->
                snapshot.documents
                    .filter { it.id != keyed.id && scanRecordFromFields(it.data.orEmpty())?.syncKey == scan.syncKey }
                    .forEach { it.reference.delete() }
            }
            .addOnFailureListener { error ->
                Log.w(TAG, "Could not look for an older cloud copy of scan ${scan.syncKey}", error)
            }
    }

    private fun userPath(userId: String) = "$COLLECTION_USERS/$userId"

    private fun scanHistoryPath(userId: String) = "${userPath(userId)}/$COLLECTION_SCAN_HISTORY"

    private fun scanDocument(userId: String, record: ScanRecord) =
        firestore.document("${scanHistoryPath(userId)}/${scanDocumentId(record)}")

    private fun profileDocument(userId: String) =
        firestore.document("${userPath(userId)}/$COLLECTION_PROFILE/$DOCUMENT_STATE")

    private fun dailyStatsPath(userId: String) = "${userPath(userId)}/$COLLECTION_DAILY_STATS"

    private fun dailyStatsDocument(userId: String, date: String) =
        firestore.document("${dailyStatsPath(userId)}/$date")

    // --- document shapes -----------------------------------------------------

    private fun ScanRecord.toDocument(): Map<String, Any> = buildMap {
        // The row id on the device that uploaded it. Kept for reading the
        // console next to a phone; it identifies nothing anywhere else.
        put(FIELD_LOCAL_ID, id)
        put(FIELD_LABEL, label)
        put(FIELD_CONFIDENCE, confidence)
        put(FIELD_CAPTURED_AT_MS, capturedAt.toEpochMilli())
        put(FIELD_MODEL_VERSION, modelVersion)
        put(FIELD_MODE, mode.name)
        // Absent rather than null for Quick Mode: a missing key and an explicit
        // null read back the same way here, but "never answered" stays visibly
        // different from "answered" in the console and in any future query.
        correctness?.let { put(FIELD_CORRECTNESS, it) }
    }

    private fun UserState.toDocument(): Map<String, Any> = mapOf(
        FIELD_USER_ID to userId,
        FIELD_CURRENT_STREAK to currentStreak,
        FIELD_LONGEST_STREAK to longestStreak,
        FIELD_ACCUMULATED_XP to accumulatedXp,
        FIELD_CURRENT_LEVEL to currentLevel,
        FIELD_TOTAL_CO2_SAVED to totalCo2Saved,
        FIELD_TOTAL_WATER_SAVED to totalWaterSaved,
        FIELD_LAST_ACTIVE_AT_MS to lastActiveTimestamp,
    )

    private fun DailyStats.toDocument(): Map<String, Any> = mapOf(
        FIELD_DATE to date,
        FIELD_PLASTIC_COUNT to plasticCount,
        FIELD_PAPER_COUNT to paperCount,
        FIELD_METAL_COUNT to metalCount,
        FIELD_GLASS_COUNT to glassCount,
        FIELD_E_WASTE_COUNT to eWasteCount,
        FIELD_TOTAL_SCANS to totalScans,
        FIELD_CORRECT_COUNT to correctCount,
        FIELD_INCORRECT_COUNT to incorrectCount,
    )

    private fun DocumentSnapshot.toUserState(userId: String): UserState? =
        if (!exists()) null else UserState(
            // The path is the authority on whose profile this is; a stored
            // user_id that disagreed would be a bug worth ignoring.
            userId = userId,
            currentStreak = int(FIELD_CURRENT_STREAK),
            longestStreak = int(FIELD_LONGEST_STREAK),
            accumulatedXp = int(FIELD_ACCUMULATED_XP),
            currentLevel = int(FIELD_CURRENT_LEVEL).coerceAtLeast(1),
            totalCo2Saved = double(FIELD_TOTAL_CO2_SAVED),
            totalWaterSaved = double(FIELD_TOTAL_WATER_SAVED),
            lastActiveTimestamp = long(FIELD_LAST_ACTIVE_AT_MS),
        )

    private fun DocumentSnapshot.toDailyStats(): DailyStats? =
        if (!exists()) null else DailyStats(
            // Document id *is* the day; preferring it means a malformed stored
            // field cannot file a day's counts under a key nobody queries.
            date = id,
            plasticCount = int(FIELD_PLASTIC_COUNT),
            paperCount = int(FIELD_PAPER_COUNT),
            metalCount = int(FIELD_METAL_COUNT),
            glassCount = int(FIELD_GLASS_COUNT),
            eWasteCount = int(FIELD_E_WASTE_COUNT),
            totalScans = int(FIELD_TOTAL_SCANS),
            correctCount = int(FIELD_CORRECT_COUNT),
            incorrectCount = int(FIELD_INCORRECT_COUNT),
        )

    /**
     * Firestore hands back `Long` for anything integral and `Double` for
     * anything fractional, and a field written by an older client may be the
     * other one. Reading the raw value and widening it treats a missing field,
     * an int and a double alike instead of throwing on the first mismatch --
     * a sync that cannot read one document must not fail the whole run.
     */
    private fun DocumentSnapshot.int(field: String): Int = (get(field) as? Number)?.toInt() ?: 0

    private fun DocumentSnapshot.long(field: String): Long = (get(field) as? Number)?.toLong() ?: 0L

    private fun DocumentSnapshot.double(field: String): Double =
        (get(field) as? Number)?.toDouble() ?: 0.0

    /**
     * Awaits a Firestore [Task] and reports failure in terms the engine can act
     * on. Left unclassified, a `FirebaseFirestoreException` would reach the
     * worker as an opaque error and every outage would look like a bug.
     */
    private suspend fun <T> Task<T>.awaitSafely(): T = try {
        await()
    } catch (error: FirebaseFirestoreException) {
        throw SyncApiException(
            message = "Firestore ${error.code.name}: ${error.message ?: "no detail"}",
            retryable = error.code in TRANSIENT_CODES,
            cause = error,
        )
    }

    internal companion object {
        private const val TAG = "EcoSort"

        const val COLLECTION_USERS = "users"
        const val COLLECTION_SCAN_HISTORY = "scan_history"
        const val COLLECTION_PROFILE = "profile"
        const val DOCUMENT_STATE = "state"
        const val COLLECTION_DAILY_STATS = "daily_stats"

        const val FIELD_LOCAL_ID = "local_id"
        const val FIELD_LABEL = "label"
        const val FIELD_CONFIDENCE = "confidence"
        const val FIELD_CAPTURED_AT_MS = "captured_at_ms"
        const val FIELD_MODEL_VERSION = "model_version"
        const val FIELD_CORRECTNESS = "correctness"
        const val FIELD_MODE = "mode"

        const val FIELD_USER_ID = "user_id"
        const val FIELD_CURRENT_STREAK = "current_streak"
        const val FIELD_LONGEST_STREAK = "longest_streak"
        const val FIELD_ACCUMULATED_XP = "accumulated_xp"
        const val FIELD_CURRENT_LEVEL = "current_level"
        const val FIELD_TOTAL_CO2_SAVED = "total_co2_saved"
        const val FIELD_TOTAL_WATER_SAVED = "total_water_saved"
        const val FIELD_LAST_ACTIVE_AT_MS = "last_active_at_ms"

        const val FIELD_DATE = "date"
        const val FIELD_PLASTIC_COUNT = "plastic_count"
        const val FIELD_PAPER_COUNT = "paper_count"
        const val FIELD_METAL_COUNT = "metal_count"
        const val FIELD_GLASS_COUNT = "glass_count"
        // organic_count was written until classes.yaml 0.9.0 removed ORGANIC;
        // documents synced before that still hold it, and nothing reads it.
        const val FIELD_E_WASTE_COUNT = "e_waste_count"
        const val FIELD_TOTAL_SCANS = "total_scans"
        const val FIELD_CORRECT_COUNT = "correct_count"
        const val FIELD_INCORRECT_COUNT = "incorrect_count"

        /**
         * The codes that mean "ask again later". Deliberately excludes
         * `PERMISSION_DENIED`, `UNAUTHENTICATED`, `FAILED_PRECONDITION` and
         * `INVALID_ARGUMENT`: those are statements about the request, not about
         * the network, and retrying them only spends battery to be told no again.
         */
        val TRANSIENT_CODES = setOf(
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            FirebaseFirestoreException.Code.ABORTED,
            FirebaseFirestoreException.Code.CANCELLED,
            FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
            FirebaseFirestoreException.Code.INTERNAL,
        )
    }
}

/**
 * [syncKey] as a document id. A `/` would be read as a path separator;
 * no label the model emits has one, but an id is the wrong place to
 * find that out.
 */
internal fun scanDocumentId(record: ScanRecord): String = record.syncKey.replace('/', '_')

/**
 * Parses one scan document, or null when it lacks what a History row
 * needs. Reads only the fields, so it serves documents under either
 * id scheme.
 *
 * `mode` was not uploaded before scans were restored. Where it is
 * missing, an answered quiz is the one thing that tells the two modes
 * apart: only Learn Mode ever records a correctness.
 */
internal fun scanRecordFromFields(fields: Map<String, Any?>): ScanRecord? {
    val label = (fields[FirestoreSyncApi.FIELD_LABEL] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val capturedAtMs = (fields[FirestoreSyncApi.FIELD_CAPTURED_AT_MS] as? Number)?.toLong() ?: return null
    val correctness = fields[FirestoreSyncApi.FIELD_CORRECTNESS] as? Boolean
    val mode = (fields[FirestoreSyncApi.FIELD_MODE] as? String)
        ?.let { name -> ScanMode.entries.firstOrNull { it.name == name } }
        ?: if (correctness != null) ScanMode.LEARN else ScanMode.QUICK
    return ScanRecord(
        label = label,
        confidence = (fields[FirestoreSyncApi.FIELD_CONFIDENCE] as? Number)?.toFloat() ?: 0f,
        capturedAt = Instant.ofEpochMilli(capturedAtMs),
        modelVersion = fields[FirestoreSyncApi.FIELD_MODEL_VERSION] as? String ?: "",
        mode = mode,
        correctness = correctness,
    )
}
