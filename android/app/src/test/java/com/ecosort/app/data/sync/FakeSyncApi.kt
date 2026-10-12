package com.ecosort.app.data.sync

import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState

/**
 * The cloud, as three maps.
 *
 * [upload] overwrites the fields it is given rather than joining them, which is
 * what `WriteBatch.set(..., SetOptions.merge())` does in
 * [com.ecosort.app.data.remote.FirestoreSyncApi]. A fake that merged on the way
 * in would hide the one bug worth catching here: an engine that pushes a profile
 * it never reconciled first, and quietly regresses the copy every other device
 * reads from.
 *
 * The failure hooks are plain [Throwable]s so a test can inject a classified
 * [SyncApiException] and an unclassified one alike -- the engine treats them
 * differently and both paths need covering.
 */
class FakeSyncApi : SyncApi {

    /** The cloud's copy of the profile; `null` until somebody uploads one. */
    var remoteUserState: UserState? = null

    /** Per-day rows, keyed by date. */
    val remoteDailyStats = mutableMapOf<String, DailyStats>()

    /** Scan documents, keyed by the local row id they were uploaded under. */
    val remoteScans = mutableMapOf<Long, ScanRecord>()

    /** Batches handed to [upload], in order -- the record tests assert against. */
    val uploads = mutableListOf<UploadBatch>()

    /** The user id each of [uploads] was written under, in the same order. */
    val uploadedAs = mutableListOf<String>()

    /** Inclusive `startDate to endDate` windows [fetchDailyStats] was asked for. */
    val requestedWindows = mutableListOf<Pair<String, String>>()

    var uploadError: Throwable? = null
    var fetchUserStateError: Throwable? = null
    var fetchDailyStatsError: Throwable? = null

    override suspend fun upload(userId: String, batch: UploadBatch) {
        uploadError?.let { throw it }
        uploads += batch
        uploadedAs += userId
        batch.scans.forEach { remoteScans[it.id] = it }
        batch.userState?.let { remoteUserState = it }
        batch.dailyStats.forEach { remoteDailyStats[it.date] = it }
    }

    override suspend fun fetchUserState(userId: String): UserState? {
        fetchUserStateError?.let { throw it }
        return remoteUserState
    }

    override suspend fun fetchDailyStats(
        userId: String,
        startDate: String,
        endDate: String,
    ): List<DailyStats> {
        fetchDailyStatsError?.let { throw it }
        requestedWindows += startDate to endDate
        return remoteDailyStats.values
            .filter { it.date in startDate..endDate }
            .sortedBy { it.date }
    }

    /** Throws a transient failure from [upload], the shape a dropped tunnel has. */
    fun failUploadsWith(retryable: Boolean) {
        uploadError = SyncApiException("fake transport failure", retryable = retryable)
    }
}
