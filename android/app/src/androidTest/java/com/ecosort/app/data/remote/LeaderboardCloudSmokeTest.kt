package com.ecosort.app.data.remote

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.ecosort.app.model.LeaderboardPeriod
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in read-only smoke test against the configured project and existing session. */
class LeaderboardCloudSmokeTest {
    @Test
    fun allPeriodsCanBeRead() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cloudLeaderboard") == "true")
        Log.i("LeaderboardSmoke", "signedIn=${FirebaseProvider.auth.currentUser != null}")
        val repository = FirestoreLeaderboardRepository(FirebaseProvider.firestore)
        val failures = mutableListOf<String>()
        for (period in LeaderboardPeriod.entries) {
            try {
                val entries = withTimeout(30_000) {
                    repository.fetchLeaderboard(period, System.currentTimeMillis(), ZoneOffset.UTC)
                }
                Log.i("LeaderboardSmoke", "$period loaded ${entries.size} rows")
            } catch (error: Exception) {
                val failure = "$period: ${error.javaClass.simpleName}: ${error.message}"
                failures += failure
                Log.e("LeaderboardSmoke", failure, error)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
