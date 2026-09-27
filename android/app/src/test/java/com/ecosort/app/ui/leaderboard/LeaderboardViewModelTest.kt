package com.ecosort.app.ui.leaderboard

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeLeaderboardRepository
import com.ecosort.app.data.FakeUserRepository
import com.ecosort.app.data.LeaderboardFailure
import com.ecosort.app.data.LeaderboardLoadException
import java.io.IOException
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LeaderboardViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class MutableClock(start: Instant) : Clock() {
        var now: Instant = start
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val clock = MutableClock(Instant.parse("2026-09-22T10:00:00Z"))
    private val leaderboardRepository = FakeLeaderboardRepository()
    private val userRepository = FakeUserRepository()

    /**
     * [retryBackoffMillis] is zero so the retry loop's `delay` never suspends:
     * every attempt runs eagerly on the unconfined test dispatcher and a test can
     * assert the terminal state without having to advance a scheduler.
     */
    private fun viewModel() = LeaderboardViewModel(
        leaderboardRepository = leaderboardRepository,
        userRepository = userRepository,
        ioDispatcher = UnconfinedTestDispatcher(),
        clock = clock,
        retryBackoffMillis = 0L,
    )

    @Test
    fun startsOnDailyAndLoadsTheCurrentUserId() = runTest {
        val viewModel = viewModel()

        val state = viewModel.uiState.value
        assertEquals(LeaderboardPeriod.DAILY, state.period)
        assertFalse(state.isLoading)
        assertEquals(userRepository.currentUserId, state.currentUserId)
    }

    @Test
    fun loadsWhicheverEntriesTheRepositoryHasForTheSelectedPeriod() = runTest {
        leaderboardRepository.seed(
            entry = LeaderboardEntry("uid-1", "Ada", 100, clock.millis()),
            nowEpochMs = clock.millis(),
            zone = clock.zone,
        )

        val viewModel = viewModel()

        assertEquals(listOf("Ada"), viewModel.uiState.value.entries.map { it.displayName })
    }

    @Test
    fun selectPeriod_switchesAndReloads() = runTest {
        leaderboardRepository.seed(
            entry = LeaderboardEntry("uid-1", "Ada", 100, clock.millis()),
            nowEpochMs = clock.millis(),
            zone = clock.zone,
        )
        val viewModel = viewModel()

        viewModel.selectPeriod(LeaderboardPeriod.ALL_TIME)

        val state = viewModel.uiState.value
        assertEquals(LeaderboardPeriod.ALL_TIME, state.period)
        assertEquals(listOf("Ada"), state.entries.map { it.displayName })
    }

    @Test
    fun selectingTheAlreadySelectedPeriod_isNoOp() = runTest {
        val viewModel = viewModel()
        leaderboardRepository.nextError = IllegalStateException("should not be called")

        // DAILY is already selected; re-selecting it must not trigger a reload
        // (which would hit the queued error and flip isError to true).
        viewModel.selectPeriod(LeaderboardPeriod.DAILY)

        assertFalse(viewModel.uiState.value.isError)
    }

    @Test
    fun aPersistentlyFailedLoad_surfacesAsAnErrorOnlyAfterRetriesAreExhausted() = runTest {
        leaderboardRepository.persistentError = IOException("offline, no cache")

        val viewModel = viewModel()

        val state = viewModel.uiState.value
        assertTrue(state.isError)
        assertFalse(state.isLoading)
        assertEquals(emptyList<LeaderboardEntry>(), state.entries)
        // The initial attempt plus DEFAULT_MAX_RETRIES retries, no more and no less.
        assertEquals(
            LeaderboardViewModel.DEFAULT_MAX_RETRIES + 1,
            leaderboardRepository.fetchAttempts,
        )
    }

    @Test
    fun aSingleTransientFailure_isRetriedAndNeverSurfacesAsAnError() = runTest {
        // nextError is one-shot: the first attempt fails, the retry succeeds, so a
        // momentary blip must not cost the user the screen.
        leaderboardRepository.nextError = IOException("transient blip")

        val viewModel = viewModel()

        val state = viewModel.uiState.value
        assertFalse(state.isError)
        assertFalse(state.isLoading)
        assertEquals(2, leaderboardRepository.fetchAttempts)
    }

    @Test
    fun retry_reloadsAndClearsTheErrorOnSuccess() = runTest {
        leaderboardRepository.persistentError = IOException("offline, no cache")
        val viewModel = viewModel()
        assertTrue(viewModel.uiState.value.isError)

        leaderboardRepository.persistentError = null
        viewModel.retry()

        val state = viewModel.uiState.value
        assertFalse(state.isError)
        assertFalse(state.isLoading)
    }

    @Test
    fun switchingPeriods_cancelsTheInFlightLoadSoTheStaleResultCannotWin() = runTest {
        // Seeded two days before the clock's "now" (Tue 2026-09-22): outside the
        // Daily window but inside All-time, so the two loads return different rows
        // and whichever one wins the race is observable.
        val twoDaysAgo = clock.millis() - 2 * 24 * 60 * 60 * 1000L
        leaderboardRepository.seed(
            entry = LeaderboardEntry("uid-1", "Ada", 100, twoDaysAgo),
            nowEpochMs = twoDaysAgo,
            zone = clock.zone,
        )
        val gate = CompletableDeferred<Unit>()
        leaderboardRepository.fetchGate = gate

        val viewModel = viewModel()
        // The initial DAILY load is now parked on the gate, still in flight.
        assertTrue(viewModel.uiState.value.isLoading)

        // Switching tabs must cancel that stale DAILY load and start ALL_TIME.
        viewModel.selectPeriod(LeaderboardPeriod.ALL_TIME)
        gate.complete(Unit)

        val state = viewModel.uiState.value
        assertEquals(LeaderboardPeriod.ALL_TIME, state.period)
        assertFalse(state.isLoading)
        assertFalse(state.isError)
        // The cancelled DAILY load (which would have returned empty) must not have
        // overwritten the ALL_TIME result.
        assertEquals(listOf("Ada"), state.entries.map { it.displayName })
    }

    @Test
    fun permissionDeniedIsNotRetriedOrReportedAsANetworkError() = runTest {
        leaderboardRepository.persistentError = LeaderboardLoadException(
            LeaderboardFailure.ACCESS_DENIED, cause = IllegalStateException("rules expired"),
        )
        val state = viewModel().uiState.value
        assertTrue(state.isError)
        assertEquals(LeaderboardFailure.ACCESS_DENIED, state.failure)
        assertEquals(1, leaderboardRepository.fetchAttempts)
    }

    @Test
    fun failedRefreshPreservesTheSamePeriodsCachedPodium() = runTest {
        leaderboardRepository.seed(LeaderboardEntry("a", "Ada", 350, clock.millis()), clock.millis(), clock.zone)
        val vm = viewModel()
        leaderboardRepository.persistentError = IOException("offline")
        vm.retry()
        assertFalse(vm.uiState.value.isError)
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(listOf("Ada"), vm.uiState.value.entries.map { it.displayName })
    }

    @Test
    fun failedDifferentPeriodDoesNotReuseThePreviousPeriodsRows() = runTest {
        leaderboardRepository.seed(LeaderboardEntry("a", "Ada", 350, clock.millis()), clock.millis(), clock.zone)
        val vm = viewModel()
        leaderboardRepository.persistentError = IOException("offline")
        vm.selectPeriod(LeaderboardPeriod.ALL_TIME)
        assertTrue(vm.uiState.value.isError)
        assertTrue(vm.uiState.value.entries.isEmpty())
    }

    @Test
    fun yesterdayCacheIsNotUsedAfterUtcMidnight() = runTest {
        leaderboardRepository.seed(LeaderboardEntry("a", "Ada", 350, clock.millis()), clock.millis(), clock.zone)
        val vm = viewModel()
        clock.now = Instant.parse("2026-09-23T00:00:00Z")
        leaderboardRepository.persistentError = IOException("offline")
        vm.retry()
        assertTrue(vm.uiState.value.isError)
        assertTrue(vm.uiState.value.entries.isEmpty())
    }

    @Test
    fun revokedPermissionsAreNotHiddenByCachedRows() = runTest {
        val vm = viewModel()
        leaderboardRepository.persistentError = LeaderboardLoadException(
            LeaderboardFailure.ACCESS_DENIED, cause = IllegalStateException("denied"),
        )
        vm.retry()
        assertTrue(vm.uiState.value.isError)
        assertEquals(LeaderboardFailure.ACCESS_DENIED, vm.uiState.value.failure)
    }
}
