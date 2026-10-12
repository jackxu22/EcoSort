package com.ecosort.app.data

import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePoint
import com.ecosort.app.model.RecyclePointDraft
import com.ecosort.app.model.RecyclePointSource
import com.ecosort.app.model.RecyclePointStatus

/**
 * In-memory [RecyclePointRepository] for ViewModel unit tests.
 *
 * [fetchNearby] applies the same contract as the Firestore implementation --
 * approved points within the radius -- by exact distance, with no geohash
 * cells to overshoot.
 */
class FakeRecyclePointRepository : RecyclePointRepository {

    /** Every point "in the cloud", approved or pending. */
    val points = mutableListOf<RecyclePoint>()

    /** When set, the next [fetchNearby] throws this once, then clears it. */
    var nextFetchError: Exception? = null

    /** When set, every [fetchSubmittedBy] throws this. */
    var submittedByError: Exception? = null

    /** When set, the next [submit] throws this once, then clears it. */
    var nextSubmitError: Exception? = null

    /** Every (center, radius) [fetchNearby] was asked for, in order. */
    val nearbyRequests = mutableListOf<Pair<GeoCoordinate, Double>>()

    /** Every (userId, draft) [submit] was asked for, in order. */
    val submissions = mutableListOf<Pair<String, RecyclePointDraft>>()

    override suspend fun fetchNearby(center: GeoCoordinate, radiusMeters: Double): List<RecyclePoint> {
        nearbyRequests += center to radiusMeters
        nextFetchError?.let { nextFetchError = null; throw it }
        return points.filter {
            it.status == RecyclePointStatus.APPROVED && it.location.distanceMetersTo(center) <= radiusMeters
        }
    }

    override suspend fun fetchSubmittedBy(userId: String): List<RecyclePoint> {
        submittedByError?.let { throw it }
        return points.filter { it.createdBy == userId }
    }

    override suspend fun submit(userId: String, draft: RecyclePointDraft): RecyclePoint {
        submissions += userId to draft
        nextSubmitError?.let { nextSubmitError = null; throw it }
        val point = RecyclePoint(
            id = "submitted-${submissions.size}",
            name = draft.name.trim(),
            location = draft.location,
            type = draft.type,
            acceptedCategories = draft.acceptedCategories,
            status = RecyclePointStatus.APPROVED,
            source = RecyclePointSource.COMMUNITY,
            note = draft.note.trim(),
            createdBy = userId,
        )
        points += point
        return point
    }
}
