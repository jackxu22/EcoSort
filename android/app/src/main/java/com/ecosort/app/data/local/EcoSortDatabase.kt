package com.ecosort.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [ScanRecordEntity::class], version = 2, exportSchema = true)
abstract class EcoSortDatabase : RoomDatabase() {
    abstract fun scanRecordDao(): ScanRecordDao

    companion object {
        /** Adds the nullable `correctness` column introduced in schema v2. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE scan_records ADD COLUMN correctness INTEGER")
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
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
    }
}
