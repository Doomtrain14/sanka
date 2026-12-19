package com.sanka.app.service

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.sanka.app.SankaApplication

/**
 * Keeps location sharing running: Android stops the service on app updates and reboots, and some
 * phones kill it in the background. Every chance to restart it goes through [ensureRunning].
 */
object TrackingGuard {
    private const val TAG = "SankaTracking"
    const val ACTION_WATCHDOG = "com.sanka.app.action.TRACKING_WATCHDOG"
    private const val WATCHDOG_INTERVAL_MS = 30 * 60_000L

    fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocation(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun shouldTrack(context: Context): Boolean {
        val store = (context.applicationContext as SankaApplication).repository.store
        return store.trackingEnabled && !store.accessToken.isNullOrBlank() && hasLocationPermission(context)
    }

    /** Starts the location service if sharing is on and it isn't running. Safe to call any time. */
    fun ensureRunning(context: Context, reason: String) {
        if (!shouldTrack(context)) return
        scheduleWatchdog(context)
        if (LocationForegroundService.isRunning) return
        try {
            LocationForegroundService.start(context)
            Log.i(TAG, "location service started ($reason)")
        } catch (e: Exception) {
            // Android 12+ refuses background starts unless Sanka is exempt from battery limits.
            Log.w(TAG, "could not restart location service ($reason)", e)
            SankaNotifications.showTrackingPaused(context)
        }
    }

    private fun scheduleWatchdog(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, TrackingRestartReceiver::class.java).setAction(ACTION_WATCHDOG)
        val pi = PendingIntent.getBroadcast(context, 7, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // Non-wakeup inexact alarm: rides along with natural device wakeups instead of forcing the
        // CPU out of deep sleep when the location service is already running.
        am.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + WATCHDOG_INTERVAL_MS,
            WATCHDOG_INTERVAL_MS,
            pi
        )
    }
}

/** Restarts sharing after a reboot or app update, and on the periodic watchdog alarm. */
class TrackingRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            TrackingGuard.ACTION_WATCHDOG -> TrackingGuard.ensureRunning(context, intent.action ?: "restart")
        }
    }
}
