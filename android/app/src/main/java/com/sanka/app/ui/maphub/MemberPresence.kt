package com.sanka.app.ui.maphub

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Battery0Bar
import androidx.compose.material.icons.rounded.Battery4Bar
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalWifiOff
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.DeviceStatus
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.ui.components.activityIcon
import com.sanka.app.ui.components.activityLabel
import com.sanka.app.ui.components.formatUpdatedRelativeTime
import com.sanka.app.ui.components.shortenDeviceModel
import com.sanka.app.ui.components.unknownActivityReason
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLng = Math.toRadians(lng2 - lng1)
    val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
    return 2 * r * asin(sqrt(a))
}

/** The smallest active bubble that contains the point, so "Home" wins over a larger "Neighborhood". */
fun bubbleContaining(lat: Double, lng: Double, bubbles: List<BubbleDto>): BubbleDto? =
    bubbles
        .filter { it.isActive && distanceMeters(lat, lng, it.centerLat, it.centerLng) <= it.radiusM }
        .minByOrNull { it.radiusM }

/** Short "where" text for a reverse-geocoded address: neighborhood, else city, else province. */
fun shortPlaceName(subLocality: String?, locality: String?, subAdminArea: String?, adminArea: String?): String? =
    listOf(subLocality, locality, subAdminArea, adminArea).firstOrNull { !it.isNullOrBlank() }?.trim()

/** Cached reverse geocoding (about 110 m buckets) so scrolling the member list stays cheap. */
object PlaceNameCache {
    private val cache = ConcurrentHashMap<String, String>()

    private fun key(lat: Double, lng: Double) = String.format(Locale.US, "%.3f,%.3f", lat, lng)

    fun cached(lat: Double, lng: Double): String? = cache[key(lat, lng)]?.takeIf { it.isNotEmpty() }

    suspend fun lookup(context: Context, lat: Double, lng: Double): String? {
        val k = key(lat, lng)
        cache[k]?.let { return it.ifEmpty { null } }
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
        val address: Address? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(lat, lng, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) { cont.resume(addresses.firstOrNull()) }
                        override fun onError(errorMessage: String?) { cont.resume(null) }
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
                }
            }
        }.getOrNull()
        val name = address?.let { shortPlaceName(it.subLocality, it.locality, it.subAdminArea, it.adminArea) }
        // Remember misses too (as empty) so offline devices don't retry on every recomposition.
        cache[k] = name.orEmpty()
        return name
    }
}

/** [near]: the establishment is a landmark close by rather than where the member is. */
data class MemberPlace(val label: String, val inBubble: Boolean, val establishment: Boolean = false, val near: Boolean = false, val inside: Boolean = false)

@Composable
fun rememberMemberPlace(member: GroupMemberLiveDto, bubbles: List<BubbleDto>): MemberPlace? {
    val loc = member.location ?: return null
    if (!member.sharingVisible) return null
    val bubble = bubbleContaining(loc.latitude, loc.longitude, bubbles)
    if (bubble != null) return MemberPlace(bubble.name, inBubble = true)
    // The server names nearby establishments ("Jollibee"); the phone's geocoder only knows areas.
    loc.place?.let { p ->
        p.name?.takeIf { it.isNotBlank() }?.let { return MemberPlace(it, inBubble = false, establishment = true, near = p.isNear, inside = p.inside) }
        (p.area ?: p.city)?.takeIf { it.isNotBlank() }?.let { return MemberPlace(it, inBubble = false) }
    }
    val context = LocalContext.current
    val name by produceState(PlaceNameCache.cached(loc.latitude, loc.longitude), loc.latitude, loc.longitude) {
        value = PlaceNameCache.lookup(context, loc.latitude, loc.longitude)
    }
    return name?.let { MemberPlace(it, inBubble = false) }
}

