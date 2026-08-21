package com.ecosort.app.ui.history

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeScanHistoryRepository
import com.ecosort.app.model.ScanRecord
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun sampleRecord(label: String) = ScanRecord(
        label = label,
        confidence = 0.9f,
        capturedAt = Instant.parse("2026-08-21T10:00:00Z"),
        modelVersion = "test",
    )

    @Test
    fun `records mirror the repository`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository)
        // WhileSubscribed needs an active collector before the state updates.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.records.collect()
        }

        assertEquals(emptyList<ScanRecord>(), viewModel.records.value)

        repository.record(sampleRecord("plastic"))

        assertEquals(listOf("plastic"), viewModel.records.value.map { it.label })
    }

    @Test
    fun `delete removes the record`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.records.collect()
        }

        repository.record(sampleRecord("glass"))
        val id = viewModel.records.value.single().id

        viewModel.delete(id)

        assertTrue(viewModel.records.value.isEmpty())
    }
}
