package com.ecosort.app.ui.map

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecosort.app.R
import com.ecosort.app.data.RecyclePointFailure
import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePointDraft
import com.ecosort.app.model.RecyclePointPolicy
import com.ecosort.app.model.RecyclePointStatus
import com.ecosort.app.model.RecyclePointType
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.common.Pill
import com.ecosort.app.ui.common.ScreenHeader
import com.ecosort.app.ui.common.displayNameRes
import com.ecosort.app.ui.common.icon
import com.ecosort.app.ui.theme.Spacing
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The Map tab: recycling points near the user on a 2D map, "go to nearest",
 * walking directions handed to Google Maps, and adding a missing point.
 *
 * OpenStreetMap lists only a few hundred recycling points for all of
 * Malaysia, so adding points is not an extra -- it is how the map becomes
 * useful. A submission is on everyone's map as soon as it is sent; taking
 * one down is a console edit, see FIRESTORE.md.
 *
 * [requestedCategory] is a Trashpedia guide's "Find where to recycle": the
 * tab opens filtered to that item's stream. It is applied once and then
 * reported through [onCategoryRequestHandled], so returning to the tab later
 * keeps whatever filter the user has picked since.
 */
@Composable
fun RecycleMapScreen(
    onNavigateToLogin: () -> Unit,
    modifier: Modifier = Modifier,
    requestedCategory: WasteCategory? = null,
    onCategoryRequestHandled: () -> Unit = {},
    viewModel: RecycleMapViewModel = viewModel(factory = RecycleMapViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val snackbarHostState = remember { SnackbarHostState() }

    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val granted = results.values.any { it }
        permanentlyDenied = !granted && !canAskForLocationAgain(context)
        viewModel.onLocationPermissionResult(granted)
    }

    // Asks once on first visit; afterwards only the banner's button asks.
    LaunchedEffect(Unit) {
        if (hasLocationPermission(context)) {
            viewModel.onLocationPermissionResult(true)
        } else if (state.locationStatus == LocationStatus.UNKNOWN) {
            permissionLauncher.launch(LOCATION_PERMISSIONS)
        }
    }
    LaunchedEffect(requestedCategory) {
        if (requestedCategory != null) {
            viewModel.showPointsFor(requestedCategory)
            onCategoryRequestHandled()
        }
    }
    // Catches a grant made in the system Settings page while the app was away.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (hasLocationPermission(context)) viewModel.onLocationPermissionResult(true)
    }

    var cameraCenter by remember { mutableStateOf<GeoCoordinate?>(null) }
    var cameraRadius by remember { mutableStateOf(0.0) }
    var isPlacing by rememberSaveable { mutableStateOf(false) }
    var draftLocation by remember { mutableStateOf<GeoCoordinate?>(null) }
    var showSignInPrompt by rememberSaveable { mutableStateOf(false) }

    val submittedMessage = stringResource(R.string.recycle_map_submitted)
    val failureMessages = RecyclePointFailure.entries.associateWith { stringResource(it.messageRes()) }
    LaunchedEffect(state.submission) {
        when (val submission = state.submission) {
            is SubmissionState.Submitted -> {
                draftLocation = null
                snackbarHostState.showSnackbar(submittedMessage)
                viewModel.dismissSubmission()
            }
            is SubmissionState.Failed -> {
                // The form stays open for a retry; the reason shows inside it.
                if (draftLocation == null) {
                    snackbarHostState.showSnackbar(failureMessages.getValue(submission.failure))
                    viewModel.dismissSubmission()
                }
            }
            else -> Unit
        }
    }

    val showSearchArea = !isPlacing && state.hasSearched && cameraCenter?.let { center ->
        val drift = center.distanceMetersTo(state.searchCenter)
        drift > max(MIN_SEARCH_DRIFT_METERS, state.searchRadiusMeters * 0.25) ||
            (cameraRadius > state.searchRadiusMeters * 1.5 &&
                state.searchRadiusMeters < RecycleMapViewModel.MAX_RADIUS_METERS)
    } == true

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        ScreenHeader(
            title = stringResource(R.string.recycle_map_title),
            subtitle = headerSubtitle(state),
        )

        CategoryFilterRow(selected = state.categoryFilter, onSelect = viewModel::setCategoryFilter)

        if (state.locationStatus == LocationStatus.DENIED || state.locationStatus == LocationStatus.UNAVAILABLE) {
            LocationBanner(
                denied = state.locationStatus == LocationStatus.DENIED,
                onEnable = {
                    when {
                        state.locationStatus == LocationStatus.UNAVAILABLE -> viewModel.locate()
                        permanentlyDenied -> openAppSettings(context)
                        else -> permissionLauncher.launch(LOCATION_PERMISSIONS)
                    }
                },
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large),
        ) {
            RecycleMapView(
                points = state.visiblePoints,
                selectedPointId = state.selectedPointId,
                userLocation = state.userLocation,
                cameraFocus = state.cameraFocus,
                onPointClick = { if (!isPlacing) viewModel.selectPoint(it) },
                onMapClick = { if (!isPlacing) viewModel.selectPoint(null) },
                onCameraIdle = { center, radius ->
                    cameraCenter = center
                    cameraRadius = radius
                },
                modifier = Modifier.fillMaxSize(),
            )

            if (isPlacing) {
                // The pin's tip marks the map centre, which is what gets submitted.
                Icon(
                    imageVector = Icons.Filled.Place,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(bottom = 40.dp)
                        .size(40.dp),
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = Spacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                if (state.isLoading || state.locationStatus == LocationStatus.LOCATING) {
                    LoadingPill(
                        text = stringResource(
                            if (state.locationStatus == LocationStatus.LOCATING) R.string.recycle_map_locating
                            else R.string.recycle_map_loading,
                        ),
                    )
                } else if (showSearchArea) {
                    FilledTonalButton(onClick = {
                        cameraCenter?.let { viewModel.searchArea(it, cameraRadius) }
                    }) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = stringResource(R.string.recycle_map_search_area),
                            modifier = Modifier.padding(start = Spacing.xs),
                        )
                    }
                }
            }

            SmallFloatingActionButton(
                onClick = {
                    if (hasLocationPermission(context)) {
                        viewModel.locate()
                    } else if (permanentlyDenied) {
                        openAppSettings(context)
                    } else {
                        permissionLauncher.launch(LOCATION_PERMISSIONS)
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Spacing.md),
            ) {
                Icon(Icons.Filled.MyLocation, contentDescription = stringResource(R.string.recycle_map_my_location))
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        val selected = state.selectedPoint
        when {
            isPlacing -> PlacementPanel(
                onCancel = { isPlacing = false },
                onConfirm = {
                    draftLocation = cameraCenter
                    isPlacing = false
                },
                enabled = cameraCenter != null,
            )
            selected != null -> PointCard(
                nearby = selected,
                distanceFromUser = state.distancesFromUser,
                // No browser and no Maps at all is a device with bigger problems; don't crash on it.
                onDirections = { runCatching { uriHandler.openUri(directionsUrl(selected.point.location)) } },
                onClose = { viewModel.selectPoint(null) },
            )
            else -> ActionsPanel(
                state = state,
                onNearest = viewModel::selectNearest,
                onAddPoint = {
                    if (state.canSubmitPoints) isPlacing = true else showSignInPrompt = true
                },
                onRetry = viewModel::retry,
            )
        }

        Text(
            text = stringResource(R.string.recycle_map_attribution),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    draftLocation?.let { location ->
        AddPointDialog(
            location = location,
            submitting = state.submission == SubmissionState.Submitting,
            failure = (state.submission as? SubmissionState.Failed)?.failure,
            onSubmit = viewModel::submitPoint,
            onDismiss = {
                draftLocation = null
                viewModel.dismissSubmission()
            },
        )
    }

    if (showSignInPrompt) {
        AlertDialog(
            onDismissRequest = { showSignInPrompt = false },
            title = { Text(stringResource(R.string.recycle_map_sign_in_title)) },
            text = { Text(stringResource(R.string.recycle_map_sign_in_body)) },
            confirmButton = {
                Button(onClick = {
                    showSignInPrompt = false
                    onNavigateToLogin()
                }) { Text(stringResource(R.string.recycle_map_sign_in_action)) }
            },
            dismissButton = {
                TextButton(onClick = { showSignInPrompt = false }) {
                    Text(stringResource(R.string.recycle_map_cancel))
                }
            },
        )
    }
}

@Composable
private fun headerSubtitle(state: RecycleMapUiState): String {
    val radiusKm = (state.searchRadiusMeters / 1000).roundToInt()
    return when {
        !state.hasSearched -> stringResource(R.string.recycle_map_subtitle_idle)
        // "0 points" would read as an empty area, not a failed load.
        state.failure != null && state.points.isEmpty() -> stringResource(R.string.recycle_map_subtitle_failed)
        else -> stringResource(R.string.recycle_map_subtitle_count, state.visiblePoints.size, radiusKm)
    }
}

@Composable
private fun CategoryFilterRow(selected: WasteCategory?, onSelect: (WasteCategory?) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.recycle_map_filter_all)) },
        )
        RecyclePointPolicy.selectableCategories.forEach { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(if (selected == category) null else category) },
                label = { Text(stringResource(category.displayNameRes())) },
                leadingIcon = {
                    Icon(category.icon(), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize))
                },
            )
        }
    }
}

