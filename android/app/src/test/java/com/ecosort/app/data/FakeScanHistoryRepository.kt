package com.ecosort.app.data

import com.ecosort.app.model.ScanRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** In-memory ScanHistoryRepository for ViewModel unit tests. */
class FakeScanHistoryRepository : ScanHistoryRepository {

    private val store = MutableStateFlow<List<ScanRecord>>(emptyList())
    private var nextId = 1L

    override val records: Flow<List<ScanRecord>> = store

    override val labelCounts: Flow<Map<String, Int>> =
        store.map { records -> records.groupingBy(ScanRecord::label).eachCount() }

    override suspend fun record(scan: ScanRecord): Long {
        val id = nextId++
        store.update { it + scan.copy(id = id) }
        return id
    }

    override suspend fun delete(id: Long) {
        store.update { records -> records.filterNot { it.id == id } }
    }

    override suspend fun deleteAll() {
        store.value = emptyList()
    }
}
