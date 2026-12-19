package com.sanka.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.sanka.app.service.SankaNotifications
import com.sanka.app.service.TrackingGuard
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.SankaSplashOverlay
import com.sanka.app.ui.navigation.SankaAppShell
import com.sanka.app.ui.theme.SankaTheme
import com.sanka.app.ui.theme.ThemeMode

class MainActivity : ComponentActivity() {

    private val vm: SankaViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineOrCoarse = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineOrCoarse) {
            vm.setTrackingEnabled(true)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.handleDeepLink(intent?.dataString)
        handleNotificationIntent(intent)
        setContent {
            val state by vm.state.collectAsState()
            val windowSize = calculateWindowSizeClass(this)
            val isDark = when (state.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }

            LaunchedEffect(state.isAuthenticated, state.showSetupWizard) {
                if (state.isAuthenticated && !state.showSetupWizard) requestNotificationPermissionOnce()
            }

            SankaTheme(themeMode = state.themeMode, accentColorHex = state.accentColorHex) {
                Box(Modifier.fillMaxSize()) {
                    SankaAppShell(
                        state = state,
                        vm = vm,
                        widthSizeClass = windowSize.widthSizeClass,
                        onRequestStartTracking = { requestLocationPermissionsAndStart() }
                    )
                    SankaSplashOverlay()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Opening the app always brings location sharing back if Android stopped it.
        TrackingGuard.ensureRunning(this, "app resumed")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.handleDeepLink(intent.dataString)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        intent ?: return
        val threadId = intent.getStringExtra(SankaNotifications.EXTRA_OPEN_CHAT)
        val openInbox = intent.getBooleanExtra(SankaNotifications.EXTRA_OPEN_INBOX, false)
        if (threadId != null || openInbox) {
            vm.handleNotificationTap(threadId, openInbox)
            intent.removeExtra(SankaNotifications.EXTRA_OPEN_CHAT)
            intent.removeExtra(SankaNotifications.EXTRA_OPEN_INBOX)
        }
    }

    /** Chats and invites need notification permission even when location sharing is off. */
    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("sanka_session_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notification_permission", false)) return
        prefs.edit().putBoolean("asked_notification_permission", true).apply()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun requestLocationPermissionsAndStart() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(Manifest.permission.ACTIVITY_RECOGNITION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }
}
