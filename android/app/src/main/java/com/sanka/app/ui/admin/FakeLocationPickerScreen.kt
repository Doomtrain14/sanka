package com.sanka.app.ui.admin

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.CameraTarget
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.maphub.MapLibreMapView
import com.sanka.app.ui.maphub.PlaceNameCache
import java.util.Locale

internal fun parseFakeCoordinates(raw: String): Pair<Double, Double>? {
    val parts = raw.replace("°", "")
        .split(',', ' ', '\t')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (parts.size != 2) return null
    val lat = parts[0].toDoubleOrNull() ?: return null
    val lng = parts[1].toDoubleOrNull() ?: return null
    if (!lat.isFinite() || !lng.isFinite() || lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) {
        return null
    }
    return lat to lng
}

private data class FakeActivityOption(val id: String, val label: String, val icon: ImageVector)

@Composable
fun FakeLocationPickerScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    isTablet: Boolean,
    darkTheme: Boolean
) {
    val context = LocalContext.current
    val draft = state.fakeLocationDraft
    val primary = MaterialTheme.colorScheme.primary

    var coordInput by remember { mutableStateOf("") }
    var coordError by remember { mutableStateOf<String?>(null) }
    var pickerCamera by remember { mutableStateOf<CameraTarget?>(CameraTarget(draft.latitude, draft.longitude, 15.2)) }
    var placeName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(draft.latitude, draft.longitude) {
        placeName = PlaceNameCache.cached(draft.latitude, draft.longitude)
            ?: PlaceNameCache.lookup(context, draft.latitude, draft.longitude)
    }

    val activities = remember {
        listOf(
            FakeActivityOption("stationary", "Stationary", Icons.Rounded.AccessibilityNew),
            FakeActivityOption("walking", "Walking", Icons.AutoMirrored.Rounded.DirectionsWalk),
            FakeActivityOption("running", "Running", Icons.AutoMirrored.Rounded.DirectionsRun),
            FakeActivityOption("driving", "Driving", Icons.Rounded.DirectionsCar)
        )
    }
    val durations = remember {
        listOf(0 to "Manual", 60 to "1h", 180 to "3h", 480 to "8h", 1440 to "24h")
    }

    val mapContent: @Composable () -> Unit = {
        val pulseTransition = rememberInfiniteTransition(label = "fakeLocPulse")
        val pulseScale by pulseTransition.animateFloat(
            initialValue = 0.7f,
            targetValue = 1.65f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "fakeLocScale"
        )
        val pulseAlpha by pulseTransition.animateFloat(
            initialValue = 0.55f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "fakeLocAlpha"
        )

        Box(modifier = Modifier.fillMaxSize()) {
            MapLibreMapView(
                serverUrl = state.serverUrl,
                currentUserId = state.currentUser?.id,
                members = state.displayMembers,
                bubbles = state.bubbles,
                showBubbles = true,
                historySegments = emptyList(),
                bubbleDraft = null,
                cameraTarget = pickerCamera,
                darkTheme = darkTheme,
                onCameraIdleCenter = { lat, lng ->
                    vm.updateFakeLocationDraft { it.copy(latitude = lat, longitude = lng) }
                },
                modifier = Modifier.fillMaxSize()
            )
            Canvas(modifier = Modifier.align(Alignment.Center).size(72.dp)) {
                drawCircle(
                    color = primary.copy(alpha = pulseAlpha),
                    radius = (size.minDimension / 2.6f) * pulseScale,
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
            Surface(
                shape = CircleShape,
                color = primary,
                border = BorderStroke(2.5.dp, Color.White),
                modifier = Modifier.align(Alignment.Center).size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = "Fake location crosshair",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                placeName?.takeIf { it.isNotBlank() }?.let { place ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shadowElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Rounded.Place, contentDescription = null, tint = primary, modifier = Modifier.size(15.dp))
                            Text(place, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } ?: Spacer(Modifier.width(1.dp))

                state.ownLocation?.let { real ->
                    Surface(
                        onClick = {
                            vm.updateFakeLocationDraft { it.copy(latitude = real.latitude, longitude = real.longitude) }
                            pickerCamera = CameraTarget(real.latitude, real.longitude, 16.0)
                        },
                        shape = CircleShape,
                        color = primary,
                        shadowElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Text("Pin Real GPS", style = MaterialTheme.typography.labelMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    val formContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (state.isFakeLocationActive) "Update Fake Location" else "Set Fake Location",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        String.format(Locale.US, "%.5f, %.5f", draft.latitude, draft.longitude),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { vm.updateFakeLocationDraft { it.copy(active = false) } }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close fake location picker")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = coordInput,
                    onValueChange = {
                        coordInput = it
                        coordError = null
                    },
                    placeholder = { Text("Jump to lat, lng (e.g. 35.6812, 139.7671)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = {
                        val parsed = parseFakeCoordinates(coordInput)
                        if (parsed != null) {
                            coordError = null
                            vm.updateFakeLocationDraft { it.copy(latitude = parsed.first, longitude = parsed.second) }
                            pickerCamera = CameraTarget(parsed.first, parsed.second, 15.5)
                        } else {
                            coordError = "Enter valid coordinates as lat, lng"
                        }
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Jump")
                }
            }
            coordError?.let { err ->
                Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Activity", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    activities.forEach { item ->
                        FilterChip(
                            selected = draft.activityType == item.id,
                            onClick = { vm.updateFakeLocationDraft { it.copy(activityType = item.id) } },
                            leadingIcon = { Icon(item.icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(item.label) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Auto-stop", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    durations.forEach { (mins, label) ->
                        val sel = draft.durationMinutes == mins
                        Surface(
                            onClick = { vm.updateFakeLocationDraft { it.copy(durationMinutes = mins) } },
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = draft.label,
                onValueChange = { v -> vm.updateFakeLocationDraft { it.copy(label = v.take(80)) } },
                placeholder = { Text("Private note (optional, only visible to you)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                "Runs server-side so other members—including older app versions—see this spot naturally while your real GPS is ignored.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.isFakeLocationActive) {
                    SankaSecondaryButton(
                        text = "Turn Off",
                        icon = Icons.Rounded.LocationOff,
                        tint = MaterialTheme.colorScheme.error,
                        onClick = { vm.disableFakeLocation() },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    SankaSecondaryButton(
                        text = "Cancel",
                        onClick = { vm.updateFakeLocationDraft { it.copy(active = false) } },
                        modifier = Modifier.weight(1f)
                    )
                }
                SankaPrimaryButton(
                    text = if (state.isFakeLocationActive) "Update Spot" else "Set Fake Location",
                    icon = Icons.Rounded.CheckCircle,
                    onClick = { vm.saveFakeLocation() },
                    modifier = Modifier.weight(1.3f)
                )
            }
        }
    }

    if (isTablet) {
        Row(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.width(370.dp).fillMaxHeight(),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                formContent()
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                mapContent()
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                mapContent()
            }
            HorizontalDivider()
            Box(modifier = Modifier.fillMaxWidth().height(370.dp)) {
                formContent()
            }
        }
    }
}
