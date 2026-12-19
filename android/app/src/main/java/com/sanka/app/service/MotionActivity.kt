package com.sanka.app.service

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Latest motion activity from Google Activity Recognition (the Android counterpart of iOS Core
 * Motion): tells walking from driving even at low GPS speeds, and wakes tracking when the phone
 * starts moving.
 */
object MotionActivity {
    private const val ACTION_TRANSITION = "com.sanka.app.action.ACTIVITY_TRANSITION"
    private const val ACTION_UPDATE = "com.sanka.app.action.ACTIVITY_UPDATE"
    private const val MOVING_UPDATE_INTERVAL_MS = 30_000L
    private const val MIN_CONFIDENCE = 55
    private const val STEP_WINDOW_MS = 12_000L

    @Volatile var current: String? = null
        private set
    @Volatile private var updatedAtMs = 0L
    @Volatile var stepSensorActive: Boolean = false
        private set
    @Volatile private var periodicUpdatesActive = false

    private val stepLock = Any()
    private val stepTimesMs = ArrayDeque<Long>()
    private var stepListenerRegistered = false

    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event?.sensor?.type == Sensor.TYPE_STEP_DETECTOR) {
                recordStep(System.currentTimeMillis())
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val changes: SharedFlow<String> = _changes

    /** The current activity if it was reported recently enough to trust. */
    fun fresh(maxAgeMs: Long = 5 * 60_000L): String? =
        current?.takeIf { System.currentTimeMillis() - updatedAtMs <= maxAgeMs }

    internal fun recordStep(nowMs: Long) {
        synchronized(stepLock) {
            stepTimesMs.addLast(nowMs)
            pruneStepsLocked(nowMs)
        }
    }

    /** Physical footsteps detected by the hardware step sensor in the last [windowMs]. */
    fun recentSteps(nowMs: Long = System.currentTimeMillis(), windowMs: Long = STEP_WINDOW_MS): Pair<Int, Double> {
        synchronized(stepLock) {
            pruneStepsLocked(nowMs, windowMs)
            val count = stepTimesMs.size
            if (count < 2) return count to 0.0
            val spanSec = ((stepTimesMs.last() - stepTimesMs.first()) / 1000.0).coerceAtLeast(1.0)
            return count to ((count - 1) / spanSec)
        }
    }

    private fun pruneStepsLocked(nowMs: Long, windowMs: Long = STEP_WINDOW_MS) {
        while (stepTimesMs.isNotEmpty() && nowMs - stepTimesMs.first() > windowMs) {
            stepTimesMs.removeFirst()
        }
    }

    fun report(activity: String) {
        val changed = activity != current
        current = activity
        updatedAtMs = System.currentTimeMillis()
        if (changed) _changes.tryEmit(activity)
    }

    fun fromDetectedType(type: Int): String? = when (type) {
        DetectedActivity.IN_VEHICLE -> "driving"
        DetectedActivity.ON_BICYCLE -> "driving"
        DetectedActivity.RUNNING -> "running"
        DetectedActivity.WALKING, DetectedActivity.ON_FOOT -> "walking"
        DetectedActivity.STILL -> "stationary"
        else -> null
    }

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    /** Returns false when activity recognition isn't permitted; tracking then relies on GPS speed. */
    fun start(context: Context): Boolean {
        if (!hasPermission(context)) return false
        val client = ActivityRecognition.getClient(context)
        val transitions = listOf(
            DetectedActivity.IN_VEHICLE,
            DetectedActivity.ON_BICYCLE,
            DetectedActivity.RUNNING,
            DetectedActivity.WALKING,
            DetectedActivity.STILL
        ).map {
            ActivityTransition.Builder()
                .setActivityType(it)
                .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER)
                .build()
        }
        return try {
            client.requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), pendingIntent(context, ACTION_TRANSITION))
            setMovingMode(context, moving = true)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * While moving, keep the hardware-batched step detector and 30 s AR updates running to tell
     * slow traffic apart from footsteps. Once STILL, drop both and rely on the zero-power sensor-hub
     * transition listener (`requestActivityTransitionUpdates`) to wake the service on movement.
     */
    fun setMovingMode(context: Context, moving: Boolean) {
        if (moving) {
            startStepSensor(context)
            if (!periodicUpdatesActive && hasPermission(context)) {
                runCatching {
                    ActivityRecognition.getClient(context)
                        .requestActivityUpdates(MOVING_UPDATE_INTERVAL_MS, pendingIntent(context, ACTION_UPDATE))
                    periodicUpdatesActive = true
                }
            }
        } else {
            stopStepSensor(context)
            if (periodicUpdatesActive && hasPermission(context)) {
                runCatching {
                    ActivityRecognition.getClient(context)
                        .removeActivityUpdates(pendingIntent(context, ACTION_UPDATE))
                }
                periodicUpdatesActive = false
            }
        }
    }

    fun stop(context: Context) {
        stopStepSensor(context)
        periodicUpdatesActive = false
        if (!hasPermission(context)) return
        val client = ActivityRecognition.getClient(context)
        try {
            client.removeActivityTransitionUpdates(pendingIntent(context, ACTION_TRANSITION))
            client.removeActivityUpdates(pendingIntent(context, ACTION_UPDATE))
        } catch (_: SecurityException) {
        }
    }

    private fun startStepSensor(context: Context) {
        val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) ?: return
        if (!stepListenerRegistered) {
            // 5 s hardware FIFO batching lets the AP sleep while screen is off without losing steps.
            stepListenerRegistered = runCatching {
                sm.registerListener(stepListener, sensor, SensorManager.SENSOR_DELAY_NORMAL, 5_000_000)
            }.getOrDefault(false)
        }
        stepSensorActive = stepListenerRegistered
    }

    private fun stopStepSensor(context: Context) {
        if (!stepListenerRegistered) return
        val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        runCatching { sm?.unregisterListener(stepListener) }
        stepListenerRegistered = false
        stepSensorActive = false
        synchronized(stepLock) { stepTimesMs.clear() }
    }

    private fun pendingIntent(context: Context, action: String): PendingIntent {
        val intent = Intent(context, ActivityRecognitionReceiver::class.java).setAction(action)
        // Play services fills in the result, so the intent must stay mutable.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, action.hashCode(), intent, flags)
    }

    internal fun handle(intent: Intent) {
        if (ActivityTransitionResult.hasResult(intent)) {
            ActivityTransitionResult.extractResult(intent)?.transitionEvents
                ?.lastOrNull { it.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER }
                ?.let { fromDetectedType(it.activityType) }
                ?.let(::report)
        } else if (ActivityRecognitionResult.hasResult(intent)) {
            val best = ActivityRecognitionResult.extractResult(intent)?.probableActivities
                ?.filter { fromDetectedType(it.type) != null }
                ?.maxByOrNull { it.confidence }
                ?: return
            if (best.confidence >= MIN_CONFIDENCE) fromDetectedType(best.type)?.let(::report)
        }
    }
}

class ActivityRecognitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MotionActivity.handle(intent)
    }
}
