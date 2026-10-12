package com.ecosort.app.data.sync

import com.ecosort.app.data.LocalDataOwnership
import com.ecosort.app.data.local.FakeDailyStatsDao
import com.ecosort.app.data.local.FakeScanRecordDao
import com.ecosort.app.data.local.FakeUserStateDao
import com.ecosort.app.data.local.ScanRecordEntity
import com.ecosort.app.data.toEntity
import com.ecosort.app.data.toModel
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import com.ecosort.app.model.WasteCategory
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sync engine's policy (SCRUM-98), tested against fakes rather than against
 * Firestore: what it uploads, what it merges, which failures it retries, and
 * whether two devices that sync in either order end up agreeing.
 *
 * [DefaultSyncEngine] has no Android or Firebase imports, which is the only
 * reason any of this runs on the JVM. The document layout and the
 * `Result.retry()` translation are covered by
 * [com.ecosort.app.data.remote.FirestoreSyncApi] and [SyncWorker] respectively.
 *
 * Pinned to Asia/Kuala_Lumpur with a fixed clock so "today" -- and therefore the
 * thirty-day recovery window -- is the same on every machine that runs this.
 */
class DefaultSyncEngineTest {

    private val zone = ZoneId.of("Asia/Kuala_Lumpur")

    /** Noon on 2026-03-10 in UTC+8. */
    private val clock = Clock.fixed(Instant.parse("2026-03-10T04:00:00Z"), zone)

    private val cloud = FakeSyncApi()
    private val device = Device(cloud, zone, clock)

    // --- who is allowed to reach the cloud ------------------------------------

    @Test
    fun `a guest never reaches the cloud`() = runTest {
        device.signOut()
        device.recordScan("plastic_bottle", MARCH_10_NOON)

        val outcome = device.engine.synchronize()

        assertEquals(SyncOutcome.SkippedSignedOut, outcome)
        assertTrue(cloud.uploads.isEmpty())
        // Not even a read: a guest id would create a path nobody can sign in to.
        assertTrue(cloud.requestedWindows.isEmpty())
        assertEquals(1, device.unsyncedCount())
    }

    // --- whose rows go where --------------------------------------------------

    /**
     * The bug this ownership exists to prevent: scans the first account never
     * got to upload used to go up under whoever signed in next, and its days
     * were merged into the second account's cloud copy.
     */
    @Test
    fun `another account signing in uploads none of the first account's rows`() = runTest {
        device.recordScan("plastic_bottle", MARCH_9_NOON)
        device.recordScan("glass_bottle", MARCH_10_NOON)
        device.signOut()
        device.signIn(OTHER_UID)

        val outcome = device.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(0, outcome.uploadedScans)
        assertEquals(0, outcome.uploadedDays)
        assertTrue(cloud.uploads.isEmpty())
        assertNull(device.profile())
        assertNull(device.day("2026-03-10"))
    }

    @Test
    fun `rows left unsynced at sign-out go up when their own account returns`() = runTest {
        val first = device.recordScan("plastic_bottle", MARCH_9_NOON)
        val second = device.recordScan("glass_bottle", MARCH_10_NOON)
        device.signOut()
        device.signIn(OTHER_UID)
        device.engine.synchronize()
        device.signOut()
        device.signIn(UID)

        val outcome = device.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(2, outcome.uploadedScans)
        assertEquals(listOf(UID), cloud.uploadedAs)
        assertEquals(setOf(first, second), cloud.uploadedScanIds)
        assertEquals(2 * UserState.XP_PER_SCAN, device.profile()!!.accumulatedXp)
    }

    /** A guest has no cloud path, so signing in is the first time these can go up. */
    @Test
    fun `what a guest scanned is uploaded under the account that signs in`() = runTest {
        device.signOut()
        val rowId = device.recordScan("plastic_bottle", MARCH_10_NOON)
        device.engine.synchronize()
        device.signIn(UID)

        val outcome = device.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(1, outcome.uploadedScans)
        assertEquals(listOf(UID), cloud.uploadedAs)
        assertEquals(setOf(rowId), cloud.uploadedScanIds)
        assertEquals(1, cloud.remoteDailyStats["2026-03-10"]!!.totalScans)
        assertEquals(UserState.XP_PER_SCAN, cloud.remoteUserState!!.accumulatedXp)
        assertEquals(UID, cloud.remoteUserState!!.userId)
    }

    // --- upstream -------------------------------------------------------------

