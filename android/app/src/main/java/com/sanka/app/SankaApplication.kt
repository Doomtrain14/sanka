package com.sanka.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.sanka.app.data.repo.SankaInbox
import com.sanka.app.data.repo.SankaRepository
import com.sanka.app.service.CellularGeneration
import com.sanka.app.service.SankaNotifications
import com.sanka.app.service.TrackingGuard
import org.maplibre.android.MapLibre

class SankaApplication : Application() {
    lateinit var repository: SankaRepository
        private set
    lateinit var inbox: SankaInbox
        private set

    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        SankaNotifications.ensureChannels(this)
        CellularGeneration.start(this)
        repository = SankaRepository(this)
        inbox = SankaInbox(this, repository)
        inbox.start()
        // Also covers process restarts by the location service, so chats keep arriving in the background.
        repository.connectRealtimeIfAuthenticated()
        // The process can start without the service (killed in the background, alarm, receiver).
        // Deferred so a launch from the home screen starts it from the visible activity instead.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ TrackingGuard.ensureRunning(this, "process start") }, 3_000L)

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                if (startedActivities == 1) inbox.onAppForegroundChanged(true)
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) inbox.onAppForegroundChanged(false)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
