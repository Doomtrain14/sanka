package com.sanka.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Battery0Bar
import androidx.compose.material.icons.rounded.Battery4Bar
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.DirectionsTransit
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalWifiOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.DeviceStatus
import com.sanka.app.ui.theme.SankaColors
import java.time.Duration
import java.time.Instant

@Composable
fun SankaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun SankaSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = tint)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun SankaCard(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun FloatingMapActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
    activeTint: Color = MaterialTheme.colorScheme.primary
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(44.dp),
        shape = RoundedCornerShape(14.dp),
        color = if (active) activeTint else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        shadowElevation = 4.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) Color.White else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun MemberAvatar(
    displayName: String,
    colorHex: String,
    avatarFullUrl: String? = null,
    isMoving: Boolean = false,
    size: Dp = 44.dp
) {
    val bgColor = SankaColors.parseHex(colorHex)
    val initials = displayName.trim()
        .split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "?" }

    var loadedBitmap by remember(avatarFullUrl) { mutableStateOf(AvatarImageCache.getCached(avatarFullUrl)) }
    LaunchedEffect(avatarFullUrl) {
        if (!avatarFullUrl.isNullOrBlank()) {
            loadedBitmap = AvatarImageCache.load(avatarFullUrl)
        } else {
            loadedBitmap = null
        }
    }

    val transition = rememberInfiniteTransition(label = "avatarPulse")
    val pulseScale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Reverse),
        label = "pulseScale"
    )

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size + 8.dp)) {
        if (isMoving) {
            Canvas(modifier = Modifier.size(size)) {
                drawCircle(
                    color = bgColor.copy(alpha = 0.24f),
                    radius = (this.size.minDimension / 2f) * pulseScale
                )
            }
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor)
                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            val bmp = loadedBitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size).clip(CircleShape)
                )
            } else {
                Text(
                    text = initials,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

fun activityIcon(type: String): ImageVector = when (type.lowercase()) {
    "walking" -> Icons.Rounded.DirectionsWalk
    "running" -> Icons.Rounded.DirectionsRun
    "cycling" -> Icons.Rounded.DirectionsBike
    "driving" -> Icons.Rounded.DirectionsCar
    "transit" -> Icons.Rounded.DirectionsTransit
    else -> Icons.Rounded.LocationOn
}

fun activityLabel(type: String): String = when (type.lowercase()) {
    "walking" -> "Walking"
    "running" -> "Running"
    "cycling" -> "Cycling"
    "driving" -> "Driving"
    "transit" -> "Transit"
    "stationary" -> "Stationary"
    else -> "Active"
}

@Composable
fun ActivityBadge(
    activityType: String,
    speedMps: Double = 0.0
) {
    val color = SankaColors.activityColor(activityType)
    val speedKmh = (speedMps * 3.6).toInt()
    val label = if (speedKmh >= 4 && activityType.lowercase() != "stationary") {
        "${activityLabel(activityType)} • $speedKmh km/h"
    } else {
        activityLabel(activityType)
    }

    AnimatedContent(
        targetState = Pair(activityType, label),
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
        label = "activityBadge"
    ) { (act, text) ->
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = color.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(activityIcon(act), contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
                Text(text, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceInfoChipsRow(
    device: DeviceStatus?,
    lastSeenIso: String? = null
) {
    if (device == null && lastSeenIso == null) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (device != null && device.batteryLevel >= 0) {
            val bColor = if (device.isCharging) SankaColors.ChargingBlue else SankaColors.batteryColor(device.batteryLevel)
            val bIcon = when {
                device.isCharging -> Icons.Rounded.BatteryChargingFull
                device.batteryLevel >= 75 -> Icons.Rounded.BatteryFull
                device.batteryLevel >= 25 -> Icons.Rounded.Battery4Bar
                else -> Icons.Rounded.Battery0Bar
            }
            InfoChip(
                icon = bIcon,
                label = "${device.batteryLevel}%${if (device.lowPowerMode) " Saver" else ""}",
                tint = bColor
            )
        }
        if (device != null && device.networkType.isNotBlank() && device.networkType != "unknown") {
            val (nIcon, nLabel) = when (device.networkType.lowercase()) {
                "wifi" -> Icons.Rounded.Wifi to "Wi-Fi"
                "cellular_5g" -> Icons.Rounded.SignalCellularAlt to "5G"
                "cellular_lte" -> Icons.Rounded.SignalCellularAlt to "LTE"
                "cellular" -> Icons.Rounded.SignalCellularAlt to "Cellular"
                "offline" -> Icons.Rounded.SignalWifiOff to "Offline"
                else -> Icons.Rounded.SignalCellularAlt to device.networkType
            }
            InfoChip(icon = nIcon, label = nLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (device != null && device.deviceModel.isNotBlank()) {
            val osTag = if (device.osName.isNotBlank()) "${device.deviceModel} • ${device.osName}" else device.deviceModel
            InfoChip(icon = Icons.Rounded.PhoneAndroid, label = osTag, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val relTime = formatRelativeTime(lastSeenIso ?: device?.updatedAt)
        if (relTime.isNotBlank()) {
            InfoChip(icon = null, label = relTime, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoChip(icon: ImageVector?, label: String, tint: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
            }
            Text(label, color = tint, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

fun formatRelativeTime(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    return try {
        val then = Instant.parse(iso)
        val secs = Duration.between(then, Instant.now()).seconds.coerceAtLeast(0)
        when {
            secs < 45 -> "Just now"
            secs < 3600 -> "${secs / 60}m ago"
            secs < 86400 -> "${secs / 3600}h ago"
            else -> "${secs / 86400}d ago"
        }
    } catch (_: Throwable) {
        ""
    }
}

fun formatDistance(meters: Double): String {
    return if (meters >= 1000.0) {
        String.format("%.1f km", meters / 1000.0)
    } else {
        "${meters.toInt()} m"
    }
}

fun formatDuration(seconds: Long): String {
    val mins = (seconds / 60).coerceAtLeast(1)
    return if (mins >= 60) {
        "${mins / 60}h ${mins % 60}m"
    } else {
        "${mins} min"
    }
}

@Composable
fun QrCodeImage(content: String, size: Dp = 180.dp) {
    val bitmap = remember(content) {
        try {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 360, 360)
            val bmp = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888)
            for (x in 0 until 360) {
                for (y in 0 until 360) {
                    bmp.setPixel(x, y, if (matrix.get(x, y)) 0xFF0F172A.toInt() else 0xFFFFFFFF.toInt())
                }
            }
            bmp
        } catch (_: Throwable) {
            null
        }
    }
    if (bitmap != null) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color.White,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "QR Code",
                modifier = Modifier.size(size).padding(10.dp)
            )
        }
    }
}
