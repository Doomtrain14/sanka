package com.sanka.app.service

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
    private const val UPDATE_INTERVAL_MS = 60_000L
    private const val MIN_CONFIDENCE = 55

    @Volatile var current: String? = null
        private set
    @Volatile private var updatedAtMs = 0L

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val changes: SharedFlow<String> = _changes

    /** The current activity if it was reported recently enough to trust. */
    fun fresh(maxAgeMs: Long = 5 * 60_000L): String? =
        current?.takeIf { System.currentTimeMillis() - updatedAtMs <= maxAgeMs }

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
            client.requestActivityUpdates(UPDATE_INTERVAL_MS, pendingIntent(context, ACTION_UPDATE))
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun stop(context: Context) {
        if (!hasPermission(context)) return
        val client = ActivityRecognition.getClient(context)
        try {
            client.removeActivityTransitionUpdates(pendingIntent(context, ACTION_TRANSITION))
            client.removeActivityUpdates(pendingIntent(context, ACTION_UPDATE))
        } catch (_: SecurityException) {
        }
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
