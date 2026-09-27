package com.ecosort.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The v5 -> v6 migration, run against real SQLite.
 *
 * v6 adds `daily_stats.e_waste_count` for the E_WASTE category that replaced
 * ORGANIC when classes.yaml 0.9.0 set the organic classes aside and added
 * `battery`. [MigrationTestHelper.runMigrationsAndValidate] applies
 * [EcoSortDatabase.MIGRATION_5_6] and checks the result against the committed
 * `app/schemas/.../6.json`. The column's `DEFAULT 0` is written twice -- in the
 * hand-written `ALTER TABLE` and in the entity's declared default that a fresh
 * v6 install is built from -- and a mismatch between the two only surfaces on
 * an upgrading user's device, the first time they open the app.
 */
@RunWith(AndroidJUnit4::class)
class Migration5To6Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    /**
     * A day recorded under v5 keeps every count it had, the old organic count
     * included -- the column stays, unwritten -- and gains an e-waste count of 0.
     */
    @Test
    fun migrate5To6_addsEWasteCountWithoutTouchingDays() {
        helper.createDatabase(TEST_DB, 5).apply {
            execSQL(
                "INSERT INTO daily_stats " +
                    "(date, plastic_count, paper_count, metal_count, glass_count, organic_count, " +
                    "total_scans, correct_count, incorrect_count) " +
                    "VALUES ('2026-09-20', 3, 1, 0, 2, 4, 10, 5, 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            6,
            true,
            EcoSortDatabase.MIGRATION_5_6,
        )

        db.query(
            "SELECT plastic_count, glass_count, organic_count, total_scans, e_waste_count " +
                "FROM daily_stats WHERE date = '2026-09-20'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(3, cursor.getInt(0))
            assertEquals(2, cursor.getInt(1))
            assertEquals(4, cursor.getInt(2))
            assertEquals(10, cursor.getInt(3))
            assertEquals(0, cursor.getInt(4))
        }
    }

    /**
     * The path an install that has not been opened since the first release
     * takes: all five migrations in one open, which is how Room runs them.
     */
    @Test
    fun migrate1To6_upgradesThroughEveryStep() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            6,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
            EcoSortDatabase.MIGRATION_3_4,
            EcoSortDatabase.MIGRATION_4_5,
            EcoSortDatabase.MIGRATION_5_6,
        )

        db.query("SELECT label, mode FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("paper", cursor.getString(0))
            assertEquals("QUICK", cursor.getString(1))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test-5-to-6"
    }
}
