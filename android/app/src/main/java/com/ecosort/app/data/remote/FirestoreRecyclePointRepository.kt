package com.ecosort.app.data.remote

import android.util.Log
import com.ecosort.app.data.RecyclePointException
import com.ecosort.app.data.RecyclePointFailure
import com.ecosort.app.data.RecyclePointRepository
import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePoint
import com.ecosort.app.model.RecyclePointDraft
import com.ecosort.app.model.RecyclePointSource
import com.ecosort.app.model.RecyclePointStatus
import com.ecosort.app.model.RecyclePointType
import com.ecosort.app.model.WasteCategory
import com.firebase.geofire.GeoFireUtils
import com.firebase.geofire.GeoLocation
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

/**
 * The Firestore layout behind [RecyclePointRepository]:
 *
 * ```
 * recycle_points/{id}    one document per place; OSM-seeded ids are
 *                        "osm_<type>_<id>", community ones are auto ids
 * ```
 *
 * **Why a geohash.** Firestore cannot answer "within 5 km of here" directly;
 * it can only range-query one field. Each document stores the geohash of its
 * position, and [GeoFireUtils.getGeoHashQueryBounds] turns a circle into the
 * handful of geohash prefix ranges that cover it (the cell the centre is in
 * plus its neighbours, so a point just across a cell edge is not missed).
 * One `status == approved` + `geohash` range query runs per range; the cells
 * overshoot the circle, so the exact distance is checked afterwards. That
 * equality-plus-range shape is what the `(status, geohash)` composite index in
 * `firestore.indexes.json` exists for.
 *
 * `latitude` / `longitude` are plain doubles rather than a `GeoPoint` so the
 * seeding script, the security rules and this class all read the same two
 * numbers without a type conversion.
 */
