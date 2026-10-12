package com.ecosort.app.data.sync

import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState

/**
 * The cloud half of the sync engine, reduced to a handful of verbs.
 *
 * [DefaultSyncEngine] is written against this rather than against Firestore so
 * the merge and retry rules can be unit-tested on the JVM, and so swapping the
 * backend -- or pointing a demo at a fake -- is one binding in
 * [com.ecosort.app.di.AppContainer]. Only [com.ecosort.app.data.remote.FirestoreSyncApi]
 * knows the document layout.
 *
 * Every method takes the user id explicitly: the API holds no session state, so
 * a sync that starts as one user and finishes as another cannot write half a
 * batch to the wrong path.
 */
interface SyncApi {

    /**
     * Writes one sync run's worth of local data as a single atomic batch.
     *
     * Atomicity is what makes the local `is_synced` flag trustworthy: either
     * every write in [batch] is visible in the cloud, or none of them are, so
     * the engine can flag the scans it sent without worrying that a partial
     * commit left some of them behind.
     */
    suspend fun upload(userId: String, batch: UploadBatch)

    /** The stored profile, or `null` when this user has never synced one. */
    suspend fun fetchUserState(userId: String): UserState?

    /** Days in the inclusive range, oldest first; days the cloud never saw are absent. */
    suspend fun fetchDailyStats(userId: String, startDate: String, endDate: String): List<DailyStats>

    /**
     * The user's most recent scans, newest first, at most [limit] of them.
     *
     * Every [ScanRecord.id] is `0`: a row id means something only on the device
     * that assigned it, and the caller inserts these as new rows of its own.
     * [syncKey] is what says whether one is already there.
     */
    suspend fun fetchScans(userId: String, limit: Int): List<ScanRecord>

    /**
     * Asks for the cloud copy of [scan] to be removed, and returns at once.
     *
     * A request, not a call that reports back: it is made from the delete and
     * undo paths, which must not wait on the network or fail because of it.
     * The transport queues the deletion while offline and sends it when it
     * can. Asking for a scan that was never uploaded is harmless.
     */
    fun requestScanDeletion(userId: String, scan: ScanRecord)
}

/**
 * What makes a scan the same scan on every device: when it was taken, what it
 * was, and how sure the model was.
 *
 * The local row id cannot do this job. It restarts at 1 on every install, so
 * keying cloud documents by it -- which is what happened until this existed --
 * let a reinstall overwrite the history it had just been separated from, one
 * document per new scan. These three fields all survive the trip to the cloud
 * and back unchanged, so an upload, the restore of that upload on another
 * install, and the deletion of either all arrive at the same key.
 *
 * The confidence is there for one case: two bottles in a single frame are
 * logged in the same millisecond under the same label, and without it they
 * would be one scan. Its exact bits are used, not a rounded figure; a `Float`
 * comes back from Firestore's doubles as the same `Float`.
 */
val ScanRecord.syncKey: String
    get() = "${capturedAt.toEpochMilli()}-$label-${confidence.toRawBits().toUInt().toString(16)}"

/**
 * Everything one upstream run wants to write.
 *
 * [dailyStats] holds only the days this device actually touched, derived from
 * the scans being uploaded: a day whose row never changed has nothing new to
 * say, and pushing every stored day on every run would grow the batch with
 * documents the cloud already has.
 */
data class UploadBatch(
    val scans: List<ScanRecord> = emptyList(),
    val userState: UserState? = null,
    val dailyStats: List<DailyStats> = emptyList(),
) {
    val isEmpty: Boolean get() = scans.isEmpty() && userState == null && dailyStats.isEmpty()
}

/**
 * A cloud failure the engine can reason about.
 *
 * [retryable] is decided by the transport, which is the only layer that knows
 * whether an error was "the network is gone right now" or "these security rules
 * will reject this write every time". Without it the engine would either retry
 * a permission error forever or give up on a tunnel dropout.
 */
class SyncApiException(
    message: String,
    val retryable: Boolean,
    cause: Throwable? = null,
) : Exception(message, cause)
