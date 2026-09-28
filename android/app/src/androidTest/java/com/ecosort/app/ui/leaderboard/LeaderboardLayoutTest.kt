package com.ecosort.app.ui.leaderboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.ecosort.app.model.LeaderboardEntry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LeaderboardLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ranksAreStackedInScoreOrderIncludingTopThree() {
        val scores = listOf(1050, 470, 300, 120)
        compose.setContent {
            MaterialTheme {
                LeaderboardList(
                    entries = scores.mapIndexed { index, score ->
                        LeaderboardEntry("user$index", "Player $index", score, 0L)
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
                LeaderboardList(
                    entries = listOf(
                        LeaderboardEntry("first", "First player", 1050, 0L),
                        LeaderboardEntry("second", "Second player", 470, 0L),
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
                LeaderboardList(
                    entries = (1..25).map { rank ->
                        LeaderboardEntry("user$rank", "Player $rank", 2600 - rank * 100, 0L)
                    },
                    currentUserId = "user25",
                )
            }
        }

        compose.onNodeWithText("#25").assertIsDisplayed()
        compose.onNodeWithText("You").assertIsDisplayed()
    }
}
