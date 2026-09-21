package com.ecosort.app.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ecosort.app.EcoSortApplication

/**
 * Runs one [SyncEngine] pass in the background (SCRUM-98).
 *
 * Deliberately thin. Every decision about what to upload, how to merge and what
 * counts as a transient failure lives in [DefaultSyncEngine], which is plain
 * Kotlin and unit-tested; this class only translates the outcome into the three
 * results WorkManager understands and runs on its scheduler rather than on a
 * dispatcher the app controls, so a sync survives the process being killed.
 *
 * The engine is resolved from [EcoSortApplication.container] instead of being
 * constructor-injected: WorkManager instantiates workers itself, and the
 * alternative -- a custom `WorkerFactory` plus `Configuration.Provider` -- would
 * be a lot of machinery to pass one object this class could look up anyway.
 */
class SyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val engine = (applicationContext as? EcoSortApplication)?.container?.syncEngine
        if (engine == null) {
            // Not a state the shipped app can reach; returning failure rather
            // than crashing keeps a misconfigured build from taking the process
            // down inside WorkManager's executor.
            Log.e(TAG, "No sync engine on the application container; giving up on this run")
            return Result.failure()
        }

        return when (val outcome = engine.synchronize()) {
            is SyncOutcome.Succeeded -> {
                Log.i(TAG, "Sync complete: $outcome")
                Result.success()
            }

            // Local-only by design, not an error: nothing was lost, there is
            // simply no cloud path to write to until somebody signs in.
            SyncOutcome.SkippedSignedOut -> Result.success()

            is SyncOutcome.Failed -> if (outcome.retryable) {
                Log.w(
                    TAG,
                    "Sync attempt $runAttemptCount failed; WorkManager will retry with backoff",
                    outcome.cause,
                )
                Result.retry()
            } else {
                // Retrying a permission or rules error would burn battery and
                // quota to get the same rejection. The rows stay flagged
                // unsynced, so nothing is lost -- the next run after the cause
                // is fixed picks them up.
                Log.e(TAG, "Sync rejected by the backend; not retrying", outcome.cause)
                Result.failure()
            }
        }
    }

    private companion object {
        const val TAG = "EcoSort"
    }
}
