package com.ecosort.app.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ecosort.app.data.LocalDataOwnership
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.data.sync.UserIdentityProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The v9 -> v10 migration, run against real SQLite.
 *
 * v10 gives `scan_records` and `daily_stats` a `user_id`. The first is a plain
 * additive column with an index swap; the second is a table rebuild, because
 * its primary key grows from `date` to `(user_id, date)`. A rebuild is the one
 * kind of migration here that can lose rows by getting a column list wrong, so
 * every counter is checked after it, and
 * [MigrationTestHelper.runMigrationsAndValidate] checks the result against the
 * committed `app/schemas/.../10.json`.
 */
@RunWith(AndroidJUnit4::class)
class Migration9To10Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    private fun seedV9() {
        helper.createDatabase(TEST_DB, 9).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version, mode, correctness, is_synced) " +
                    "VALUES (1, 'plastic_bottle', 0.91, 1773115200000, '1.0.0', 'QUICK', NULL, 1)"
            )
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version, mode, correctness, is_synced) " +
                    "VALUES (2, 'glass_bottle', 0.84, 1773118800000, '1.0.0', 'LEARN', 1, 0)"
            )
            execSQL(
                "INSERT INTO daily_stats " +
                    "(date, plastic_count, paper_count, metal_count, glass_count, organic_count, " +
                    "total_scans, correct_count, incorrect_count, e_waste_count) " +
                    "VALUES ('2026-03-10', 1, 2, 3, 4, 5, 15, 6, 7, 8)"
            )
            execSQL(
                "INSERT INTO daily_stats " +
                    "(date, plastic_count, paper_count, metal_count, glass_count, organic_count, " +
                    "total_scans, correct_count, incorrect_count, e_waste_count) " +
                    "VALUES ('2026-03-11', 9, 0, 0, 0, 0, 9, 0, 0, 0)"
            )
            execSQL(
                "INSERT INTO user_state " +
                    "(user_id, current_streak, longest_streak, accumulated_xp, current_level, " +
                    "total_co2_saved, total_water_saved, last_active_at) " +
                    "VALUES ('uid-1', 2, 5, 240, 1, 1.5, 12.0, 1773118800000)"
            )
            close()
        }
    }

    @Test
    fun migrate9To10_keepsEveryScanAndLeavesItUnclaimed() {
        seedV9()

        val db = helper.runMigrationsAndValidate(TEST_DB, 10, true, EcoSortDatabase.MIGRATION_9_10)

        db.query("SELECT id, label, mode, correctness, is_synced, user_id FROM scan_records ORDER BY id").use { cursor ->
            assertEquals(2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals("plastic_bottle", cursor.getString(1))
            assertEquals("QUICK", cursor.getString(2))
            assertTrue(cursor.isNull(3))
            assertEquals(1, cursor.getInt(4))
            assertEquals("", cursor.getString(5))
            assertTrue(cursor.moveToNext())
            assertEquals("glass_bottle", cursor.getString(1))
            assertEquals("LEARN", cursor.getString(2))
            assertEquals(1, cursor.getInt(3))
            assertEquals(0, cursor.getInt(4))
            assertEquals("", cursor.getString(5))
        }
        // AUTOINCREMENT survived: a new row continues after the old ids rather
        // than reusing one the cloud already holds a document for.
        db.execSQL(
            "INSERT INTO scan_records (label, confidence, captured_at, model_version, user_id) " +
                "VALUES ('aluminum_can', 0.7, 1773122400000, '1.0.0', 'uid-1')"
        )
        db.query("SELECT id, mode, is_synced FROM scan_records WHERE label = 'aluminum_can'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(3, cursor.getInt(0))
            assertEquals("QUICK", cursor.getString(1))
            assertEquals(0, cursor.getInt(2))
        }
    }

    @Test
    fun migrate9To10_carriesEveryCounterAcrossTheDailyStatsRebuild() {
        seedV9()

        val db = helper.runMigrationsAndValidate(TEST_DB, 10, true, EcoSortDatabase.MIGRATION_9_10)

        db.query(
            "SELECT user_id, plastic_count, paper_count, metal_count, glass_count, organic_count, " +
                "total_scans, correct_count, incorrect_count, e_waste_count " +
                "FROM daily_stats WHERE date = '2026-03-10'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals("", cursor.getString(0))
            assertEquals(listOf(1, 2, 3, 4, 5, 15, 6, 7, 8), (1..9).map(cursor::getInt))
        }
        db.query("SELECT COUNT(*) FROM daily_stats").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
        }
        // The point of the new key: a second owner can have the same day.
        db.execSQL(
            "INSERT INTO daily_stats " +
                "(user_id, date, plastic_count, paper_count, metal_count, glass_count, organic_count, " +
                "total_scans, correct_count, incorrect_count) " +
                "VALUES ('uid-2', '2026-03-10', 0, 0, 0, 1, 0, 1, 0, 0)"
        )
        db.query("SELECT COUNT(*) FROM daily_stats WHERE date = '2026-03-10'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
        }
    }

    /**
     * The migration and the claim together, the way an updated install meets
     * them: the app opens the database, and the first thing that asks who the
     * user is finds their old History already theirs.
     */
    @Test
    fun afterTheUpgrade_theFirstIdentityResolvedOwnsTheOldRows() = runTest {
        seedV9()
        val database = Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            EcoSortDatabase::class.java,
            TEST_DB,
        ).addMigrations(EcoSortDatabase.MIGRATION_9_10).build()
        helper.closeWhenFinished(database)
        val ownership = LocalDataOwnership(
            delegate = object : UserIdentityProvider {
                override suspend fun currentIdentity(): UserIdentity = UserIdentity.Firebase("uid-1")
            },
            guestId = { "guest-device-1" },
            scanRecordDao = database.scanRecordDao(),
            dailyStatsDao = database.dailyStatsDao(),
            userStateDao = database.userStateDao(),
            inTransaction = { block -> database.withTransaction { block() } },
        )

        val owner = ownership.currentIdentity().id

        assertEquals(
            listOf("glass_bottle", "plastic_bottle"),
            database.scanRecordDao().observeAll(owner).first().map { it.label },
        )
        assertEquals(15, database.dailyStatsDao().getByDate(owner, "2026-03-10")!!.totalScans)
        assertEquals(5, database.dailyStatsDao().getByDate(owner, "2026-03-10")!!.legacyOrganicCount)
        assertEquals(9, database.dailyStatsDao().getByDate(owner, "2026-03-11")!!.plasticCount)
        assertNull(database.dailyStatsDao().getByDate(ScanRecordEntity.UNCLAIMED, "2026-03-10"))
        assertEquals(240, database.userStateDao().getUserState(owner)!!.accumulatedXp)
        // Claiming does not queue the old history for upload a second time:
        // the row that had reached the cloud still says so.
        assertEquals(listOf(false, true), database.scanRecordDao().observeAll(owner).first().map { it.isSynced })
    }

    /** An install untouched since the first release: all nine migrations in one open. */
    @Test
    fun migrate1To10_upgradesThroughEveryStep() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            10,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
            EcoSortDatabase.MIGRATION_3_4,
            EcoSortDatabase.MIGRATION_4_5,
            EcoSortDatabase.MIGRATION_5_6,
            EcoSortDatabase.MIGRATION_6_7,
            EcoSortDatabase.MIGRATION_7_8,
            EcoSortDatabase.MIGRATION_8_9,
            EcoSortDatabase.MIGRATION_9_10,
        )

        db.query("SELECT label, user_id FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("paper", cursor.getString(0))
            assertEquals("", cursor.getString(1))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test-9-to-10"
    }
}
