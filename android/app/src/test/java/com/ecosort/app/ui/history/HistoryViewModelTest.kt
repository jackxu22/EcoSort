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
import org.junit.Assert.assertNull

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

    /**
     * Null until the repository answers, and an empty list only once it has.
     *
     * These used to be the same value, and the screen could not tell them
     * apart: it rendered a confident "nothing scanned yet" for the fraction of
     * a second before Room replied, to users who had scanned plenty.
     */
    @Test
    fun `records are null until the first read lands`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository)

        assertNull(viewModel.records.value)

        // WhileSubscribed needs an active collector before the state updates.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.records.collect()
        }

        assertEquals(emptyList<ScanRecord>(), viewModel.records.value)
    }

    @Test
    fun `records mirror the repository`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.records.collect()
        }

        assertEquals(emptyList<ScanRecord>(), viewModel.records.value)

        repository.record(sampleRecord("plastic"))

        assertEquals(listOf("plastic"), viewModel.records.value?.map { it.label })
    }

    @Test
    fun `delete removes the record`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.records.collect()
        }

        repository.record(sampleRecord("glass"))
        val id = viewModel.records.value!!.single().id

        viewModel.delete(id)

        assertTrue(viewModel.records.value!!.isEmpty())
    }
}
