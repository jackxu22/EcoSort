package com.ecosort.app.ui.map

import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePointStatus
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.toBool
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * The MapLibre map itself, wrapped for Compose. Deliberately dumb: it draws
 * what it is given and reports taps and camera moves; every decision lives in
 * [RecycleMapViewModel].
 *
 * Markers are a GeoJSON source drawn by a circle layer rather than MapLibre's
 * legacy `Marker` annotations, which are deprecated -- and a data-driven layer
 * restyles a selected or pending point by changing one property, not by
 * removing and re-adding a view.
 *
 * Marker colours are fixed rather than themed: the base map is the same light
 * style in dark mode too, so a colour that followed the theme would be wrong
 * on it (the same reasoning as `DisposalBin.tagColor()`).
 */
@Composable
fun RecycleMapView(
    points: List<NearbyRecyclePoint>,
    selectedPointId: String?,
    userLocation: GeoCoordinate?,
    cameraFocus: CameraFocus?,
    onPointClick: (String) -> Unit,
    onMapClick: () -> Unit,
    onCameraIdle: (center: GeoCoordinate, radiusMeters: Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tapSlopPx = with(LocalDensity.current) { TAP_SLOP_DP * density }

    val currentOnPointClick by rememberUpdatedState(onPointClick)
    val currentOnMapClick by rememberUpdatedState(onMapClick)
    val currentOnCameraIdle by rememberUpdatedState(onCameraIdle)

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    val mapView = remember {
        // Must run before the first MapView is constructed.
        MapLibre.getInstance(context)
        // TextureView rather than the default SurfaceView, so the map clips to
        // the card's rounded corners and composes under Compose overlays.
        val options = MapLibreMapOptions.createFromAttributes(context).textureMode(true)
        MapView(context, options).apply {
            onCreate(null)
            getMapAsync { mapLibreMap ->
                mapLibreMap.uiSettings.isRotateGesturesEnabled = false
                mapLibreMap.uiSettings.isTiltGesturesEnabled = false
                mapLibreMap.setStyle(
                    Style.Builder()
                        .fromUri(STYLE_URL)
                        .withSource(GeoJsonSource(POINTS_SOURCE))
                        .withSource(GeoJsonSource(USER_SOURCE))
                        .withLayer(userHaloLayer())
                        .withLayer(userDotLayer())
                        .withLayer(pointsLayer()),
                ) { loaded -> style = loaded }
                mapLibreMap.addOnMapClickListener { latLng ->
                    val screen = mapLibreMap.projection.toScreenLocation(latLng)
                    val area = RectF(
                        screen.x - tapSlopPx, screen.y - tapSlopPx,
                        screen.x + tapSlopPx, screen.y + tapSlopPx,
                    )
                    val hit = mapLibreMap.queryRenderedFeatures(area, POINTS_LAYER)
                        .firstNotNullOfOrNull { it.getStringProperty(PROP_ID) }
                    if (hit != null) currentOnPointClick(hit) else currentOnMapClick()
                    true
                }
                mapLibreMap.addOnCameraIdleListener {
                    val target = mapLibreMap.cameraPosition.target ?: return@addOnCameraIdleListener
                    val corner = mapLibreMap.projection.visibleRegion.farRight ?: return@addOnCameraIdleListener
                    // A throw in here is a crash: this runs on the map's own callback.
                    if (!target.latitude.isFinite() || !target.longitude.isFinite()) return@addOnCameraIdleListener
                    val center = GeoCoordinate(target.latitude.coerceIn(-90.0, 90.0), target.longitude.wrapLongitude())
                    currentOnCameraIdle(center, target.distanceTo(corner))
                }
                map = mapLibreMap
            }
        }
    }

    // MapView needs every lifecycle callback forwarded, and onDestroy when it
    // leaves the composition -- switching tabs disposes it.
    DisposableEffect(lifecycle, mapView) {
        var resumed = false
        var started = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { mapView.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(style, points, selectedPointId) {
        val source = style?.getSourceAs<GeoJsonSource>(POINTS_SOURCE) ?: return@LaunchedEffect
        val features = points.map { nearby ->
            val point = nearby.point
            Feature.fromGeometry(Point.fromLngLat(point.location.longitude, point.location.latitude)).apply {
                addStringProperty(PROP_ID, point.id)
                addBooleanProperty(PROP_PENDING, point.status == RecyclePointStatus.PENDING)
                addBooleanProperty(PROP_SELECTED, point.id == selectedPointId)
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(style, userLocation) {
        val source = style?.getSourceAs<GeoJsonSource>(USER_SOURCE) ?: return@LaunchedEffect
        val features = listOfNotNull(
            userLocation?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) },
        )
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    // The first focus (the user's position, or the default area) snaps; later
    // ones -- "nearest", a selected marker -- animate so the move is legible.
    var hasFocused by remember { mutableStateOf(false) }
    LaunchedEffect(map, cameraFocus?.serial) {
        val target = map ?: return@LaunchedEffect
        val focus = cameraFocus ?: return@LaunchedEffect
        val update = CameraUpdateFactory.newLatLngZoom(
            LatLng(focus.target.latitude, focus.target.longitude),
            focus.zoom,
        )
        if (hasFocused) target.animateCamera(update, CAMERA_ANIMATION_MS) else target.moveCamera(update)
        hasFocused = true
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/**
 * Folds a longitude into `[-180, 180)`. MapLibre does not wrap the camera's
 * own: panning on past the antimeridian keeps counting, so after enough laps
 * of a zoomed-out map it can be any multiple of 360 away. The inner `%` is
 * what makes that safe in both directions -- Kotlin's keeps the sign of the
 * dividend, so without it anything below -540 came out below -180, which
 * [GeoCoordinate] rejects.
 */
internal fun Double.wrapLongitude(): Double = ((this % 360.0) + 540.0) % 360.0 - 180.0

private fun pointsLayer() = CircleLayer(POINTS_LAYER, POINTS_SOURCE).withProperties(
    circleColor(
        switchCase(
            toBool(get(PROP_PENDING)), color(PENDING_COLOR),
            color(APPROVED_COLOR),
        ),
    ),
    circleRadius(switchCase(eq(get(PROP_SELECTED), literal(true)), literal(11f), literal(7.5f))),
    circleStrokeColor(MARKER_STROKE_COLOR),
    circleStrokeWidth(switchCase(eq(get(PROP_SELECTED), literal(true)), literal(3.5f), literal(2f))),
)

private fun userHaloLayer() = CircleLayer(USER_HALO_LAYER, USER_SOURCE).withProperties(
    circleColor(USER_COLOR),
    circleOpacity(0.18f),
    circleRadius(18f),
)

private fun userDotLayer() = CircleLayer(USER_DOT_LAYER, USER_SOURCE).withProperties(
    circleColor(USER_COLOR),
    circleRadius(7f),
    circleStrokeColor(MARKER_STROKE_COLOR),
    circleStrokeWidth(2.5f),
)

/**
 * OpenFreeMap's "liberty" style: OpenStreetMap vector tiles with no API key,
 * no account and no request quota. Its attribution ships in the style and
 * MapLibre shows it behind the (i) button.
 */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

private const val POINTS_SOURCE = "recycle-points"
private const val POINTS_LAYER = "recycle-points-circles"
private const val USER_SOURCE = "user-location"
private const val USER_HALO_LAYER = "user-location-halo"
private const val USER_DOT_LAYER = "user-location-dot"

private const val PROP_ID = "id"
private const val PROP_PENDING = "pending"
private const val PROP_SELECTED = "selected"

/** The app's forest primary. */
private const val APPROVED_COLOR = 0xFF2D6A4F.toInt()

/** Amber: "not confirmed yet", distinct from every approved marker. */
private const val PENDING_COLOR = 0xFFE09F3E.toInt()
private const val USER_COLOR = 0xFF1A73E8.toInt()
private const val MARKER_STROKE_COLOR = 0xFFFFFFFF.toInt()

private const val TAP_SLOP_DP = 14f
private const val CAMERA_ANIMATION_MS = 600