    @Test
    fun `a pending scan is uploaded and only then flagged as synced`() = runTest {
        val rowId = device.recordScan("plastic_bottle", MARCH_10_NOON)

        val outcome = device.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(1, outcome.uploadedScans)
        assertEquals(1, outcome.uploadedDays)
        assertFalse(outcome.profileRestored)
        assertEquals(setOf(rowId), cloud.uploadedScanIds)
        assertEquals(0, device.unsyncedCount())
        assertEquals(listOf(listOf(rowId)), device.scanRecordDao.markedSynced)
    }

    @Test
    fun `a device the cloud already agrees with makes no writes`() = runTest {
        device.recordScan("plastic_bottle", MARCH_10_NOON)
        device.engine.synchronize()

        val second = device.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(0, second.uploadedScans)
        assertEquals(0, second.uploadedDays)
        assertEquals(1, cloud.uploads.size)
    }

    @Test
    fun `one run uploads at most the batch limit, oldest scan first`() = runTest {
        val oldest = device.recordScan("plastic_bottle", MARCH_9_NOON)
        val middle = device.recordScan("glass_bottle", MARCH_10_MORNING)
        val newest = device.recordScan("aluminum_can", MARCH_10_NOON)

        val outcome = device.engine.synchronize(batchLimit = 2) as SyncOutcome.Succeeded

        assertEquals(2, outcome.uploadedScans)
        assertEquals(listOf(oldest, middle), cloud.uploads.single().scans.map(ScanRecord::id))
        // The newest stays in the backlog for the next run rather than being
        // dropped, which is what an offline-first app owes a user who keeps scanning.
        assertEquals(listOf(newest), device.scanRecordDao.getUnsyncedRecords(UID, 10).map { it.id })
    }

    @Test
    fun `a backlog drains in order across runs`() = runTest {
        val ids = listOf(MARCH_8_NOON, MARCH_9_NOON, MARCH_10_MORNING, MARCH_10_NOON)
            .map { device.recordScan("plastic_bottle", it) }

        repeat(2) { device.engine.synchronize(batchLimit = 2) }

        assertEquals(ids, cloud.uploads.flatMap { batch -> batch.scans.map(ScanRecord::id) })
        assertEquals(0, device.unsyncedCount())
    }

    @Test
    fun `the days the pending scans belong to go up with them`() = runTest {
        device.recordScan("plastic_bottle", MARCH_9_NOON)
        device.recordScan("glass_bottle", MARCH_10_NOON)

        device.engine.synchronize()

        assertEquals(
            listOf("2026-03-09", "2026-03-10"),
            cloud.uploads.single().dailyStats.map(DailyStats::date).sorted(),
        )
    }

    /** A day's aggregate is a backup the cloud does not have; it must not wait for a scan. */
    @Test
    fun `a day the cloud never saw is pushed even with nothing pending`() = runTest {
        device.seedProfile(UserState(userId = UID, accumulatedXp = 100, lastActiveTimestamp = 1_000))
        cloud.remoteUserState = device.profile()
        device.dailyStatsDao.upsert(DailyStats(date = "2026-02-20", totalScans = 7).toEntity(UID))

        val outcome = device.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(0, outcome.uploadedScans)
        assertEquals(listOf("2026-02-20"), cloud.uploads.single().dailyStats.map(DailyStats::date))
    }

    @Test
    fun `a day older than the recovery window is left alone`() = runTest {
        device.seedProfile(UserState(userId = UID, accumulatedXp = 100, lastActiveTimestamp = 1_000))
        cloud.remoteUserState = device.profile()
        device.dailyStatsDao.upsert(DailyStats(date = "2026-01-01", totalScans = 3).toEntity(UID))

        device.engine.synchronize()

        assertTrue(cloud.uploads.isEmpty())
        assertNull(cloud.remoteDailyStats["2026-01-01"])
    }

    // --- downstream -----------------------------------------------------------

    @Test
    fun `a fresh device recovers a profile it has never seen`() = runTest {
        val stored = UserState(
            userId = UID,
            currentStreak = 6,
            longestStreak = 9,
            accumulatedXp = 620,
            currentLevel = 2,
            totalCo2Saved = 3.5,
            totalWaterSaved = 41.0,
            lastActiveTimestamp = MARCH_9_NOON.toEpochMilli(),
        )
        cloud.remoteUserState = stored

        val outcome = device.engine.synchronize() as SyncOutcome.Succeeded

        assertTrue(outcome.profileRestored)
        assertEquals(stored, device.profile())
        // Nothing to give back: the device now holds exactly what the cloud has.
        assertTrue(cloud.uploads.isEmpty())
    }

