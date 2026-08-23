package com.ecosort.app.data

import com.ecosort.app.data.local.ScanRecordDao
import com.ecosort.app.data.local.ScanRecordEntity
import com.ecosort.app.model.ScanRecord
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomScanHistoryRepository(private val dao: ScanRecordDao) : ScanHistoryRepository {

    override val records: Flow<List<ScanRecord>> =
        dao.observeAll().map { entities -> entities.map { it.toModel() } }

    override val labelCounts: Flow<Map<String, Int>> =
        dao.observeLabelCounts().map { rows -> rows.associate { it.label to it.count } }

    override suspend fun record(scan: ScanRecord): Long = dao.insert(scan.toEntity())

    override suspend fun delete(id: Long) = dao.deleteById(id)

    override suspend fun deleteAll() = dao.deleteAll()
}

private fun ScanRecordEntity.toModel() = ScanRecord(
    id = id,
    label = label,
    confidence = confidence,
    capturedAt = Instant.ofEpochMilli(capturedAtEpochMs),
    modelVersion = modelVersion,
    correctness = correctness,
)

private fun ScanRecord.toEntity() = ScanRecordEntity(
    id = id,
    label = label,
    confidence = confidence,
    capturedAtEpochMs = capturedAt.toEpochMilli(),
    modelVersion = modelVersion,
    correctness = correctness,
)
