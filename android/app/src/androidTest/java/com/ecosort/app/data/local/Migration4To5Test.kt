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
 * The v4 -> v5 migration (WBS 2.6.2 / FR9), run against real SQLite.
 *
 * v5 adds a single index on `scan_records.captured_at`, the column the History
 * tab's time-window filters range-scan. [MigrationTestHelper.runMigrationsAndValidate]
 * applies [EcoSortDatabase.MIGRATION_4_5] and then checks the result against the
 * committed `app/schemas/.../5.json` -- indices included. That validation is the
 * reason this test exists: the hand-written `CREATE INDEX` here and the index
 * Room derives from `@Entity(indices = [Index("captured_at")])` for a *fresh* v5
 * install are written in different places, and a name or column mismatch only
 * surfaces on an existing user's device, as an `IllegalStateException` the first
 * time they open the app after upgrading.
 */
@RunWith(AndroidJUnit4::class)
class Migration4To5Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    /**
     * The index is additive: it must not disturb the rows already on disk. A
     * scan written under v4 survives the upgrade byte-for-byte, and the index
     * Room expects for a fresh v5 install now exists over `captured_at`.
     */
    @Test
    fun migrate4To5_addsCapturedAtIndexWithoutTouchingRows() {
        helper.createDatabase(TEST_DB, 4).apply {
            execSQL(
                "INSERT INTO scan_records " +
                    "(id, label, confidence, captured_at, model_version, mode, correctness, is_synced) " +
                    "VALUES (1, 'plastic', 0.87, 1700000000000, 'stub-v0', 'QUICK', NULL, 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            5,
            true,
            EcoSortDatabase.MIGRATION_4_5,
        )

        db.query("SELECT id, label, captured_at, is_synced FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.count)
            assertEquals(1L, cursor.getLong(0))
            assertEquals("plastic", cursor.getString(1))
            assertEquals(1700000000000L, cursor.getLong(2))
            // A row already uploaded must stay flagged synced, or the next run
            // re-uploads it.
            assertEquals(1, cursor.getInt(3))
        }
        assertTrue(indexExists(db, "index_scan_records_captured_at"))
    }

    /**
     * The path an install that has not been opened since the first release
     * takes: all four migrations in one open, which is how Room runs them.
     */
    @Test
    fun migrate1To5_upgradesThroughEveryStep() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            5,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
            EcoSortDatabase.MIGRATION_3_4,
            EcoSortDatabase.MIGRATION_4_5,
        )

        db.query("SELECT label, mode FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("paper", cursor.getString(0))
            assertEquals("QUICK", cursor.getString(1))
        }
        assertTrue(indexExists(db, "index_scan_records_captured_at"))
    }

    private fun indexExists(db: SupportSQLiteDatabase, name: String): Boolean =
        db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name = '$name'")
            .use { cursor -> cursor.moveToFirst() }

    private companion object {
        const val TEST_DB = "migration-test-4-to-5"
    }
}
