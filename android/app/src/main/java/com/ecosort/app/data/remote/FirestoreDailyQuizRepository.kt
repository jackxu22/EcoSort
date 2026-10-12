package com.ecosort.app.data.remote

import android.util.Log
import com.ecosort.app.data.DailyQuizFailure
import com.ecosort.app.data.DailyQuizLoadException
import com.ecosort.app.data.DailyQuizRepository
import com.ecosort.app.model.DailyQuizLeaderboardEntry
import com.ecosort.app.model.DailyQuizPayload
import com.ecosort.app.model.DailyQuizQuestion
import com.ecosort.app.model.DailyQuizPeriod
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.WasteCategory
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.tasks.await

/**
 * The Firestore document layout behind [DailyQuizRepository]:
 *
 * ```
 * daily_quiz/{dateKey}                    one document per UTC day, published
 *                                          out of band (not written by the app)
 * daily_quiz_leaderboard/{dateKey_uid}    one document per player per day
 * ```
 *
 * [dateKey] is always [dailyQuizDateKey] of the caller's clock, so "today's
 * quiz" and "today's leaderboard" are two lookups keyed the same way, with no
 * range query -- and so no composite index -- needed to answer "what is
 * today". The leaderboard document id embeds both the day and the player so a
 * player can have at most one row per day, raised only by an attempt that
 * beats the score already in it.
 *
 * `daily_quiz` is populated by whatever curates the question set (an admin
 * tool or a scheduled function), not by this app -- [firestore.rules] denies
 * client writes to it outright.
 */
