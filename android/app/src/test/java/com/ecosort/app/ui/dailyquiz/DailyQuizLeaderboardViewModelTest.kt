package com.ecosort.app.ui.dailyquiz

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.data.DailyQuizLoadException
import com.ecosort.app.data.FakeDailyQuizRepository
import com.ecosort.app.data.FakeUserRepository
import com.ecosort.app.model.DailyQuizLeaderboardEntry
import com.ecosort.app.model.DailyQuizPeriod
import java.io.IOException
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

/** Adapted from the retired `LeaderboardViewModelTest`, minus its period switch. */
@OptIn(ExperimentalCoroutinesApi::class)
class DailyQuizLeaderboardViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class MutableClock(start: Instant) : Clock() {
        var now: Instant = start
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val clock = MutableClock(Instant.parse("2026-09-29T10:00:00Z"))
    private val dailyQuizRepository = FakeDailyQuizRepository()
    private val userRepository = FakeUserRepository()

    /**
     * [retryBackoffMillis] is zero so the retry loop's `delay` never suspends:
     * every attempt runs eagerly on the unconfined test dispatcher and a test
     * can assert the terminal state without having to advance a scheduler.
     */
    private fun viewModel() = DailyQuizLeaderboardViewModel(
        dailyQuizRepository = dailyQuizRepository,
        userRepository = userRepository,
        ioDispatcher = UnconfinedTestDispatcher(),
        clock = clock,
        retryBackoffMillis = 0L,
    )

    @Test
    fun loadsTheCurrentUserIdAndTodaysEntriesOnCreation() = runTest {
        dailyQuizRepository.seed(
            DailyQuizLeaderboardEntry("uid-1", "Ada", 100, 5, 5, clock.millis()),
            clock.millis(),
        )

        val state = viewModel().uiState.value

        assertFalse(state.isLoading)
        assertEquals(userRepository.currentUserId, state.currentUserId)
        assertEquals(listOf("Ada"), state.entries.map { it.displayName })
    }

    @Test
    fun aPersistentlyFailedLoadSurfacesAsAnErrorOnlyAfterRetriesAreExhausted() = runTest {
        dailyQuizRepository.persistentLeaderboardError = IOException("offline, no cache")

        val state = viewModel().uiState.value

        assertTrue(state.isError)
        assertFalse(state.isLoading)
        assertEquals(emptyList<DailyQuizLeaderboardEntry>(), state.entries)
        assertEquals(
            DailyQuizLeaderboardViewModel.DEFAULT_MAX_RETRIES + 1,
            dailyQuizRepository.leaderboardFetchAttempts,
        )
    }

    @Test
    fun aSingleTransientFailureIsRetriedAndNeverSurfacesAsAnError() = runTest {
        dailyQuizRepository.nextError = IOException("transient blip")

        val state = viewModel().uiState.value

        assertFalse(state.isError)
        assertFalse(state.isLoading)
        assertEquals(2, dailyQuizRepository.leaderboardFetchAttempts)
    }

    @Test
    fun retryReloadsAndClearsTheErrorOnSuccess() = runTest {
        dailyQuizRepository.persistentLeaderboardError = IOException("offline, no cache")
        val viewModel = viewModel()
        assertTrue(viewModel.uiState.value.isError)

        dailyQuizRepository.persistentLeaderboardError = null
        viewModel.retry()

        val state = viewModel.uiState.value
        assertFalse(state.isError)
        assertFalse(state.isLoading)
    }

