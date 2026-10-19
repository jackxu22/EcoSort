package com.ecosort.app.data.location

import com.ecosort.app.model.GeoCoordinate

/**
 * Where the device is, for the recycle map's "nearest" origin.
 *
 * Callers ask for the runtime permission first; an implementation that finds
 * it missing anyway, or gets no fix, returns null rather than throwing, and
 * the map falls back to searching a default area.
 */
interface LocationProvider {
    suspend fun currentLocation(): GeoCoordinate?
}
