package com.ecosort.app.data.location

import com.ecosort.app.model.GeoCoordinate

/** A [LocationProvider] that reports [location] (null = no fix) and counts calls. */
class FakeLocationProvider(var location: GeoCoordinate? = null) : LocationProvider {
    var calls: Int = 0
        private set

    override suspend fun currentLocation(): GeoCoordinate? {
        calls++
        return location
    }
}
