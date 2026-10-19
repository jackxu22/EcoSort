package com.ecosort.app.data.sync

import com.ecosort.app.data.local.DailyStatsDao
import com.ecosort.app.data.local.ScanRecordDao
import com.ecosort.app.data.local.ScanRecordEntity
import com.ecosort.app.data.local.UserStateDao
import com.ecosort.app.data.toEntity
import com.ecosort.app.data.toModel
import com.ecosort.app.model.DailyStats
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

/**
 * What one sync run achieved, in the terms [SyncWorker] can turn into a
 * WorkManager [androidx.work.ListenableWorker.Result].
 *
 * Failures carry [Failed.retryable] rather than being flattened into one case:
 * "the tunnel dropped" must be retried and "the security rules reject this
 * write" must not, and only the caller has the context to tell them apart.
 */
sealed interface SyncOutcome {

    data class Succeeded(
        val uploadedScans: Int,
        val uploadedDays: Int,
        val downloadedDays: Int,
        val profileRestored: Boolean,
        /** Scans copied down from the cloud; non-zero only on an install's first sync. */
        val restoredScans: Int = 0,
    ) : SyncOutcome

    /** Nobody is signed in, so there is no cloud path to write to. Not a failure. */
    data object SkippedSignedOut : SyncOutcome

    data class Failed(val cause: Throwable, val retryable: Boolean) : SyncOutcome
}

/**
 * Bidirectional sync between Room and Firestore (SCRUM-98).
 *
 * Room stays the source of truth: the engine never blocks a scan, never reads
 * the network on a UI path, and treats the cloud copy as a recovery mirror.
 */
interface SyncEngine {

    /**
     * Runs one full downstream-then-upstream pass.
     *
     * @param batchLimit maximum number of scans uploaded in one run.
     */
    suspend fun synchronize(batchLimit: Int = DEFAULT_BATCH_LIMIT): SyncOutcome

    companion object {
        /**
         * Scans per upstream run. Firestore caps a batch at 500 writes; staying
         * well under it keeps one run cheap and lets a backlog drain in ordered
         * chunks instead of one huge all-or-nothing commit.
         */
        const val DEFAULT_BATCH_LIMIT = 50

        /**
         * Days of history every run re-reads and reconciles. The first run on
         * an install is not bounded by it; see [RESTORE_SCAN_LIMIT].
         */
        const val DOWNLOAD_WINDOW_DAYS = 30L

        /**
         * Scans a new or reinstalled device gets back, newest first, on its
         * first sync. Bounded because each one is a document read against a
         * free-tier quota; a History longer than this still has its totals,
         * which come from the day rows and are restored in full.
         */
        const val RESTORE_SCAN_LIMIT = 500
    }
}

/**
 * The engine's whole policy, in one class that has no Android or Firebase
 * imports -- which is why the merge rules, the retry classification and the
 * guest short-circuit are all testable on the JVM.
 */
