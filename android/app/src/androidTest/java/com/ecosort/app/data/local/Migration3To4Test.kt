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
 * The v3 -> v4 migration (WBS 2.6 / FR8), run against real SQLite.
 *
 * [MigrationTestHelper.runMigrationsAndValidate] applies
 * [EcoSortDatabase.MIGRATION_3_4] and then checks the resulting schema against
 * the committed `app/schemas/.../4.json`. That second half is the reason this
 * test exists -- the hand-written `ALTER TABLE` and the table Room generates
 * for a *fresh* v4 install are written in different places, and a mismatch only
 * surfaces on an existing user's device, as an `IllegalStateException` the
 * first time they open the app after upgrading.
 *
 * The schema history is read out of this test APK's assets, which is what the
 * Room Gradle plugin's `copyRoomSchemasToAndroidTestAssets` wiring provides.
 */
@RunWith(AndroidJUnit4::class)
class Migration3To4Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    /**
     * A row written before the column existed has definitely been made in Quick
     * Mode -- it was the only mode that persisted anything automatically -- so
     * the `DEFAULT 'QUICK'` back-fills it with the truthful value and no
     * `UPDATE` sweep is needed. The rest of the row must survive untouched.
     */
    @Test
    fun migrate3To4_backFillsExistingScansAsQuickMode() {
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL(
                "INSERT INTO scan_records " +
                    "(id, label, confidence, captured_at, model_version, correctness, is_synced) " +
                    "VALUES (1, 'plastic', 0.87, 1700000000000, 'stub-v0', NULL, 0)"
            )
            execSQL(
                "INSERT INTO scan_records " +
                    "(id, label, confidence, captured_at, model_version, correctness, is_synced) " +
                    "VALUES (2, 'metal', 0.42, 1700000600000, 'stub-v0', 1, 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            4,
            true,
            EcoSortDatabase.MIGRATION_3_4,
        )

        db.query(
            "SELECT id, label, correctness, is_synced, mode FROM scan_records ORDER BY id"
        ).use { cursor ->
            assertEquals(2, cursor.count)

            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals("plastic", cursor.getString(1))
            assertTrue(cursor.isNull(2))
            assertEquals(0, cursor.getInt(3))
            assertEquals("QUICK", cursor.getString(4))

            assertTrue(cursor.moveToNext())
            assertEquals(2L, cursor.getLong(0))
            assertEquals("metal", cursor.getString(1))
            assertEquals(1, cursor.getInt(2))
            // The sync flag a row already carried must not be disturbed by the
            // migration, or a synced scan would be re-uploaded.
            assertEquals(1, cursor.getInt(3))
            assertEquals("QUICK", cursor.getString(4))
        }
    }

    /**
     * A scan inserted after the upgrade, without naming `mode`, still gets the
     * default -- which is what makes the column safe to add without rewriting
     * every insert statement.
     */
    @Test
    fun migrate3To4_defaultsNewScansToQuickMode() {
        helper.createDatabase(TEST_DB, 3).close()

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            4,
            true,
            EcoSortDatabase.MIGRATION_3_4,
        )
        db.execSQL(
            "INSERT INTO scan_records (label, confidence, captured_at, model_version) " +
                "VALUES ('glass', 0.5, 1700000000000, 'stub-v0')"
        )

        db.query("SELECT mode FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("QUICK", cursor.getString(0))
        }
    }

    /**
     * The path an install that has not been opened since the first release
     * takes: all three migrations in one open, which is how Room runs them.
     */
    @Test
    fun migrate1To4_upgradesThroughEveryStep() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            4,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
            EcoSortDatabase.MIGRATION_3_4,
        )

        db.query("SELECT label, correctness, is_synced, mode FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("paper", cursor.getString(0))
            // Added by MIGRATION_1_2, never written by the v1 row.
            assertTrue(cursor.isNull(1))
            assertEquals(0, cursor.getInt(2))
            assertEquals("QUICK", cursor.getString(3))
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
        const val TEST_DB = "migration-test-3-to-4"
    }
}