    /**
     * The case a "pull only when the remote timestamp is newer" rule gets wrong:
     * this phone was used more recently, but the other one had earned more.
     */
    @Test
    fun `a cloud profile ahead in xp is folded into a device that was used more recently`() = runTest {
        device.seedProfile(
            UserState(
                userId = UID,
                currentStreak = 1,
                longestStreak = 1,
                accumulatedXp = 900,
                currentLevel = 2,
                lastActiveTimestamp = 5_000,
            )
        )
        cloud.remoteUserState = UserState(
            userId = UID,
            currentStreak = 4,
            longestStreak = 7,
            accumulatedXp = 1_200,
            currentLevel = 3,
            lastActiveTimestamp = 2_000,
        )

        device.engine.synchronize()

        val merged = device.profile()!!
        assertEquals(1_200, merged.accumulatedXp)
        assertEquals(7, merged.longestStreak)
        assertEquals(5_000, merged.lastActiveTimestamp)
        assertEquals(UserState.levelFor(1_200), merged.currentLevel)
    }

    @Test
    fun `a device that is ahead pushes its profile without waiting for a scan`() = runTest {
        device.seedProfile(
            UserState(userId = UID, accumulatedXp = 1_200, currentLevel = 3, lastActiveTimestamp = 5_000)
        )
        cloud.remoteUserState = UserState(
            userId = UID,
            accumulatedXp = 900,
            currentLevel = 2,
            lastActiveTimestamp = 2_000,
        )

        device.engine.synchronize()

        assertEquals(1_200, cloud.remoteUserState!!.accumulatedXp)
        assertEquals(5_000, cloud.remoteUserState!!.lastActiveTimestamp)
    }

    @Test
    fun `the download window is the last thirty local days`() = runTest {
        device.engine.synchronize()

        assertEquals("2026-02-09" to "2026-03-10", cloud.requestedWindows.single())
    }

    @Test
    fun `the window recovers every day the cloud holds and stops at its edge`() = runTest {
        cloud.remoteDailyStats["2026-02-09"] = DailyStats(date = "2026-02-09", totalScans = 1)
        cloud.remoteDailyStats["2026-03-10"] = DailyStats(date = "2026-03-10", totalScans = 2)
        cloud.remoteDailyStats["2026-01-01"] = DailyStats(date = "2026-01-01", totalScans = 99)

        val outcome = device.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(2, outcome.downloadedDays)
        assertEquals(1, device.day("2026-02-09")!!.totalScans)
        assertEquals(2, device.day("2026-03-10")!!.totalScans)
        assertNull(device.day("2026-01-01"))
    }

    // --- conflict resolution --------------------------------------------------

    @Test
    fun `a day both devices worked on keeps the larger of every counter`() = runTest {
        device.dailyStatsDao.upsert(
            DailyStats(date = "2026-03-09", plasticCount = 4, totalScans = 4, correctCount = 3).toEntity(UID)
        )
        cloud.remoteDailyStats["2026-03-09"] =
            DailyStats(date = "2026-03-09", paperCount = 5, totalScans = 5, incorrectCount = 2)

        device.engine.synchronize()

        val day = device.day("2026-03-09")!!
        assertEquals(4, day.plasticCount)
        assertEquals(5, day.paperCount)
        assertEquals(5, day.totalScans)
        assertEquals(3, day.correctCount)
        assertEquals(2, day.incorrectCount)
    }

    @Test
    fun `a merged day goes back up so the cloud converges`() = runTest {
        device.dailyStatsDao.upsert(DailyStats(date = "2026-03-09", plasticCount = 4).toEntity(UID))
        cloud.remoteDailyStats["2026-03-09"] = DailyStats(date = "2026-03-09", paperCount = 5)

        device.engine.synchronize()

        assertEquals(device.day("2026-03-09"), cloud.remoteDailyStats["2026-03-09"])
        assertEquals(listOf("2026-03-09"), cloud.uploads.single().dailyStats.map(DailyStats::date))
    }

