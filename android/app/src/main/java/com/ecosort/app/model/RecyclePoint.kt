package com.ecosort.app.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A WGS84 position in decimal degrees.
 *
 * The app's own type rather than MapLibre's `LatLng` or geofire's
 * `GeoLocation`, so `model/` and every ViewModel stay free of map and
 * Firebase imports -- the same reason [EcoSortUser] is not a `FirebaseUser`.
 */
data class GeoCoordinate(val latitude: Double, val longitude: Double) {

    init {
        require(latitude in -90.0..90.0) { "latitude out of range: $latitude" }
        require(longitude in -180.0..180.0) { "longitude out of range: $longitude" }
    }

    /**
     * Great-circle distance in metres (haversine, mean Earth radius).
     *
     * Good to well under 1% at the few-kilometre scale "nearest recycle point"
     * works at, which is far finer than a phone's location fix.
     */
    fun distanceMetersTo(other: GeoCoordinate): Double {
        val lat1 = Math.toRadians(latitude)
        val lat2 = Math.toRadians(other.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(other.longitude - longitude)
        val a = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    private companion object {
        const val EARTH_RADIUS_METERS = 6_371_008.8
    }
}

/**
 * What kind of place a recycle point is. Mirrors OpenStreetMap's
 * `recycling_type`, which is where most seeded points come from.
 */
enum class RecyclePointType(val label: String) {
    /** A staffed or drive-through centre: usually takes many streams. */
    CENTRE("centre"),

    /** A bin or container standing somewhere public. */
    BIN("bin");

    companion object {
        fun fromLabel(label: String?): RecyclePointType? = entries.firstOrNull { it.label == label }
    }
}

/**
 * Moderation state. A community submission is [APPROVED] the moment it is
 * written, so it is on everyone's map without anyone reviewing it first.
 * [PENDING] is the way back out: setting a point to it in the Firebase console
 * hides a typo -- or spam -- from everyone but its author. Rows submitted
 * while new points still waited for review are [PENDING] too.
 */
enum class RecyclePointStatus(val label: String) {
    APPROVED("approved"),
    PENDING("pending");

    companion object {
        fun fromLabel(label: String?): RecyclePointStatus? = entries.firstOrNull { it.label == label }
    }
}

/** Where a point came from, kept so OSM-derived rows can be credited and refreshed. */
enum class RecyclePointSource(val label: String) {
    OSM("osm"),
    COMMUNITY("community"),
    CURATED("curated");

    companion object {
        fun fromLabel(label: String?): RecyclePointSource = entries.firstOrNull { it.label == label } ?: CURATED
    }
}

/**
 * One place on the recycle map.
 *
 * [acceptedCategories] may be empty: many OpenStreetMap points say only that
 * recycling happens there, not what is taken. Empty means "not listed", not
 * "nothing" -- the UI says so rather than hiding the point.
 */
data class RecyclePoint(
    val id: String,
    val name: String,
    val location: GeoCoordinate,
    val type: RecyclePointType,
    val acceptedCategories: Set<WasteCategory>,
    val status: RecyclePointStatus,
    val source: RecyclePointSource,
    val note: String = "",
    val createdBy: String? = null,
) {
    /**
     * Whether this point should show under a category filter. A point whose
     * streams are not listed stays visible: hiding it would make the map look
     * emptier than it is, and the card already says the streams are unknown.
     */
    fun accepts(category: WasteCategory?): Boolean =
        category == null || acceptedCategories.isEmpty() || category in acceptedCategories
}

/** What a user fills in to submit a new point; the repository adds the rest. */
data class RecyclePointDraft(
    val name: String,
    val location: GeoCoordinate,
    val type: RecyclePointType,
    val acceptedCategories: Set<WasteCategory>,
    val note: String = "",
)

/**
 * The limits a submission must satisfy. `firestore.rules` enforces the same
 * numbers server-side; keep the two in step.
 */
object RecyclePointPolicy {
    const val NAME_MAX_LENGTH = 80
    const val NOTE_MAX_LENGTH = 280

    /** The streams a point can accept -- every detectable category. */
    val selectableCategories: List<WasteCategory> = WasteCategory.detectable

    fun isValid(draft: RecyclePointDraft): Boolean =
        draft.name.trim().length in 1..NAME_MAX_LENGTH &&
            draft.note.trim().length <= NOTE_MAX_LENGTH &&
            draft.acceptedCategories.isNotEmpty() &&
            WasteCategory.UNKNOWN !in draft.acceptedCategories
}
