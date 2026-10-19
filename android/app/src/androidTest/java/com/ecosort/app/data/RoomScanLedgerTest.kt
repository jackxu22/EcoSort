package com.ecosort.app.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ecosort.app.data.local.DailyStatsDao
import com.ecosort.app.data.local.EcoSortDatabase
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.data.sync.UserIdentityProvider
import com.ecosort.app.model.ImpactFactors
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import com.ecosort.app.model.WasteCategory
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The single write path a saved scan takes (SCRUM-52), against real SQLite and a
 * real Room transaction.
 *
 * The rules themselves -- how much XP a scan is worth, when a streak breaks --
 * are pure functions on [UserState] and are covered by `UserStateTest` on the
 * JVM. What only an instrumented test can prove is that the three tables are
 * written *together*: that the day a scan is filed under and the day the streak
 * advances are the same day, and that a failure partway through leaves no trace
 * in any of them.
 */
@RunWith(AndroidJUnit4::class)
class RoomScanLedgerTest {

    private val zone = ZoneId.of("Asia/Kuala_Lumpur")
    private val identity = TestIdentityProvider(UserIdentity.Firebase(UID))

    private lateinit var database: EcoSortDatabase
    private lateinit var ledger: RoomScanLedger

    @Before
    fun createDb() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            EcoSortDatabase::class.java,
        ).build()
        ledger = ledgerWith(database.dailyStatsDao())
    }

    @After
    fun closeDb() {
        database.close()
    }

    private fun ledgerWith(dailyStatsDao: DailyStatsDao) = RoomScanLedger(
        database = database,
        scanRecordDao = database.scanRecordDao(),
        dailyStatsDao = dailyStatsDao,
        userStateDao = database.userStateDao(),
        identityProvider = identity,
        zone = zone,
    )

    private fun at(day: Int, hour: Int = 12, minute: Int = 0): Instant =
        ZonedDateTime.of(2026, 3, day, hour, minute, 0, 0, zone).toInstant()

    private fun scan(
        label: String,
        capturedAt: Instant,
        correctness: Boolean? = null,
        mode: ScanMode = ScanMode.QUICK,
    ) = ScanRecord(
        label = label,
        confidence = 0.93f,
        capturedAt = capturedAt,
        modelVersion = "test",
        mode = mode,
        correctness = correctness,
    )

    // --- the transaction writes all three tables ------------------------------

    @Test
    fun recordScanTransaction_writesTheScanTheDayAndTheProfileTogether() = runTest {
        val capturedAt = at(10)

        val rowId = ledger.recordScanTransaction(scan("plastic_bottle", capturedAt))

        assertTrue(rowId > 0)
        val saved = database.scanRecordDao().observeAll(UID).first().single()
        assertEquals("plastic_bottle", saved.label)
        // The sync engine's whole outbound queue is "rows with this flag clear".
        assertFalse(saved.isSynced)

        val day = database.dailyStatsDao().getByDate(UID, "2026-03-10")!!
        assertEquals(1, day.plasticCount)
        assertEquals(1, day.totalScans)

        val profile = database.userStateDao().getUserState(UID)!!
        assertEquals(UserState.XP_PER_SCAN, profile.accumulatedXp)
        assertEquals(1, profile.currentStreak)
        assertEquals(1, profile.longestStreak)
        assertEquals(capturedAt.toEpochMilli(), profile.lastActiveTimestamp)
        assertEquals(ImpactFactors.co2Kg(WasteCategory.PLASTIC), profile.totalCo2Saved, TOLERANCE)
        assertEquals(ImpactFactors.waterLitres(WasteCategory.PLASTIC), profile.totalWaterSaved, TOLERANCE)
    }

    @Test
    fun recordScanTransaction_foldsEveryScanOfOneDayIntoASingleRow() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10, hour = 9)))
        ledger.recordScanTransaction(scan("plastic_bottle", at(10, hour = 12)))
        ledger.recordScanTransaction(scan("aluminum_can", at(10, hour = 18)))

        val days = database.dailyStatsDao().getRange(UID, "2026-01-01", "2026-12-31")

        assertEquals(1, days.size)
        val day = days.single()
        assertEquals("2026-03-10", day.date)
        assertEquals(2, day.plasticCount)
        assertEquals(1, day.metalCount)
        assertEquals(3, day.totalScans)

        assertEquals(3 * UserState.XP_PER_SCAN, database.userStateDao().getUserState(UID)!!.accumulatedXp)
    }

    /**
     * The point of doing this in one transaction. Whatever the day table does
     * when the write fails, History must not end up showing a scan the counters
     * never accounted for -- those three numbers appear on the same screen.
     */
    @Test
    fun recordScanTransaction_rollsEveryTableBackWhenOneWriteFails() = runTest {
        val failing = ledgerWith(FailingDailyStatsDao(database.dailyStatsDao()))

        val failure = try {
            failing.recordScanTransaction(scan("plastic_bottle", at(10)))
            null
        } catch (error: IllegalStateException) {
            error
        }

        assertNotNull(failure)
        assertEquals(emptyList<String>(), database.scanRecordDao().observeAll(UID).first().map { it.label })
        assertNull(database.dailyStatsDao().getByDate(UID, "2026-03-10"))
        assertNull(database.userStateDao().getUserState(UID))
    }

    // --- which day a scan belongs to ------------------------------------------

    /**
     * Captured before midnight, persisted after it. The counters, the streak and
     * `last_active_at` all have to follow the capture, or the day row says the
     * 10th while the streak says the 11th and the next scan on the 11th looks
     * like the same day instead of the next one.
     */
    @Test
    fun recordScanTransaction_filesAScanUnderTheDayItWasCaptured() = runTest {
        ledger.recordScanTransaction(scan("glass_bottle", at(10, hour = 23, minute = 59)))
        ledger.recordScanTransaction(scan("glass_bottle", at(11, hour = 0, minute = 10)))

        val days = database.dailyStatsDao().getRange(UID, "2026-01-01", "2026-12-31")
        assertEquals(listOf("2026-03-10", "2026-03-11"), days.map { it.date })
        assertEquals(listOf(1, 1), days.map { it.totalScans })

        val profile = database.userStateDao().getUserState(UID)!!
        assertEquals(2, profile.currentStreak)
        assertEquals(at(11, hour = 0, minute = 10).toEpochMilli(), profile.lastActiveTimestamp)
    }

    // --- streak ---------------------------------------------------------------

    @Test
    fun recordScanTransaction_extendsTheStreakOnTheNextCalendarDay() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10)))
        ledger.recordScanTransaction(scan("plastic_bottle", at(11)))
        ledger.recordScanTransaction(scan("plastic_bottle", at(12)))

        val profile = database.userStateDao().getUserState(UID)!!

        assertEquals(3, profile.currentStreak)
        assertEquals(3, profile.longestStreak)
    }

    @Test
    fun recordScanTransaction_resetsTheStreakAfterADayWasSkipped() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10)))
        ledger.recordScanTransaction(scan("plastic_bottle", at(11)))
        // Nothing on the 12th or the 13th.
        ledger.recordScanTransaction(scan("plastic_bottle", at(14)))

        val profile = database.userStateDao().getUserState(UID)!!

        assertEquals(1, profile.currentStreak)
        // The best run the user ever had survives the break; that is the number
        // the profile screen shows as a record.
        assertEquals(2, profile.longestStreak)
    }

    @Test
    fun recordScanTransaction_keepsOneStreakForAWholeAfternoonOfScanning() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10, hour = 14)))
        ledger.recordScanTransaction(scan("aluminum_can", at(10, hour = 15)))
        ledger.recordScanTransaction(scan("glass_bottle", at(10, hour = 17)))

        assertEquals(1, database.userStateDao().getUserState(UID)!!.currentStreak)
    }

    // --- learn mode -----------------------------------------------------------

    @Test
    fun recordScanTransaction_awardsTheBonusForACorrectAnswer() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10), correctness = true))

        val day = database.dailyStatsDao().getByDate(UID, "2026-03-10")!!
        assertEquals(1, day.correctCount)
        assertEquals(0, day.incorrectCount)
        assertEquals(
            UserState.XP_PER_SCAN + UserState.XP_PER_CORRECT_ANSWER,
            database.userStateDao().getUserState(UID)!!.accumulatedXp,
        )
    }

    @Test
    fun recordScanTransaction_countsAnIncorrectAnswerWithoutTheBonus() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10), correctness = false))

        val day = database.dailyStatsDao().getByDate(UID, "2026-03-10")!!
        assertEquals(0, day.correctCount)
        assertEquals(1, day.incorrectCount)
        assertEquals(1, day.totalScans)
        assertEquals(UserState.XP_PER_SCAN, database.userStateDao().getUserState(UID)!!.accumulatedXp)
    }

    /** A Quick Mode auto-scan answers no quiz, so it must move neither counter. */
    @Test
    fun recordScanTransaction_leavesTheQuizCountersAloneForQuickMode() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10)))

        val day = database.dailyStatsDao().getByDate(UID, "2026-03-10")!!
        assertEquals(0, day.correctCount)
        assertEquals(0, day.incorrectCount)
        assertEquals(1, day.totalScans)
    }

    // --- which mode a row was made in (WBS 2.6 / FR8) -------------------------

    /**
     * The mode travels with the row into the database, so a Quick Mode
     * auto-scan and a Learn Mode guess stay distinguishable on read-back
     * rather than being inferred from a null `correctness`.
     */
    @Test
    fun recordScanTransaction_stampsTheModeOnTheRow() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10)))
        ledger.recordScanTransaction(
            scan("glass_bottle", at(10, hour = 13), correctness = true, mode = ScanMode.LEARN)
        )

        val rows = database.scanRecordDao().observeAll(UID).first().associateBy { it.label }
        assertEquals("QUICK", rows.getValue("plastic_bottle").mode)
        assertEquals("LEARN", rows.getValue("glass_bottle").mode)
    }

    /**
     * The whole point of updating `DailyStats` inside the same transaction:
     * whatever lands in the ledger is exactly what the day's counters say,
     * mixed modes and all -- total scans, the per-category buckets and both
     * quiz counters agree with the rows rather than drifting from them.
     */
    @Test
    fun recordScanTransaction_dailyStatsMatchTheLedgerAcrossBothModes() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10)))
        ledger.recordScanTransaction(
            scan("glass_bottle", at(10, hour = 13), correctness = true, mode = ScanMode.LEARN)
        )
        ledger.recordScanTransaction(
            scan("aluminum_can", at(10, hour = 14), correctness = false, mode = ScanMode.LEARN)
        )

        val rows = database.scanRecordDao().observeAll(UID).first()
        val day = database.dailyStatsDao().getByDate(UID, "2026-03-10")!!
        assertEquals(rows.size, day.totalScans)
        assertEquals(rows.count { it.correctness == true }, day.correctCount)
        assertEquals(rows.count { it.correctness == false }, day.incorrectCount)
        assertEquals(1, day.plasticCount)
        assertEquals(1, day.glassCount)
        assertEquals(1, day.metalCount)
    }

    /**
     * The model emits fine-grained labels; the counters are the five coarse
     * buckets the stats screen breaks down by, so the resolution has to happen
     * before the row is written rather than at read time.
     */
    @Test
    fun recordScanTransaction_resolvesAModelLabelToItsBucket() = runTest {
        ledger.recordScanTransaction(scan("aluminum_can", at(10)))
        ledger.recordScanTransaction(scan("cardboard_box", at(10)))

        val day = database.dailyStatsDao().getByDate(UID, "2026-03-10")!!
        assertEquals(1, day.metalCount)
        assertEquals(1, day.paperCount)
        assertEquals(2, day.totalScans)
    }

    @Test
    fun recordScanTransaction_countsAnUnrecognisedLabelAsAScanWithoutABucket() = runTest {
        ledger.recordScanTransaction(scan("something_new", at(10)))

        val day = database.dailyStatsDao().getByDate(UID, "2026-03-10")!!
        assertEquals(1, day.totalScans)
        assertEquals(0, day.plasticCount + day.paperCount + day.metalCount + day.glassCount + day.eWasteCount)

        val profile = database.userStateDao().getUserState(UID)!!
        assertEquals(UserState.XP_PER_SCAN, profile.accumulatedXp)
        assertEquals(0.0, profile.totalCo2Saved, TOLERANCE)
    }

    // --- whose rows they are --------------------------------------------------

    @Test
    fun recordScanTransaction_filesAllThreeTablesUnderWhoeverIsSignedIn() = runTest {
        ledger.recordScanTransaction(scan("plastic_bottle", at(10)))

        identity.identity = UserIdentity.Guest(GUEST_ID)
        ledger.recordScanTransaction(scan("glass_bottle", at(10, hour = 13)))

        // Two rows, not one: signing out must not hand the guest the account's
        // streak, and signing back in must find it where it was left.
        val profiles = database.userStateDao().getAll()
        assertEquals(setOf(UID, GUEST_ID), profiles.map { it.userId }.toSet())
        assertEquals(UserState.XP_PER_SCAN, database.userStateDao().getUserState(UID)!!.accumulatedXp)
        assertEquals(UserState.XP_PER_SCAN, database.userStateDao().getUserState(GUEST_ID)!!.accumulatedXp)

        // The day and the History follow the profile. They were device-wide
        // before schema v10, which is how a signed-out phone came to show a
        // zeroed level over the previous account's scans.
        assertEquals(1, database.dailyStatsDao().getByDate(UID, "2026-03-10")!!.plasticCount)
        assertEquals(1, database.dailyStatsDao().getByDate(UID, "2026-03-10")!!.totalScans)
        assertEquals(1, database.dailyStatsDao().getByDate(GUEST_ID, "2026-03-10")!!.glassCount)
        assertEquals(listOf("plastic_bottle"), database.scanRecordDao().observeAll(UID).first().map { it.label })
        assertEquals(listOf("glass_bottle"), database.scanRecordDao().observeAll(GUEST_ID).first().map { it.label })
    }

    /** The ledger resolves the identity before the transaction, not inside it. */
    private class TestIdentityProvider(var identity: UserIdentity) : UserIdentityProvider {
        override suspend fun currentIdentity(): UserIdentity = identity
    }

    /**
     * A day table that fails on the first write, standing in for a full disk or a
     * constraint violation. Delegation keeps every other query honest, so the
     * only difference from the real DAO is that one call.
     */
    private class FailingDailyStatsDao(delegate: DailyStatsDao) : DailyStatsDao by delegate {

        override suspend fun incrementFor(
            userId: String,
            date: String,
            plasticDelta: Int,
            paperDelta: Int,
            metalDelta: Int,
            glassDelta: Int,
            eWasteDelta: Int,
            totalDelta: Int,
            correctDelta: Int,
            incorrectDelta: Int,
        ): Int = throw IllegalStateException("simulated write failure")
    }

    private companion object {
        const val UID = "uid-1"
        const val GUEST_ID = "guest-device-1"
        const val TOLERANCE = 1e-9
    }
}