    /**
     * The property the whole design rests on. Two devices, one cloud, three runs
     * in a fixed order: both profiles and both copies of the shared day have to
     * end up equal, and equal to what the cloud holds, or progress earned on one
     * phone silently disappears from the other.
     */
    @Test
    fun `two devices converge whichever of them syncs last`() = runTest {
        val phone = Device(cloud, zone, clock)
        val tablet = Device(cloud, zone, clock)
        phone.recordScan("plastic_bottle", MARCH_9_NOON)
        phone.recordScan("aluminum_can", MARCH_10_MORNING)
        tablet.recordScan("glass_bottle", MARCH_10_NOON)

        phone.engine.synchronize()
        tablet.engine.synchronize()
        phone.engine.synchronize()

        assertEquals(tablet.profile(), phone.profile())
        assertEquals(phone.profile(), cloud.remoteUserState)
        assertEquals(tablet.day("2026-03-10"), phone.day("2026-03-10"))
        assertEquals(phone.day("2026-03-10"), cloud.remoteDailyStats["2026-03-10"])
        // Two scans happened on the 10th, one per device, and the day reports
        // one: per-field maximum is the documented rule, and it under-counts
        // shared days rather than double-counting them. The material buckets do
        // keep both items, which is what the stats screen breaks down by.
        assertEquals(1, phone.day("2026-03-10")!!.totalScans)
        assertEquals(1, phone.day("2026-03-10")!!.metalCount)
        assertEquals(1, phone.day("2026-03-10")!!.glassCount)
    }

    // --- the first sync on an install ------------------------------------------

    /**
     * What a reinstall looked like before this: the totals came back and the
     * list they describe did not, so History showed two items under a total of
     * a hundred.
     */
    @Test
    fun `a fresh install gets its scan history back along with the totals`() = runTest {
        val old = Device(cloud, zone, clock)
        old.recordScan("plastic_bottle", MARCH_8_NOON)
        old.recordScan("glass_bottle", MARCH_9_NOON, correctness = true)
        old.engine.synchronize()
        val fresh = Device(cloud, zone, clock, restored = false)

        val outcome = fresh.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(2, outcome.restoredScans)
        assertEquals(listOf("glass_bottle", "plastic_bottle"), fresh.history())
        assertEquals(true, fresh.scanRecordDao.getAll(UID).first().correctness)
        // The scans were counted when they were made. Restoring them moves no
        // number: the profile and the days are exactly the cloud's.
        assertEquals(old.profile(), fresh.profile())
        assertEquals(old.day("2026-03-09"), fresh.day("2026-03-09"))
        // And they are already in the cloud, so nothing goes back up.
        assertEquals(0, fresh.unsyncedCount())
        assertEquals(1, cloud.uploads.size)
    }

    /**
     * Both installs call their first scan row 1. Keyed by that id, the new
     * install's upload replaced the old install's document; keyed by the scan
     * itself, the cloud keeps both.
     */
    @Test
    fun `scans made before the first sync are kept, uploaded, and overwrite nothing`() = runTest {
        val old = Device(cloud, zone, clock)
        val oldRow = old.recordScan("plastic_bottle", MARCH_8_NOON)
        old.engine.synchronize()
        val fresh = Device(cloud, zone, clock, restored = false)
        val freshRow = fresh.recordScan("aluminum_can", MARCH_10_NOON)

        fresh.engine.synchronize()
        fresh.engine.synchronize()

        assertEquals(oldRow, freshRow)
        assertEquals(listOf("aluminum_can", "plastic_bottle"), fresh.history())
        assertEquals(setOf("aluminum_can", "plastic_bottle"), cloud.remoteScans.values.map { it.label }.toSet())
    }

    /** An install that already has the scan -- it uploaded it -- gets no second copy. */
    @Test
    fun `a scan the device already has is not restored again`() = runTest {
        val old = Device(cloud, zone, clock)
        old.recordScan("plastic_bottle", MARCH_8_NOON)
        old.engine.synchronize()
        val phone = Device(cloud, zone, clock, restored = false)
        phone.recordScan("plastic_bottle", MARCH_8_NOON)

        val outcome = phone.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(0, outcome.restoredScans)
        assertEquals(listOf("plastic_bottle"), phone.history())
    }

    /** The old row-id scheme and the key scheme can both hold a document for one scan. */
    @Test
    fun `two cloud documents for the same scan restore as one row`() = runTest {
        val scan = ScanRecord(
            id = 42,
            label = "glass_bottle",
            confidence = 0.8f,
            capturedAt = MARCH_9_NOON,
            modelVersion = "test",
        )
        cloud.remoteScans["42"] = scan
        cloud.remoteScans[scan.syncKey] = scan
        val fresh = Device(cloud, zone, clock, restored = false)

        val outcome = fresh.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(1, outcome.restoredScans)
        assertEquals(listOf("glass_bottle"), fresh.history())
    }

