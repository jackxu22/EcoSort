package com.ecosort.app.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.ScanHistoryRepository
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
 * Drives the History tab's time-window filter (WBS 2.6.2 / FR9).
 *
 * The selected window lives here rather than in a `remember` inside the
 * composable for one reason: the filter has to reach the database. Each window
 * maps to a lower-bound epoch ([fromEpochMsFor]) that [ScanHistoryRepository]
 * hands to a SQL `WHERE captured_at >= ?` query, so switching Today / This Week
 * / All-time re-runs the query instead of loading every row and filtering the
 * list in memory -- the approach that stalled once a user had a few thousand
 * scans. [clock] is injected so those boundaries are testable against a fixed
 * instant instead of the wall clock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModel(
    private val repository: ScanHistoryRepository,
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

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                HistoryViewModel(app.container.scanHistoryRepository)
            }
        }
    }
}
