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
 * The v8 -> v9 migration, run against real SQLite.
 *
 * v9 adds two nullable TEXT columns to `trashpedia_items`, `parts` and
 * `step_actions`, for the detail screen's visual guide. Unlike v7 -> v8 this
 * is a plain additive ALTER, so a v8 row survives with both new columns
 * null, and [MigrationTestHelper.runMigrationsAndValidate] checks the result
 * against the committed `app/schemas/.../9.json`.
 */
@RunWith(AndroidJUnit4::class)
class Migration8To9Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    @Test
    fun migrate8To9_keepsRowsAndAddsTheGuideColumns() {
        helper.createDatabase(TEST_DB, 8).apply {
            execSQL(
                "INSERT INTO trashpedia_items " +
                    "(id, name, category, recyclability, description, steps, impact_fact, reduction_tip, note, model_label) " +
                    "VALUES ('glass_bottle', 'Glass bottle', 'GLASS', 'RECYCLABLE', " +
                    "'A glass bottle.', 'Rinse.\nRecycle.', NULL, NULL, NULL, 'glass_bottle')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 9, true, EcoSortDatabase.MIGRATION_8_9)

        db.query("SELECT name, parts, step_actions FROM trashpedia_items WHERE id = 'glass_bottle'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Glass bottle", cursor.getString(0))
            assertTrue(cursor.isNull(1))
            assertTrue(cursor.isNull(2))
        }

        db.execSQL(
            "UPDATE trashpedia_items SET parts = 'Bottle|Glass||GLASS_BIN', step_actions = 'RINSE,RECYCLING_BIN' " +
                "WHERE id = 'glass_bottle'"
        )
        db.query("SELECT parts, step_actions FROM trashpedia_items WHERE id = 'glass_bottle'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Bottle|Glass||GLASS_BIN", cursor.getString(0))
            assertEquals("RINSE,RECYCLING_BIN", cursor.getString(1))
        }
    }

    /** An install untouched since the first release: all eight migrations in one open. */
    @Test
    fun migrate1To9_upgradesThroughEveryStep() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            9,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
            EcoSortDatabase.MIGRATION_3_4,
            EcoSortDatabase.MIGRATION_4_5,
            EcoSortDatabase.MIGRATION_5_6,
            EcoSortDatabase.MIGRATION_6_7,
            EcoSortDatabase.MIGRATION_7_8,
            EcoSortDatabase.MIGRATION_8_9,
        )

        db.query("SELECT label FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("paper", cursor.getString(0))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test-8-to-9"
    }
}