    @Test
    fun `the first sync recovers days older than the thirty-day window`() = runTest {
        cloud.remoteDailyStats["2026-01-01"] = DailyStats(date = "2026-01-01", totalScans = 99)
        val fresh = Device(cloud, zone, clock, restored = false)

        fresh.engine.synchronize()

        assertEquals(99, fresh.day("2026-01-01")!!.totalScans)
    }

    /** A few hundred reads is fine once and wasteful on every scan. */
    @Test
    fun `the restore happens once, and later runs go back to the window`() = runTest {
        val fresh = Device(cloud, zone, clock, restored = false)

        repeat(3) { fresh.engine.synchronize() }

        assertEquals(1, cloud.scanFetches)
        assertEquals(
            listOf("0000-01-01" to "2026-03-10", "2026-02-09" to "2026-03-10", "2026-02-09" to "2026-03-10"),
            cloud.requestedWindows,
        )
    }

    @Test
    fun `a restore that fails is tried again on the next run`() = runTest {
        val old = Device(cloud, zone, clock)
        old.recordScan("plastic_bottle", MARCH_8_NOON)
        old.engine.synchronize()
        val fresh = Device(cloud, zone, clock, restored = false)
        cloud.fetchScansError = SyncApiException("unavailable", retryable = true)

        val failed = fresh.engine.synchronize() as SyncOutcome.Failed

        assertTrue(failed.retryable)
        assertTrue(fresh.history().isEmpty())

        cloud.fetchScansError = null
        val outcome = fresh.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(1, outcome.restoredScans)
        assertEquals(listOf("plastic_bottle"), fresh.history())
    }

    @Test
    fun `a long history is restored newest first and stops at the limit`() = runTest {
        val extra = 5
        repeat(SyncEngine.RESTORE_SCAN_LIMIT + extra) { index ->
            val scan = ScanRecord(
                label = "scan_$index",
                confidence = 0.9f,
                capturedAt = MARCH_8_NOON.plusSeconds(index.toLong()),
                modelVersion = "test",
            )
            cloud.remoteScans[scan.syncKey] = scan
        }
        val fresh = Device(cloud, zone, clock, restored = false)

        val outcome = fresh.engine.synchronize() as SyncOutcome.Succeeded

        assertEquals(SyncEngine.RESTORE_SCAN_LIMIT, outcome.restoredScans)
        val restored = fresh.history()
        assertEquals("scan_${SyncEngine.RESTORE_SCAN_LIMIT + extra - 1}", restored.first())
        // The five oldest are the ones left in the cloud.
        assertEquals("scan_$extra", restored.last())
    }

    // --- failure classification -----------------------------------------------

    @Test
    fun `a dropped connection is retryable and leaves the backlog intact`() = runTest {
        device.recordScan("plastic_bottle", MARCH_10_NOON)
        cloud.failUploadsWith(retryable = true)

        val outcome = device.engine.synchronize() as SyncOutcome.Failed

        assertTrue(outcome.retryable)
        // Nothing was flagged, so the next run resends the same rows. Duplicating
        // a document keyed by the same id beats losing a scan.
        assertEquals(1, device.unsyncedCount())
        assertTrue(device.scanRecordDao.markedSynced.isEmpty())
    }

    @Test
    fun `a rejection the backend will repeat is not retried`() = runTest {
        device.recordScan("plastic_bottle", MARCH_10_NOON)
        cloud.failUploadsWith(retryable = false)

        val outcome = device.engine.synchronize() as SyncOutcome.Failed

        assertFalse(outcome.retryable)
        assertEquals(1, device.unsyncedCount())
    }

    @Test
    fun `a failure while reading the cloud is reported before anything is written`() = runTest {
        device.recordScan("plastic_bottle", MARCH_10_NOON)
        cloud.fetchUserStateError = SyncApiException("unavailable", retryable = true)

        val outcome = device.engine.synchronize() as SyncOutcome.Failed

        assertTrue(outcome.retryable)
        assertTrue(cloud.uploads.isEmpty())
        assertEquals(1, device.unsyncedCount())
    }

    @Test
    fun `an error the transport did not classify is retried rather than abandoned`() = runTest {
        device.recordScan("plastic_bottle", MARCH_10_NOON)
        cloud.uploadError = IllegalStateException("socket closed")

        val outcome = device.engine.synchronize() as SyncOutcome.Failed

        assertTrue(outcome.retryable)
    }

