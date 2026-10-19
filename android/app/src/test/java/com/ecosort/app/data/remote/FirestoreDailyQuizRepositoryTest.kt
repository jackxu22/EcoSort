package com.ecosort.app.data.remote

import android.util.Log
import android.util.SparseArray
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.data.DailyQuizLoadException
import com.ecosort.app.model.WasteCategory
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.ecosort.app.model.DailyQuizPeriod
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.MockedConstruction
import org.mockito.MockedStatic
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.`when`
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.verify

class FirestoreDailyQuizRepositoryTest {
    private lateinit var logs: MockedStatic<Log>
    private lateinit var sparseArrays: MockedConstruction<SparseArray<*>>
    private lateinit var firestore: FirebaseFirestore
    private lateinit var repository: FirestoreDailyQuizRepository
    private val now = Instant.parse("2026-09-29T10:00:00Z").toEpochMilli()

    @Before fun setUp() {
        logs = mockStatic(Log::class.java)
        // Firestore's error-code enum initializes an Android SparseArray.
        sparseArrays = mockConstruction(SparseArray::class.java)
        firestore = mock(FirebaseFirestore::class.java)
        repository = FirestoreDailyQuizRepository(firestore)
    }

    @After fun tearDown() {
        sparseArrays.close()
        logs.close()
    }

    @Test fun fetchTodayQuizParsesEveryQuestionFieldFromTodaysDocument() = runTest {
        val document = mock(DocumentReference::class.java)
        `when`(firestore.document("daily_quiz/2026-09-29")).thenReturn(document)
        val snapshot = mock(DocumentSnapshot::class.java)
        `when`(snapshot.exists()).thenReturn(true)
        `when`(snapshot.get("questions")).thenReturn(
            listOf(
                mapOf(
                    "id" to "q1",
                    "image_url" to "https://example.com/q1.jpg",
                    "category" to "plastic",
                    "bounding_box" to mapOf("left" to 0.1, "top" to 0.2, "right" to 0.8, "bottom" to 0.9),
                ),
            ),
        )
        `when`(document.get()).thenReturn(Tasks.forResult(snapshot))

        val payload = repository.fetchTodayQuiz(now)

        assertEquals("2026-09-29", payload.dateKey)
        assertEquals(1, payload.questions.size)
        val question = payload.questions.single()
        assertEquals("q1", question.id)
        assertEquals("https://example.com/q1.jpg", question.imageUrl)
        assertEquals(WasteCategory.PLASTIC, question.category)
        assertEquals(0.1f, question.boundingBox.left)
        assertEquals(0.2f, question.boundingBox.top)
        assertEquals(0.8f, question.boundingBox.right)
        assertEquals(0.9f, question.boundingBox.bottom)
    }

    @Test fun fetchTodayQuizFailsWithNotAvailableWhenNothingIsPublishedYet() = runTest {
        val document = mock(DocumentReference::class.java)
        `when`(firestore.document("daily_quiz/2026-09-29")).thenReturn(document)
        val snapshot = mock(DocumentSnapshot::class.java)
        `when`(snapshot.exists()).thenReturn(false)
        `when`(document.get()).thenReturn(Tasks.forResult(snapshot))

        val error = runCatching { repository.fetchTodayQuiz(now) }.exceptionOrNull()

        assertTrue(error is DailyQuizLoadException)
        assertEquals(DailyQuizFailure.NOT_AVAILABLE, (error as DailyQuizLoadException).failure)
        assertTrue(!error.retryable)
    }

    @Test fun submitScoreWritesOneDocumentKeyedByDateAndUser() = runTest {
        val document = mock(DocumentReference::class.java)
        `when`(firestore.document("daily_quiz_leaderboard/2026-09-29_uid-1")).thenReturn(document)
        val noRowYet = mock(DocumentSnapshot::class.java)
        `when`(noRowYet.exists()).thenReturn(false)
        `when`(document.get()).thenReturn(Tasks.forResult(noRowYet))
        `when`(document.set(anyMap<String, Any>())).thenReturn(Tasks.forResult(null))

        repository.submitScore(
            userId = "uid-1",
            displayName = "Ada",
            score = 80,
            correctCount = 4,
            totalQuestions = 5,
            nowEpochMs = now,
        )

        verify(document).set(
            mapOf(
                "user_id" to "uid-1",
                "display_name" to "Ada",
                "score" to 80,
                "correct_count" to 4,
                "total_questions" to 5,
                "achieved_at_ms" to now,
                "date_key" to "2026-09-29",
            ),
        )
    }

    @Test fun submitScoreKeepsTheDaysBestWhenALaterRunScoresLowerOrEqual() = runTest {
        val document = mock(DocumentReference::class.java)
        `when`(firestore.document("daily_quiz_leaderboard/2026-09-29_uid-1")).thenReturn(document)
        val existing = mock(DocumentSnapshot::class.java)
        `when`(existing.exists()).thenReturn(true)
        `when`(existing.get("score")).thenReturn(80)
        `when`(document.get()).thenReturn(Tasks.forResult(existing))

        repository.submitScore("uid-1", "Ada", 40, 2, 5, now)
        repository.submitScore("uid-1", "Ada", 80, 4, 5, now)

        verify(document, never()).set(anyMap<String, Any>())
    }

