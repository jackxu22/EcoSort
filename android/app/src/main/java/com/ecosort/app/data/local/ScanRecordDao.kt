package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class LabelCount(val label: String, val count: Int)

@Dao
interface ScanRecordDao {
    @Insert
    suspend fun insert(record: ScanRecordEntity): Long

    @Query("SELECT * FROM scan_records ORDER BY captured_at DESC")
    fun observeAll(): Flow<List<ScanRecordEntity>>

    @Query("SELECT label, COUNT(*) AS count FROM scan_records GROUP BY label")
    fun observeLabelCounts(): Flow<List<LabelCount>>

    @Query("DELETE FROM scan_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM scan_records")
    suspend fun deleteAll()
}
