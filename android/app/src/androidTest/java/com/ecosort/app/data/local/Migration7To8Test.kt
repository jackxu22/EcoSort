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
 * The v7 -> v8 migration, run against real SQLite.
 *
 * v8 replaces `trashpedia_items.instructions` with an ordered `steps` column
 * plus two new nullable columns, `impact_fact` and `reduction_tip`, for the
 * Trashpedia detail screen's fuller content. The table holds no user data --
 * `RoomTrashpediaRepository` reseeds it lazily whenever it finds the table
 * empty -- so [EcoSortDatabase.MIGRATION_7_8] drops and recreates the table
 * rather than backfilling the new NOT NULL columns, and this test checks that
 * a v7 install (with old-shape rows already in it) ends up with an empty,
 * usable v8 table rather than a crash. The hand-written DDL must stay
 * character-for-character compatible with what Room generates for a fresh v8
 * install, which [MigrationTestHelper.runMigrationsAndValidate] checks against
 * the committed `app/schemas/.../8.json`.
 */
@RunWith(AndroidJUnit4::class)
class Migration7To8Test {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        EcoSortDatabase::class.java,
    )

    /** An old-shape v7 row is gone after the migration, and the new columns work. */
    @Test
    fun migrate7To8_replacesTheTableRatherThanBackfillingOldRows() {
        helper.createDatabase(TEST_DB, 7).apply {
            execSQL(
                "INSERT INTO trashpedia_items " +
                    "(id, name, category, recyclability, instructions, note, model_label) " +
                    "VALUES ('glass_container', 'Glass container', 'GLASS', 'RECYCLABLE', " +
                    "'Rinse and recycle.', NULL, 'glass_bottle')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            8,
            true,
            EcoSortDatabase.MIGRATION_7_8,
        )

        db.query("SELECT COUNT(*) FROM trashpedia_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        db.execSQL(
            "INSERT INTO trashpedia_items " +
                "(id, name, category, recyclability, description, steps, impact_fact, reduction_tip, note, model_label) " +
                "VALUES ('glass_container', 'Glass container', 'GLASS', 'RECYCLABLE', " +
                "'A glass jar or bottle.', 'Rinse.\nRecycle.', 'Takes ages to decompose.', " +
                "'Reuse it.', NULL, 'glass_bottle')"
        )
        db.query("SELECT description, steps FROM trashpedia_items WHERE id = 'glass_container'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("A glass jar or bottle.", cursor.getString(0))
            assertEquals("Rinse.\nRecycle.", cursor.getString(1))
        }
    }

    /**
     * The path an install that has not been opened since the first release
     * takes: all seven migrations in one open, which is how Room runs them.
     */
    @Test
    fun migrate1To8_upgradesThroughEveryStep() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO scan_records (id, label, confidence, captured_at, model_version) " +
                    "VALUES (1, 'paper', 0.66, 1600000000000, 'stub-v0')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            8,
            true,
            EcoSortDatabase.MIGRATION_1_2,
            EcoSortDatabase.MIGRATION_2_3,
            EcoSortDatabase.MIGRATION_3_4,
            EcoSortDatabase.MIGRATION_4_5,
            EcoSortDatabase.MIGRATION_5_6,
            EcoSortDatabase.MIGRATION_6_7,
            EcoSortDatabase.MIGRATION_7_8,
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
        const val TEST_DB = "migration-test-7-to-8"
    }
}
