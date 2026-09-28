package com.ecosort.app.ui.dailyquiz

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.ecosort.app.R
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Opt-in real-device check; uses the app's actual repositories and existing
 * session. Adapted from the retired `LeaderboardCloudUiTest`, minus the
 * period tabs the Daily Quiz leaderboard has no equivalent of.
 */
class DailyQuizCloudUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun leaderboardRendersCloudResultsWithoutConnectionAlerts() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cloudDailyQuiz") == "true")
        lateinit var model: DailyQuizLeaderboardViewModel
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            MaterialTheme {
                model = viewModel(factory = DailyQuizLeaderboardViewModel.Factory)
                DailyQuizLeaderboardScreen(viewModel = model)
            }
        }
        compose.waitUntil(30_000) { !model.uiState.value.isLoading }
        compose.runOnIdle {
            assertFalse("${model.uiState.value.failure}", model.uiState.value.isError)
        }
        val expected = if (model.uiState.value.entries.isEmpty()) {
            context.getString(R.string.dailyquiz_leaderboard_empty)
        } else {
            context.getString(R.string.dailyquiz_leaderboard_rank, 1)
        }
        compose.onNodeWithText(expected).assertIsDisplayed()
    }
}
