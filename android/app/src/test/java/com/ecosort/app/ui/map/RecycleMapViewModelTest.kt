package com.ecosort.app.ui.map

import com.ecosort.app.MainDispatcherRule
import com.ecosort.app.data.FakeAuthRepository
import com.ecosort.app.data.FakeRecyclePointRepository
import com.ecosort.app.data.RecyclePointException
import com.ecosort.app.data.RecyclePointFailure
import com.ecosort.app.data.location.FakeLocationProvider
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePoint
import com.ecosort.app.model.RecyclePointDraft
import com.ecosort.app.model.RecyclePointSource
import com.ecosort.app.model.RecyclePointStatus
import com.ecosort.app.model.RecyclePointType
import com.ecosort.app.model.WasteCategory
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecycleMapViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeRecyclePointRepository()
    private val location = FakeLocationProvider()
    private val auth = FakeAuthRepository()

    private val campus = GeoCoordinate(3.0640, 101.6007)

    private val alice = EcoSortUser(uid = "alice", email = "alice@example.com", displayName = "Alice", isAnonymous = false)

    private fun point(
        id: String,
        latitude: Double,
        longitude: Double,
        categories: Set<WasteCategory> = setOf(WasteCategory.PAPER),
        status: RecyclePointStatus = RecyclePointStatus.APPROVED,
        createdBy: String? = null,
    ) = RecyclePoint(
        id = id,
        name = "Point $id",
        location = GeoCoordinate(latitude, longitude),
        type = RecyclePointType.BIN,
        acceptedCategories = categories,
        status = status,
        source = if (createdBy == null) RecyclePointSource.OSM else RecyclePointSource.COMMUNITY,
        createdBy = createdBy,
    )

    private fun draft(name: String = "Block B bins") = RecyclePointDraft(
        name = name,
        location = campus,
        type = RecyclePointType.BIN,
        acceptedCategories = setOf(WasteCategory.GLASS),
    )

    private fun viewModel() = RecycleMapViewModel(
        recyclePointRepository = repository,
        locationProvider = location,
        authRepository = auth,
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    @Test
    fun grantedLocationSearchesAroundTheUserNearestFirst() {
        location.location = campus
        repository.points += point("mall", 3.0733, 101.6071) // ~1.3 km
        repository.points += point("ss15", 3.0760, 101.5870) // ~2 km
        repository.points += point("klcc", 3.1579, 101.7123) // ~16 km, outside 10 km

        val vm = viewModel()
        vm.onLocationPermissionResult(true)

        val state = vm.uiState.value
        assertEquals(LocationStatus.FOUND, state.locationStatus)
        assertEquals(campus, state.userLocation)
        assertEquals(listOf("mall", "ss15"), state.points.map { it.point.id })
        assertTrue(state.points[0].distanceMeters < state.points[1].distanceMeters)
        assertEquals(campus, state.cameraFocus?.target)
        assertTrue(state.distancesFromUser)
    }

    @Test
    fun deniedLocationFallsBackToTheDefaultArea() {
        val vm = viewModel()
        vm.onLocationPermissionResult(false)

        val state = vm.uiState.value
        assertEquals(LocationStatus.DENIED, state.locationStatus)
        assertEquals(RecycleMapViewModel.DEFAULT_CENTER, repository.nearbyRequests.first().first)
        assertEquals(0, location.calls)
        assertFalse(state.distancesFromUser)
    }

    @Test
    fun noFixIsReportedAndStillSearchesTheDefaultArea() {
        location.location = null
        val vm = viewModel()
        vm.onLocationPermissionResult(true)

        assertEquals(LocationStatus.UNAVAILABLE, vm.uiState.value.locationStatus)
        assertEquals(RecycleMapViewModel.DEFAULT_CENTER, repository.nearbyRequests.first().first)
    }

    @Test
    fun anEmptyFirstSearchWidensOnceToTheMaximumRadius() {
        location.location = campus
        repository.points += point("klcc", 3.1579, 101.7123) // ~16 km

        val vm = viewModel()
        vm.onLocationPermissionResult(true)

        assertEquals(
            listOf(RecycleMapViewModel.DEFAULT_RADIUS_METERS, RecycleMapViewModel.MAX_RADIUS_METERS),
            repository.nearbyRequests.map { it.second },
        )
        assertEquals(listOf("klcc"), vm.uiState.value.points.map { it.point.id })
        assertEquals(RecycleMapViewModel.MAX_RADIUS_METERS, vm.uiState.value.searchRadiusMeters, 0.0)
    }

    @Test
    fun searchThisAreaClampsTheRadiusAndNeverWidens() {
        location.location = campus
        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        repository.nearbyRequests.clear()

        val elsewhere = GeoCoordinate(5.4164, 100.3327)
        vm.searchArea(elsewhere, radiusMeters = 400_000.0)
        vm.searchArea(elsewhere, radiusMeters = 10.0)

        assertEquals(
            listOf(RecycleMapViewModel.MAX_RADIUS_METERS, RecycleMapViewModel.MIN_RADIUS_METERS),
            repository.nearbyRequests.map { it.second },
        )
        assertEquals(elsewhere, vm.uiState.value.searchCenter)
    }

    @Test
    fun reportingTheSamePermissionAgainDoesNotLocateAgain() {
        location.location = campus
        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        vm.onLocationPermissionResult(true)

        assertEquals(1, location.calls)
    }

    @Test
    fun aCategoryFilterHidesOtherStreamsButKeepsUnlistedPoints() {
        location.location = campus
        repository.points += point("paper", 3.065, 101.601, setOf(WasteCategory.PAPER))
        repository.points += point("glass", 3.066, 101.601, setOf(WasteCategory.GLASS))
        repository.points += point("unlisted", 3.067, 101.601, emptySet())
        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        vm.selectPoint("paper")

        vm.setCategoryFilter(WasteCategory.GLASS)

        val state = vm.uiState.value
        assertEquals(listOf("glass", "unlisted"), state.visiblePoints.map { it.point.id })
        assertNull("a hidden point cannot stay selected", state.selectedPointId)
    }

    @Test
    fun arrivingFromAGuideFiltersToItsStreamAndDropsAnEarlierSelection() {
        location.location = campus
        repository.points += point("plastic", 3.065, 101.601, setOf(WasteCategory.PLASTIC, WasteCategory.PAPER))
        repository.points += point("paper", 3.066, 101.601, setOf(WasteCategory.PAPER))
        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        vm.selectPoint("plastic")

        vm.showPointsFor(WasteCategory.PLASTIC)

        val state = vm.uiState.value
        assertEquals(WasteCategory.PLASTIC, state.categoryFilter)
        assertEquals(listOf("plastic"), state.visiblePoints.map { it.point.id })
        // Even a selection that passes the filter goes: the panel should offer
        // "Go to nearest" for the item, not a card left over from earlier.
        assertNull(state.selectedPointId)

        vm.selectNearest()
        assertEquals("plastic", vm.uiState.value.selectedPointId)
    }

    @Test
    fun selectNearestPicksTheClosestVisiblePointAndMovesTheCamera() {
        location.location = campus
        repository.points += point("near-paper", 3.0645, 101.6010, setOf(WasteCategory.PAPER))
        repository.points += point("far-glass", 3.0700, 101.6010, setOf(WasteCategory.GLASS))
        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        val before = vm.uiState.value.cameraFocus!!.serial

        vm.selectNearest()
        assertEquals("near-paper", vm.uiState.value.selectedPointId)

        vm.setCategoryFilter(WasteCategory.GLASS)
        vm.selectNearest()
        val state = vm.uiState.value
        assertEquals("far-glass", state.selectedPointId)
        assertEquals(GeoCoordinate(3.0700, 101.6010), state.cameraFocus?.target)
        assertNotEquals(before, state.cameraFocus?.serial)
    }

    @Test
    fun aSignedInUsersPendingSubmissionsShowAlongsideApprovedPoints() {
        auth.setAuthenticated(alice)
        location.location = campus
        repository.points += point("approved", 3.065, 101.601)
        repository.points += point("mine", 3.066, 101.601, status = RecyclePointStatus.PENDING, createdBy = "alice")
        repository.points += point("bobs", 3.067, 101.601, status = RecyclePointStatus.PENDING, createdBy = "bob")

        val vm = viewModel()
        vm.onLocationPermissionResult(true)

        assertEquals(setOf("approved", "mine"), vm.uiState.value.points.map { it.point.id }.toSet())
    }

    @Test
    fun failingToLoadOwnSubmissionsDoesNotHideApprovedPoints() {
        auth.setAuthenticated(alice)
        location.location = campus
        repository.points += point("approved", 3.065, 101.601)
        repository.submittedByError = RecyclePointException(RecyclePointFailure.ACCESS_DENIED, RuntimeException())

        val vm = viewModel()
        vm.onLocationPermissionResult(true)

        assertEquals(listOf("approved"), vm.uiState.value.points.map { it.point.id })
        assertNull(vm.uiState.value.failure)
    }

    @Test
    fun aFailedSearchSurfacesItsFailureAndRetryRecovers() {
        location.location = campus
        repository.points += point("approved", 3.065, 101.601)
        repository.nextFetchError = RecyclePointException(RecyclePointFailure.NETWORK, RuntimeException())

        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        assertEquals(RecyclePointFailure.NETWORK, vm.uiState.value.failure)
        assertFalse(vm.uiState.value.isLoading)

        vm.retry()
        assertNull(vm.uiState.value.failure)
        assertEquals(listOf("approved"), vm.uiState.value.points.map { it.point.id })
    }

    @Test
    fun guestsAndAnonymousSessionsCannotSubmit() {
        val vm = viewModel()
        assertFalse(vm.uiState.value.canSubmitPoints)
        vm.submitPoint(draft())
        assertEquals(SubmissionState.Failed(RecyclePointFailure.SIGN_IN_REQUIRED), vm.uiState.value.submission)

        auth.setAnonymous()
        assertFalse(vm.uiState.value.canSubmitPoints)
        vm.dismissSubmission()
        vm.submitPoint(draft())
        assertEquals(SubmissionState.Failed(RecyclePointFailure.SIGN_IN_REQUIRED), vm.uiState.value.submission)
        assertTrue(repository.submissions.isEmpty())
    }

    @Test
    fun aSubmittedPointAppearsSelectedAndApprovedAtOnce() {
        auth.setAuthenticated(alice)
        location.location = campus
        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        assertTrue(vm.uiState.value.canSubmitPoints)

        vm.submitPoint(draft())

        val state = vm.uiState.value
        val submitted = state.selectedPoint!!.point
        assertEquals(SubmissionState.Submitted(submitted.id), state.submission)
        assertEquals(RecyclePointStatus.APPROVED, submitted.status)
        assertEquals("alice", repository.submissions.single().first)
        assertEquals(campus, state.cameraFocus?.target)
    }

    @Test
    fun anInvalidDraftIsNeverSent() {
        auth.setAuthenticated(alice)
        val vm = viewModel()
        vm.submitPoint(draft(name = " "))
        assertTrue(repository.submissions.isEmpty())
        assertEquals(SubmissionState.Idle, vm.uiState.value.submission)
    }

    @Test
    fun aFailedSubmissionKeepsItsReason() {
        auth.setAuthenticated(alice)
        repository.nextSubmitError = RecyclePointException(RecyclePointFailure.NETWORK, RuntimeException())
        val vm = viewModel()

        vm.submitPoint(draft())

        assertEquals(SubmissionState.Failed(RecyclePointFailure.NETWORK), vm.uiState.value.submission)
    }

    @Test
    fun signingInAfterTheFirstSearchBringsInOwnPendingPoints() {
        location.location = campus
        repository.points += point("mine", 3.066, 101.601, status = RecyclePointStatus.PENDING, createdBy = "alice")
        val vm = viewModel()
        vm.onLocationPermissionResult(true)
        assertTrue(vm.uiState.value.points.isEmpty())

        auth.setAuthenticated(alice)

        assertEquals(listOf("mine"), vm.uiState.value.points.map { it.point.id })
    }

    @Test
    fun directionsUrlUsesADecimalPointInEveryLocale() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals(
                "https://www.google.com/maps/dir/?api=1&destination=3.064000,101.600700&travelmode=walking",
                directionsUrl(campus),
            )
        } finally {
            Locale.setDefault(original)
        }
    }

    /** However many times the map has been panned round the world, either way. */
    @Test
    fun wrapLongitudeAlwaysLandsInsideTheValidRange() {
        assertEquals(101.6, 101.6.wrapLongitude(), 1e-9)
        assertEquals(-170.0, 190.0.wrapLongitude(), 1e-9)
        assertEquals(170.0, (-190.0).wrapLongitude(), 1e-9)
        assertEquals(20.0, (-700.0).wrapLongitude(), 1e-9)
        assertEquals(-20.0, 700.0.wrapLongitude(), 1e-9)
        assertEquals(-180.0, 180.0.wrapLongitude(), 1e-9)
        for (longitude in -2000..2000 step 37) {
            // Constructing it is the assertion: GeoCoordinate rejects anything out of range.
            GeoCoordinate(0.0, longitude.toDouble().wrapLongitude())
        }
    }
}
