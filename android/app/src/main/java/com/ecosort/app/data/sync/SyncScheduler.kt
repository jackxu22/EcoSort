package com.ecosort.app.data.sync

/**
 * Asks for cloud sync without ever performing it.
 *
 * The seam exists so the write path can stay local-first: a repository that
 * saved a scan hands the upload to WorkManager and returns, and neither it nor
 * the ViewModel above it needs to know whether the device is online, whether a
 * sync is already running, or whether WorkManager exists at all.
 */
interface SyncScheduler {

    /**
     * Enqueues a one-off sync as soon as the network allows.
     *
     * Called when a scan is saved and when the app comes to the foreground, so
     * it must be cheap and safe to call repeatedly.
     */
    fun requestSync()

    /**
     * Makes sure the periodic catch-up sync is scheduled.
     *
     * The offline-recovery net: anything still flagged unsynced -- a backlog
     * from a week without signal, a request that never got enqueued because the
     * process died -- is picked up on this cadence without anyone asking.
     */
    fun ensurePeriodicSync()

    /**
     * Cancels any pending or in-flight immediate sync work.
     *
     * Called on sign-out so a worker that was enqueued for the previous user
     * cannot run against the new (or absent) identity. The periodic catch-up
     * is left alone: it is a no-op when nobody is signed in
     * ([SyncOutcome.SkippedSignedOut]) and must survive a sign-out/sign-in
     * cycle without being re-registered.
     */
    fun cancelSync()
}

/**
 * Scheduler that schedules nothing.
 *
 * Used when WorkManager cannot be reached, so a misconfigured or restricted
 * environment costs the app its uploads and nothing else: scans still persist,
 * History still reads, and no write path starts throwing.
 */
object NoOpSyncScheduler : SyncScheduler {
    override fun requestSync() = Unit
    override fun ensurePeriodicSync() = Unit
    override fun cancelSync() = Unit
}
