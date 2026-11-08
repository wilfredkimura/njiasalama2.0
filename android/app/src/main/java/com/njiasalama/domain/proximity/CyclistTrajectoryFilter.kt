package com.njiasalama.domain.proximity

import android.os.Parcel
import android.os.Parcelable
import com.google.android.gms.maps.model.LatLng
import com.njiasalama.domain.model.DangerPin
import com.njiasalama.util.RouteGeometry
import kotlin.math.abs

/**
 * Severity level of an upcoming road hazard for a cyclist.
 */
enum class ProximityAlertLevel {
    NONE,
    NOTICE,   // ~100m–120m: Prepare to check shoulder and maneuver safely
    URGENT    // ~35m–45m: Immediate road hazard right ahead (brake/swerve)
}

/**
 * Source of the hazard alert - whether from the planned route or general area monitoring.
 */
enum class HazardSource {
    ROUTE,  // Hazard on the active planned route
    AREA    // Hazard from general area monitoring
}

/**
 * Monitoring mode for the ride tracking service.
 */
enum class MonitoringMode {
    AREA,              // Monitor all nearby hazards in the area
    ROUTE,             // Monitor only hazards on the planned route
    ROUTE_WITH_FALLBACK // Monitor route hazards, fallback to area when off-route
}

/**
 * Filter result indicating if an alert should be triggered for a hazard.
 */
data class ProximityAlert(
    val pin: DangerPin,
    val distanceMeters: Double,
    val relativeBearingDegrees: Float,
    val level: ProximityAlertLevel,
    val source: HazardSource = HazardSource.AREA
) : Parcelable {
    constructor(parcel: Parcel) : this(
        parcel.readParcelable(DangerPin::class.java.classLoader)!!,
        parcel.readDouble(),
        parcel.readFloat(),
        ProximityAlertLevel.valueOf(parcel.readString()!!),
        HazardSource.valueOf(parcel.readString()!!)
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeParcelable(pin, flags)
        parcel.writeDouble(distanceMeters)
        parcel.writeFloat(relativeBearingDegrees)
        parcel.writeString(level.name)
        parcel.writeString(source.name)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<ProximityAlert> {
        override fun createFromParcel(parcel: Parcel): ProximityAlert = ProximityAlert(parcel)
        override fun newArray(size: Int): Array<ProximityAlert?> = arrayOfNulls(size)
    }
}

/**
 * Evaluates whether a danger pin poses an immediate collision or safety risk to a moving cyclist
 * based on speed, course trajectory, and distance.
 */
object CyclistTrajectoryFilter {

    const val NOTICE_DISTANCE_METERS = 120.0
    const val URGENT_DISTANCE_METERS = 45.0
    const val CONE_HALF_ANGLE_DEGREES = 50.0f
    const val MIN_CYCLING_SPEED_MPS = 0.83f // ~3 km/h (below this is walking/stopped)

    /**
     * Determines the alert level for a single hazard given current cyclist GPS location,
     * speed, and forward GPS course bearing.
     */
    fun evaluateHazard(
        currentLocation: LatLng,
        currentSpeedMps: Float,
        currentBearing: Float,
        pin: DangerPin
    ): ProximityAlert? {
        // Suppress alerts if cyclist is stopped at a traffic light or walking slowly
        if (currentSpeedMps < MIN_CYCLING_SPEED_MPS) {
            return null
        }

        val distance = RouteGeometry.haversineDistanceMeters(
            currentLocation.latitude,
            currentLocation.longitude,
            pin.latitude,
            pin.longitude
        )

        // Beyond alert horizon
        if (distance > NOTICE_DISTANCE_METERS) {
            return null
        }

        // Compute bearing from cyclist to hazard
        val bearingToPin = RouteGeometry.computeBearing(
            currentLocation.latitude,
            currentLocation.longitude,
            pin.latitude,
            pin.longitude
        )

        // Angular difference between cycling movement vector and hazard direction
        val diff = abs(currentBearing - bearingToPin)
        val relativeBearing = if (diff > 180f) 360f - diff else diff

        // If hazard is outside forward traveling cone (e.g. behind cyclist or on adjacent street), ignore
        if (relativeBearing > CONE_HALF_ANGLE_DEGREES) {
            return null
        }

        val level = if (distance <= URGENT_DISTANCE_METERS) {
            ProximityAlertLevel.URGENT
        } else {
            ProximityAlertLevel.NOTICE
        }

        return ProximityAlert(
            pin = pin,
            distanceMeters = distance,
            relativeBearingDegrees = relativeBearing,
            level = level
        )
    }
}

/**
 * Configuration for a route ride session.
 */
data class RouteRideConfig(
    val route: com.njiasalama.domain.model.Route,
    val monitoringMode: MonitoringMode = MonitoringMode.ROUTE_WITH_FALLBACK,
    val offRouteThresholdMeters: Double = 50.0,
    val hysteresisCount: Int = 2
) : Parcelable {
    constructor(parcel: Parcel) : this(
        parcel.readParcelable(com.njiasalama.domain.model.Route::class.java.classLoader)!!,
        MonitoringMode.valueOf(parcel.readString()!!),
        parcel.readDouble(),
        parcel.readInt()
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeParcelable(route, flags)
        parcel.writeString(monitoringMode.name)
        parcel.writeDouble(offRouteThresholdMeters)
        parcel.writeInt(hysteresisCount)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<RouteRideConfig> {
        override fun createFromParcel(parcel: Parcel): RouteRideConfig = RouteRideConfig(parcel)
        override fun newArray(size: Int): Array<RouteRideConfig?> = arrayOfNulls(size)
    }
}