package com.ecosort.app.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.data.RecyclePointException
import com.ecosort.app.data.RecyclePointFailure
import com.ecosort.app.data.RecyclePointRepository
import com.ecosort.app.data.location.LocationProvider
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePoint
import com.ecosort.app.model.RecyclePointDraft
import com.ecosort.app.model.RecyclePointPolicy
import com.ecosort.app.model.WasteCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A point with its distance from wherever "nearest" is measured from. */
data class NearbyRecyclePoint(val point: RecyclePoint, val distanceMeters: Double)

/** How far the map got with the device's own position. */
enum class LocationStatus {
    /** Permission not resolved yet this session. */
    UNKNOWN,
    LOCATING,
    FOUND,

    /** Permission granted, but no fix (location off, no Play services). */
    UNAVAILABLE,
    DENIED,
}

/**
 * A request for the map to move its camera. [serial] changes on every
 * request, so asking twice for the same place (tapping "nearest" again after
 * panning away) still moves the camera.
 */
data class CameraFocus(val target: GeoCoordinate, val zoom: Double, val serial: Int)

sealed interface SubmissionState {
    data object Idle : SubmissionState
    data object Submitting : SubmissionState
    data class Submitted(val pointId: String) : SubmissionState
    data class Failed(val failure: RecyclePointFailure) : SubmissionState
}

data class RecycleMapUiState(
    val locationStatus: LocationStatus = LocationStatus.UNKNOWN,
    val userLocation: GeoCoordinate? = null,
    /** Where the last search was centred: the user, or wherever they panned to. */
    val searchCenter: GeoCoordinate = RecycleMapViewModel.DEFAULT_CENTER,
    val searchRadiusMeters: Double = RecycleMapViewModel.DEFAULT_RADIUS_METERS,
    /** Everything the last search found, nearest first. */
    val points: List<NearbyRecyclePoint> = emptyList(),
    val categoryFilter: WasteCategory? = null,
    val selectedPointId: String? = null,
    val isLoading: Boolean = false,
    val hasSearched: Boolean = false,
    val failure: RecyclePointFailure? = null,
    val cameraFocus: CameraFocus? = null,
    /**
     * Adding a point needs a permanent account: anonymous sessions are
     * throwaway, so a submission from one could never be traced back to
     * anyone. The security rules enforce the same.
     */
    val canSubmitPoints: Boolean = false,
    val submission: SubmissionState = SubmissionState.Idle,
) {
    /** [points] under the current category filter, still nearest first. */
    val visiblePoints: List<NearbyRecyclePoint>
        get() = points.filter { it.point.accepts(categoryFilter) }

    val selectedPoint: NearbyRecyclePoint?
        get() = points.firstOrNull { it.point.id == selectedPointId }

    /** Only "nearest" when measured from the user; otherwise from the search centre. */
    val distancesFromUser: Boolean get() = userLocation != null
}

/**
 * The recycle map (2D): approved points around the user, any of their own
 * that are hidden, a category filter, "go to nearest", and submitting a new
 * point.
 *
 * Turn-by-turn directions are not built here -- the screen hands the chosen
 * point to Google Maps (or a browser), which already does routing well.
 */
