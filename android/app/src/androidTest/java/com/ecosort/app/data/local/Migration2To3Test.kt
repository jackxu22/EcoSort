package com.ecosort.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The v2 -> v3 migration (SCRUM-52), run against real SQLite.
 *
 * [MigrationTestHelper.runMigrationsAndValidate] does two things at once: it
 * applies [EcoSortDatabase.MIGRATION_2_3] and then checks the resulting schema
 * against the committed `app/schemas/.../3.json`. That second half is the reason
 * this test exists -- the hand-written DDL in the migration and the schema Room
 * generates for a *fresh* v3 install are written in different places, and a
 * mismatch between them only shows up on an existing user's device, as an
 * `IllegalStateException` the first time they open the app after upgrading.
 *
 * The schema history is read out of this test APK's assets, which is what the
 * `androidTest` assets entry in `app/build.gradle.kts` pointing at `app/schemas/`
 * is for.
 */
@RunWith(AndroidJUnit4::class)
class Migration2To3Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    @Test
    fun migrate2To3_keepsEveryScanAndFlagsItUnsynced() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version, correctness) " +
                    "VALUES (1, 'plastic', 0.87, 1700000000000, 'stub-v0', NULL)"
            )
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version, correctness) " +
                    "VALUES (2, 'metal', 0.42, 1700000600000, 'stub-v0', 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            EcoSortDatabase.MIGRATION_2_3,
        )

        db.query(
            "SELECT id, label, confidence, captured_at, model_version, correctness, is_synced " +
                "FROM scan_records ORDER BY id"
        ).use { cursor ->
            assertEquals(2, cursor.count)

            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals("plastic", cursor.getString(1))
            assertEquals(0.87f, cursor.getFloat(2), TOLERANCE)
            assertEquals(1_700_000_000_000L, cursor.getLong(3))
            assertEquals("stub-v0", cursor.getString(4))
            assertTrue(cursor.isNull(5))
            // Every row that predates the column has definitely not been
            // uploaded, so the sync engine picks the whole history up.
            assertEquals(0, cursor.getInt(6))

            assertTrue(cursor.moveToNext())
            assertEquals(2L, cursor.getLong(0))
            assertEquals("metal", cursor.getString(1))
            assertEquals(1, cursor.getInt(5))
            assertEquals(0, cursor.getInt(6))
        }
    }

    @Test
    fun migrate2To3_createsTheAggregateAndProfileTablesEmpty() {
        helper.createDatabase(TEST_DB, 2).close()

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            EcoSortDatabase.MIGRATION_2_3,
        )

        // Empty rather than back-filled from `scan_records`: the aggregates start
        // counting from the upgrade onwards, and a back-fill would have to invent
        // a streak and an XP total for history the app never scored.
        assertEquals(0, countOf(db, "daily_stats"))
        assertEquals(0, countOf(db, "user_state"))
    }

    @Test
    fun migrate2To3_leavesANewScanUnsyncedByDefault() {
        helper.createDatabase(TEST_DB, 2).close()

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            EcoSortDatabase.MIGRATION_2_3,
        )
        // No `is_synced` in the column list: the DEFAULT has to supply it, which
        // is what makes the column safe to add without rewriting every insert.
        db.execSQL(
            "INSERT INTO scan_records (label, confidence, captured_at, model_version) " +
                "VALUES ('glass', 0.5, 1700000000000, 'stub-v0')"
        )

        db.query("SELECT is_synced FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    /**
     * The path an install that has not been opened since the first release takes:
     * both migrations in one open, which is how Room runs them.
     */
    @Test
    fun migrate1To3_upgradesThroughBothSteps() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
        )

        db.query("SELECT label, correctness, is_synced FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("paper", cursor.getString(0))
            // Added by MIGRATION_1_2, never written by the v1 row.
            assertTrue(cursor.isNull(1))
            assertEquals(0, cursor.getInt(2))
        }
        assertEquals(0, countOf(db, "daily_stats"))
        assertEquals(0, countOf(db, "user_state"))
    }

    private fun countOf(db: SupportSQLiteDatabase, table: String): Int =
        db.query("SELECT COUNT(*) FROM $table").use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getInt(0)
        }

    private companion object {
        const val TEST_DB = "migration-test-2-to-3"
        const val TOLERANCE = 1e-6f
    }
}
