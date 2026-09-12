package com.ecosort.app.data.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * WorkManager-backed [SyncScheduler].
 *
 * Both requests are *unique* work, so a burst of saves cannot pile up a queue
 * of identical syncs, and both wait for connectivity rather than failing in a
 * tunnel -- which is the whole reason the upload lives in a worker instead of
 * in the coroutine that saved the scan.
 */
class WorkManagerSyncScheduler(private val workManager: WorkManager) : SyncScheduler {

    /**
     * [ExistingWorkPolicy.APPEND_OR_REPLACE] is the detail that matters here.
     *
     * `KEEP` would drop a request made while a sync is already running, and the
     * scan that triggered it would wait for the periodic catch-up. `REPLACE`
     * would cancel that in-flight run mid-batch. Appending queues a second run
     * behind the first, so the scan is uploaded a few seconds later instead of
     * up to twelve hours later, and nothing already in progress is thrown away.
     */
    override fun requestSync() {
        workManager.enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(networkOnly())
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    INITIAL_BACKOFF_SECONDS,
                    TimeUnit.SECONDS,
                )
                .build(),
        )
    }

    /**
     * `KEEP` so relaunching the app does not restart the interval: re-enqueuing
     * with `UPDATE` or `REPLACE` would push the next run out by another full
     * period every time, which on a phone that is opened hourly means never.
     */
    override fun ensurePeriodicSync() {
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(PERIODIC_INTERVAL_HOURS, TimeUnit.HOURS)
                .setConstraints(networkOnly())
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    INITIAL_BACKOFF_SECONDS,
                    TimeUnit.SECONDS,
                )
                .build(),
        )
    }

    /**
     * Cancels the immediate sync chain only.
     *
     * The periodic work is deliberately left scheduled: it resolves the
     * identity on every run and short-circuits to [SyncOutcome.SkippedSignedOut]
     * when nobody is signed in, so it costs nothing while signed out and
     * resumes uploading the moment a new session appears -- without the app
     * having to re-register it.
     */
    override fun cancelSync() {
        workManager.cancelUniqueWork(IMMEDIATE_WORK_NAME)
    }

    private fun networkOnly(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    private companion object {
        const val IMMEDIATE_WORK_NAME = "ecosort-sync-immediate"
        const val PERIODIC_WORK_NAME = "ecosort-sync-periodic"

        /** Twice a day is plenty for a mirror the app also pushes on every save. */
        const val PERIODIC_INTERVAL_HOURS = 12L

        /** WorkManager's floor is 10s; 30s backs off a flaky network more gently. */
        const val INITIAL_BACKOFF_SECONDS = 30L
    }
}
