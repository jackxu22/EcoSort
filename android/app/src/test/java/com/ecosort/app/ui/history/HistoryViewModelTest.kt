package com.ecosort.app.ui.history

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeScanHistoryRepository
import com.ecosort.app.data.FakeStatsRepository
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.WasteCategory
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
        // WhileSubscribed needs an active collector before any state updates.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.records.collect()
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.hasAnyHistory.collect()
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.statsUiState.collect()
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
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)

        assertNull(viewModel.records.value)

        collectState(viewModel)

        assertEquals(emptyList<ScanRecord>(), viewModel.records.value)
    }

    @Test
    fun `records mirror the repository`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
        collectState(viewModel)

        assertEquals(emptyList<ScanRecord>(), viewModel.records.value)

        repository.record(sampleRecord("plastic"))

        assertEquals(listOf("plastic"), viewModel.records.value?.map { it.label })
    }

    @Test
    fun `delete removes the record`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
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
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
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
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
        collectState(viewModel)

        viewModel.setFilter(TimeWindowFilter.TODAY)

        val expected = Instant.parse("2026-08-20T15:00:00Z").toEpochMilli()
        assertEquals(expected, repository.observedFromEpochMs.last())
    }

    /** THIS_WEEK is a rolling 7 days back from the clock's instant. */
    @Test
    fun `this-week queries from seven days before now`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
        collectState(viewModel)

        viewModel.setFilter(TimeWindowFilter.THIS_WEEK)

        val expected = Instant.parse("2026-08-14T10:00:00Z").toEpochMilli()
        assertEquals(expected, repository.observedFromEpochMs.last())
    }

    /** Each chip tap re-runs the query with that window's own bound. */
    @Test
    fun `switching filters re-queries with the matching bound`() = runTest {
        val repository = FakeScanHistoryRepository()
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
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
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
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
        val viewModel = HistoryViewModel(FakeScanHistoryRepository(), FakeStatsRepository(), clock)

        assertNull(viewModel.hasAnyHistory.value)
    }

    @Test
    fun `hasAnyHistory is false when nothing was ever scanned`() = runTest {
        val viewModel = HistoryViewModel(FakeScanHistoryRepository(), FakeStatsRepository(), clock)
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
        val viewModel = HistoryViewModel(repository, FakeStatsRepository(), clock)
        collectState(viewModel)

        repository.record(sampleRecord("old", Instant.parse("2026-08-01T00:00:00Z")))
        viewModel.setFilter(TimeWindowFilter.TODAY)

        assertTrue(viewModel.hasAnyHistory.value!!)
        assertTrue(viewModel.records.value!!.isEmpty())
    }

    // --- aggregate stats from daily_stats (WBS 2.6.3 / FR9) -------------------

    /**
     * The breakdown is read from `daily_stats` over an ISO date range computed
     * in the ViewModel and pushed into `StatsRepository.observeRange` -- never
     * grouped from the loaded scan list, which is what [com.ecosort.app.data.StatsRepository]
     * exists to prevent. Each window maps to its own range and a chip tap
     * re-queries, mirroring the scan list's epoch bound. With the fixed Tokyo
     * clock, today is 2026-08-21, so THIS_WEEK starts six calendar days back.
     */
    @Test
    fun `stats observe the date range for each window`() = runTest {
        val stats = FakeStatsRepository()
        val viewModel = HistoryViewModel(FakeScanHistoryRepository(), stats, clock)
        collectState(viewModel)

        viewModel.setFilter(TimeWindowFilter.TODAY)
        viewModel.setFilter(TimeWindowFilter.THIS_WEEK)

        assertEquals(
            listOf(
                "1970-01-01" to "2026-08-21", // ALL_TIME, the initial subscription
                "2026-08-21" to "2026-08-21", // TODAY
                "2026-08-15" to "2026-08-21", // THIS_WEEK, the last 7 calendar days
            ),
            stats.observedRanges,
        )
    }

    /**
     * A window with no `daily_stats` rows folds to the empty state rather than
     * five zeroed bars or a NaN share: [CategoryBreakdownUiState.from]
     * short-circuits on a zero total, so accuracy is null and there are no
     * slices whose share could divide by zero. The screen keys its placeholder
     * off [CategoryBreakdownUiState.isEmpty].
     */
    @Test
    fun `stats are empty when no aggregates exist for the window`() = runTest {
        val viewModel = HistoryViewModel(FakeScanHistoryRepository(), FakeStatsRepository(), clock)
        collectState(viewModel)

        val state = viewModel.statsUiState.value!!

        assertTrue(state.isEmpty)
        assertEquals(0, state.totalScanned)
        assertNull(state.accuracy)
        assertTrue(state.slices.isEmpty())
    }

    /**
     * Counts and accuracy are summed across every day in the window, and all
     * five detectable categories appear even when a material has no scans -- the
     * breakdown must not silently drop ORGANIC just because it is zero, or the
     * palette would drift from the viewfinder overlay's.
     */
    @Test
    fun `stats sum counts and accuracy across days`() = runTest {
        val stats = FakeStatsRepository(
            listOf(
                DailyStats(
                    date = "2026-08-20",
                    plasticCount = 3,
                    paperCount = 1,
                    totalScans = 4,
                    correctCount = 1,
                    incorrectCount = 1,
                ),
                DailyStats(
                    date = "2026-08-21",
                    plasticCount = 1,
                    metalCount = 2,
                    glassCount = 1,
                    totalScans = 4,
                    correctCount = 3,
                    incorrectCount = 1,
                ),
            ),
        )
        val viewModel = HistoryViewModel(FakeScanHistoryRepository(), stats, clock)
        collectState(viewModel)

        val state = viewModel.statsUiState.value!!
        assertFalse(state.isEmpty)
        assertEquals(8, state.totalScanned)

        val byCategory = state.slices.associate { it.category to it }
        assertEquals(WasteCategory.detectable.toSet(), byCategory.keys)
        assertEquals(4, byCategory.getValue(WasteCategory.PLASTIC).count) // 3 + 1
        assertEquals(1, byCategory.getValue(WasteCategory.PAPER).count)
        assertEquals(2, byCategory.getValue(WasteCategory.METAL).count)
        assertEquals(1, byCategory.getValue(WasteCategory.GLASS).count)
        assertEquals(0, byCategory.getValue(WasteCategory.ORGANIC).count)

        // Plastic is 4 of the 8 scans.
        assertEquals(0.5f, byCategory.getValue(WasteCategory.PLASTIC).share, 1e-4f)
        // (1 + 3) correct of (1 + 1 + 3 + 1) answered quizzes.
        assertEquals(4f / 6f, state.accuracy!!, 1e-4f)
    }
}
