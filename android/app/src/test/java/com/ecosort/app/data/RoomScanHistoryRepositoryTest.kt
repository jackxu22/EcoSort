package com.ecosort.app.data

import com.ecosort.app.data.local.FakeScanRecordDao
import com.ecosort.app.data.sync.FakeSyncApi
import com.ecosort.app.data.sync.FakeUserIdentityProvider
import com.ecosort.app.data.sync.NoOpSyncScheduler
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.data.sync.syncKey
import com.ecosort.app.model.ScanRecord
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the repository adds on top of the DAO and the ledger: whose history a
 * read means, and what happens to a scan's cloud copy when the scan goes.
 */
class RoomScanHistoryRepositoryTest {

    private val dao = FakeScanRecordDao()
    private val cloud = FakeSyncApi()
    private val session = FakeUserIdentityProvider.signedIn(UID)

    /** Just the row: the day counters and the profile are the real ledger's business. */
    private val ledger = object : ScanLedger {
        override suspend fun recordScanTransaction(scan: ScanRecord): Long =
            dao.insert(scan.toEntity(session.currentIdentity().id))

        override suspend fun unrecordScanTransaction(scan: ScanRecord) = dao.deleteById(scan.id)
    }

    private val repository = RoomScanHistoryRepository(
        dao = dao,
        ledger = ledger,
        syncScheduler = NoOpSyncScheduler,
        identityProvider = session,
        syncApi = cloud,
    )

    private fun scan(label: String, second: Long = 0) = ScanRecord(
        label = label,
        confidence = 0.9f,
        capturedAt = Instant.parse("2026-03-10T04:00:00Z").plusSeconds(second),
        modelVersion = "test",
    )

    private suspend fun record(scan: ScanRecord): ScanRecord = scan.copy(id = repository.record(scan))

    @Test
    fun `history is the signed-in user's and nobody else's`() = runTest {
        record(scan("plastic_bottle"))
        session.signIn(OTHER_UID)
        record(scan("glass_bottle", second = 1))

        assertEquals(listOf("glass_bottle"), repository.records.first().map { it.label })
        assertEquals(1, repository.totalRecordCount.first())
    }

    /** Left in the cloud, the scan would come back with the next restore. */
    @Test
    fun `deleting a scan removes the row and withdraws its cloud copy`() = runTest {
        val kept = record(scan("plastic_bottle"))
        val deleted = record(scan("glass_bottle", second = 1))

        repository.delete(deleted.id)

        assertEquals(listOf(kept.id), dao.snapshot().map { it.id })
        assertEquals(listOf(UID to deleted.syncKey), cloud.deletionRequests)
    }

    /** The upload asked for by `record` can land inside the five-second undo window. */
    @Test
    fun `undoing a scan withdraws its cloud copy too`() = runTest {
        val scan = record(scan("plastic_bottle"))

        repository.undo(scan)

        assertTrue(dao.snapshot().isEmpty())
        assertEquals(listOf(UID to scan.syncKey), cloud.deletionRequests)
    }

    @Test
    fun `a guest's deletion never reaches the cloud`() = runTest {
        session.identity = UserIdentity.Guest(FakeUserIdentityProvider.GUEST_ID)
        val scan = record(scan("plastic_bottle"))

        repository.delete(scan.id)

        assertTrue(dao.snapshot().isEmpty())
        assertTrue(cloud.deletionRequests.isEmpty())
    }

    @Test
    fun `deleting a row that is already gone asks for nothing`() = runTest {
        repository.delete(999)

        assertTrue(cloud.deletionRequests.isEmpty())
    }

    private companion object {
        const val UID = "uid-1"
        const val OTHER_UID = "uid-2"
    }
}
