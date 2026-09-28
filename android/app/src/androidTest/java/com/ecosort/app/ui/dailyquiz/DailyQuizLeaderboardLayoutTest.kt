package com.ecosort.app.ui.dailyquiz

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.ecosort.app.model.DailyQuizLeaderboardEntry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Adapted from the retired `LeaderboardLayoutTest` for [DailyQuizLeaderboardList]. */
class DailyQuizLeaderboardLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ranksAreStackedInScoreOrderIncludingTopThree() {
        val scores = listOf(1050, 470, 300, 120)
        compose.setContent {
            MaterialTheme {
                DailyQuizLeaderboardList(
                    entries = scores.mapIndexed { index, score ->
                        DailyQuizLeaderboardEntry("user$index", "Player $index", score, 1, 5, 0L)
                    },
                    currentUserId = "user0",
                )
            }
        }

        val tops = (1..4).map { rank ->
            compose.onNodeWithText("#$rank").assertIsDisplayed().getUnclippedBoundsInRoot().top
        }
        assertTrue("Ranking must read vertically from #1 to #4", tops.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithText("You").assertIsDisplayed()
    }

    @Test fun twoPlayerListKeepsFirstPlaceAboveSecond() {
        compose.setContent {
            MaterialTheme {
                DailyQuizLeaderboardList(
                    entries = listOf(
                        DailyQuizLeaderboardEntry("first", "First player", 1050, 5, 5, 0L),
                        DailyQuizLeaderboardEntry("second", "Second player", 470, 3, 5, 0L),
                    ),
                    currentUserId = null,
                )
            }
        }

        val first = compose.onNodeWithText("#1").assertIsDisplayed().getUnclippedBoundsInRoot().top
        val second = compose.onNodeWithText("#2").assertIsDisplayed().getUnclippedBoundsInRoot().top
        assertTrue("First place must appear above second place", first < second)
    }

    @Test fun currentUserRankRemainsVisibleWhenItsRowIsOffscreen() {
        compose.setContent {
            MaterialTheme {
                DailyQuizLeaderboardList(
                    entries = (1..25).map { rank ->
                        DailyQuizLeaderboardEntry("user$rank", "Player $rank", 2600 - rank * 100, 1, 5, 0L)
                    },
                    currentUserId = "user25",
                )
            }
        }

        compose.onNodeWithText("#25").assertIsDisplayed()
        compose.onNodeWithText("You").assertIsDisplayed()
    }
}
