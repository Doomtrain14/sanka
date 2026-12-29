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

    private var pendingAlwaysAfterForeground = false

    private val foregroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineOrCoarse = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val escalate = pendingAlwaysAfterForeground
        pendingAlwaysAfterForeground = false
        if (fineOrCoarse && escalate) {
            vm.setTrackingEnabled(true)
            requestBackgroundLocation()
        } else if (fineOrCoarse) {
            vm.fetchOwnLocationOnce(centerCamera = true, uploadToServer = false)
        }
    }

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (vm.hasForegroundLocationPermission()) {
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

            SankaTheme(
                themeMode = state.themeMode,
                accentColorHex = state.accentColorHex,
                textSizePreference = state.textSizePreference,
                liquidGlassEnabled = state.liquidGlassEnabled
            ) {
                Box(Modifier.fillMaxSize()) {
                    SankaAppShell(
                        state = state,
                        vm = vm,
                        widthSizeClass = windowSize.widthSizeClass,
                        onRequestForegroundLocation = { requestForegroundLocationOnly() },
                        onRequestAlwaysLocation = { requestAlwaysLocationForSharing() },
                        onRequestNotifications = { requestNotificationsForPlaceAlert() },
                        onRequestStartTracking = { vm.requestStartSharing() }
                    )
                    SankaSplashOverlay(iconPreset = state.appIconPreset, darkTheme = isDark)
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

    private fun requestForegroundLocationOnly() {
        pendingAlwaysAfterForeground = false
        foregroundLocationLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    private fun requestAlwaysLocationForSharing() {
        if (!vm.hasForegroundLocationPermission()) {
            pendingAlwaysAfterForeground = true
            foregroundLocationLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }
        vm.setTrackingEnabled(true)
        requestBackgroundLocation()
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private fun requestNotificationsForPlaceAlert() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
