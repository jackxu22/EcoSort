package com.ecosort.app.data.remote

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in read-only smoke test against the configured project and existing
 * session. Adapted from the retired `LeaderboardCloudSmokeTest`.
 */
class DailyQuizCloudSmokeTest {
    @Test
    fun todayQuizAndLeaderboardCanBeRead() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cloudDailyQuiz") == "true")
        Log.i("DailyQuizSmoke", "signedIn=${FirebaseProvider.auth.currentUser != null}")
        val repository = FirestoreDailyQuizRepository(FirebaseProvider.firestore)
        val failures = mutableListOf<String>()
        try {
            val payload = withTimeout(30_000) { repository.fetchTodayQuiz(System.currentTimeMillis()) }
            Log.i("DailyQuizSmoke", "today's quiz has ${payload.questions.size} questions")
        } catch (error: Exception) {
            val failure = "fetchTodayQuiz: ${error.javaClass.simpleName}: ${error.message}"
            failures += failure
            Log.e("DailyQuizSmoke", failure, error)
        }
        try {
            val entries = withTimeout(30_000) { repository.fetchLeaderboard(System.currentTimeMillis()) }
            Log.i("DailyQuizSmoke", "leaderboard loaded ${entries.size} rows")
        } catch (error: Exception) {
            val failure = "fetchLeaderboard: ${error.javaClass.simpleName}: ${error.message}"
            failures += failure
            Log.e("DailyQuizSmoke", failure, error)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
