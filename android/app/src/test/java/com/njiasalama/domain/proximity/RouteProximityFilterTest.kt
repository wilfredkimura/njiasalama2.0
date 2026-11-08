package com.njiasalama.domain.proximity

import com.google.android.gms.maps.model.LatLng
import com.njiasalama.domain.model.DangerPin
import com.njiasalama.domain.model.HazardType
import com.njiasalama.domain.model.Route
import com.njiasalama.domain.model.SurfaceType
import org.junit.Assert.*
import org.junit.Test

class RouteProximityFilterTest {

    private val routePoints = listOf(
        com.njiasalama.domain.model.RoutePoint(0.0, 0.0),
        com.njiasalama.domain.model.RoutePoint(0.001, 0.0), // ~111m North
        com.njiasalama.domain.model.RoutePoint(0.001, 0.001) // ~111m North, ~100m East
    )

    private val testRoute = Route(
        id = "route-1",
        name = "Test Route",
        points = routePoints,
        surfaceType = SurfaceType.ROAD,
        distanceKm = 0.25,
        dangerPins = emptyList()
    )

    private val samplePin = DangerPin(
        id = "pin-1",
        title = "Severe Pothole",
        description = "Deep crater in bike lane",
        type = HazardType.POTHOLE,
        latitude = 0.0005, // ~55m North (on route)
        longitude = 0.0,
        reportedBy = "Tester",
        imageUrl = null
    )

    @Test
    fun test_onRoute_when_on_route_returns_true() {
        val currentLoc = LatLng(0.0, 0.0) // Start of route
        val result = RouteProximityFilter.isOnRoute(currentLoc, testRoute, thresholdMeters = 50.0)
        assertTrue(result)
    }

    @Test
    fun test_onRoute_when_off_route_returns_false() {
        val currentLoc = LatLng(0.0001, 0.001) // ~100m East of route
        val result = RouteProximityFilter.isOnRoute(currentLoc, testRoute, thresholdMeters = 50.0)
        assertFalse(result)
    }

    @Test
    fun test_onRoute_when_off_route_with_larger_threshold_returns_true() {
        val currentLoc = LatLng(0.0001, 0.001) // ~100m East
        val result = RouteProximityFilter.isOnRoute(currentLoc, testRoute, thresholdMeters = 150.0)
        assertTrue(result)
    }

    @Test
    fun test_filterPinsNearRoute_includes_pins_on_route() {
        val pins = listOf(samplePin) // ~55m North, on route
        val result = RouteProximityFilter.filterPinsNearRoute(pins, testRoute, thresholdMeters = 100.0)
        assertEquals(1, result.size)
        assertEquals("pin-1", result[0].id)
    }

    @Test
    fun test_filterPinsNearRoute_excludes_pins_off_route() {
        val offRoutePin = DangerPin(
            id = "pin-2",
            title = "Off Route Hazard",
            description = "Far from route",
            type = HazardType.POTHOLE,
            latitude = 0.01, // ~1.1km North
            longitude = 0.01, // ~1.1km East
            reportedBy = "Tester",
            imageUrl = null
        )
        val result = RouteProximityFilter.filterPinsNearRoute(listOf(offRoutePin), testRoute, thresholdMeters = 100.0)
        assertTrue(result.isEmpty())
    }

    @Test
    fun test_evaluateRouteHazard_returns_alert_with_route_source() {
        val currentLoc = LatLng(0.0, 0.0)
        val speedMps = 5.0f
        val bearing = 0.0f // Heading North

        val alert = RouteProximityFilter.evaluateRouteHazard(
            currentLocation = currentLoc,
            currentSpeedMps = speedMps,
            currentBearing = bearing,
            route = testRoute,
            pins = listOf(samplePin)
        )

        assertNotNull(alert)
        assertEquals(HazardSource.ROUTE, alert!!.source)
        assertEquals(ProximityAlertLevel.NOTICE, alert.level)
    }

    @Test
    fun test_evaluateRouteHazard_returns_null_when_no_pins() {
        val currentLoc = LatLng(0.0, 0.0)
        val alert = RouteProximityFilter.evaluateRouteHazard(
            currentLocation = currentLoc,
            currentSpeedMps = 5.0f,
            currentBearing = 0.0f,
            route = testRoute,
            pins = emptyList()
        )
        assertNull(alert)
    }

    @Test
    fun test_evaluateRouteHazard_returns_most_immediate() {
        val pin1 = samplePin.copy(id = "pin-1", latitude = 0.0005) // ~55m North
        val pin2 = samplePin.copy(id = "pin-2", latitude = 0.0002) // ~22m North (closer)

        val currentLoc = LatLng(0.0, 0.0)
        val alert = RouteProximityFilter.evaluateRouteHazard(
            currentLocation = currentLoc,
            currentSpeedMps = 5.0f,
            currentBearing = 0.0f,
            route = testRoute,
            pins = listOf(pin1, pin2)
        )

        assertNotNull(alert)
        assertEquals("pin-2", alert!!.pin.id)
    }
}