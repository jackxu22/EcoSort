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
 * The v6 -> v7 migration, run against real SQLite.
 *
 * v7 adds `trashpedia_items`, the offline lookup behind the in-camera
 * guidance popup. Purely additive -- a brand-new table, nothing else touched
 * -- and, like every migration here, the hand-written DDL in
 * [EcoSortDatabase.MIGRATION_6_7] must stay character-for-character
 * compatible with what Room generates for a fresh v7 install, which
 * [MigrationTestHelper.runMigrationsAndValidate] checks against the committed
 * `app/schemas/.../7.json`.
 */
@RunWith(AndroidJUnit4::class)
class Migration6To7Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    /** A fresh v6 database (nothing in the new table yet) gains an empty, usable table. */
    @Test
    fun migrate6To7_addsAnEmptyTrashpediaTable() {
        helper.createDatabase(TEST_DB, 6).apply { close() }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            7,
            true,
            EcoSortDatabase.MIGRATION_6_7,
        )

        db.query("SELECT COUNT(*) FROM trashpedia_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        db.execSQL(
            "INSERT INTO trashpedia_items " +
                "(id, name, category, recyclability, instructions, note, model_label) " +
                "VALUES ('glass_container', 'Glass container', 'GLASS', 'RECYCLABLE', " +
                "'Rinse and recycle.', NULL, 'glass_bottle')"
        )
        db.query("SELECT name FROM trashpedia_items WHERE id = 'glass_container'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Glass container", cursor.getString(0))
        }
    }

    /**
     * The path an install that has not been opened since the first release
     * takes: all six migrations in one open, which is how Room runs them.
     */
    @Test
    fun migrate1To7_upgradesThroughEveryStep() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            7,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
            EcoSortDatabase.MIGRATION_3_4,
            EcoSortDatabase.MIGRATION_4_5,
            EcoSortDatabase.MIGRATION_5_6,
            EcoSortDatabase.MIGRATION_6_7,
        )

        db.query("SELECT label, mode FROM scan_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("paper", cursor.getString(0))
            assertEquals("QUICK", cursor.getString(1))
        }
        db.query("SELECT COUNT(*) FROM trashpedia_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test-6-to-7"
    }
}
