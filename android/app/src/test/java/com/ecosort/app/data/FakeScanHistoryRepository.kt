package com.ecosort.app.data

import com.ecosort.app.model.ScanRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory ScanHistoryRepository for ViewModel unit tests.
 *
 * [onRecorded] stands in for the rest of the ledger's transaction. In the app a
 * saved scan also moves the day's counters and the user's profile, atomically;
 * a test that cares about those side effects supplies a hook -- typically
 * `FakeUserRepository.foldScan` -- and one that does not gets a plain history
 * store, which is all most of them want. [onUndone] is the same idea for
 * [undo] -- typically `FakeUserRepository.unfoldScan` -- for the 5-second
 * auto-log undo (WBS 2.4.2).
 */
class FakeScanHistoryRepository(
    private val onRecorded: (ScanRecord) -> Unit = {},
    private val onUndone: (ScanRecord) -> Unit = {},
) : ScanHistoryRepository {

    private val store = MutableStateFlow<List<ScanRecord>>(emptyList())
    private var nextId = 1L

    override val records: Flow<List<ScanRecord>> = store

    override val labelCounts: Flow<Map<String, Int>> =
        store.map { records -> records.groupingBy(ScanRecord::label).eachCount() }

    override suspend fun record(scan: ScanRecord): Long {
        val id = nextId++
        val stored = scan.copy(id = id)
        store.update { it + stored }
        onRecorded(stored)
        return id
    }

    override suspend fun undo(scan: ScanRecord) {
        store.update { records -> records.filterNot { it.id == scan.id } }
        onUndone(scan)
    }

    override suspend fun delete(id: Long) {
        store.update { records -> records.filterNot { it.id == id } }
    }

    override suspend fun deleteAll() {
        store.value = emptyList()
    }
}