class RecycleMapViewModel(
    private val recyclePointRepository: RecyclePointRepository,
    private val locationProvider: LocationProvider,
    private val authRepository: AuthRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RecycleMapUiState())
    val uiState: StateFlow<RecycleMapUiState> = _uiState.asStateFlow()

    private var permissionHandled: Boolean? = null
    private var searchJob: Job? = null
    private var lastSearchWidens = false
    private var cameraSerial = 0
    private var currentUser: EcoSortUser? = authRepository.currentUser

    init {
        _uiState.update { it.copy(canSubmitPoints = currentUser.canSubmit()) }
        viewModelScope.launch {
            authRepository.authState.collect { authState ->
                // Loading is "not resolved yet", not "signed out".
                if (authState is AuthState.Loading) return@collect
                val user = (authState as? AuthState.Authenticated)?.user
                val changedAccount = user?.uid != currentUser?.uid
                currentUser = user
                _uiState.update { it.copy(canSubmitPoints = user.canSubmit()) }
                // Someone signed in (or out) from the login screen pushed on top
                // of the map: their own pending points appear or go.
                val state = _uiState.value
                if (changedAccount && state.hasSearched) {
                    search(state.searchCenter, state.searchRadiusMeters, widenIfEmpty = false)
                }
            }
        }
    }

    /**
     * The screen reports the permission outcome every time it is composed;
     * only a change is acted on, so coming back to the tab does not locate
     * and search all over again.
     */
    fun onLocationPermissionResult(granted: Boolean) {
        if (permissionHandled == granted) return
        permissionHandled = granted
        if (granted) {
            locate()
        } else {
            _uiState.update { it.copy(locationStatus = LocationStatus.DENIED) }
            if (!_uiState.value.hasSearched) {
                focusCamera(DEFAULT_CENTER, OVERVIEW_ZOOM)
                search(DEFAULT_CENTER, DEFAULT_RADIUS_METERS, widenIfEmpty = true)
            }
        }
    }

    /** Gets a fresh fix and searches around it; also the "my location" button. */
    fun locate() {
        _uiState.update { it.copy(locationStatus = LocationStatus.LOCATING) }
        viewModelScope.launch(ioDispatcher) {
            val location = try {
                locationProvider.currentLocation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (location == null) {
                _uiState.update { it.copy(locationStatus = LocationStatus.UNAVAILABLE) }
                if (!_uiState.value.hasSearched) {
                    focusCamera(DEFAULT_CENTER, OVERVIEW_ZOOM)
                    search(DEFAULT_CENTER, DEFAULT_RADIUS_METERS, widenIfEmpty = true)
                }
                return@launch
            }
            _uiState.update { it.copy(locationStatus = LocationStatus.FOUND, userLocation = location) }
            focusCamera(location, USER_ZOOM)
            search(location, DEFAULT_RADIUS_METERS, widenIfEmpty = true)
        }
    }

    /**
     * The "Search this area" button: re-runs the query around wherever the
     * user panned the map. [radiusMeters] is clamped so a zoomed-out map
     * cannot ask for the whole country.
     */
    fun searchArea(center: GeoCoordinate, radiusMeters: Double) {
        search(center, radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS), widenIfEmpty = false)
    }

    /** Repeats the last search exactly, including whether it may widen. */
    fun retry() {
        val state = _uiState.value
        search(state.searchCenter, state.searchRadiusMeters, widenIfEmpty = lastSearchWidens)
    }

    fun setCategoryFilter(category: WasteCategory?) {
        _uiState.update { state ->
            val keepsSelection = state.selectedPoint?.point?.accepts(category) == true
            state.copy(
                categoryFilter = category,
                selectedPointId = state.selectedPointId.takeIf { keepsSelection },
            )
        }
    }

    /**
     * Arriving from a Trashpedia guide's "Find where to recycle": filter to
     * that item's stream and drop any earlier selection, so the panel offers
     * "Go to nearest" for exactly the thing in the user's hand.
     */
    fun showPointsFor(category: WasteCategory) {
        _uiState.update { it.copy(categoryFilter = category, selectedPointId = null) }
    }

    fun selectPoint(pointId: String?) {
        _uiState.update { it.copy(selectedPointId = pointId) }
        val point = _uiState.value.selectedPoint ?: return
        focusCamera(point.point.location, POINT_ZOOM)
    }

    /** Selects the nearest point that passes the filter, if there is one. */
    fun selectNearest() {
        val nearest = _uiState.value.visiblePoints.firstOrNull() ?: return
        selectPoint(nearest.point.id)
    }

    fun submitPoint(draft: RecyclePointDraft) {
        val user = currentUser
        if (!user.canSubmit() || user == null) {
            _uiState.update { it.copy(submission = SubmissionState.Failed(RecyclePointFailure.SIGN_IN_REQUIRED)) }
            return
        }
        if (!RecyclePointPolicy.isValid(draft) || _uiState.value.submission == SubmissionState.Submitting) return
        _uiState.update { it.copy(submission = SubmissionState.Submitting) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val point = recyclePointRepository.submit(user.uid, draft)
                _uiState.update { state ->
                    val withNew = (state.points.map { it.point }.filterNot { it.id == point.id } + point)
                    state.copy(
                        points = withNew.sortedByDistanceFrom(state.userLocation ?: state.searchCenter),
                        selectedPointId = point.id,
                        submission = SubmissionState.Submitted(point.id),
                    )
                }
                focusCamera(point.location, POINT_ZOOM)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { it.copy(submission = SubmissionState.Failed(failureOf(error))) }
            }
        }
    }

    fun dismissSubmission() {
        _uiState.update { it.copy(submission = SubmissionState.Idle) }
    }

    /**
     * One search. [widenIfEmpty] is for the automatic first search: if
     * nothing is within [DEFAULT_RADIUS_METERS] it tries [MAX_RADIUS_METERS]
     * once, so "nearest" has an answer outside the city too. A search the
     * user asked for over a specific area keeps that area.
     */
    private fun search(center: GeoCoordinate, radiusMeters: Double, widenIfEmpty: Boolean) {
        searchJob?.cancel()
        lastSearchWidens = widenIfEmpty
        // Recorded up front so a failed search is retried where it was asked for.
        _uiState.update {
            it.copy(isLoading = true, failure = null, searchCenter = center, searchRadiusMeters = radiusMeters)
        }
        searchJob = viewModelScope.launch(ioDispatcher) {
            try {
                var radius = radiusMeters
                var found = recyclePointRepository.fetchNearby(center, radius)
                if (found.isEmpty() && widenIfEmpty && radius < MAX_RADIUS_METERS) {
                    radius = MAX_RADIUS_METERS
                    found = recyclePointRepository.fetchNearby(center, radius)
                }
                val own = ownSubmissions()
                // The author's copy wins: it is the one that can still be pending.
                val merged = (found.filterNot { point -> own.any { it.id == point.id } } + own)
                _uiState.update { state ->
                    val sorted = merged.sortedByDistanceFrom(state.userLocation ?: center)
                    state.copy(
                        searchRadiusMeters = radius,
                        points = sorted,
                        selectedPointId = state.selectedPointId.takeIf { id -> sorted.any { it.point.id == id } },
                        isLoading = false,
                        hasSearched = true,
                        failure = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, hasSearched = true, failure = failureOf(error))
                }
            }
        }
    }

    /**
     * The signed-in user's own submissions. A failure here only costs their
     * pending markers, never the approved points everyone else sees.
     */
    private suspend fun ownSubmissions(): List<RecyclePoint> {
        val user = currentUser?.takeIf { it.canSubmit() } ?: return emptyList()
        return try {
            recyclePointRepository.fetchSubmittedBy(user.uid)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun focusCamera(target: GeoCoordinate, zoom: Double) {
        cameraSerial += 1
        val focus = CameraFocus(target, zoom, cameraSerial)
        _uiState.update { it.copy(cameraFocus = focus) }
    }

    private fun failureOf(error: Exception): RecyclePointFailure =
        (error as? RecyclePointException)?.failure ?: RecyclePointFailure.UNKNOWN

    companion object {
        /**
         * Where the map opens when the device's position is unknown: central
         * Kuala Lumpur, where the team and the demo are.
         */
        val DEFAULT_CENTER = GeoCoordinate(3.1390, 101.6869)

        const val DEFAULT_RADIUS_METERS = 10_000.0
        const val MIN_RADIUS_METERS = 1_000.0
        const val MAX_RADIUS_METERS = 50_000.0

        const val OVERVIEW_ZOOM = 11.0
        const val USER_ZOOM = 13.5
        const val POINT_ZOOM = 15.5

        private fun EcoSortUser?.canSubmit(): Boolean = this != null && !isAnonymous

        private fun List<RecyclePoint>.sortedByDistanceFrom(origin: GeoCoordinate): List<NearbyRecyclePoint> =
            map { NearbyRecyclePoint(it, it.location.distanceMetersTo(origin)) }.sortedBy { it.distanceMeters }

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                RecycleMapViewModel(
                    recyclePointRepository = app.container.recyclePointRepository,
                    locationProvider = app.container.locationProvider,
                    authRepository = app.container.authRepository,
                )
            }
        }
    }
}