@Composable
private fun LocationBanner(denied: Boolean, onEnable: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = Spacing.md, end = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.LocationOff, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = stringResource(
                    if (denied) R.string.recycle_map_location_denied else R.string.recycle_map_location_unavailable,
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
            )
            TextButton(onClick = onEnable) {
                Text(
                    stringResource(if (denied) R.string.recycle_map_location_enable else R.string.recycle_map_retry),
                )
            }
        }
    }
}

@Composable
private fun LoadingPill(text: String) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ActionsPanel(
    state: RecycleMapUiState,
    onNearest: () -> Unit,
    onAddPoint: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        val failure = state.failure
        if (failure != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(failure.messageRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) { Text(stringResource(R.string.recycle_map_retry)) }
            }
        } else if (state.hasSearched && !state.isLoading && state.visiblePoints.isEmpty()) {
            Text(
                text = stringResource(
                    R.string.recycle_map_empty,
                    (state.searchRadiusMeters / 1000).roundToInt(),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Button(
                onClick = onNearest,
                enabled = state.visiblePoints.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.NearMe, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(
                        if (state.distancesFromUser) R.string.recycle_map_nearest else R.string.recycle_map_nearest_center,
                    ),
                    modifier = Modifier.padding(start = Spacing.xs),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(onClick = onAddPoint, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.recycle_map_add_point),
                    modifier = Modifier.padding(start = Spacing.xs),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PlacementPanel(onCancel: () -> Unit, onConfirm: () -> Unit, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            text = stringResource(R.string.recycle_map_place_hint),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.recycle_map_cancel))
            }
            Button(onClick = onConfirm, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.recycle_map_place_confirm))
            }
        }
    }
}