    @Test fun submitScoreRaisesTheDaysRowWhenALaterRunScoresHigher() = runTest {
        val document = mock(DocumentReference::class.java)
        `when`(firestore.document("daily_quiz_leaderboard/2026-09-29_uid-1")).thenReturn(document)
        val existing = mock(DocumentSnapshot::class.java)
        `when`(existing.exists()).thenReturn(true)
        `when`(existing.get("score")).thenReturn(40)
        `when`(document.get()).thenReturn(Tasks.forResult(existing))
        `when`(document.set(anyMap<String, Any>())).thenReturn(Tasks.forResult(null))

        repository.submitScore("uid-1", "Ada", 80, 4, 5, now)

        verify(document).set(
            mapOf(
                "user_id" to "uid-1",
                "display_name" to "Ada",
                "score" to 80,
                "correct_count" to 4,
                "total_questions" to 5,
                "achieved_at_ms" to now,
                "date_key" to "2026-09-29",
            ),
        )
    }

    @Test fun fetchLeaderboardFiltersTodayAndRanksByScoreBeforeApplyingLimit() = runTest {
        val collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("daily_quiz_leaderboard")).thenReturn(collection)
        val snapshot = mock(QuerySnapshot::class.java)
        `when`(snapshot.documents).thenReturn(emptyList())
        `when`(collection.get()).thenReturn(Tasks.forResult(snapshot))

        repository.fetchLeaderboard(now)

        val order = inOrder(collection)
        order.verify(collection).whereEqualTo("date_key", "2026-09-29")
        order.verify(collection).orderBy("score", Query.Direction.DESCENDING)
        order.verify(collection).limit(50L)
        order.verify(collection).get()
    }

    @Test fun fetchLeaderboardWeeklyQueriesTheWholeIsoWeekWithNoOrderByOrScoreLimit() = runTest {
        val collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("daily_quiz_leaderboard")).thenReturn(collection)
        val snapshot = mock(QuerySnapshot::class.java)
        `when`(snapshot.documents).thenReturn(emptyList())
        `when`(collection.get()).thenReturn(Tasks.forResult(snapshot))

        repository.fetchLeaderboard(now, period = DailyQuizPeriod.WEEKLY)

        val order = inOrder(collection)
        order.verify(collection).whereIn(
            "date_key",
            listOf("2026-09-28", "2026-09-29", "2026-09-30", "2026-10-01", "2026-10-02", "2026-10-03", "2026-10-04"),
        )
        order.verify(collection).limit(350L)
        order.verify(collection).get()
    }

    @Test fun fetchLeaderboardWeeklySumsEachPlayersRowsAcrossTheWeekAndRanksByTheTotal() = runTest {
        val collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("daily_quiz_leaderboard")).thenReturn(collection)
        val snapshot = mock(QuerySnapshot::class.java)
        // Ada: two days this week, 40 + 70 = 110. Beatriz: one day, 100 -- still
        // behind Ada's weekly total despite beating any one of Ada's single days.
        val adaMonday = leaderboardDocument("uid-ada", "Ada", score = 40, achievedAtMs = now - 86_400_000L)
        val adaTuesday = leaderboardDocument("uid-ada", "Ada", score = 70, achievedAtMs = now)
        val beatriz = leaderboardDocument("uid-bea", "Beatriz", score = 100, achievedAtMs = now)
        `when`(snapshot.documents).thenReturn(listOf(adaMonday, adaTuesday, beatriz))
        `when`(collection.get()).thenReturn(Tasks.forResult(snapshot))

        val entries = repository.fetchLeaderboard(now, period = DailyQuizPeriod.WEEKLY)

        assertEquals(listOf("Ada", "Beatriz"), entries.map { it.displayName })
        assertEquals(110, entries[0].score)
        assertEquals(100, entries[1].score)
        // The most recent of Ada's two contributing attempts, not the earlier one.
        assertEquals(now, entries[0].achievedAtMs)
    }

    private fun leaderboardDocument(
        userId: String,
        displayName: String,
        score: Int,
        achievedAtMs: Long,
    ): DocumentSnapshot {
        val document = mock(DocumentSnapshot::class.java)
        `when`(document.getString("user_id")).thenReturn(userId)
        `when`(document.getString("display_name")).thenReturn(displayName)
        `when`(document.get("score")).thenReturn(score)
        `when`(document.get("correct_count")).thenReturn(score / 20)
        `when`(document.get("total_questions")).thenReturn(5)
        `when`(document.get("achieved_at_ms")).thenReturn(achievedAtMs)
        return document
    }

    @Test fun firestoreErrorsAreClassifiedWithoutCallingEverythingNetworkFailure() = runTest {
        val collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("daily_quiz_leaderboard")).thenReturn(collection)
        val cases = listOf(
            FirebaseFirestoreException.Code.PERMISSION_DENIED to DailyQuizFailure.ACCESS_DENIED,
            FirebaseFirestoreException.Code.UNAUTHENTICATED to DailyQuizFailure.SIGN_IN_REQUIRED,
            FirebaseFirestoreException.Code.FAILED_PRECONDITION to DailyQuizFailure.CONFIGURATION,
            FirebaseFirestoreException.Code.UNAVAILABLE to DailyQuizFailure.NETWORK,
        )
        for ((code, failure) in cases) {
            val firestoreError = mock(FirebaseFirestoreException::class.java)
            `when`(firestoreError.code).thenReturn(code)
            `when`(firestoreError.message).thenReturn("test")
            `when`(collection.get()).thenReturn(Tasks.forException(firestoreError))
            val error = runCatching { repository.fetchLeaderboard(now) }.exceptionOrNull()
            assertTrue(error is DailyQuizLoadException)
            error as DailyQuizLoadException
            assertEquals(failure, error.failure)
            assertEquals(failure == DailyQuizFailure.NETWORK, error.retryable)
        }
    }
}
