package com.sanka.app.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.sanka.app.SankaApplication
import com.sanka.app.data.model.LiveLocationDto
import com.sanka.app.data.model.PointInputDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

class LocationForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fusedClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    private var heartbeatJob: Job? = null
    @Volatile private var lastFixUploadMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SankaNotifications.ensureChannels(this)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = SankaNotifications.buildTrackingNotification(
            this,
            "Sharing live activity & path with your enabled private groups"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SankaNotifications.TRACKING_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(SankaNotifications.TRACKING_NOTIFICATION_ID, notification)
        }

        startLocationUpdates()
        return START_STICKY
    }

    private fun startLocationUpdates() {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            stopSelf()
            return
        }

        val repo = (application as SankaApplication).repository
        val highPrecision = repo.store.highPrecisionTracking

        val request = LocationRequest.Builder(
            if (highPrecision) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            if (highPrecision) 5_000L else 12_000L
        )
            .setMinUpdateIntervalMillis(if (highPrecision) 3_000L else 8_000L)
            .setMinUpdateDistanceMeters(if (highPrecision) 5f else 12f)
            .build()

        val handleLocation: (android.location.Location) -> Unit = { loc ->
            val speed = if (loc.hasSpeed()) loc.speed.toDouble().coerceAtLeast(0.0) else 0.0
            val activity = classifyActivityFromSpeed(speed)
            val recordedAt = Instant.ofEpochMilli(loc.time).toString()
            val conf = if (loc.hasSpeed() && loc.accuracy <= 25f) "high" else "medium"
            val point = PointInputDto(
                latitude = loc.latitude,
                longitude = loc.longitude,
                accuracyM = loc.accuracy.toDouble(),
                altitudeM = loc.altitude,
                speedMps = speed,
                headingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                activityType = activity,
                activityConfidence = conf,
                recordedAt = recordedAt
            )
            _liveOwnLocation.value = LiveLocationDto(
                latitude = loc.latitude,
                longitude = loc.longitude,
                accuracyM = loc.accuracy.toDouble(),
                altitudeM = loc.altitude,
                speedMps = speed,
                headingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                activityType = activity,
                activityConfidence = conf,
                recordedAt = recordedAt
            )
            val device = DeviceInfoCollector.collect(this@LocationForegroundService, repo.store.deviceId)
            lastFixUploadMs = System.currentTimeMillis()
            scope.launch {
                repo.enqueueAndFlushLocation(point, device)
            }
            (application as SankaApplication).inbox.backgroundPollIfDue()
        }

        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                handleLocation(loc)
            }
        }
        locationCallback = callback
        try {
            fusedClient.lastLocation.addOnSuccessListener { last ->
                if (last != null) handleLocation(last)
            }
            fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (_: SecurityException) {
            stopSelf()
            return
        }

        // Movement-based updates go quiet while the phone sits still, so "last updated" would grow
        // stale. A heartbeat takes a fresh fix whenever nothing was sent for a couple of minutes.
        val heartbeatMs = if (highPrecision) HEARTBEAT_HIGH_PRECISION_MS else HEARTBEAT_BALANCED_MS
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(30_000)
                if (System.currentTimeMillis() - lastFixUploadMs < heartbeatMs) continue
                try {
                    fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
                        .addOnSuccessListener { fresh -> if (fresh != null) handleLocation(fresh) }
                } catch (_: SecurityException) {
                    break
                }
                // Even without a fix, keep battery/network fresh for group members.
                val device = DeviceInfoCollector.collect(this@LocationForegroundService, repo.store.deviceId)
                runCatching { repo.apiFor().updateDevice(device) }
                (application as SankaApplication).inbox.backgroundPollIfDue()
            }
        }
    }

    override fun onDestroy() {
        heartbeatJob?.cancel()
        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.sanka.app.action.START_TRACKING"
        const val ACTION_STOP = "com.sanka.app.action.STOP_TRACKING"
        const val HEARTBEAT_BALANCED_MS = 120_000L
        const val HEARTBEAT_HIGH_PRECISION_MS = 60_000L

        private val _liveOwnLocation = MutableStateFlow<LiveLocationDto?>(null)
        val liveOwnLocation: StateFlow<LiveLocationDto?> = _liveOwnLocation.asStateFlow()

        fun classifyActivityFromSpeed(speedMps: Double): String = when {
            speedMps < 0.4 -> "stationary"
            speedMps < 2.4 -> "walking"
            speedMps < 4.8 -> "running"
            speedMps < 8.5 -> "cycling"
            else -> "driving"
        }

        fun start(context: Context) {
            val intent = Intent(context, LocationForegroundService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocationForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
