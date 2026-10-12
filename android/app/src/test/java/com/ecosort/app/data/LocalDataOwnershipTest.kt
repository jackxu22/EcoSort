package com.ecosort.app.data

import com.ecosort.app.data.local.DailyStatsEntity
import com.ecosort.app.data.local.FakeDailyStatsDao
import com.ecosort.app.data.local.FakeScanRecordDao
import com.ecosort.app.data.local.FakeUserStateDao
import com.ecosort.app.data.local.ScanRecordEntity
import com.ecosort.app.data.sync.FakeUserIdentityProvider
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.model.UserState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which rows change owner when the session does, and which must not.
 *
 * Run against the in-memory DAOs: the rules are about ids, not SQL, and the
 * queries themselves are covered by the instrumented DAO tests.
 */
class LocalDataOwnershipTest {

    private val scans = FakeScanRecordDao()
    private val days = FakeDailyStatsDao()
    private val profiles = FakeUserStateDao()
    private val session = FakeUserIdentityProvider(UserIdentity.Guest(GUEST))

    private val ownership = LocalDataOwnership(
        delegate = session,
        guestId = { GUEST },
        scanRecordDao = scans,
        dailyStatsDao = days,
        userStateDao = profiles,
        inTransaction = { block -> block() },
    )

    private suspend fun scan(owner: String, label: String = "plastic_bottle", synced: Boolean = false): Long =
        scans.insert(
            ScanRecordEntity(
                label = label,
                confidence = 0.9f,
                capturedAtEpochMs = 1_000,
                modelVersion = "test",
                isSynced = synced,
                userId = owner,
            )
        )

    private suspend fun day(owner: String, date: String, plastic: Int = 0, glass: Int = 0) =
        days.upsert(
            DailyStatsEntity(userId = owner, date = date, plasticCount = plastic, glassCount = glass, totalScans = plastic + glass)
        )

    private fun owners(): Set<String> = scans.snapshot().map { it.userId }.toSet()

    // --- rows from before schema v10 ------------------------------------------

    @Test
    fun `rows from before owners existed go to whoever holds the device`() = runTest {
        scan(ScanRecordEntity.UNCLAIMED)
        day(ScanRecordEntity.UNCLAIMED, "2026-03-10", plastic = 1)

        val identity = ownership.currentIdentity()

        assertEquals(UserIdentity.Guest(GUEST), identity)
        assertEquals(setOf(GUEST), owners())
        assertEquals(1, days.getByDate(GUEST, "2026-03-10")!!.plasticCount)
        assertTrue(days.getAll(ScanRecordEntity.UNCLAIMED).isEmpty())
    }

    @Test
    fun `an account signed in at the upgrade claims the old rows itself`() = runTest {
        session.signIn(ALICE)
        scan(ScanRecordEntity.UNCLAIMED)

        ownership.currentIdentity()

        assertEquals(setOf(ALICE), owners())
    }

    // --- guest to account -----------------------------------------------------

    @Test
    fun `signing in takes over what the guest scanned and leaves the guest empty`() = runTest {
        ownership.currentIdentity()
        scan(GUEST)
        day(GUEST, "2026-03-10", plastic = 1)
        profiles.upsert(UserState(userId = GUEST, accumulatedXp = 10, currentStreak = 1).toEntity())

        session.signIn(ALICE)
        ownership.currentIdentity()

        assertEquals(setOf(ALICE), owners())
        assertEquals(1, days.getByDate(ALICE, "2026-03-10")!!.plasticCount)
        assertNull(days.getByDate(GUEST, "2026-03-10"))
        assertEquals(10, profiles.getUserState(ALICE)!!.accumulatedXp)
        assertNull(profiles.getUserState(GUEST))
    }

    /** The two sides count different scans, so a shared day and the XP are sums. */
    @Test
    fun `guest progress is added to what the account already has on this device`() = runTest {
        session.signIn(ALICE)
        ownership.currentIdentity()
        scan(ALICE)
        day(ALICE, "2026-03-10", plastic = 2)
        profiles.upsert(UserState(userId = ALICE, accumulatedXp = 500, longestStreak = 9).toEntity())

        session.signOut(GUEST)
        ownership.currentIdentity()
        scan(GUEST, label = "glass_bottle")
        day(GUEST, "2026-03-10", glass = 1)
        day(GUEST, "2026-03-11", glass = 3)
        profiles.upsert(UserState(userId = GUEST, accumulatedXp = 40, longestStreak = 2).toEntity())

        session.signIn(ALICE)
        ownership.currentIdentity()

        val shared = days.getByDate(ALICE, "2026-03-10")!!
        assertEquals(2, shared.plasticCount)
        assertEquals(1, shared.glassCount)
        assertEquals(3, shared.totalScans)
        assertEquals(3, days.getByDate(ALICE, "2026-03-11")!!.glassCount)
        val profile = profiles.getUserState(ALICE)!!
        assertEquals(540, profile.accumulatedXp)
        assertEquals(UserState.levelFor(540), profile.currentLevel)
        assertEquals(9, profile.longestStreak)
        assertEquals(2, scans.observeCount(ALICE).first())
    }

