package com.ecosort.app.data.remote

import com.ecosort.app.data.sync.SyncApi
import com.ecosort.app.data.sync.SyncApiException
import com.ecosort.app.data.sync.UploadBatch
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import kotlinx.coroutines.tasks.await

/**
 * The Firestore document layout behind [SyncApi].
 *
 * ```
 * users/{uid}/scan_history/{localRowId}   one document per saved scan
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
 * - **Scan documents are keyed by the local auto-increment row id.** It is the
 *   id the app already has, and it makes an upload idempotent: resending a row
 *   whose `is_synced` flag never got set overwrites the same document instead
 *   of adding a second copy. The trade-off is that two *different* devices can
 *   both have a row 42, so their histories collide in this collection. That is
 *   acceptable while the cloud copy is a profile-recovery mirror and scan
 *   history is never pulled back down; giving each scan a UUID of its own is
 *   the fix if downstream history sync is ever added.
 *
 * Every write goes through [SetOptions.merge] so a partial document can never
 * erase a field this client did not send.
 */
class FirestoreSyncApi(private val firestore: FirebaseFirestore) : SyncApi {

    override suspend fun upload(userId: String, batch: UploadBatch) {
        if (batch.isEmpty) return

        val writes: WriteBatch = firestore.batch()
        batch.scans.forEach { record ->
            writes.set(scanDocument(userId, record.id), record.toDocument(), SetOptions.merge())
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

    private fun userPath(userId: String) = "$COLLECTION_USERS/$userId"

    private fun scanDocument(userId: String, recordId: Long) =
        firestore.document("${userPath(userId)}/$COLLECTION_SCAN_HISTORY/$recordId")

    private fun profileDocument(userId: String) =
        firestore.document("${userPath(userId)}/$COLLECTION_PROFILE/$DOCUMENT_STATE")

    private fun dailyStatsPath(userId: String) = "${userPath(userId)}/$COLLECTION_DAILY_STATS"

    private fun dailyStatsDocument(userId: String, date: String) =
        firestore.document("${dailyStatsPath(userId)}/$date")

    // --- document shapes -----------------------------------------------------

    private fun ScanRecord.toDocument(): Map<String, Any> = buildMap {
        put(FIELD_LOCAL_ID, id)
        put(FIELD_LABEL, label)
        put(FIELD_CONFIDENCE, confidence)
        put(FIELD_CAPTURED_AT_MS, capturedAt.toEpochMilli())
        put(FIELD_MODEL_VERSION, modelVersion)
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

    private companion object {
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