class FirestoreDailyQuizRepository(
    private val firestore: FirebaseFirestore,
) : DailyQuizRepository {

    override suspend fun fetchTodayQuiz(nowEpochMs: Long): DailyQuizPayload {
        val dateKey = dailyQuizDateKey(nowEpochMs)
        try {
            val snapshot = firestore.document("$COLLECTION_DAILY_QUIZ/$dateKey").get().await()
            if (!snapshot.exists()) {
                throw DailyQuizLoadException(
                    failure = DailyQuizFailure.NOT_AVAILABLE,
                    retryable = false,
                    cause = IllegalStateException("No Daily Quiz published for $dateKey"),
                )
            }
            return snapshot.toPayload(dateKey)
        } catch (error: FirebaseFirestoreException) {
            Log.w("EcoSort", "Daily Quiz fetch for $dateKey failed: ${error.code}", error)
            throw error.toDailyQuizException()
        }
    }

    override suspend fun submitScore(
        userId: String,
        displayName: String,
        score: Int,
        correctCount: Int,
        totalQuestions: Int,
        nowEpochMs: Long,
    ) {
        val dateKey = dailyQuizDateKey(nowEpochMs)
        val document = firestore.document("$COLLECTION_DAILY_QUIZ_LEADERBOARD/${dateKey}_$userId")
        try {
            // The gate that actually holds is in firestore.rules, which compares
            // the incoming score with the stored one server-side, so two devices
            // submitting at once cannot lower the day's best between them. This
            // read only spares us a write the rules would reject -- and with it
            // the rejection the caller would have to swallow.
            val existing = document.get().await()
            if (existing.exists() && score <= existing.int(FIELD_SCORE)) return
            document.set(
                mapOf(
                    FIELD_USER_ID to userId,
                    FIELD_DISPLAY_NAME to displayName,
                    FIELD_SCORE to score,
                    FIELD_CORRECT_COUNT to correctCount,
                    FIELD_TOTAL_QUESTIONS to totalQuestions,
                    FIELD_ACHIEVED_AT_MS to nowEpochMs,
                    FIELD_DATE_KEY to dateKey,
                ),
            ).await()
        } catch (error: FirebaseFirestoreException) {
            Log.w("EcoSort", "Daily Quiz score submission for $dateKey failed: ${error.code}", error)
            throw error.toDailyQuizException()
        }
    }

    override suspend fun fetchLeaderboard(
        nowEpochMs: Long,
        limit: Int,
        period: DailyQuizPeriod,
    ): List<DailyQuizLeaderboardEntry> = when (period) {
        DailyQuizPeriod.DAILY -> fetchDailyLeaderboard(nowEpochMs, limit)
        DailyQuizPeriod.WEEKLY -> fetchWeeklyLeaderboard(nowEpochMs, limit)
    }

    private suspend fun fetchDailyLeaderboard(nowEpochMs: Long, limit: Int): List<DailyQuizLeaderboardEntry> {
        require(limit > 0) { "Daily Quiz leaderboard limit must be positive" }
        val dateKey = dailyQuizDateKey(nowEpochMs)
        try {
            val snapshot = firestore.collection(COLLECTION_DAILY_QUIZ_LEADERBOARD)
                .whereEqualTo(FIELD_DATE_KEY, dateKey)
                .orderBy(FIELD_SCORE, Query.Direction.DESCENDING)
                .limit(limit.toLong())
                .get()
                .await()
            return snapshot.documents.mapNotNull { it.toLeaderboardEntry() }
        } catch (error: FirebaseFirestoreException) {
            Log.w("EcoSort", "Daily Quiz leaderboard for $dateKey failed: ${error.code}", error)
            throw error.toDailyQuizException()
        }
    }

    /**
     * Sums each player's [COLLECTION_DAILY_QUIZ_LEADERBOARD] rows across the
     * current ISO-8601 week (UTC) and ranks the totals, rather than
     * maintaining a separately-written weekly total: `daily_quiz_leaderboard`
     * stays the single place [submitScore] ever writes, so a resubmitted
     * attempt for a day already played can never double-count the way an
     * incrementally-maintained running total would.
     *
     * `whereIn` on [FIELD_DATE_KEY] needs only Firestore's automatic
     * single-field index -- no [Query.orderBy] here, so no composite index --
     * which is why the row cap is [WEEKLY_QUERY_ROW_LIMIT] rather than
     * [limit]: every row for the week has to be fetched before per-player
     * sums (and so the ranking itself) can be computed, and only then is the
     * result trimmed to [limit].
     */
    private suspend fun fetchWeeklyLeaderboard(nowEpochMs: Long, limit: Int): List<DailyQuizLeaderboardEntry> {
        require(limit > 0) { "Daily Quiz leaderboard limit must be positive" }
        val weekDateKeys = dailyQuizWeekDateKeys(nowEpochMs)
        try {
            val snapshot = firestore.collection(COLLECTION_DAILY_QUIZ_LEADERBOARD)
                .whereIn(FIELD_DATE_KEY, weekDateKeys)
                .limit(WEEKLY_QUERY_ROW_LIMIT.toLong())
                .get()
                .await()
            return snapshot.documents.mapNotNull { it.toLeaderboardEntry() }
                .groupBy { it.userId }
                .values
                .map { it.toWeeklyTotal() }
                .sortedByDescending { it.score }
                .take(limit)
        } catch (error: FirebaseFirestoreException) {
            Log.w("EcoSort", "Daily Quiz weekly leaderboard for $weekDateKeys failed: ${error.code}", error)
            throw error.toDailyQuizException()
        }
    }

    private fun List<DailyQuizLeaderboardEntry>.toWeeklyTotal(): DailyQuizLeaderboardEntry {
        val mostRecent = maxBy { it.achievedAtMs }
        return DailyQuizLeaderboardEntry(
            userId = mostRecent.userId,
            displayName = mostRecent.displayName,
            score = sumOf { it.score },
            correctCount = sumOf { it.correctCount },
            totalQuestions = sumOf { it.totalQuestions },
            achievedAtMs = mostRecent.achievedAtMs,
        )
    }

    private fun FirebaseFirestoreException.toDailyQuizException(): DailyQuizLoadException {
        val failure = when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> DailyQuizFailure.ACCESS_DENIED
            FirebaseFirestoreException.Code.UNAUTHENTICATED -> DailyQuizFailure.SIGN_IN_REQUIRED
            FirebaseFirestoreException.Code.FAILED_PRECONDITION,
            FirebaseFirestoreException.Code.INVALID_ARGUMENT -> DailyQuizFailure.CONFIGURATION
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            FirebaseFirestoreException.Code.ABORTED,
            FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
            FirebaseFirestoreException.Code.INTERNAL -> DailyQuizFailure.NETWORK
            else -> DailyQuizFailure.UNKNOWN
        }
        return DailyQuizLoadException(failure, retryable = failure == DailyQuizFailure.NETWORK, this)
    }

    @Suppress("UNCHECKED_CAST")
    private fun DocumentSnapshot.toPayload(dateKey: String): DailyQuizPayload {
        val rawQuestions = get(FIELD_QUESTIONS) as? List<Map<String, Any?>> ?: emptyList()
        val questions = rawQuestions.mapNotNull { it.toQuestion() }
        return DailyQuizPayload(dateKey = dateKey, questions = questions)
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.toQuestion(): DailyQuizQuestion? {
        val id = this[FIELD_QUESTION_ID] as? String ?: return null
        val imageUrl = this[FIELD_QUESTION_IMAGE_URL] as? String ?: return null
        val categoryLabel = this[FIELD_QUESTION_CATEGORY] as? String ?: return null
        val category = WasteCategory.fromLabel(categoryLabel)
        if (category == WasteCategory.UNKNOWN) return null
        val box = this[FIELD_QUESTION_BOUNDING_BOX] as? Map<String, Any?> ?: return null
        return DailyQuizQuestion(
            id = id,
            imageUrl = imageUrl,
            category = category,
            boundingBox = NormalizedBox(
                left = box.float(FIELD_BOX_LEFT),
                top = box.float(FIELD_BOX_TOP),
                right = box.float(FIELD_BOX_RIGHT),
                bottom = box.float(FIELD_BOX_BOTTOM),
            ),
        )
    }

    private fun Map<String, Any?>.float(field: String): Float = (this[field] as? Number)?.toFloat() ?: 0f

    private fun DocumentSnapshot.toLeaderboardEntry(): DailyQuizLeaderboardEntry? {
        val userId = getString(FIELD_USER_ID) ?: return null
        val displayName = getString(FIELD_DISPLAY_NAME) ?: return null
        return DailyQuizLeaderboardEntry(
            userId = userId,
            displayName = displayName,
            score = int(FIELD_SCORE),
            correctCount = int(FIELD_CORRECT_COUNT),
            totalQuestions = int(FIELD_TOTAL_QUESTIONS),
            achievedAtMs = long(FIELD_ACHIEVED_AT_MS),
        )
    }

    private fun DocumentSnapshot.int(field: String): Int = (get(field) as? Number)?.toInt() ?: 0

    private fun DocumentSnapshot.long(field: String): Long = (get(field) as? Number)?.toLong() ?: 0L

    private companion object {
        const val COLLECTION_DAILY_QUIZ = "daily_quiz"
        const val COLLECTION_DAILY_QUIZ_LEADERBOARD = "daily_quiz_leaderboard"

        /**
         * Upper bound on rows fetched for one Weekly ranking: up to 50
         * players a day (this collection's existing per-query cap, enforced
         * both by [DailyQuizRepository.DEFAULT_LIMIT] and by
         * `firestore.rules`) across the week's 7 days. Raised only if the
         * app ever shows more than 50 Daily rows.
         */
        const val WEEKLY_QUERY_ROW_LIMIT = 350

        const val FIELD_QUESTIONS = "questions"
        const val FIELD_QUESTION_ID = "id"
        const val FIELD_QUESTION_IMAGE_URL = "image_url"
        const val FIELD_QUESTION_CATEGORY = "category"
        const val FIELD_QUESTION_BOUNDING_BOX = "bounding_box"
        const val FIELD_BOX_LEFT = "left"
        const val FIELD_BOX_TOP = "top"
        const val FIELD_BOX_RIGHT = "right"
        const val FIELD_BOX_BOTTOM = "bottom"

        const val FIELD_USER_ID = "user_id"
        const val FIELD_DISPLAY_NAME = "display_name"
        const val FIELD_SCORE = "score"
        const val FIELD_CORRECT_COUNT = "correct_count"
        const val FIELD_TOTAL_QUESTIONS = "total_questions"
        const val FIELD_ACHIEVED_AT_MS = "achieved_at_ms"
        const val FIELD_DATE_KEY = "date_key"
    }
}