    /**
     * One device's local storage plus the engine that reconciles it against a
     * shared [SyncApi]. Two of these pointed at the same cloud is all the
     * convergence test needs to model two phones.
     */
    private class Device(
        cloud: SyncApi,
        private val zone: ZoneId,
        clock: Clock,
        userId: String = UID,
        /**
         * Whether this install has already had its first sync. True for most
         * tests, which are about the steady state; a restore is its own section.
         */
        restored: Boolean = true,
    ) {

        val scanRecordDao = FakeScanRecordDao()
        val dailyStatsDao = FakeDailyStatsDao()
        val userStateDao = FakeUserStateDao()
        private val session = FakeUserIdentityProvider.signedIn(userId)

        /** Wired as in production: nothing learns the identity except through this. */
        private val identity = LocalDataOwnership(
            delegate = session,
            guestId = { FakeUserIdentityProvider.GUEST_ID },
            scanRecordDao = scanRecordDao,
            dailyStatsDao = dailyStatsDao,
            userStateDao = userStateDao,
            inTransaction = { block -> block() },
        )

        val engine: SyncEngine = DefaultSyncEngine(
            identityProvider = identity,
            syncApi = cloud,
            scanRecordDao = scanRecordDao,
            dailyStatsDao = dailyStatsDao,
            userStateDao = userStateDao,
            restoreLog = if (restored) FakeRestoreLog(UID, OTHER_UID) else FakeRestoreLog(),
            zone = zone,
            clock = clock,
        )

        fun signOut() = session.signOut()

        fun signIn(uid: String) = session.signIn(uid)

        /** Whoever the device belongs to right now; every helper below means their rows. */
        private suspend fun ownerId(): String = identity.currentIdentity().id

        /**
         * Records a scan the way [com.ecosort.app.data.RoomScanLedger] does: the
         * row lands unsynced under the current identity, and the day and profile
         * it belongs to are folded forward with the same domain rules. Seeding
         * anything less would let the engine pass on rows production never
         * produces.
         */
        suspend fun recordScan(
            label: String,
            capturedAt: Instant,
            correctness: Boolean? = null,
        ): Long {
            val ownerId = ownerId()
            val category = WasteCategory.fromLabel(label)
            val rowId = scanRecordDao.insert(
                ScanRecordEntity(
                    label = label,
                    confidence = 0.91f,
                    capturedAtEpochMs = capturedAt.toEpochMilli(),
                    modelVersion = "test",
                    correctness = correctness,
                    userId = ownerId,
                )
            )
            val date = DailyStats.dateKey(capturedAt, zone)
            val day = (dailyStatsDao.getByDate(ownerId, date)?.toModel() ?: DailyStats.empty(date))
                .afterScan(category, correctness)
            dailyStatsDao.upsert(day.toEntity(ownerId))

            val profile = (profile() ?: UserState.empty(ownerId))
                .afterScan(category, correctness, capturedAt.toEpochMilli(), zone)
            userStateDao.upsert(profile.toEntity())
            return rowId
        }

        suspend fun seedProfile(state: UserState) {
            userStateDao.upsert(state.toEntity())
        }

        suspend fun profile(): UserState? = userStateDao.getUserState(ownerId())?.toModel()

        suspend fun day(date: String): DailyStats? = dailyStatsDao.getByDate(ownerId(), date)?.toModel()

        suspend fun unsyncedCount(): Int = scanRecordDao.getUnsyncedRecords(ownerId(), Int.MAX_VALUE).size

        /** The labels in the current user's History, newest first. */
        suspend fun history(): List<String> = scanRecordDao.getAll(ownerId()).map { it.label }
    }

    private companion object {
        const val UID = "uid-1"
        const val OTHER_UID = "uid-2"

        // 04:00Z is noon and 01:00Z is 9am in UTC+8, so none of these sit near a
        // day boundary by accident -- the boundary cases live in UserStateTest.
        val MARCH_8_NOON: Instant = Instant.parse("2026-03-08T04:00:00Z")
        val MARCH_9_NOON: Instant = Instant.parse("2026-03-09T04:00:00Z")
        val MARCH_10_MORNING: Instant = Instant.parse("2026-03-10T01:00:00Z")
        val MARCH_10_NOON: Instant = Instant.parse("2026-03-10T04:00:00Z")
    }
}