/** Explains *why* a member has no live location yet instead of one generic placeholder. */
fun noLocationReason(
    member: GroupMemberLiveDto,
    isSelf: Boolean = false,
    selfTrackingEnabled: Boolean = true,
    selfPermissionDenied: Boolean = false,
    selfGloballyPaused: Boolean = false
): String {
    if (!member.sharingVisible) return "Sharing paused"
    if (isSelf) {
        if (selfPermissionDenied) return "Location permission is off"
        if (selfGloballyPaused) return "Your sharing is paused"
        if (!selfTrackingEnabled) return "This phone's GPS is off"
        return "Waiting for GPS fix…"
    }
    val first = member.displayName.trim().substringBefore(' ').ifBlank { member.displayName }
    val dev = member.device ?: return "$first hasn't opened Sanka yet"
    when (dev.locationPermission.lowercase()) {
        "denied", "restricted" -> return "Location access off on $first's phone"
        "when_in_use" -> return "$first only shares while app is open"
    }
    if (dev.networkType.lowercase() == "offline") return "$first's phone is offline"
    return "Waiting for GPS from $first's phone"
}

/** Right-aligned "Walking · in Makati" / "Stationary · at Home" label for a member. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemberActivityPlace(
    member: GroupMemberLiveDto,
    bubbles: List<BubbleDto>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    isSelf: Boolean = false,
    selfTrackingEnabled: Boolean = true,
    selfPermissionDenied: Boolean = false,
    selfGloballyPaused: Boolean = false
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val allowWrap = LocalDensity.current.fontScale >= 1.25f
    var showUnknownReason by remember { mutableStateOf(false) }
    if (!member.sharingVisible) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = SankaColors.GhostViolet, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text("Sharing paused", style = MaterialTheme.typography.bodySmall, color = SankaColors.GhostViolet, fontWeight = FontWeight.SemiBold, maxLines = if (allowWrap) 2 else 1)
        }
        return
    }
    val loc = member.location
    if (loc == null) {
        val reason = noLocationReason(
            member = member,
            isSelf = isSelf,
            selfTrackingEnabled = selfTrackingEnabled,
            selfPermissionDenied = selfPermissionDenied,
            selfGloballyPaused = selfGloballyPaused
        )
        Text(
            reason,
            modifier = modifier,
            style = MaterialTheme.typography.bodySmall,
            color = muted,
            maxLines = if (allowWrap) 3 else 1,
            overflow = TextOverflow.Ellipsis
        )
        return
    }
    val place = rememberMemberPlace(member, bubbles)
    val displayAct = loc.displayActivity()
    val isUnknown = displayAct == "unknown"
    val color = SankaColors.activityColor(displayAct)
    val activity = activityLabel(displayAct)
    val placePrefix = if (place != null) {
        when {
            place.inBubble -> "at "
            place.establishment && place.inside -> if (loc.activityType == "stationary") "at " else "in "
            place.establishment -> if (loc.activityType == "stationary" && !place.near) "at " else "near "
            else -> "in "
        } + place.label
    } else null

    if (allowWrap) {
        FlowRow(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = if (isUnknown) Modifier.clickable { showUnknownReason = true } else Modifier,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(activityIcon(displayAct), contentDescription = if (isUnknown) "Why activity is unknown" else null, tint = color, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                if (!compact || place == null) {
                    Text(activity, style = MaterialTheme.typography.bodySmall, color = color, fontWeight = FontWeight.SemiBold)
                }
            }
            if (place != null && placePrefix != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (place.inBubble) {
                        Icon(Icons.Rounded.Radar, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(
                        placePrefix,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (place.inBubble) MaterialTheme.colorScheme.primary else muted,
                        fontWeight = if (place.inBubble) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = if (isUnknown) Modifier.clickable { showUnknownReason = true } else Modifier,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(activityIcon(displayAct), contentDescription = if (isUnknown) "Why activity is unknown" else null, tint = color, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                // Compact mode (floating card) keeps only the activity icon when a place is known.
                if (!compact || place == null) {
                    Text(activity, style = MaterialTheme.typography.bodySmall, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
            if (place != null && placePrefix != null) {
                if (!compact) Text(" · ", style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1)
                if (place.inBubble) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(3.dp))
                }
                Text(
                    placePrefix,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (place.inBubble) MaterialTheme.colorScheme.primary else muted,
                    fontWeight = if (place.inBubble) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }
    }
    if (showUnknownReason) {
        AlertDialog(
            onDismissRequest = { showUnknownReason = false },
            title = { Text("Activity unknown") },
            text = { Text(unknownActivityReason(member.displayName, loc)) },
            confirmButton = {
                TextButton(onClick = { showUnknownReason = false }) { Text("OK") }
            }
        )
    }
}

data class NetworkVisual(val icon: ImageVector, val label: String)

fun networkVisual(type: String): NetworkVisual? = when (type.lowercase()) {
    "wifi" -> NetworkVisual(Icons.Rounded.Wifi, "Wi-Fi")
    "cellular_5g" -> NetworkVisual(Icons.Rounded.SignalCellularAlt, "5G")
    "cellular_lte" -> NetworkVisual(Icons.Rounded.SignalCellularAlt, "4G")
    "cellular_3g" -> NetworkVisual(Icons.Rounded.SignalCellularAlt, "3G")
    "cellular_2g" -> NetworkVisual(Icons.Rounded.SignalCellularAlt, "E")
    "cellular" -> NetworkVisual(Icons.Rounded.SignalCellularAlt, "Cell")
    "offline" -> NetworkVisual(Icons.Rounded.SignalWifiOff, "Offline")
    else -> null
}

/** Left-aligned battery · network · phone line (wraps gracefully at large system text sizes). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemberDeviceLine(device: DeviceStatus?, modifier: Modifier = Modifier) {
    if (device == null) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val allowWrap = LocalDensity.current.fontScale >= 1.25f
    val model = shortenDeviceModel(device.deviceModel)
    val content: @Composable () -> Unit = {
        if (device.batteryLevel >= 0) {
            val bColor = if (device.isCharging) SankaColors.ChargingBlue else SankaColors.batteryColor(device.batteryLevel)
            val bIcon = when {
                device.isCharging -> Icons.Rounded.BatteryChargingFull
                device.batteryLevel >= 75 -> Icons.Rounded.BatteryFull
                device.batteryLevel >= 25 -> Icons.Rounded.Battery4Bar
                else -> Icons.Rounded.Battery0Bar
            }
            InlineStat(bIcon, "${device.batteryLevel}%", bColor, textColor = muted, allowWrap = allowWrap)
        }
        networkVisual(device.networkType)?.let { InlineStat(it.icon, it.label, muted, allowWrap = allowWrap) }
        if (model.isNotBlank()) {
            InlineStat(Icons.Rounded.PhoneAndroid, model, muted, allowWrap = allowWrap)
        }
    }
    if (allowWrap) {
        FlowRow(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            content()
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (device.batteryLevel >= 0) {
                val bColor = if (device.isCharging) SankaColors.ChargingBlue else SankaColors.batteryColor(device.batteryLevel)
                val bIcon = when {
                    device.isCharging -> Icons.Rounded.BatteryChargingFull
                    device.batteryLevel >= 75 -> Icons.Rounded.BatteryFull
                    device.batteryLevel >= 25 -> Icons.Rounded.Battery4Bar
                    else -> Icons.Rounded.Battery0Bar
                }
                InlineStat(bIcon, "${device.batteryLevel}%", bColor, textColor = muted, allowWrap = false)
            }
            networkVisual(device.networkType)?.let { InlineStat(it.icon, it.label, muted, allowWrap = false) }
            if (model.isNotBlank()) {
                InlineStat(Icons.Rounded.PhoneAndroid, model, muted, modifier = Modifier.weight(1f, fill = false), allowWrap = false)
            }
        }
    }
}

@Composable
private fun InlineStat(icon: ImageVector, label: String, tint: Color, modifier: Modifier = Modifier, textColor: Color = tint, allowWrap: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(3.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            fontWeight = FontWeight.Medium,
            maxLines = if (allowWrap) 2 else 1,
            softWrap = allowWrap,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** "Updated 3 min ago" style text for a member's latest fix. */
fun memberUpdatedLabel(member: GroupMemberLiveDto): String {
    val iso = member.location?.recordedAt ?: member.device?.updatedAt
    return formatUpdatedRelativeTime(iso)
}
