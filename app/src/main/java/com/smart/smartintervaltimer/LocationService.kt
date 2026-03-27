package com.smart.smartintervaltimer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import com.google.android.gms.maps.model.LatLng

/**
 * Foreground service for continuous GPS location tracking during workouts.
 * This service continues tracking even when the screen is off or app is in background.
 */
class LocationService : Service() {

    companion object {
        const val CHANNEL_ID = "location_channel"
        const val NOTIFICATION_ID = 2

        const val ACTION_START_TRACKING = "com.smart.smartintervaltimer.START_TRACKING"
        const val ACTION_STOP_TRACKING = "com.smart.smartintervaltimer.STOP_TRACKING"
        const val ACTION_PAUSE_TRACKING = "com.smart.smartintervaltimer.PAUSE_TRACKING"
        const val ACTION_RESUME_TRACKING = "com.smart.smartintervaltimer.RESUME_TRACKING"

        private const val TAG = "LocationService"
    }

    private val binder = LocalBinder()

    private var fusedLocationClient: FusedLocationProviderClient? = null
    private var locationCallback: LocationCallback? = null

    private val routePoints = mutableListOf<LatLng>()
    private var totalDistanceMeters: Double = 0.0
    private var previousLocation: Location? = null
    private var isTracking = false
    private var isPaused = false

    // Listener for location updates (to update UI in MainActivity)
    interface LocationUpdateListener {
        fun onLocationUpdate(latLng: LatLng, totalDistance: Double)
        fun onRoutePointsUpdate(points: List<LatLng>)
    }

    private var locationListener: LocationUpdateListener? = null

    inner class LocalBinder : Binder() {
        fun getService(): LocationService = this@LocationService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        Log.d(TAG, "LocationService created")
    }

    @SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_TRACKING -> {
                startTracking()
            }
            ACTION_STOP_TRACKING -> {
                stopTracking()
                stopForegroundService()
                stopSelf()
            }
            ACTION_PAUSE_TRACKING -> {
                pauseTracking()
            }
            ACTION_RESUME_TRACKING -> {
                resumeTracking()
            }
            else -> {
                // Default: start tracking
                startTracking()
            }
        }
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "GPS Tracking",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Śledzenie lokalizacji podczas treningu"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableLights(false)
                enableVibration(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val distanceText = formatDistance(totalDistanceMeters)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Śledzenie GPS aktywne")
            .setContentText("Dystans: $distanceText")
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun formatDistance(meters: Double): String {
        return if (meters >= 1000) {
            String.format("%.2f km", meters / 1000)
        } else {
            String.format("%.0f m", meters)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startTracking() {
        if (isTracking) return

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.e(TAG, "Location permission not granted")
            stopSelf()
            return
        }

        // Start foreground service
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, buildNotification(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }

        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L)
            .setMinUpdateIntervalMillis(2000L)
            .setMinUpdateDistanceMeters(5.0f)
            .build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (isPaused) return

                val location = result.lastLocation ?: return

                // Ignore poor accuracy readings (>25m)
                if (location.accuracy > 25.0f) {
                    Log.d(TAG, "Ignoring inaccurate location: ${location.accuracy}m")
                    return
                }

                val latLng = LatLng(location.latitude, location.longitude)

                // Calculate distance
                previousLocation?.let { prev ->
                    val distance = prev.distanceTo(location)
                    val minAcceptable = 5.0f
                    val maxAcceptable = 100.0f

                    // Only add distance if movement is reasonable and speed is valid
                    // Fixed: always update previousLocation even if speed is low
                    if (location.speed >= 0.5f && distance >= minAcceptable && distance <= maxAcceptable) {
                        totalDistanceMeters += distance.toDouble()
                        Log.d(TAG, "Added distance: ${distance}m, Total: ${totalDistanceMeters}m")
                    }
                }

                // Always update previous location (fixes the bug where previousLocation wasn't updated on low speed)
                previousLocation = location
                routePoints.add(latLng)

                // Notify listener (MainActivity)
                locationListener?.onLocationUpdate(latLng, totalDistanceMeters)
                locationListener?.onRoutePointsUpdate(routePoints.toList())

                // Update notification with current distance
                updateNotification()
            }
        }

        fusedLocationClient?.requestLocationUpdates(
            locationRequest,
            locationCallback!!,
            Looper.getMainLooper()
        )

        isTracking = true
        isPaused = false
        Log.d(TAG, "Location tracking started")
    }

    private fun stopTracking() {
        locationCallback?.let {
            fusedLocationClient?.removeLocationUpdates(it)
        }
        locationCallback = null
        isTracking = false
        isPaused = false
        Log.d(TAG, "Location tracking stopped")
    }

    private fun pauseTracking() {
        isPaused = true
        Log.d(TAG, "Location tracking paused")
    }

    private fun resumeTracking() {
        isPaused = false
        Log.d(TAG, "Location tracking resumed")
    }

    private fun stopForegroundService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun updateNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        stopTracking()
        Log.d(TAG, "LocationService destroyed")
        super.onDestroy()
    }

    // Public methods for MainActivity to interact with the service

    fun setLocationListener(listener: LocationUpdateListener?) {
        this.locationListener = listener
    }

    fun getRoutePoints(): List<LatLng> = routePoints.toList()

    fun getTotalDistance(): Double = totalDistanceMeters

    fun clearRouteData() {
        routePoints.clear()
        totalDistanceMeters = 0.0
        previousLocation = null
        Log.d(TAG, "Route data cleared")
    }

    fun isCurrentlyTracking(): Boolean = isTracking && !isPaused
}
