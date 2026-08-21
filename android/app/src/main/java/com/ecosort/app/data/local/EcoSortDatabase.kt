package com.ecosort.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [ScanRecordEntity::class], version = 1, exportSchema = true)
abstract class EcoSortDatabase : RoomDatabase() {
    abstract fun scanRecordDao(): ScanRecordDao

    companion object {
        fun build(context: Context): EcoSortDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                EcoSortDatabase::class.java,
                "ecosort.db",
            ).build()
    }
}
