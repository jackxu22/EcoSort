package com.ecosort.app.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.data.StatsRepository
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanRecord
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Drives the History tab's time-window filter (WBS 2.6.2 / FR9) and its
 * aggregate stats (WBS 2.6.3 / FR9).
 *
 * The selected window lives here rather than in a `remember` inside the
 * composable for one reason: the filter has to reach the database. Each window
 * drives two independent reads that both re-run when it changes --
 *
 * - the scan *list*, through [ScanHistoryRepository.observeRecords] with a
 *   lower-bound epoch ([fromEpochMsFor]) pushed into a SQL `WHERE captured_at >= ?`;
 * - the summary and per-category *breakdown*, through [StatsRepository.observeRange]
 *   with an ISO date range ([statsRangeFor]) over the pre-aggregated `daily_stats`
 *   table.
 *
 * Neither ever loads every row and filters or groups it in memory -- the
 * approach that stalled once a user had a few thousand scans, and the one
 * [StatsRepository]'s contract explicitly forbids. [clock] is injected so both
 * boundaries are testable against a fixed instant instead of the wall clock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModel(
    private val repository: ScanHistoryRepository,
    private val statsRepository: StatsRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow(TimeWindowFilter.ALL_TIME)

    /** The active time-window filter; the chips both read and set this. */
    val selectedFilter: StateFlow<TimeWindowFilter> = _selectedFilter.asStateFlow()

    /**
     * Scans matching the active window, newest first, or `null` while the first
     * read is still in flight.
     *
     * Nullable rather than starting at `emptyList()`. The empty list is a real
     * answer -- "no scans in this window" -- and using it as the placeholder
     * made the screen state that as fact for the fraction of a second before
     * Room replied. A user who opened History and glanced away was told,
     * confidently and wrongly, that their history was empty.
     *
     * Null means "no answer yet" and nothing else; every caller has to decide
     * what to show for it, which is the point.
     *
     * `flatMapLatest` on the filter is what makes a chip tap cancel the
     * in-flight query for the previous window and start the new one, so a fast
     * Today -> All-time -> Today flicker never lets a stale window's rows win.
     */
    val records: StateFlow<List<ScanRecord>?> = _selectedFilter
        .flatMapLatest { filter -> repository.observeRecords(fromEpochMsFor(filter)) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    /**
     * Whether the user has *any* scan at all, across every window, or `null`
     * while the first read is still in flight.
     *
     * Kept separate from [records] on purpose: [records] being empty is
     * ambiguous -- it is both "nothing ever scanned" and "nothing in this
     * window". The screen uses this flag to pick between the full-screen
     * [HistoryEmpty] layout and the filtered-empty state that keeps the chips
     * on screen so the user can switch back to All-time.
     */
    val hasAnyHistory: StateFlow<Boolean?> = repository.totalRecordCount
        .map { it > 0 }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    /**
     * The summary + per-category breakdown for the active window, folded from
     * `daily_stats` aggregates (WBS 2.6.3 / FR9), or `null` while the first read
     * is still in flight.
     *
     * Nullable for the same reason [records] is: an all-zero [CategoryBreakdownUiState]
     * is the real answer "nothing sorted in this window", and using it as the
     * placeholder would flash a confident, wrong empty breakdown for the
     * fraction of a second before Room replied. `flatMapLatest` on the filter
     * re-queries the day range on every chip tap and cancels the previous
     * window's read, so a fast flicker never lets a stale aggregate win.
     */
    val statsUiState: StateFlow<CategoryBreakdownUiState?> = _selectedFilter
        .flatMapLatest { filter ->
            val (start, end) = statsRangeFor(filter)
            statsRepository.observeRange(start, end)
        }
        .map { days -> CategoryBreakdownUiState.from(days) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    fun setFilter(filter: TimeWindowFilter) {
        _selectedFilter.value = filter
    }

    fun delete(id: Long) {
        viewModelScope.launch { repository.delete(id) }
    }

    /**
     * The inclusive lower bound, in epoch millis, for [filter] -- `null` for
     * ALL_TIME, which imposes no bound.
     *
     * TODAY is midnight at the start of the current day in the clock's zone, so
     * the window matches what a user means by "today" wherever they are rather
     * than a rolling 24 hours. `LocalDate.now(clock)` -- not `now(clock.zone)` --
     * is deliberate: the zone-only overload reads the *system* wall clock and
     * would ignore the injected [clock]'s instant entirely, which is exactly
     * what makes the boundary untestable against a fixed clock. THIS_WEEK is a
     * rolling 7 days: a calendar week that reset at midnight Monday would make
     * a scan vanish from the filter with no scan having happened, which reads
     * as a bug.
     */
    private fun fromEpochMsFor(filter: TimeWindowFilter): Long? = when (filter) {
        TimeWindowFilter.TODAY ->
            LocalDate.now(clock).atStartOfDay(clock.zone).toInstant().toEpochMilli()
        TimeWindowFilter.THIS_WEEK ->
            clock.instant().minus(7, ChronoUnit.DAYS).toEpochMilli()
        TimeWindowFilter.ALL_TIME -> null
    }

    /**
     * The inclusive ISO date range over `daily_stats` for [filter]
     * (WBS 2.6.3 / FR9), resolved against the injected [clock] so it is
     * deterministic under test.
     *
     * TODAY is the single current day. THIS_WEEK is the last seven calendar days
     * including today -- `daily_stats` is bucketed by whole local day, so the
     * stats window is day-granular where the scan list's rolling-168-hour bound
     * is instant-granular; the two agree on every whole day and can only differ
     * at the trailing edge, which is inherent to reading a per-day aggregate.
     * ALL_TIME starts at the epoch, the earliest a `captured_at` bucket could
     * ever be, so it is every day on record.
     */
    private fun statsRangeFor(filter: TimeWindowFilter): Pair<String, String> {
        val today = DailyStats.todayKey(clock.zone, clock)
        return when (filter) {
            TimeWindowFilter.TODAY -> today to today
            TimeWindowFilter.THIS_WEEK -> DailyStats.keyDaysBefore(today, 6) to today
            TimeWindowFilter.ALL_TIME -> EPOCH_DATE_KEY to today
        }
    }

    companion object {
        /** Lower bound for the ALL_TIME stats range; no `daily_stats` key sorts before it. */
        private const val EPOCH_DATE_KEY = "1970-01-01"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                HistoryViewModel(
                    repository = app.container.scanHistoryRepository,
                    statsRepository = app.container.statsRepository,
                )
            }
        }
    }
}
