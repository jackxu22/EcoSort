package com.ecosort.app.data.remote

import android.util.Log
import android.util.SparseArray
import com.ecosort.app.data.LeaderboardFailure
import com.ecosort.app.data.LeaderboardLoadException
import com.ecosort.app.model.LeaderboardPeriod
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.MockedStatic
import org.mockito.MockedConstruction
import org.mockito.Mockito.*

class FirestoreLeaderboardRepositoryTest {
    private lateinit var logs: MockedStatic<Log>
    private lateinit var sparseArrays: MockedConstruction<SparseArray<*>>
    private lateinit var collection: CollectionReference
    private lateinit var repository: FirestoreLeaderboardRepository
    private val now = Instant.parse("2026-09-27T10:00:00Z").toEpochMilli()
    private val zone = ZoneId.of("Asia/Shanghai")

    @Before fun setUp() {
        logs = mockStatic(Log::class.java)
        // Firestore's error-code enum initializes an Android SparseArray.
        sparseArrays = mockConstruction(SparseArray::class.java)
        val firestore = mock(FirebaseFirestore::class.java)
        collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("leaderboard")).thenReturn(collection)
        val snapshot = mock(QuerySnapshot::class.java)
        `when`(snapshot.documents).thenReturn(emptyList())
        `when`(collection.get()).thenReturn(Tasks.forResult(snapshot))
        repository = FirestoreLeaderboardRepository(firestore)
    }

    @After fun tearDown() {
        sparseArrays.close()
        logs.close()
    }

    @Test fun dailyUsesUtcBoundsAndRanksByScoreBeforeApplyingLimit() = runTest {
        repository.fetchLeaderboard(LeaderboardPeriod.DAILY, now, zone)
        val order = inOrder(collection)
        order.verify(collection).whereGreaterThanOrEqualTo("achieved_at_ms", Instant.parse("2026-09-27T00:00:00Z").toEpochMilli())
        order.verify(collection).whereLessThan("achieved_at_ms", Instant.parse("2026-09-28T00:00:00Z").toEpochMilli())
        order.verify(collection).orderBy("best_score", Query.Direction.DESCENDING)
        order.verify(collection).orderBy("achieved_at_ms", Query.Direction.DESCENDING)
        order.verify(collection).limit(50)
        order.verify(collection).get()
    }

    @Test fun weeklyStartsAtUtcMondayAndEndsBeforeNextMonday() = runTest {
        repository.fetchLeaderboard(LeaderboardPeriod.WEEKLY, now, zone)
        verify(collection).whereGreaterThanOrEqualTo("achieved_at_ms", Instant.parse("2026-09-21T00:00:00Z").toEpochMilli())
        verify(collection).whereLessThan("achieved_at_ms", Instant.parse("2026-09-28T00:00:00Z").toEpochMilli())
    }

    @Test fun allTimeUsesOnlySingleFieldScoreIndex() = runTest {
        repository.fetchLeaderboard(LeaderboardPeriod.ALL_TIME, now, zone)
        val order = inOrder(collection)
        order.verify(collection).orderBy("best_score", Query.Direction.DESCENDING)
        order.verify(collection).limit(50)
        order.verify(collection).get()
        verifyNoMoreInteractions(collection)
    }

    @Test fun firestoreErrorsAreClassifiedWithoutCallingEverythingNetworkFailure() = runTest {
        val cases = listOf(
            FirebaseFirestoreException.Code.PERMISSION_DENIED to LeaderboardFailure.ACCESS_DENIED,
            FirebaseFirestoreException.Code.UNAUTHENTICATED to LeaderboardFailure.SIGN_IN_REQUIRED,
            FirebaseFirestoreException.Code.FAILED_PRECONDITION to LeaderboardFailure.CONFIGURATION,
            FirebaseFirestoreException.Code.INVALID_ARGUMENT to LeaderboardFailure.CONFIGURATION,
            FirebaseFirestoreException.Code.UNAVAILABLE to LeaderboardFailure.NETWORK,
        )
        for ((code, failure) in cases) {
            val firestoreError = mock(FirebaseFirestoreException::class.java)
            `when`(firestoreError.code).thenReturn(code)
            `when`(firestoreError.message).thenReturn("test")
            `when`(collection.get()).thenReturn(Tasks.forException(firestoreError))
            val error = runCatching { repository.fetchLeaderboard(LeaderboardPeriod.ALL_TIME, now, zone) }.exceptionOrNull()
            assertTrue(error is LeaderboardLoadException)
            error as LeaderboardLoadException
            assertEquals(failure, error.failure)
            assertEquals(failure == LeaderboardFailure.NETWORK, error.retryable)
        }
    }
}
