package com.ecosort.app.ui.common

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ecosort.app.R
import com.ecosort.app.ui.theme.Spacing

/**
 * Three real states plus [UNKNOWN] for "haven't asked yet this launch" — kept distinct from
 * [DENIED] so the UI doesn't show a denial message before the user has even seen the system
 * dialog once.
 */
enum class CameraPermissionStatus { UNKNOWN, GRANTED, DENIED, PERMANENTLY_DENIED }

data class CameraPermissionState(
    val status: CameraPermissionStatus,
    /** Launches the system permission dialog; a no-op if [status] is already [CameraPermissionStatus.GRANTED]. */
    val request: () -> Unit,
)

/**
 * Tracks CAMERA permission and exposes a launcher to request it. Callers gate their camera UI on
 * `status == GRANTED` and fall back to [CameraPermissionFallback] otherwise — see `ScanScreen`.
 */
@Composable
fun rememberCameraPermissionState(): CameraPermissionState {
    val context = LocalContext.current

    // Seed from the real OS state on first composition, so a re-launch after a prior grant
    // doesn't flash the request flow again.
    var status by remember {
        mutableStateOf(
            if (hasCameraPermission(context)) CameraPermissionStatus.GRANTED
            else CameraPermissionStatus.UNKNOWN
        )
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        status = when {
            granted -> CameraPermissionStatus.GRANTED
            // The OS only keeps offering a rationale while a future request could still succeed;
            // once it stops, the user has to unlock it from Settings instead.
            shouldShowRationale(context) -> CameraPermissionStatus.DENIED
            else -> CameraPermissionStatus.PERMANENTLY_DENIED
        }
    }

    return remember(status) {
        CameraPermissionState(
            status = status,
            request = { launcher.launch(Manifest.permission.CAMERA) },
        )
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

private fun shouldShowRationale(context: Context): Boolean =
// Only an Activity can answer this; a non-Activity context (e.g. an application context)
    // can't, so treat that as "no rationale available" rather than crashing.
    (context as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true

/**
 * Denial fallback shown in place of the camera UI. Text and button both change once the user has
 * permanently denied — nagging with the same "grant" button the OS just stopped honouring would
 * silently do nothing when tapped.
 */
@Composable
fun CameraPermissionFallback(
    status: CameraPermissionStatus,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val permanentlyDenied = status == CameraPermissionStatus.PERMANENTLY_DENIED

    Column(
        modifier = modifier.fillMaxSize().padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Filled.PhotoCamera,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(R.string.camera_permission_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(
                if (permanentlyDenied) R.string.camera_permission_denied_body
                else R.string.camera_permission_body
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = {
                if (permanentlyDenied) {
                    // Re-requesting would just silently no-op once permanently denied — the only
                    // way back in is the app's own Settings page.
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                    )
                } else {
                    onRequestPermission()
                }
            },
        ) {
            Text(
                stringResource(
                    if (permanentlyDenied) R.string.camera_permission_open_settings
                    else R.string.camera_permission_grant
                )
            )
        }
    }
}