@Composable
private fun PointCard(
    nearby: NearbyRecyclePoint,
    distanceFromUser: Boolean,
    onDirections: () -> Unit,
    onClose: () -> Unit,
) {
    val point = nearby.point
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = point.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            if (distanceFromUser) R.string.recycle_map_type_distance else R.string.recycle_map_type_distance_center,
                            stringResource(point.type.labelRes()),
                            formatDistance(nearby.distanceMeters),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.recycle_map_close))
                }
            }

            if (point.status == RecyclePointStatus.PENDING) {
                Pill(
                    text = stringResource(R.string.recycle_map_pending),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }

            if (point.acceptedCategories.isEmpty()) {
                Text(
                    text = stringResource(R.string.recycle_map_streams_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    RecyclePointPolicy.selectableCategories
                        .filter { it in point.acceptedCategories }
                        .forEach { category ->
                            Pill(text = stringResource(category.displayNameRes()), icon = category.icon())
                        }
                }
            }

            if (point.note.isNotBlank()) {
                Text(text = point.note, style = MaterialTheme.typography.bodySmall)
            }

            Button(onClick = onDirections, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.recycle_map_directions),
                    modifier = Modifier.padding(start = Spacing.xs),
                )
            }
        }
    }
}

@Composable
private fun AddPointDialog(
    location: GeoCoordinate,
    submitting: Boolean,
    failure: RecyclePointFailure?,
    onSubmit: (RecyclePointDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(RecyclePointType.BIN) }
    var categories by remember { mutableStateOf(emptySet<WasteCategory>()) }
    val draft = RecyclePointDraft(
        name = name,
        location = location,
        type = type,
        acceptedCategories = categories,
        note = note,
    )

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text(stringResource(R.string.recycle_map_add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(RecyclePointPolicy.NAME_MAX_LENGTH) },
                    label = { Text(stringResource(R.string.recycle_map_add_name)) },
                    placeholder = { Text(stringResource(R.string.recycle_map_add_name_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    RecyclePointType.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = type == option,
                            onClick = { type = option },
                            shape = SegmentedButtonDefaults.itemShape(index, RecyclePointType.entries.size),
                        ) { Text(stringResource(option.labelRes())) }
                    }
                }
                Text(
                    text = stringResource(R.string.recycle_map_add_accepts),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    RecyclePointPolicy.selectableCategories.forEach { category ->
                        val chosen = category in categories
                        FilterChip(
                            selected = chosen,
                            onClick = { categories = if (chosen) categories - category else categories + category },
                            label = { Text(stringResource(category.displayNameRes())) },
                        )
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(RecyclePointPolicy.NOTE_MAX_LENGTH) },
                    label = { Text(stringResource(R.string.recycle_map_add_note)) },
                    placeholder = { Text(stringResource(R.string.recycle_map_add_note_hint)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.recycle_map_add_review_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (failure != null) {
                    Text(
                        text = stringResource(failure.messageRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(draft) },
                enabled = !submitting && RecyclePointPolicy.isValid(draft),
            ) {
                if (submitting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.recycle_map_add_submit))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) {
                Text(stringResource(R.string.recycle_map_cancel))
            }
        },
    )
}

@Composable
private fun formatDistance(meters: Double): String =
    if (meters < 1000) {
        stringResource(R.string.recycle_map_distance_m, (meters / 10).roundToInt() * 10)
    } else {
        stringResource(R.string.recycle_map_distance_km, meters / 1000)
    }

/**
 * Walking directions in Google Maps -- the app if installed, the website
 * otherwise. The universal URL needs no API key. Coordinates are formatted
 * with [Locale.ROOT]: a device in a decimal-comma locale would otherwise
 * produce "3,139" and send Maps to the wrong place.
 */
internal fun directionsUrl(destination: GeoCoordinate): String =
    String.format(
        Locale.ROOT,
        "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f&travelmode=walking",
        destination.latitude,
        destination.longitude,
    )

private fun RecyclePointType.labelRes(): Int = when (this) {
    RecyclePointType.CENTRE -> R.string.recycle_map_type_centre
    RecyclePointType.BIN -> R.string.recycle_map_type_bin
}

private fun RecyclePointFailure.messageRes(): Int = when (this) {
    RecyclePointFailure.NETWORK -> R.string.recycle_map_error_network
    RecyclePointFailure.ACCESS_DENIED -> R.string.recycle_map_error_denied
    RecyclePointFailure.SIGN_IN_REQUIRED -> R.string.recycle_map_error_sign_in
    RecyclePointFailure.CONFIGURATION -> R.string.recycle_map_error_configuration
    RecyclePointFailure.UNKNOWN -> R.string.recycle_map_error_unknown
}

/** Below this, a pan is fine-tuning the view, not looking somewhere else. */
private const val MIN_SEARCH_DRIFT_METERS = 800.0