    @Test
    fun retryingWhileALoadIsInFlightCancelsTheStaleOne() = runTest {
        dailyQuizRepository.seed(
            DailyQuizLeaderboardEntry("uid-1", "Ada", 100, 5, 5, clock.millis()),
            clock.millis(),
        )
        val gate = CompletableDeferred<Unit>()
        dailyQuizRepository.leaderboardFetchGate = gate
        val viewModel = viewModel()
        assertTrue(viewModel.uiState.value.isLoading)

        dailyQuizRepository.leaderboardFetchGate = null
        dailyQuizRepository.seed(
            DailyQuizLeaderboardEntry("uid-2", "Beatriz", 200, 5, 5, clock.millis()),
            clock.millis(),
        )
        viewModel.retry()
        gate.complete(Unit)

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.isError)
        // The cancelled first load must not overwrite the retry's result.
        assertEquals(setOf("Ada", "Beatriz"), state.entries.map { it.displayName }.toSet())
    }

    @Test
    fun permissionDeniedIsNotRetriedOrReportedAsANetworkError() = runTest {
        dailyQuizRepository.persistentLeaderboardError = DailyQuizLoadException(
            DailyQuizFailure.ACCESS_DENIED, cause = IllegalStateException("rules expired"),
        )

        val state = viewModel().uiState.value

        assertTrue(state.isError)
        assertEquals(DailyQuizFailure.ACCESS_DENIED, state.failure)
        assertEquals(1, dailyQuizRepository.leaderboardFetchAttempts)
    }

    @Test
    fun failedRefreshPreservesTheCachedPodium() = runTest {
        dailyQuizRepository.seed(
            DailyQuizLeaderboardEntry("a", "Ada", 350, 5, 5, clock.millis()),
            clock.millis(),
        )
        val viewModel = viewModel()
        dailyQuizRepository.persistentLeaderboardError = IOException("offline")

        viewModel.retry()

        assertFalse(viewModel.uiState.value.isError)
        assertFalse(viewModel.uiState.value.isLoading)
        assertEquals(listOf("Ada"), viewModel.uiState.value.entries.map { it.displayName })
    }

    @Test
    fun selectingWeeklySumsThisWeeksEntriesSeparatelyFromTheDailyTab() = runTest {
        // Yesterday and today, same week (clock is 2026-09-29T10:00:00Z, a Tuesday).
        dailyQuizRepository.seed(
            DailyQuizLeaderboardEntry("uid-1", "Ada", 40, 2, 5, clock.millis() - 86_400_000L),
            clock.millis() - 86_400_000L,
        )
        dailyQuizRepository.seed(
            DailyQuizLeaderboardEntry("uid-1", "Ada", 70, 4, 5, clock.millis()),
            clock.millis(),
        )
        val viewModel = viewModel()
        assertEquals(DailyQuizPeriod.DAILY, viewModel.uiState.value.period)
        assertEquals(listOf(70), viewModel.uiState.value.entries.map { it.score })

        viewModel.selectPeriod(DailyQuizPeriod.WEEKLY)

        val state = viewModel.uiState.value
        assertEquals(DailyQuizPeriod.WEEKLY, state.period)
        assertEquals(listOf(110), state.entries.map { it.score })
        assertFalse(state.isLoading)
    }

    @Test
    fun selectingTheAlreadySelectedPeriodDoesNothing() = runTest {
        dailyQuizRepository.seed(
            DailyQuizLeaderboardEntry("uid-1", "Ada", 100, 5, 5, clock.millis()),
            clock.millis(),
        )
        val viewModel = viewModel()
        val attemptsBeforeReselecting = dailyQuizRepository.leaderboardFetchAttempts

        viewModel.selectPeriod(DailyQuizPeriod.DAILY)

        assertEquals(attemptsBeforeReselecting, dailyQuizRepository.leaderboardFetchAttempts)
    }

    @Test
    fun revokedPermissionsAreNotHiddenByCachedRows() = runTest {
        val viewModel = viewModel()
        dailyQuizRepository.persistentLeaderboardError = DailyQuizLoadException(
            DailyQuizFailure.ACCESS_DENIED, cause = IllegalStateException("denied"),
        )

        viewModel.retry()

        assertTrue(viewModel.uiState.value.isError)
        assertEquals(DailyQuizFailure.ACCESS_DENIED, viewModel.uiState.value.failure)
    }
}
