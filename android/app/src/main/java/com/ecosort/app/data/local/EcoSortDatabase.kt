package com.ecosort.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ScanRecordEntity::class,
        DailyStatsEntity::class,
        UserStateEntity::class,
        TrashpediaItemEntity::class,
    ],
    version = 10,
    exportSchema = true,
)
abstract class EcoSortDatabase : RoomDatabase() {
    abstract fun scanRecordDao(): ScanRecordDao
    abstract fun dailyStatsDao(): DailyStatsDao
    abstract fun userStateDao(): UserStateDao
    abstract fun trashpediaDao(): TrashpediaDao

    companion object {
        /** Adds the nullable `correctness` column introduced in schema v2. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE scan_records ADD COLUMN correctness INTEGER")
            }
        }

        /**
         * Schema v3: the offline-first sync ledger (SCRUM-52).
         *
         * Three changes, all additive, so nobody loses a scan they already made:
         *
         * 1. `scan_records.is_synced` -- `NOT NULL DEFAULT 0` rather than
         *    nullable. Every pre-existing row has definitely *not* been
         *    uploaded, and a default means SQLite fills that in for the rows
         *    already on disk; a nullable column would leave the sync query
         *    guessing what `NULL` was supposed to mean.
         * 2. `daily_stats` -- per-day aggregates, keyed by the local ISO date.
         * 3. `user_state` -- the gamification profile, keyed by user id.
         *
         * The DDL below must stay character-for-character compatible with the
         * tables Room generates for a fresh v3 install, because Room validates
         * the migrated schema against `app/schemas/.../3.json` on every open.
         * `MigrationTestHelper.runMigrationsAndValidate` in
         * `Migration2To3Test` is what fails first if the two drift apart.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE scan_records ADD COLUMN is_synced INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_stats` (
                        `date` TEXT NOT NULL,
                        `plastic_count` INTEGER NOT NULL,
                        `paper_count` INTEGER NOT NULL,
                        `metal_count` INTEGER NOT NULL,
                        `glass_count` INTEGER NOT NULL,
                        `organic_count` INTEGER NOT NULL,
                        `total_scans` INTEGER NOT NULL,
                        `correct_count` INTEGER NOT NULL,
                        `incorrect_count` INTEGER NOT NULL,
                        PRIMARY KEY(`date`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `user_state` (
                        `user_id` TEXT NOT NULL,
                        `current_streak` INTEGER NOT NULL,
                        `longest_streak` INTEGER NOT NULL,
                        `accumulated_xp` INTEGER NOT NULL,
                        `current_level` INTEGER NOT NULL,
                        `total_co2_saved` REAL NOT NULL,
                        `total_water_saved` REAL NOT NULL,
                        `last_active_at` INTEGER NOT NULL,
                        PRIMARY KEY(`user_id`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Schema v4: full scan-event logging (WBS 2.6 / FR8).
         *
         * One additive column, `scan_records.mode`, distinguishing a Quick Mode
         * auto-scan from a Learn Mode guess on the row itself rather than by
         * inferring it from a null `correctness`. `NOT NULL DEFAULT 'QUICK'`
         * because every row written before this migration was made in Quick
         * Mode -- it was the only mode that persisted anything automatically --
         * so the default back-fills the existing history with the truthful
         * value and no `UPDATE` sweep is needed.
         *
         * The DDL must stay character-for-character compatible with the table
         * Room generates for a fresh v4 install, which Room validates against
         * `app/schemas/.../4.json` on every open; `Migration3To4Test` is what
         * fails first if the two drift apart.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE scan_records ADD COLUMN mode TEXT NOT NULL DEFAULT 'QUICK'"
                )
            }
        }

        /**
         * Schema v5: index `scan_records.captured_at` (WBS 2.6.2 / FR9).
         *
         * The History tab's time-window filters became SQL range scans
         * (`captured_at >= ? ORDER BY captured_at DESC`) instead of loading the
         * whole table and filtering it in Compose. This index is what keeps
         * those scans cheap as history grows into the thousands of rows; the
         * name `index_scan_records_captured_at` is the one Room derives from
         * `@Entity(indices = [Index("captured_at")])`, so the DDL below must
         * match it exactly for the fresh-install and migrated schemas to agree.
         *
         * Purely additive -- no data is touched -- and, as with every migration
         * here, character-for-character compatible with what Room generates for
         * a fresh v5 install, which it validates against
         * `app/schemas/.../5.json`; `Migration4To5Test` fails first if the two
         * drift apart.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_scan_records_captured_at` " +
                        "ON `scan_records` (`captured_at`)"
                )
            }
        }

        /**
         * Schema v6: `daily_stats.e_waste_count`, for the E_WASTE category that
         * replaced ORGANIC when classes.yaml 0.9.0 set the organic classes aside
         * and added `battery`.
         *
         * Additive only. `organic_count` stays, unwritten, because dropping a
         * column needs SQLite 3.35 or a full table rebuild; see
         * [DailyStatsEntity.legacyOrganicCount]. The `DEFAULT 0` fills existing
         * days and matches the entity's declared default, so the migrated table
         * and a fresh v6 install agree -- Room validates the pair against
         * `app/schemas/.../6.json`, and `Migration5To6Test` fails first if they
         * drift apart.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE daily_stats ADD COLUMN e_waste_count INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /**
         * Schema v7: the offline Trashpedia guidance popup's lookup table.
         *
         * A brand-new table, so purely additive like every migration here --
         * no existing data is touched. Seeded lazily by
         * `RoomTrashpediaRepository` on first use rather than by this
         * migration, so a fresh v7 install and an upgraded v6 database both
         * start from an empty table and get the same seed data the same way.
         *
         * The DDL must stay character-for-character compatible with the table
         * Room generates for a fresh v7 install, which Room validates against
         * `app/schemas/.../7.json`; `Migration6To7Test` fails first if the two
         * drift apart.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `trashpedia_items` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `recyclability` TEXT NOT NULL,
                        `instructions` TEXT NOT NULL,
                        `note` TEXT,
                        `model_label` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Schema v8: the Trashpedia table's richer detail content (SCRUM-6x).
         *
         * `instructions` is replaced by `steps` (an ordered, newline-joined
         * list rather than one sentence), and two new nullable columns,
         * `impact_fact` and `reduction_tip`, hold the extra detail the full
         * Trashpedia detail screen shows beyond the old popup's one line.
         *
         * `trashpedia_items` holds no user data -- it is lookup content the
         * app ships and `RoomTrashpediaRepository` reseeds lazily the moment
         * it finds the table empty -- so this migration drops and recreates
         * the table rather than trying to backfill the new NOT NULL columns
         * from the old ones. A fresh v8 install and an upgraded v7 database
         * both end up with an empty table and get the same seed data the
         * same way.
         *
         * The DDL must stay character-for-character compatible with the table
         * Room generates for a fresh v8 install, which Room validates against
         * `app/schemas/.../8.json`; `Migration7To8Test` fails first if the two
         * drift apart.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `trashpedia_items`")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `trashpedia_items` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `recyclability` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `steps` TEXT NOT NULL,
                        `impact_fact` TEXT,
                        `reduction_tip` TEXT,
                        `note` TEXT,
                        `model_label` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Schema v9: the Trashpedia detail screen's visual guide -- each
         * item's parts with their resin codes and bins, and the action behind
         * each disposal step, which picks the step's picture.
         *
         * Two nullable TEXT columns, so a plain additive ALTER: nothing to
         * backfill, and `RoomTrashpediaRepository` rewrites every seeded row
         * on first use anyway. `Migration8To9Test` checks the result against
         * `app/schemas/.../9.json`.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `trashpedia_items` ADD COLUMN `parts` TEXT")
                db.execSQL("ALTER TABLE `trashpedia_items` ADD COLUMN `step_actions` TEXT")
            }
        }

        /**
         * Schema v10: every scan and every day gets an owner.
         *
         * Until now `scan_records` and `daily_stats` were the device's, while
         * `user_state` was already one row per user. Signing out therefore
         * swapped the level and the streak but left History and the totals
         * showing the account that had just left, and the next account to sign
         * in had the previous one's days merged into its own cloud copy. With a
         * `user_id` on both tables every read can ask for one user's rows.
         *
         * - `scan_records.user_id` is an additive `NOT NULL DEFAULT ''`. The
         *   `captured_at` index is replaced by `(user_id, captured_at)`, the
         *   shape every History query now has.
         * - `daily_stats` has to be rebuilt, not altered: its primary key grows
         *   from `date` to `(user_id, date)` so two users can each have a row
         *   for the same day, and SQLite cannot change a primary key in place.
         *   The rows are copied across, `organic_count` included.
         *
         * Existing rows get `''` ([ScanRecordEntity.UNCLAIMED]) rather than an
         * id: a migration cannot ask who is signed in. The first identity
         * resolved after the upgrade claims them
         * ([com.ecosort.app.data.LocalDataOwnership]), so nobody's History is
         * empty after the update.
         *
         * As ever the DDL must match what Room generates for a fresh v10
         * install, validated against `app/schemas/.../10.json`;
         * `Migration9To10Test` fails first if the two drift apart.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `scan_records` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT ''")
                db.execSQL("DROP INDEX IF EXISTS `index_scan_records_captured_at`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_scan_records_user_id_captured_at` " +
                        "ON `scan_records` (`user_id`, `captured_at`)"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_stats_v10` (
                        `user_id` TEXT NOT NULL,
                        `date` TEXT NOT NULL,
                        `plastic_count` INTEGER NOT NULL,
                        `paper_count` INTEGER NOT NULL,
                        `metal_count` INTEGER NOT NULL,
                        `glass_count` INTEGER NOT NULL,
                        `organic_count` INTEGER NOT NULL,
                        `total_scans` INTEGER NOT NULL,
                        `correct_count` INTEGER NOT NULL,
                        `incorrect_count` INTEGER NOT NULL,
                        `e_waste_count` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`user_id`, `date`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `daily_stats_v10` (
                        `user_id`, `date`, `plastic_count`, `paper_count`, `metal_count`, `glass_count`,
                        `organic_count`, `total_scans`, `correct_count`, `incorrect_count`, `e_waste_count`
                    )
                    SELECT
                        '', `date`, `plastic_count`, `paper_count`, `metal_count`, `glass_count`,
                        `organic_count`, `total_scans`, `correct_count`, `incorrect_count`, `e_waste_count`
                    FROM `daily_stats`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `daily_stats`")
                db.execSQL("ALTER TABLE `daily_stats_v10` RENAME TO `daily_stats`")
            }
        }

        @Volatile
        private var instance: EcoSortDatabase? = null

        /** Process-wide singleton; callers never open a second handle to ecosort.db. */
        fun getInstance(context: Context): EcoSortDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    EcoSortDatabase::class.java,
                    "ecosort.db",
                )
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                        MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                    )
                    .build()
                    .also { instance = it }
            }
    }
}