class DefaultSyncEngine(
    private val identityProvider: UserIdentityProvider,
    private val syncApi: SyncApi,
    private val scanRecordDao: ScanRecordDao,
    private val dailyStatsDao: DailyStatsDao,
    private val userStateDao: UserStateDao,
    private val restoreLog: RestoreLog,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: Clock = Clock.system(zone),
) : SyncEngine {

    /**
     * Downstream first, then upstream.
     *
     * The order is what makes a two-device merge converge instead of ping-pong:
     * pulling folds the other device's totals into the local rows, and pushing
     * afterwards sends the *merged* numbers up. Reversed, each device would
     * overwrite the other's profile with its own older copy before ever seeing
     * it, and the loser's progress would be gone from both.
     */
    override suspend fun synchronize(batchLimit: Int): SyncOutcome {
        // A guest has a local profile but no cloud path: uploading it would
        // create documents under an id nobody can ever authenticate to again.
        val identity = identityProvider.currentIdentity()
        if (identity !is UserIdentity.Firebase) return SyncOutcome.SkippedSignedOut

        // From here on only this user's rows are read or written. The device
        // may hold another account's scans, some of them never uploaded; they
        // are that account's to sync, the next time it is the one signed in.

        return try {
            val download = download(identity.id)
            val upload = upload(identity.id, batchLimit, download)
            SyncOutcome.Succeeded(
                uploadedScans = upload.scans,
                uploadedDays = upload.days,
                downloadedDays = download.days,
                profileRestored = download.profileRestored,
                restoredScans = download.restoredScans,
            )
        } catch (cancelled: CancellationException) {
            // WorkManager cancels a worker that overruns or loses its
            // constraints; swallowing that would break structured concurrency.
            throw cancelled
        } catch (error: SyncApiException) {
            SyncOutcome.Failed(cause = error, retryable = error.retryable)
        } catch (error: Exception) {
            // Unclassified. Retried rather than abandoned: on a background
            // worker the overwhelmingly common cause is I/O the transport did
            // not wrap, and giving up would strand the backlog until the next
            // periodic run. The worker logs it at error level either way.
            SyncOutcome.Failed(cause = error, retryable = true)
        }
    }

    /**
     * Recovers the profile and the last [SyncEngine.DOWNLOAD_WINDOW_DAYS] days.
     *
     * Both merges are per-field maxima ([com.ecosort.app.model.UserState.mergedWith],
     * [com.ecosort.app.model.DailyStats.mergedWith]) because every stored number
     * is a lifetime or per-day *cumulative* total. Maximum keeps whatever each
     * device earned without double-counting the scans they both saw; summing
     * would inflate every shared day.
     *
     * What the merge produced is reported back to [upload] as the set of things
     * the cloud is now behind on, so the same run pushes them. Without that the
     * join would exist on this device only, and a merge is exactly the moment a
     * device holds a number no other copy of it has.
     *
     * Both directions are bounded by the same window. Downstream that is the
     * recovery budget the ticket asks for; upstream it means a day older than the
     * window is only ever in the cloud if it was uploaded when it happened, which
     * the pending-scan path already guarantees.
     *
     * **The first run on an install is a restore and is not bounded.** It reads
     * every day the cloud holds and the scan history as well ([restoreHistory]),
     * because that is the run a reinstall or a second phone depends on to look
     * like the account it signed in to. Stopping at thirty days there left the
     * lifetime total short; not fetching the scans at all left a History of two
     * items under a total of a hundred.
     */
    private suspend fun download(userId: String): Download {
        val remoteState = syncApi.fetchUserState(userId)
        val localState = userStateDao.getUserState(userId)?.toModel()

        // Merged whenever the cloud has a profile at all, rather than only when
        // it looks newer. `mergedWith` is a maximum, so folding in a cloud copy
        // that is behind moves nothing and costs one write; folding in one that
        // is *older by timestamp but ahead in a field* recovers progress a
        // timestamp comparison would skip, because "was used more recently" and
        // "has more XP" are not the same statement about two devices.
        val profileRestored = if (remoteState == null) {
            false
        } else {
            val merged = localState?.mergedWith(remoteState) ?: remoteState
            val changed = merged != localState
            if (changed) userStateDao.upsert(merged.toEntity())
            changed
        }
        // Re-read instead of reusing the value above: what the upstream pass
        // needs to know is whether the row now on disk agrees with the cloud's
        // copy, and after an upsert only the database can answer that.
        val localAfter = userStateDao.getUserState(userId)?.toModel()

        val restoring = !restoreLog.isRestored(userId)

        val endDate = DailyStats.todayKey(zone, clock)
        val startDate = if (restoring) {
            FIRST_DAY_KEY
        } else {
            DailyStats.keyDaysBefore(endDate, SyncEngine.DOWNLOAD_WINDOW_DAYS - 1)
        }
        val remoteDays = syncApi.fetchDailyStats(userId, startDate, endDate).associateBy { it.date }
        val localDays = dailyStatsDao.getRange(userId, startDate, endDate).associateBy { it.date }

        // Every day either side knows about, joined. A day only one side has is
        // the interesting case: the cloud missing it means this device is the
        // only backup that exists, and the device missing it is what a reinstall
        // or a second phone needs filled in.
        val aheadDates = mutableSetOf<String>()
        (localDays.keys + remoteDays.keys).forEach { date ->
            val local = localDays[date]?.toModel()
            val remote = remoteDays[date]
            val merged = when {
                local == null -> remote ?: return@forEach
                remote == null -> local
                else -> local.mergedWith(remote)
            }
            if (merged != remote) aheadDates += date
            if (merged != local) dailyStatsDao.upsert(merged.toEntity(userId))
        }

        // Recorded only once everything above has landed: a run that fails
        // partway is a restore that has not happened yet, and the next one
        // starts it again. Repeating it is safe -- days merge by maximum and
        // scans are matched by key -- just not free.
        val restoredScans = if (restoring) restoreHistory(userId) else 0
        if (restoring) restoreLog.markRestored(userId)

        return Download(
            profileRestored = profileRestored,
            profileOutOfSync = localAfter != remoteState,
            days = remoteDays.size,
            aheadDates = aheadDates,
            restoredScans = restoredScans,
        )
    }

    /**
     * Copies the cloud's scans into the local History, skipping the ones this
     * install already has.
     *
     * The rows are inserted directly, flagged synced, and never go through the
     * ledger: they were counted when they were first scanned, and the XP, the
     * streak and the day totals they earned have already come down with the
     * profile and the day rows. Folding them in again would pay for every scan
     * twice.
     *
     * @return rows added.
     */
    private suspend fun restoreHistory(userId: String): Int {
        val remote = syncApi.fetchScans(userId, SyncEngine.RESTORE_SCAN_LIMIT)
        // `add` is what keeps this to one row per key, whether the duplicate is
        // a scan already on the device or two cloud documents for the same scan
        // (one uploaded under the old row-id scheme, one under its key).
        val known = scanRecordDao.getAll(userId).mapTo(HashSet()) { it.toModel().syncKey }
        val missing = remote.filter { known.add(it.syncKey) }
        if (missing.isEmpty()) return 0
        // Oldest first, so the new row ids run in the order the scans happened.
        scanRecordDao.insertAll(missing.asReversed().map { it.toEntity(userId).copy(id = 0, isSynced = true) })
        return missing.size
    }

    /**
     * Pushes what this device has that the cloud does not.
     *
     * The days sent up are the union of the dates the pending scans belong to
     * and the dates the download just moved. Deriving them from the scans works
     * because a day's row only ever changes through the ledger folding a scan
     * into it; the downloaded dates are added because a merge changes a row
     * without touching `scan_records` at all.
     */
    private suspend fun upload(userId: String, batchLimit: Int, download: Download): Upload {
        val pending = scanRecordDao.getUnsyncedRecords(userId, batchLimit)
        // Worth a round trip only when the cloud is missing something: scans in
        // the backlog, a profile that disagrees with the copy up there, or a day
        // this device just merged ahead of it.
        val shouldPush = pending.isNotEmpty() || download.profileOutOfSync ||
            download.aheadDates.isNotEmpty()
        if (!shouldPush) return Upload.Empty

        // Read *after* the download merged, so the reconciled profile is what
        // goes up rather than the stale local one.
        val state = userStateDao.getUserState(userId)?.toModel()
        val dates = (touchedDates(pending) + download.aheadDates).distinct()
        val days = dates.mapNotNull { date -> dailyStatsDao.getByDate(userId, date)?.toModel() }
        val batch = UploadBatch(
            scans = pending.map { it.toModel() },
            userState = state,
            dailyStats = days,
        )
        if (batch.isEmpty) return Upload.Empty

        syncApi.upload(userId, batch)

        // Flagged only once the batch has committed. A crash in between leaves
        // the rows unsynced and the next run resends them, which duplicates a
        // document keyed by the same id instead of losing a scan.
        if (pending.isNotEmpty()) scanRecordDao.markAsSynced(pending.map { it.id })
        return Upload(scans = pending.size, days = days.size)
    }

    /** The distinct local-day keys a set of scan rows belongs to. */
    private fun touchedDates(records: List<ScanRecordEntity>): List<String> =
        records
            .map { DailyStats.dateKey(Instant.ofEpochMilli(it.capturedAtEpochMs), zone) }
            .distinct()

    /**
     * What one downstream pass achieved, in the terms the upstream pass needs.
     *
     * @param profileOutOfSync the local profile and the cloud's copy disagree,
     *   so the local one has to be pushed even when no scan is pending.
     * @param aheadDates days whose local row now holds more than the cloud's.
     */
    private data class Download(
        val profileRestored: Boolean,
        val profileOutOfSync: Boolean,
        val days: Int,
        val aheadDates: Set<String>,
        val restoredScans: Int,
    )

    private data class Upload(val scans: Int, val days: Int) {
        companion object {
            val Empty = Upload(scans = 0, days = 0)
        }
    }

    private companion object {
        /** Sorts before every ISO day key there can be: "from the beginning". */
        const val FIRST_DAY_KEY = "0000-01-01"
    }
}
