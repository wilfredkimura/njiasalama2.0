package com.njiasalama.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import com.google.android.gms.maps.model.LatLng
import com.njiasalama.MainActivity
import com.njiasalama.data.RetrofitClient
import com.njiasalama.data.RideRecorder
import com.njiasalama.data.websocket.SocketManager
import com.njiasalama.domain.model.DangerPin
import com.njiasalama.domain.model.Route
import com.njiasalama.domain.proximity.CyclistTrajectoryFilter
import com.njiasalama.domain.proximity.HazardSource
import com.njiasalama.domain.proximity.MonitoringMode
import com.njiasalama.domain.proximity.ProximityAlert
import com.njiasalama.domain.proximity.ProximityAlertLevel
import com.njiasalama.domain.proximity.RouteProximityFilter
import com.njiasalama.feedback.AudioAlertManager
import com.njiasalama.feedback.HapticAlertManager
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Android Foreground Service maintaining continuous high-accuracy GPS tracking,
 * breadcrumb recording, and proximity hazard evaluation while the cyclist has the phone
 * locked away in their pocket or bag.
 *
 * Supports two monitoring modes:
 * - AREA: Monitors all nearby hazards in the area (original behavior)
 * - ROUTE: Monitors only hazards on the planned route
 * - ROUTE_WITH_FALLBACK: Monitors route hazards, falls back to area monitoring when off-route
 */
