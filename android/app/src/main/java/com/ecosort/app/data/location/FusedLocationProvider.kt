package com.ecosort.app.data.location

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.ecosort.app.model.GeoCoordinate
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [LocationProvider] on Google Play services' fused provider, which blends
 * GPS, Wi-Fi and cell -- so it still gets a fix indoors, where a GPS-only
 * request would wait out the timeout.
 *
 * Asks for a fresh fix first and settles for the last known one if that
 * fails or takes too long: a position a few minutes old is still the right
 * origin for "which recycling point is nearest".
 */
class FusedLocationProvider(context: Context) : LocationProvider {

    private val client = LocationServices.getFusedLocationProviderClient(context.applicationContext)

    // The screen checks ACCESS_FINE/COARSE_LOCATION before calling; a revoke
    // in between surfaces as the SecurityException caught below.
    @SuppressLint("MissingPermission")
    override suspend fun currentLocation(): GeoCoordinate? {
        val cancellation = CancellationTokenSource()
        return try {
            val fresh = withTimeoutOrNull(FRESH_FIX_TIMEOUT_MS) {
                // High accuracy for one fix is cheap, and it is the only priority
                // that will wake GPS when there is no Wi-Fi to locate by -- outdoors,
                // which is where people walk to a recycling point. With only coarse
                // permission granted, the OS degrades it to a coarse fix by itself.
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cancellation.token).await()
            }
            val location = fresh ?: client.lastLocation.await()
            location?.let { GeoCoordinate(it.latitude, it.longitude) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // SecurityException (permission revoked), ApiException (no Play
            // services): either way there is no fix to give.
            Log.w("EcoSort", "No location fix", error)
            null
        } finally {
            cancellation.cancel()
        }
    }

    private companion object {
        const val FRESH_FIX_TIMEOUT_MS = 8_000L
    }
}
