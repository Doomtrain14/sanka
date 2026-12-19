package com.sanka.app.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Granularity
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * Foreground service that shares the user's live location.
 *
 * While the phone moves it asks for GPS fixes every few seconds; once it has been still for a few
 * minutes it drops to cheap Wi-Fi/cell fixes every couple of minutes, which also serve as heartbeats.
 * Activity recognition switches back to GPS the moment the phone starts moving again.
 */
class LocationForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fusedClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    private var policy: TrackingPolicy? = null
    private var requestedMode: TrackingPolicy.Mode? = null
    /** Driving gets GPS twice as often as walking; switching needs a few agreeing fixes. */
    private var fastPace = false
    private var paceStreak = 0
    private var highPrecision = false
    private var heartbeatJob: Job? = null
    private var motionJob: Job? = null
    private var flushJob: Job? = null
    private var visibilityJob: Job? = null
    /** A Sanka screen is open: fixes are delivered as they come instead of in batches. */
    private var appVisible = true
    private var latestOwnLocation: LiveLocationDto? = null
    private val flushLock = Mutex()
    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var reconnectFlushJob: Job? = null
    @Volatile private var lastFixMs = 0L
    @Volatile private var lastFlushMs = 0L
    private var lastPreciseRequestMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SankaNotifications.ensureChannels(this)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        wakeLock = (getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sanka:location-upload")
            ?.apply { setReferenceCounted(false) }
        watchConnectivity()
    }

    /** Back online after a tunnel or a dead zone: send what piled up right away. */
    private fun watchConnectivity() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                reconnectFlushJob?.cancel()
                reconnectFlushJob = scope.launch {
                    delay(2_000)
                    if (repo.offlineQueue.count() > 0) flushNow()
                }
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess) networkCallback = callback
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!hasLocationPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = SankaNotifications.buildTrackingNotification(this, notificationText(TrackingPolicy.Mode.MOVING))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(SankaNotifications.TRACKING_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(SankaNotifications.TRACKING_NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Started from the background without "Allow all the time" location access (Android 14+).
            Log.w(TAG, "startForeground refused", e)
            SankaNotifications.showTrackingPaused(this)
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        SankaNotifications.cancelTrackingPaused(this)
        startTracking()
        return START_STICKY
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private val repo get() = (application as SankaApplication).repository

    private fun startTracking() {
        highPrecision = repo.store.highPrecisionTracking
        policy = TrackingPolicy(highPrecision)
        requestedMode = null

        val motionAvailable = MotionActivity.start(this)
        _status.update { it.copy(running = true, motionAvailable = motionAvailable) }

        val inbox = (application as SankaApplication).inbox
        appVisible = inbox.foreground.value
        visibilityJob?.cancel()
        visibilityJob = scope.launch {
            inbox.foreground.collect { visible ->
                if (visible == appVisible) return@collect
                launchOnMain {
                    appVisible = visible
                    if (visible) {
                        latestOwnLocation?.let { _liveOwnLocation.value = it }
                    }
                    requestedMode?.let { applyMode(it, force = true) }
                }
            }
        }

        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                onLocations(result.locations)
            }
        }
        applyMode(TrackingPolicy.Mode.MOVING)
        try {
            fusedClient.lastLocation.addOnSuccessListener { last -> last?.let { onLocations(listOf(it)) } }
        } catch (_: SecurityException) {
        }

        motionJob?.cancel()
        motionJob = scope.launch {
            MotionActivity.changes.collect { activity ->
                _status.update { it.copy(motion = activity) }
                if (!TrackingPolicy.isMoving(activity)) return@collect
                launchOnMain {
                    if (policy?.onMotionStarted(System.currentTimeMillis()) == true) applyMode(TrackingPolicy.Mode.MOVING)
                }
            }
        }

        // Backup heartbeat for when no fix arrives at all (deep sleep, unchanged Wi-Fi indoors).
        // Sleeps until the next heartbeat is actually due instead of waking the CPU every 30 s, and
        // uses low-power Wi-Fi/cell in STILL mode rather than burning 20 s of indoor GPS search.
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                val p = policy
                val hb = p?.heartbeatMs ?: 120_000L
                val now = System.currentTimeMillis()
                val anchor = if (lastFixMs > 0L && lastFlushMs > 0L) minOf(lastFixMs, lastFlushMs) else now
                val waitMs = (anchor + hb - now).coerceIn(30_000L, hb)
                delay(waitMs)
                val curPolicy = policy ?: continue
                val t = System.currentTimeMillis()
                if (t - lastFixMs >= curPolicy.heartbeatMs) {
                    val wantGps = curPolicy.mode == TrackingPolicy.Mode.MOVING
                    requestFreshFix(highAccuracy = wantGps)
                    delay(if (wantGps) 10_000L else 6_000L)
                    if (System.currentTimeMillis() - lastFixMs >= curPolicy.heartbeatMs) {
                        launchOnMain {
                            curPolicy.keepAlive(System.currentTimeMillis())?.let { beat ->
                                enqueuePoints(listOf(toPointInput(beat, "stationary")), urgent = true)
                            }
                        }
                    }
                }
                if (System.currentTimeMillis() - lastFlushMs >= curPolicy.heartbeatMs) flushNow()
            }
        }
    }

    private fun launchOnMain(block: () -> Unit) {
        android.os.Handler(Looper.getMainLooper()).post(block)
    }

    /**
     * GPS while moving (every 4 s driving, 8 s on foot; half that with high precision) and
     * low-power fixes every 2 minutes (1 with high precision) while still.
     */
    private fun applyMode(mode: TrackingPolicy.Mode, force: Boolean = false) {
        if (requestedMode == mode && !force) return
        val callback = locationCallback ?: return
        val request = if (mode == TrackingPolicy.Mode.MOVING) {
            val interval = when {
                fastPace && highPrecision -> 2_000L
                fastPace -> 4_000L
                highPrecision -> 4_000L
                else -> 8_000L
            }
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, interval)
                .setMinUpdateIntervalMillis(interval / 2)
                .setGranularity(Granularity.GRANULARITY_FINE)
                .setWaitForAccurateLocation(false)
                // With no Sanka screen open, fixes are still taken at the same rate but handed over
                // in batches when they are uploaded anyway, so the phone can sleep in between.
                .setMaxUpdateDelayMillis(if (appVisible) 0L else uploadGapMs())
                .build()
        } else {
            // Without activity recognition, GPS is the only way to notice the phone leaving.
            val priority = if (_status.value.motionAvailable) Priority.PRIORITY_BALANCED_POWER_ACCURACY else Priority.PRIORITY_HIGH_ACCURACY
            LocationRequest.Builder(priority, if (highPrecision) 60_000L else 120_000L)
                .setMinUpdateIntervalMillis(30_000L)
                .build()
        }
        val prevMode = requestedMode
        try {
            fusedClient.removeLocationUpdates(callback)
            fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
            requestedMode = mode
        } catch (_: SecurityException) {
            stopSelf()
            return
        }
        MotionActivity.setMovingMode(this, moving = mode == TrackingPolicy.Mode.MOVING)
        _status.update { it.copy(mode = mode) }
        if (prevMode != mode && SankaNotifications.canPost(this)) {
            runCatching {
                NotificationManagerCompat.from(this).notify(
                    SankaNotifications.TRACKING_NOTIFICATION_ID,
                    SankaNotifications.buildTrackingNotification(this, notificationText(mode))
                )
            }
        }
    }

    private fun notificationText(mode: TrackingPolicy.Mode): String =
        if (mode == TrackingPolicy.Mode.MOVING) "Sharing your live location · on the move"
        else "Sharing your live location · checking in every ${if (highPrecision) "2 minutes" else "5 minutes"}"

    private fun requestFreshFix(highAccuracy: Boolean = true) {
        val request = CurrentLocationRequest.Builder()
            .setPriority(if (highAccuracy) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY)
            .setDurationMillis(if (highAccuracy) 10_000L else 5_000L)
            .setMaxUpdateAgeMillis(30_000L)
            .build()
        try {
            fusedClient.getCurrentLocation(request, CancellationTokenSource().token)
                .addOnSuccessListener { fresh -> fresh?.let { onLocations(listOf(it)) } }
        } catch (_: SecurityException) {
        }
    }

    private fun onLocations(locations: List<Location>) {
        if (locations.isEmpty()) return
        val p = policy ?: return
        val batchPoints = ArrayList<PointInputDto>(locations.size)
        var anyUrgent = false

        for (loc in locations) {
            lastFixMs = System.currentTimeMillis()
            val fix = TrackingPolicy.Fix(
                lat = loc.latitude,
                lng = loc.longitude,
                accuracyM = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 999.0,
                speedMps = if (loc.hasSpeed()) loc.speed.toDouble() else 0.0,
                hasSpeed = loc.hasSpeed(),
                timeMs = loc.time
            )
            val motion = MotionActivity.fresh()
            val (steps, cadence) = MotionActivity.recentSteps(lastFixMs)
            val hasSteps = steps >= 4
            val decision = p.onFix(fix, motion, stepsInWindow = steps, stepCadenceSps = cadence, stepSensorAvailable = MotionActivity.stepSensorActive)
            val highConfidence = (motion != null || hasSteps) && fix.accuracyM <= 25
            decision.modeChange?.let { applyMode(it) }
            if (p.mode == TrackingPolicy.Mode.MOVING && decision.modeChange == null && decision.position != null) {
                val wantFast = decision.activity == "driving"
                paceStreak = if (wantFast != fastPace) paceStreak + 1 else 0
                if (paceStreak >= 3) {
                    fastPace = wantFast
                    paceStreak = 0
                    applyMode(TrackingPolicy.Mode.MOVING, force = true)
                }
            }
            // A rough Wi-Fi/cell fix that doesn't match the still place: ask (at most once per
            // heartbeat) for a precise one.
            if (p.needsPreciseFix(fix) && lastFixMs - lastPreciseRequestMs >= p.heartbeatMs) {
                lastPreciseRequestMs = lastFixMs
                requestFreshFix(highAccuracy = true)
            }

            decision.position?.let { pos ->
                val live = LiveLocationDto(
                    latitude = pos.lat,
                    longitude = pos.lng,
                    accuracyM = pos.accuracyM,
                    altitudeM = loc.altitude,
                    speedMps = pos.speedMps,
                    headingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                    activityType = decision.activity,
                    activityConfidence = if (highConfidence) "high" else "medium",
                    recordedAt = Instant.ofEpochMilli(loc.time).toString()
                )
                latestOwnLocation = live
                if (appVisible) _liveOwnLocation.value = live
            }
            if (appVisible) {
                _status.update { it.copy(lastFixMs = lastFixMs, lastAccuracyM = fix.accuracyM, motion = motion ?: it.motion) }
            } else {
                _status.update { it.copy(lastFixMs = lastFixMs, lastAccuracyM = fix.accuracyM) }
            }

            val upload = decision.upload ?: continue
            if (decision.modeChange != null) anyUrgent = true
            batchPoints.add(
                toPointInput(
                    fix = upload,
                    activity = decision.activity,
                    altitudeM = loc.altitude,
                    headingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                    confidence = if (highConfidence) "high" else "medium"
                )
            )
        }

        if (batchPoints.isNotEmpty()) {
            enqueuePoints(batchPoints, urgent = anyUrgent)
        }
    }

    private fun toPointInput(
        fix: TrackingPolicy.Fix,
        activity: String,
        altitudeM: Double = 0.0,
        headingDeg: Double = 0.0,
        confidence: String = "medium"
    ) = PointInputDto(
        latitude = fix.lat,
        longitude = fix.lng,
        accuracyM = fix.accuracyM,
        altitudeM = altitudeM,
        speedMps = fix.speedMps,
        headingDeg = headingDeg,
        activityType = activity,
        activityConfidence = confidence,
        recordedAt = Instant.ofEpochMilli(fix.timeMs).toString()
    )

    private fun enqueuePoints(points: List<PointInputDto>, urgent: Boolean) {
        scope.launch {
            for (point in points) {
                repo.offlineQueue.enqueue(point)
            }
            scheduleFlush(urgent)
        }
    }

    /**
     * Batches uploads while moving: every 10 s driving and 20 s on foot (half with high precision),
     * so the radio isn't woken for every fix.
     */
    private fun uploadGapMs(): Long = when {
        fastPace -> if (highPrecision) 5_000L else 10_000L
        else -> if (highPrecision) 10_000L else 20_000L
    }

    private fun scheduleFlush(urgent: Boolean) {
        val minGap = if (policy?.mode != TrackingPolicy.Mode.MOVING) 0L else uploadGapMs()
        val wait = lastFlushMs + minGap - System.currentTimeMillis()
        if (urgent || wait <= 0) {
            scope.launch { flushNow() }
        } else if (flushJob?.isActive != true) {
            flushJob = scope.launch {
                delay(wait)
                flushNow()
            }
        }
    }

    private suspend fun flushNow() {
        flushLock.withLock {
            lastFlushMs = System.currentTimeMillis()
            if (!DeviceInfoCollector.isOnline(this)) {
                val pending = repo.offlineQueue.count()
                _status.update { it.copy(pendingPoints = pending) }
                return@withLock
            }
            // Hold a brief wakelock only for the actual upload burst, never across batch delays.
            wakeLock?.acquire(15_000L)
            try {
                val device = DeviceInfoCollector.collect(this, repo.store.deviceId)
                var sent = 0
                // Up to 4,000 points per go, so a long offline stretch drains quickly.
                for (attempt in 0 until 40) {
                    val delivered = repo.flushLocationQueue(device)
                    if (delivered <= 0) break
                    sent += delivered
                }
                if (sent == 0) runCatching { repo.apiFor().updateDevice(device) }
                val pending = repo.offlineQueue.count()
                _status.update {
                    it.copy(
                        lastUploadMs = if (pending == 0) System.currentTimeMillis() else it.lastUploadMs,
                        pendingPoints = pending
                    )
                }
                (application as SankaApplication).inbox.backgroundPollIfDue()
            } finally {
                if (wakeLock?.isHeld == true) wakeLock?.release()
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        _status.update { it.copy(running = false, mode = null) }
        heartbeatJob?.cancel()
        motionJob?.cancel()
        flushJob?.cancel()
        visibilityJob?.cancel()
        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        networkCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        MotionActivity.stop(this)
        if (wakeLock?.isHeld == true) wakeLock?.release()
        scope.cancel()
        super.onDestroy()
    }

    data class TrackingStatus(
        val running: Boolean = false,
        val mode: TrackingPolicy.Mode? = null,
        val motion: String? = null,
        val motionAvailable: Boolean = false,
        val lastFixMs: Long = 0L,
        val lastAccuracyM: Double? = null,
        val lastUploadMs: Long = 0L,
        val pendingPoints: Int = 0
    )

    companion object {
        private const val TAG = "SankaTracking"
        const val ACTION_START = "com.sanka.app.action.START_TRACKING"
        const val ACTION_STOP = "com.sanka.app.action.STOP_TRACKING"

        @Volatile var isRunning = false
            private set

        private val _liveOwnLocation = MutableStateFlow<LiveLocationDto?>(null)
        val liveOwnLocation: StateFlow<LiveLocationDto?> = _liveOwnLocation.asStateFlow()

        private val _status = MutableStateFlow(TrackingStatus())
        val status: StateFlow<TrackingStatus> = _status.asStateFlow()

        fun classifyActivityFromSpeed(speedMps: Double): String = TrackingPolicy.classifyFromSpeed(speedMps)

        fun start(context: Context) {
            val intent = Intent(context, LocationForegroundService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationForegroundService::class.java))
        }
    }
}
