package com.sanka.app

import android.app.Application
import com.sanka.app.data.repo.SankaRepository
import com.sanka.app.service.SankaNotifications
import org.maplibre.android.MapLibre

class SankaApplication : Application() {
    lateinit var repository: SankaRepository
        private set

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        SankaNotifications.ensureChannels(this)
        repository = SankaRepository(this)
    }
}
