package com.sanka.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sanka.app.service.LocationForegroundService
import com.sanka.app.service.TrackingGuard
import com.sanka.app.service.TrackingPolicy
import com.sanka.app.ui.components.SankaSecondaryButton
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/**
 * Live status of location sharing plus one-tap fixes for whatever can stop it: background
 * location ("Allow all the time"), activity recognition, and battery restrictions.
 */
@Composable
fun TrackingHealthSection(showDetails: Boolean) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val status by LocationForegroundService.status.collectAsState()

    fun isBatteryExempt(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }
    fun hasBackground() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun hasMotion() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(context, Manifest.permission.ACTIVITY_RECOGNITION)
    fun hasPrecise() = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    var batteryExempt by remember { mutableStateOf(isBatteryExempt()) }
    var background by remember { mutableStateOf(hasBackground()) }
    var motion by remember { mutableStateOf(hasMotion()) }
    var precise by remember { mutableStateOf(hasPrecise()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                batteryExempt = isBatteryExempt()
                background = hasBackground()
                motion = hasMotion()
                precise = hasPrecise()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(showDetails) {
        if (!showDetails) return@LaunchedEffect
        while (true) {
            delay(5_000)
            now = System.currentTimeMillis()
        }
    }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        background = ok
        if (!ok && activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) openAppSettings(context)
    }
    // Android only offers precise location when fine and coarse are asked for together.
    val preciseLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        precise = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (precise && TrackingGuard.shouldTrack(context)) {
            LocationForegroundService.start(context)
        } else if (!precise && activity != null &&
            !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
        ) openAppSettings(context)
    }
    val motionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        motion = ok
        if (ok && TrackingGuard.shouldTrack(context)) {
            // Restart so the service registers for activity updates.
            LocationForegroundService.start(context)
        } else if (!ok && activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACTIVITY_RECOGNITION)
        ) openAppSettings(context)
    }

    Spacer(Modifier.height(4.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    Spacer(Modifier.height(8.dp))

    // Live status line
    val (dotColor, headline) = when {
        !status.running -> SankaColors.BatteryLow to "Not running — open Sanka to resume"
        status.mode == TrackingPolicy.Mode.MOVING -> SankaColors.ActivityWalking to "Live · on the move (GPS)"
        else -> SankaColors.ActivityDriving to "Live · still (low-power check-ins)"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(dotColor, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(headline, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
    if (showDetails && status.running) {
        val parts = buildList {
            if (status.lastUploadMs > 0) add("Sent ${ago(now - status.lastUploadMs)}")
            status.lastAccuracyM?.let { add("±${it.toInt()} m") }
            if (status.pendingPoints > 0) add("${status.pendingPoints} waiting to upload")
            status.motion?.let { add(it.replaceFirstChar(Char::uppercase)) }
        }
        if (parts.isNotEmpty()) {
            Text(
                parts.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 17.dp, top = 2.dp)
            )
        }
    }

    val issues = buildList {
        if (!precise) add(
            HealthIssue(
                Icons.Rounded.MyLocation,
                "Precise location is off",
                "Sanka only gets your area (within a few kilometres), so your pin and paths are rough.",
                "Use precise location"
            ) {
                preciseLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        )
        if (!background) add(
            HealthIssue(
                Icons.Rounded.LocationOn,
                "Location: allow all the time",
                "Lets Sanka resume sharing by itself after a restart or app update.",
                "Allow all the time"
            ) { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        )
        if (!motion) add(
            HealthIssue(
                Icons.AutoMirrored.Rounded.DirectionsWalk,
                "Physical activity",
                "Detects walking and driving instantly and saves battery while you're still.",
                "Allow activity detection"
            ) { motionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) }
        )
        if (!batteryExempt) add(
            HealthIssue(
                Icons.Rounded.BatteryChargingFull,
                "Battery optimization is on",
                "Android may pause Sanka in the background, delaying location updates and message alerts.",
                "Allow background activity"
            ) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                runCatching { context.startActivity(intent) }.onFailure {
                    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
            }
        )
    }

    if (!showDetails) {
        if (issues.isNotEmpty()) {
            Text("Check tracking options: ${issues.joinToString { it.title }}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    Spacer(Modifier.height(10.dp))
    if (issues.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SankaColors.BatteryHigh, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "Background sharing is fully set up",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            issues.forEach { issue -> HealthIssueRow(issue) }
        }
    }
}

private data class HealthIssue(
    val icon: ImageVector,
    val title: String,
    val detail: String,
    val action: String,
    val onFix: () -> Unit
)

@Composable
private fun HealthIssueRow(issue: HealthIssue) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SankaColors.BatteryMedium.copy(alpha = 0.08f),
        border = androidx.compose.foundation.BorderStroke(1.dp, SankaColors.BatteryMedium.copy(alpha = 0.28f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = SankaColors.BatteryMedium, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Icon(issue.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(issue.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            Text(
                issue.detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
            )
            SankaSecondaryButton(text = issue.action, onClick = issue.onFix, modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun ago(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 10 -> "just now"
        s < 60 -> "${s}s ago"
        s < 3600 -> "${s / 60}m ago"
        else -> "${s / 3600}h ago"
    }
}
