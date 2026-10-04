package com.ecosort.app.ui.map

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Both location permissions are requested together; either is enough.
 * Android 12+ lets the user grant only approximate (coarse) location, and a
 * fix good to a few hundred metres still answers "which recycling point is
 * nearest".
 */
internal val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

internal fun hasLocationPermission(context: Context): Boolean = LOCATION_PERMISSIONS.any {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

/**
 * Whether asking again can still show the system dialog. Once the OS stops
 * offering a rationale after a denial, only the app's Settings page can
 * grant it -- same rule as `ui/common/CameraPermission.kt`.
 */
internal fun canAskForLocationAgain(context: Context): Boolean =
    LOCATION_PERMISSIONS.any { (context as? Activity)?.shouldShowRequestPermissionRationale(it) == true }

internal fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        },
    )
}
