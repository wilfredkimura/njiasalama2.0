package com.njiasalama.domain.proximity

import com.google.android.gms.maps.model.LatLng
import com.njiasalama.domain.model.DangerPin
import com.njiasalama.domain.model.Route
import com.njiasalama.util.RouteGeometry

/**
 * Evaluates cyclist proximity to a specific planned route polyline.
 * Used by RideTrackingService to determine on/off-route state and filter hazards.
 */
object RouteProximityFilter {

    /**
     * Checks if a cyclist is currently on the planned route within the given threshold.
     * Returns true if the perpendicular distance to the route polyline is <= [thresholdMeters].
     */
    fun isOnRoute(
        currentLocation: LatLng,
        route: Route,
        thresholdMeters: Double = 50.0
    ): Boolean {
        if (route.points.isEmpty()) return false
        val routeLatLngs = route.points.map { LatLng(it.latitude, it.longitude) }
        val distance = RouteGeometry.distanceToPolyline(currentLocation, routeLatLngs)
        return distance <= thresholdMeters
    }

    /**
     * Filters a list of danger pins to only those within [thresholdMeters] of the route polyline.
     * Used to dynamically add newly reported hazards to the monitored route set.
     */
    fun filterPinsNearRoute(
        pins: List<DangerPin>,
        route: Route,
        thresholdMeters: Double = 50.0
    ): List<DangerPin> {
        if (route.points.isEmpty()) return emptyList()
        val routeLatLngs = route.points.map { LatLng(it.latitude, it.longitude) }
        return pins.filter { pin ->
            val pinLatLng = LatLng(pin.latitude, pin.longitude)
            RouteGeometry.distanceToPolyline(pinLatLng, routeLatLngs) <= thresholdMeters
        }
    }

    /**
     * Evaluates hazards specifically for a route ride.
     * Returns the most immediate hazard alert among [pins] that the cyclist is approaching,
     * with [source] set to [HazardSource.ROUTE].
     *
     * Uses the existing [CyclistTrajectoryFilter.evaluateHazard] logic internally,
     * then overrides the [ProximityAlert.source] to [HazardSource.ROUTE].
     */
    fun evaluateRouteHazard(
        currentLocation: LatLng,
        currentSpeedMps: Float,
        currentBearing: Float,
        route: Route,
        pins: List<DangerPin> = route.dangerPins
    ): ProximityAlert? {
        if (pins.isEmpty()) return null

        var bestAlert: ProximityAlert? = null
        var bestDistance = Double.MAX_VALUE

        for (pin in pins) {
            val alert = CyclistTrajectoryFilter.evaluateHazard(
                currentLocation = currentLocation,
                currentSpeedMps = currentSpeedMps,
                currentBearing = currentBearing,
                pin = pin
            )
            if (alert != null && alert.distanceMeters < bestDistance) {
                bestDistance = alert.distanceMeters
                bestAlert = alert.copy(source = HazardSource.ROUTE)
            }
        }

        return bestAlert
    }
}