class FirestoreRecyclePointRepository(
    private val firestore: FirebaseFirestore,
) : RecyclePointRepository {

    override suspend fun fetchNearby(center: GeoCoordinate, radiusMeters: Double): List<RecyclePoint> {
        require(radiusMeters > 0) { "radius must be positive" }
        val bounds = GeoFireUtils.getGeoHashQueryBounds(center.toGeoLocation(), radiusMeters)
        try {
            val snapshots = coroutineScope {
                bounds.map { bound ->
                    async {
                        firestore.collection(COLLECTION)
                            .whereEqualTo(FIELD_STATUS, RecyclePointStatus.APPROVED.label)
                            .orderBy(FIELD_GEOHASH)
                            .startAt(bound.startHash)
                            .endAt(bound.endHash)
                            .limit(QUERY_LIMIT)
                            .get()
                            .await()
                    }
                }.awaitAll()
            }
            return snapshots
                .flatMap { it.documents }
                .mapNotNull { it.toRecyclePoint() }
                .distinctBy { it.id }
                .filter { it.location.distanceMetersTo(center) <= radiusMeters }
        } catch (error: FirebaseFirestoreException) {
            Log.w("EcoSort", "Recycle point query around $center failed: ${error.code}", error)
            throw error.toRecyclePointException()
        }
    }

    override suspend fun fetchSubmittedBy(userId: String): List<RecyclePoint> {
        try {
            return firestore.collection(COLLECTION)
                .whereEqualTo(FIELD_CREATED_BY, userId)
                .limit(QUERY_LIMIT)
                .get()
                .await()
                .documents
                .mapNotNull { it.toRecyclePoint() }
        } catch (error: FirebaseFirestoreException) {
            Log.w("EcoSort", "Own recycle point query failed: ${error.code}", error)
            throw error.toRecyclePointException()
        }
    }

    override suspend fun submit(userId: String, draft: RecyclePointDraft): RecyclePoint {
        val document = firestore.collection(COLLECTION).document()
        val point = RecyclePoint(
            id = document.id,
            name = draft.name.trim(),
            location = draft.location,
            type = draft.type,
            acceptedCategories = draft.acceptedCategories - WasteCategory.UNKNOWN,
            // Live at once; see RecyclePointStatus for how one is taken down.
            status = RecyclePointStatus.APPROVED,
            source = RecyclePointSource.COMMUNITY,
            note = draft.note.trim(),
            createdBy = userId,
        )
        try {
            document.set(submissionFields(point)).await()
            return point
        } catch (error: FirebaseFirestoreException) {
            Log.w("EcoSort", "Recycle point submission failed: ${error.code}", error)
            throw error.toRecyclePointException()
        }
    }

    private fun DocumentSnapshot.toRecyclePoint(): RecyclePoint? = recyclePointFromFields(id, data ?: return null)

    private fun FirebaseFirestoreException.toRecyclePointException(): RecyclePointException {
        val failure = when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> RecyclePointFailure.ACCESS_DENIED
            FirebaseFirestoreException.Code.UNAUTHENTICATED -> RecyclePointFailure.SIGN_IN_REQUIRED
            FirebaseFirestoreException.Code.FAILED_PRECONDITION,
            FirebaseFirestoreException.Code.INVALID_ARGUMENT -> RecyclePointFailure.CONFIGURATION
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            FirebaseFirestoreException.Code.ABORTED,
            FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
            FirebaseFirestoreException.Code.INTERNAL -> RecyclePointFailure.NETWORK
            else -> RecyclePointFailure.UNKNOWN
        }
        return RecyclePointException(failure, this)
    }

    internal companion object {
        const val COLLECTION = "recycle_points"

        const val FIELD_NAME = "name"
        const val FIELD_LATITUDE = "latitude"
        const val FIELD_LONGITUDE = "longitude"
        const val FIELD_GEOHASH = "geohash"
        const val FIELD_TYPE = "type"
        const val FIELD_CATEGORIES = "categories"
        const val FIELD_STATUS = "status"
        const val FIELD_SOURCE = "source"
        const val FIELD_NOTE = "note"
        const val FIELD_CREATED_BY = "created_by"
        const val FIELD_CREATED_AT = "created_at"

        /**
         * Per geohash range. The rules cap list queries at the same number,
         * so a client cannot page the whole collection in one request.
         */
        const val QUERY_LIMIT = 200L

        private fun GeoCoordinate.toGeoLocation() = GeoLocation(latitude, longitude)

        fun geohashOf(location: GeoCoordinate): String =
            GeoFireUtils.getGeoHashForLocation(location.toGeoLocation())

        /**
         * The document a client writes for a new point. Every key here is one
         * `firestore.rules` lists in `validRecyclePointSubmission`; adding a
         * field means adding it there too, or every submission is denied.
         */
        fun submissionFields(point: RecyclePoint): Map<String, Any?> = mapOf(
            FIELD_NAME to point.name,
            FIELD_LATITUDE to point.location.latitude,
            FIELD_LONGITUDE to point.location.longitude,
            FIELD_GEOHASH to geohashOf(point.location),
            FIELD_TYPE to point.type.label,
            FIELD_CATEGORIES to point.acceptedCategories.map { it.label }.sorted(),
            FIELD_STATUS to point.status.label,
            FIELD_SOURCE to point.source.label,
            FIELD_NOTE to point.note,
            FIELD_CREATED_BY to point.createdBy,
            FIELD_CREATED_AT to FieldValue.serverTimestamp(),
        )

        /**
         * Parses one document, or null when it is missing what the map needs
         * (a name, a valid position, a known type and status). A malformed row
         * costs one marker, never the whole query.
         */
        fun recyclePointFromFields(id: String, fields: Map<String, Any?>): RecyclePoint? {
            val name = (fields[FIELD_NAME] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val latitude = (fields[FIELD_LATITUDE] as? Number)?.toDouble() ?: return null
            val longitude = (fields[FIELD_LONGITUDE] as? Number)?.toDouble() ?: return null
            val location = runCatching { GeoCoordinate(latitude, longitude) }.getOrNull() ?: return null
            val type = RecyclePointType.fromLabel(fields[FIELD_TYPE] as? String) ?: return null
            val status = RecyclePointStatus.fromLabel(fields[FIELD_STATUS] as? String) ?: return null
            val categories = (fields[FIELD_CATEGORIES] as? List<*>).orEmpty()
                .filterIsInstance<String>()
                .map { WasteCategory.fromLabel(it) }
                .filter { it != WasteCategory.UNKNOWN }
                .toSet()
            return RecyclePoint(
                id = id,
                name = name,
                location = location,
                type = type,
                acceptedCategories = categories,
                status = status,
                source = RecyclePointSource.fromLabel(fields[FIELD_SOURCE] as? String),
                note = fields[FIELD_NOTE] as? String ?: "",
                createdBy = fields[FIELD_CREATED_BY] as? String,
            )
        }
    }
}