    /** The upgrade must not queue an install's whole history for upload again. */
    @Test
    fun `rows claimed at the upgrade keep the sync flag they had`() = runTest {
        session.signIn(ALICE)
        scan(ScanRecordEntity.UNCLAIMED, synced = true)
        val pending = scan(ScanRecordEntity.UNCLAIMED, synced = false)

        ownership.currentIdentity()

        assertEquals(listOf(pending), scans.getUnsyncedRecords(ALICE, 10).map { it.id })
    }

    // --- account to account ---------------------------------------------------

    @Test
    fun `signing out hides an account's rows and signing back in shows them`() = runTest {
        session.signIn(ALICE)
        ownership.currentIdentity()
        scan(ALICE, synced = true)
        day(ALICE, "2026-03-10", plastic = 1)
        profiles.upsert(UserState(userId = ALICE, accumulatedXp = 500).toEntity())

        session.signOut(GUEST)
        val guest = ownership.currentIdentity()

        assertEquals(0, scans.observeCount(guest.id).first())
        assertNull(days.getByDate(guest.id, "2026-03-10"))
        assertNull(profiles.getUserState(guest.id))

        session.signIn(ALICE)
        val alice = ownership.currentIdentity()

        assertEquals(1, scans.observeCount(alice.id).first())
        // Never moved, so never re-queued for an upload it already had.
        assertTrue(scans.getUnsyncedRecords(ALICE, 10).isEmpty())
        assertEquals(500, profiles.getUserState(ALICE)!!.accumulatedXp)
    }

    @Test
    fun `a second account never takes the first account's rows`() = runTest {
        session.signIn(ALICE)
        ownership.currentIdentity()
        scan(ALICE)
        day(ALICE, "2026-03-10", plastic = 1)
        profiles.upsert(UserState(userId = ALICE, accumulatedXp = 500).toEntity())

        session.signOut(GUEST)
        ownership.currentIdentity()
        session.signIn(BOB)
        ownership.currentIdentity()

        assertEquals(setOf(ALICE), owners())
        assertNull(days.getByDate(BOB, "2026-03-10"))
        assertNull(profiles.getUserState(BOB))
        assertEquals(500, profiles.getUserState(ALICE)!!.accumulatedXp)
    }

    /** No sign-out in between is observed: a worker can see A and then B directly. */
    @Test
    fun `an account replaced without a visible sign-out still keeps its rows`() = runTest {
        session.signIn(ALICE)
        ownership.currentIdentity()
        scan(ALICE)

        session.signIn(BOB)
        ownership.currentIdentity()

        assertEquals(setOf(ALICE), owners())
    }

    // --- anonymous sessions ---------------------------------------------------

    @Test
    fun `an anonymous session's rows follow the account that replaces it`() = runTest {
        session.identity = UserIdentity.Firebase(ANON, isAnonymous = true)
        ownership.currentIdentity()
        scan(ANON, synced = true)
        day(ANON, "2026-03-10", plastic = 1)
        profiles.upsert(UserState(userId = ANON, accumulatedXp = 30).toEntity())

        session.signIn(ALICE)
        ownership.currentIdentity()

        assertEquals(setOf(ALICE), owners())
        assertEquals(1, scans.getUnsyncedRecords(ALICE, 10).size)
        assertEquals(1, days.getByDate(ALICE, "2026-03-10")!!.plasticCount)
        assertEquals(30, profiles.getUserState(ALICE)!!.accumulatedXp)
        assertNull(profiles.getUserState(ANON))
    }

    @Test
    fun `an anonymous session that is signed out leaves its rows with the guest`() = runTest {
        session.identity = UserIdentity.Firebase(ANON, isAnonymous = true)
        ownership.currentIdentity()
        scan(ANON)

        session.signOut(GUEST)
        ownership.currentIdentity()

        assertEquals(setOf(GUEST), owners())
    }

    /** Linking keeps the UID: the same account, no longer anonymous, nothing to move. */
    @Test
    fun `linking an anonymous session to a credential moves nothing`() = runTest {
        session.identity = UserIdentity.Firebase(ANON, isAnonymous = true)
        ownership.currentIdentity()
        scan(ANON, synced = true)

        session.identity = UserIdentity.Firebase(ANON, isAnonymous = false)
        ownership.currentIdentity()
        session.signOut(GUEST)
        ownership.currentIdentity()

        assertEquals(setOf(ANON), owners())
        assertTrue(scans.snapshot().single().isSynced)
    }

    // --- the stream path ------------------------------------------------------

    @Test
    fun `observing the identity settles the rows before it is emitted`() = runTest {
        scan(ScanRecordEntity.UNCLAIMED)

        val identity = ownership.observeIdentity().first()

        assertEquals(1, scans.observeCount(identity.id).first())
    }

    private companion object {
        const val GUEST = "guest-device-1"
        const val ALICE = "uid-alice"
        const val BOB = "uid-bob"
        const val ANON = "uid-anon"
    }
}
