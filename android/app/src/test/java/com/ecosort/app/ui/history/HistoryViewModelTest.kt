package com.ecosort.app.ui.history

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeScanHistoryRepository
import com.ecosort.app.model.ScanRecord
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // A fixed clock in a zone well off UTC. Every window boundary below is
    // asserted against an instant computed by hand in this zone, so an
    // implementation that quietly used UTC instead of clock.zone -- or the wall
    // clock instead of the injected one -- lands on a different epoch and fails.
    private val zone = ZoneId.of("Asia/Tokyo") // UTC+9, no DST
    private val now = Instant.parse("2026-08-21T10:00:00Z") // 19:00 in Tokyo
    private val clock = Clock.fixed(now, zone)

    private fun sampleRecord(label: String, capturedAt: Instant = now) = ScanRecord(
        label = label,
        confidence = 0.9f,
        capturedAt = capturedAt,
        modelVersion = "test",
    )

    private fun TestScope.collectState(viewModel: HistoryViewModel) {
        // WhileSubscribed needs an active collector before either state updates.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.records.collect()
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.hasAnyHistory.collect()
        }
    }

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
        val viewModel = HistoryViewModel(repository, clock)

        assertNull(viewModel.records.value)

        collectState(viewModel)

        assertEquals(emptyList<ScanRecord>(), viewModel.records.value)
    }

    @Test
    fun `records mirror the repository`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        assertEquals(emptyList<ScanRecord>(), viewModel.records.value)

        repository.record(sampleRecord("plastic"))

        assertEquals(listOf("plastic"), viewModel.records.value?.map { it.label })
    }

    @Test
    fun `delete removes the record`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        repository.record(sampleRecord("glass"))
        val id = viewModel.records.value!!.single().id

        viewModel.delete(id)

        assertTrue(viewModel.records.value!!.isEmpty())
    }

    // --- Room-level time-window filtering (WBS 2.6.2 / FR9) -------------------

    /**
     * The default window is ALL_TIME, which imposes no lower bound: the query
     * is handed `null`, not `0` or some epoch the database then has to reason
     * about. The initial `null` in the log is flatMapLatest's first subscription.
     */
    @Test
    fun `all-time queries with no lower bound`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        assertEquals(listOf<Long?>(null), repository.observedFromEpochMs)
    }

    /**
     * TODAY starts at local midnight in the clock's zone, not at UTC midnight.
     * 2026-08-21T10:00Z is 19:00 on the 21st in Tokyo, so the day began at
     * 2026-08-21T00:00+09:00 == 2026-08-20T15:00Z. A UTC-based implementation
     * would return 2026-08-21T00:00Z instead, and this asserts the difference.
     */
    @Test
    fun `today queries from local midnight in the clock zone`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        viewModel.setFilter(TimeWindowFilter.TODAY)

        val expected = Instant.parse("2026-08-20T15:00:00Z").toEpochMilli()
        assertEquals(expected, repository.observedFromEpochMs.last())
    }

    /** THIS_WEEK is a rolling 7 days back from the clock's instant. */
    @Test
    fun `this-week queries from seven days before now`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        viewModel.setFilter(TimeWindowFilter.THIS_WEEK)

        val expected = Instant.parse("2026-08-14T10:00:00Z").toEpochMilli()
        assertEquals(expected, repository.observedFromEpochMs.last())
    }

    /** Each chip tap re-runs the query with that window's own bound. */
    @Test
    fun `switching filters re-queries with the matching bound`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        viewModel.setFilter(TimeWindowFilter.TODAY)
        viewModel.setFilter(TimeWindowFilter.ALL_TIME)
        viewModel.setFilter(TimeWindowFilter.THIS_WEEK)

        assertEquals(
            listOf(
                null, // ALL_TIME, the initial subscription
                Instant.parse("2026-08-20T15:00:00Z").toEpochMilli(), // TODAY
                null, // back to ALL_TIME
                Instant.parse("2026-08-14T10:00:00Z").toEpochMilli(), // THIS_WEEK
            ),
            repository.observedFromEpochMs,
        )
        assertEquals(TimeWindowFilter.THIS_WEEK, viewModel.selectedFilter.value)
    }

    /**
     * Behavioural check that the window actually narrows the rows: an old scan
     * and a today scan both live in the store, and TODAY surfaces only the
     * recent one -- newest first, as the query orders it.
     */
    @Test
    fun `records reflect the active window`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        repository.record(sampleRecord("old", Instant.parse("2026-08-01T00:00:00Z")))
        repository.record(sampleRecord("recent", now))

        viewModel.setFilter(TimeWindowFilter.TODAY)

        assertEquals(listOf("recent"), viewModel.records.value?.map { it.label })

        viewModel.setFilter(TimeWindowFilter.ALL_TIME)

        assertEquals(listOf("recent", "old"), viewModel.records.value?.map { it.label })
    }

    // --- global-empty vs filtered-empty (WBS 2.6.2 / FR9) ---------------------

    /**
     * [HistoryViewModel.hasAnyHistory] is null until the count lands, mirroring
     * [HistoryViewModel.records] so the screen never decides "globally empty"
     * before Room has answered.
     */
    @Test
    fun `hasAnyHistory is null until the first read lands`() = runTest {
        val viewModel = HistoryViewModel(FakeScanHistoryRepository(), clock)

        assertNull(viewModel.hasAnyHistory.value)
    }

    @Test
    fun `hasAnyHistory is false when nothing was ever scanned`() = runTest {
        val viewModel = HistoryViewModel(FakeScanHistoryRepository(), clock)
        collectState(viewModel)

        assertFalse(viewModel.hasAnyHistory.value!!)
    }

    /**
     * The distinction the two empty states hinge on: the user *has* history, but
     * the selected window matches none of it. hasAnyHistory stays true while
     * records is empty, which is what tells the screen to keep the chips up and
     * show the inline "no scans in this period" card instead of the full-screen
     * empty layout.
     */
    @Test
    fun `hasAnyHistory stays true when only the window is empty`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, clock)
        collectState(viewModel)

        repository.record(sampleRecord("old", Instant.parse("2026-08-01T00:00:00Z")))
        viewModel.setFilter(TimeWindowFilter.TODAY)

        assertTrue(viewModel.hasAnyHistory.value!!)
        assertTrue(viewModel.records.value!!.isEmpty())
    }
}