class RideTrackingService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var rideRecorder: RideRecorder
    private lateinit var hapticManager: HapticAlertManager
    private lateinit var audioManager: AudioAlertManager
    private lateinit var socketManager: SocketManager

    // State for area monitoring (original behavior)
    private var activePins: List<DangerPin> = emptyList()

    // State for route monitoring
    private var currentRoute: Route? = null
    private var monitoringMode: MonitoringMode = MonitoringMode.AREA
    private var routeHazards: MutableMap<String, DangerPin> = ConcurrentHashMap()
    private var offRouteConsecutiveCount = 0
    private var onRouteConsecutiveCount = 0
    private var isCurrentlyOnRoute = false
    private var lastKnownLocation: LatLng? = null

    // Configuration constants
    private val OFF_ROUTE_THRESHOLD_METERS = 50.0
    private val HYSTERESIS_COUNT = 2
    private val ROUTE_HAZARD_PROXIMITY_METERS = 50.0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        rideRecorder = RideRecorder(filesDir)
        hapticManager = HapticAlertManager(this)
        audioManager = AudioAlertManager(this)
        socketManager = RetrofitClient.socketManager

        // Load existing pins into memory for trajectory matching (area monitoring)
        serviceScope.launch {
            try {
                val repo = RetrofitClient.getPinRepository(applicationContext)
                val result = repo.getPins()
                activePins = result.getOrDefault(emptyList())
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return

                // 1. Log breadcrumb silently for post-ride debrief
                rideRecorder.recordLocation(loc)

                // 2. Evaluate forward trajectory hazards based on monitoring mode
                if (loc.hasBearing() && loc.hasSpeed()) {
                    val currentLatLng = LatLng(loc.latitude, loc.longitude)
                    lastKnownLocation = currentLatLng

                    when (monitoringMode) {
                        MonitoringMode.AREA -> evaluateAreaHazards(currentLatLng, loc.speed, loc.bearing)
                        MonitoringMode.ROUTE -> evaluateRouteHazards(currentLatLng, loc.speed, loc.bearing)
                        MonitoringMode.ROUTE_WITH_FALLBACK -> evaluateRouteWithFallback(currentLatLng, loc.speed, loc.bearing)
                    }
                }
            }
        }
    }

    private fun evaluateAreaHazards(currentLatLng: LatLng, speedMps: Float, bearing: Float) {
        for (pin in activePins) {
            val alert = CyclistTrajectoryFilter.evaluateHazard(
                currentLocation = currentLatLng,
                currentSpeedMps = speedMps,
                currentBearing = bearing,
                pin = pin
            )
            if (alert != null && alert.level != ProximityAlertLevel.NONE) {
                hapticManager.triggerAlert(pin.id, alert.level)
                audioManager.speakHazardAlert(alert)
                break // Alert on most immediate hazard
            }
        }
    }

    private fun evaluateRouteHazards(currentLatLng: LatLng, speedMps: Float, bearing: Float) {
        currentRoute?.let { route ->
            val alert = RouteProximityFilter.evaluateRouteHazard(
                currentLocation = currentLatLng,
                currentSpeedMps = speedMps,
                currentBearing = bearing,
                route = route,
                pins = routeHazards.values.toList() + route.dangerPins
            )
            alert?.let {
                hapticManager.triggerAlert(it.pin.id, it.level)
                audioManager.speakHazardAlert(it)
            }
        }
    }

    private fun evaluateRouteWithFallback(currentLatLng: LatLng, speedMps: Float, bearing: Float) {
        currentRoute?.let { route ->
            val onRoute = RouteProximityFilter.isOnRoute(currentLatLng, route, OFF_ROUTE_THRESHOLD_METERS)

            if (onRoute) {
                offRouteConsecutiveCount = 0
                onRouteConsecutiveCount++
                
                // Switch to route monitoring after hysteresis
                if (onRouteConsecutiveCount >= HYSTERESIS_COUNT && !isCurrentlyOnRoute) {
                    isCurrentlyOnRoute = true
                    audioManager.speakCustomMessage("Back on route")
                }

                evaluateRouteHazards(currentLatLng, speedMps, bearing)
            } else {
                onRouteConsecutiveCount = 0
                offRouteConsecutiveCount++

                // Switch to area monitoring after hysteresis
                if (offRouteConsecutiveCount >= HYSTERESIS_COUNT && isCurrentlyOnRoute) {
                    isCurrentlyOnRoute = false
                    audioManager.speakCustomMessage("Leaving route, monitoring nearby hazards")
                }

                evaluateAreaHazards(currentLatLng, speedMps, bearing)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RIDE -> {
                monitoringMode = MonitoringMode.AREA
                currentRoute = null
                routeHazards.clear()
                isCurrentlyOnRoute = false
                offRouteConsecutiveCount = 0
                onRouteConsecutiveCount = 0

                startForeground(NOTIFICATION_ID, buildNotification())
                rideRecorder.startRide()
                hapticManager.resetSession()
                startLocationUpdates()
            }
            ACTION_START_ROUTE_RIDE -> {
                val route = intent.getParcelableExtra<Route>(EXTRA_ROUTE)
                val mode = intent.getIntExtra(EXTRA_MONITORING_MODE, MonitoringMode.ROUTE_WITH_FALLBACK.ordinal)
                
                route?.let {
                    monitoringMode = MonitoringMode.values()[mode]
                    currentRoute = it
                    routeHazards.clear()
                    isCurrentlyOnRoute = false
                    offRouteConsecutiveCount = 0
                    onRouteConsecutiveCount = 0

                    // Pre-populate route hazards from the route's dangerPins
                    for (pin in it.dangerPins) {
                        routeHazards[pin.id] = pin
                    }

                    // Start WebSocket listener for real-time route hazard updates
                    subscribeToRouteHazardUpdates()
                }

                startForeground(NOTIFICATION_ID, buildRouteNotification())
                rideRecorder.startRide()
                hapticManager.resetSession()
                startLocationUpdates()
            }
            ACTION_STOP_RIDE, ACTION_STOP_ROUTE_RIDE -> {
                stopLocationUpdates()
                rideRecorder.stopRide()
                stopForeground(STOP_FOREGROUND_REMOVE)
                socketManager.disconnect()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun subscribeToRouteHazardUpdates() {
        serviceScope.launch {
            socketManager.connect()
            socketManager.getNewPinFlow().collect { newPin ->
                currentRoute?.let { route ->
                    // Check if new pin is near route polyline
                    val pinLatLng = LatLng(newPin.latitude, newPin.longitude)
                    val routeLatLngs = route.points.map { LatLng(it.latitude, it.longitude) }
                    val distance = com.njiasalama.util.RouteGeometry.distanceToPolyline(pinLatLng, routeLatLngs)
                    
                    if (distance <= ROUTE_HAZARD_PROXIMITY_METERS) {
                        routeHazards[newPin.id] = newPin
                    }
                }
            }
        }
    }

    private fun startLocationUpdates() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
            .setMinUpdateIntervalMillis(1000L)
            .setMinUpdateDistanceMeters(2.0f)
            .build()

        try {
            fusedLocationClient.requestLocationUpdates(request, locationCallback, mainLooper)
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }

    private fun stopLocationUpdates() {
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Cyclist Ride Safety Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Monitors road hazards and records ride breadcrumbs in your pocket"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NjiaSalama Ride Active")
            .setContentText("Monitoring road hazards & logging traversed path in your pocket")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun buildRouteNotification(): Notification {
        val routeName = currentRoute?.name ?: "Route"
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NjiaSalama Route Ride: $routeName")
            .setContentText("Following planned route with hazard alerts")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        audioManager.shutdown()
        stopLocationUpdates()
        socketManager.disconnect()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "njiasalama_ride_channel"
        const val NOTIFICATION_ID = 2001
        const val ACTION_START_RIDE = "com.njiasalama.action.START_RIDE"
        const val ACTION_STOP_RIDE = "com.njiasalama.action.STOP_RIDE"
        const val ACTION_START_ROUTE_RIDE = "com.njiasalama.action.START_ROUTE_RIDE"
        const val ACTION_STOP_ROUTE_RIDE = "com.njiasalama.action.STOP_ROUTE_RIDE"
        
        private const val EXTRA_ROUTE = "route_extra"
        private const val EXTRA_MONITORING_MODE = "monitoring_mode_extra"

        /**
         * Starts the service in AREA monitoring mode (original behavior).
         * Monitors all nearby hazards in the surrounding area.
         */
        fun start(context: Context) {
            val intent = Intent(context, RideTrackingService::class.java).apply {
                action = ACTION_START_RIDE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /**
         * Stops any active ride tracking service (area or route mode).
         */
        fun stop(context: Context) {
            val intent = Intent(context, RideTrackingService::class.java).apply {
                action = ACTION_STOP_RIDE
            }
            context.startService(intent)
        }

        /**
         * Starts the service in ROUTE monitoring mode.
         * Monitors hazards only on the planned route with optional fallback to area monitoring.
         * 
         * @param context Application context
         * @param route The planned route with danger pins
         * @param monitoringMode Monitoring mode (defaults to ROUTE_WITH_FALLBACK)
         */
        fun startRouteRide(
            context: Context,
            route: Route,
            monitoringMode: MonitoringMode = MonitoringMode.ROUTE_WITH_FALLBACK
        ) {
            val intent = Intent(context, RideTrackingService::class.java).apply {
                action = ACTION_START_ROUTE_RIDE
                putExtra(EXTRA_ROUTE, route)
                putExtra(EXTRA_MONITORING_MODE, monitoringMode.ordinal)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /**
         * Stops an active route ride.
         */
        fun stopRouteRide(context: Context) {
            val intent = Intent(context, RideTrackingService::class.java).apply {
                action = ACTION_STOP_ROUTE_RIDE
            }
            context.startService(intent)
        }
    }
}