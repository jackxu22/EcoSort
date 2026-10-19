package com.ecosort.app.data

import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePoint
import com.ecosort.app.model.RecyclePointDraft

/**
 * The recycle-point map's data: approved points near a position, the caller's
 * own submissions, and submitting a new one.
 *
 * Read straight from the cloud rather than mirrored into Room, unlike scans:
 * the points are shared, curated content that changes without the user doing
 * anything, and Firestore's persistent cache already serves the last-seen
 * result when there is no signal.
 */
interface RecyclePointRepository {

    /**
     * Approved points within [radiusMeters] of [center], in no particular
     * order. Points just outside the radius that the geohash cells happen to
     * cover are already dropped.
     */
    suspend fun fetchNearby(center: GeoCoordinate, radiusMeters: Double): List<RecyclePoint>

    /** Every point [userId] submitted, including any a moderator has hidden. */
    suspend fun fetchSubmittedBy(userId: String): List<RecyclePoint>

    /**
     * Files [draft] as a community point attributed to [userId] and returns
     * it as stored. It is approved on arrival, so everyone sees it at once.
     */
    suspend fun submit(userId: String, draft: RecyclePointDraft): RecyclePoint
}

/** Failures callers can handle without depending on Firebase exception types. */
enum class RecyclePointFailure { NETWORK, ACCESS_DENIED, SIGN_IN_REQUIRED, CONFIGURATION, UNKNOWN }

class RecyclePointException(
    val failure: RecyclePointFailure,
    cause: Throwable,
) : Exception(cause.message, cause)
