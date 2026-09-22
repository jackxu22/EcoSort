package com.ecosort.app.ui.leaderboard

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeLeaderboardRepository
import com.ecosort.app.data.FakeUserRepository
import com.ecosort.app.model.LeaderboardEntry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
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

    private fun viewModel() = LeaderboardViewModel(
        leaderboardRepository = leaderboardRepository,
        userRepository = userRepository,
        ioDispatcher = UnconfinedTestDispatcher(),
        clock = clock,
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
    fun aFailedLoad_surfacesAsAnErrorRatherThanACrash() = runTest {
        leaderboardRepository.nextError = IllegalStateException("offline, no cache")

        val viewModel = viewModel()

        val state = viewModel.uiState.value
        assertTrue(state.isError)
        assertFalse(state.isLoading)
        assertEquals(emptyList<LeaderboardEntry>(), state.entries)
    }

    @Test
    fun retry_reloadsAndClearsTheErrorOnSuccess() = runTest {
        leaderboardRepository.nextError = IllegalStateException("offline, no cache")
        val viewModel = viewModel()
        assertTrue(viewModel.uiState.value.isError)

        viewModel.retry()

        val state = viewModel.uiState.value
        assertFalse(state.isError)
        assertFalse(state.isLoading)
    }
}
