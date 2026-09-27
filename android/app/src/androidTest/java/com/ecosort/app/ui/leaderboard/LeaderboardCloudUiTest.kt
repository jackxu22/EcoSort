package com.ecosort.app.ui.leaderboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.ecosort.app.R
import com.ecosort.app.model.LeaderboardPeriod
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in real-device check; uses the app's actual repositories and existing session. */
class LeaderboardCloudUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun allTabsRenderCloudResultsWithoutConnectionAlerts() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cloudLeaderboard") == "true")
        lateinit var model: LeaderboardViewModel
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            MaterialTheme {
                model = viewModel(factory = LeaderboardViewModel.Factory)
                LeaderboardScreen(viewModel = model)
            }
        }
        for ((period, label) in listOf(
            LeaderboardPeriod.DAILY to R.string.leaderboard_period_daily,
            LeaderboardPeriod.WEEKLY to R.string.leaderboard_period_weekly,
            LeaderboardPeriod.ALL_TIME to R.string.leaderboard_period_all_time,
        )) {
            compose.onNodeWithText(context.getString(label)).performClick()
            compose.waitUntil(30_000) {
                model.uiState.value.period == period && !model.uiState.value.isLoading
            }
            compose.runOnIdle { assertFalse("$period: ${model.uiState.value.failure}", model.uiState.value.isError) }
            val expected = if (model.uiState.value.entries.isEmpty()) {
                context.getString(R.string.leaderboard_empty)
            } else {
                context.getString(R.string.leaderboard_rank, 1)
            }
            compose.onNodeWithText(expected).assertIsDisplayed()
        }
    }
}
