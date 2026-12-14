package com.sanka.app.ui.bubbles

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.maphub.MapLibreMapView
import com.sanka.app.ui.theme.SankaColors

private val bubblePalette = listOf("#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4")

@Composable
fun BubblesScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    isTablet: Boolean,
    darkTheme: Boolean
) {
    if (state.bubbleDraft.active) {
        BubbleStudioView(state = state, vm = vm, isTablet = isTablet, darkTheme = darkTheme)
        return
    }

    var showEventsTab by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Bubble Map Spaces", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Personal & group geofence triggers",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SankaPrimaryButton(
                text = "New Bubble",
                icon = Icons.Rounded.AddLocationAlt,
                onClick = { vm.startBubbleStudio() }
            )
        }

        // Aligned equal-width segmented toggle
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!showEventsTab) {
                SankaPrimaryButton("My Bubbles (${state.bubbles.size})", { showEventsTab = false }, Modifier.weight(1f))
                SankaSecondaryButton("Alerts (${state.bubbleEvents.size})", { showEventsTab = true }, Modifier.weight(1f))
            } else {
                SankaSecondaryButton("My Bubbles (${state.bubbles.size})", { showEventsTab = false }, Modifier.weight(1f))
                SankaPrimaryButton("Alerts (${state.bubbleEvents.size})", { showEventsTab = true }, Modifier.weight(1f))
            }
        }

        if (!showEventsTab) {
            if (state.bubbles.isEmpty()) {
                SankaCard {
                    Text("Create your first Bubble Space", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Place circular geofence bubbles on the map (Home, Office, School) to receive instant notifications when group members arrive or leave.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    SankaPrimaryButton(
                        text = "Open Interactive Map Studio",
                        icon = Icons.Rounded.Radar,
                        onClick = { vm.startBubbleStudio() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.bubbles, key = { it.id }) { b ->
                        val tint = SankaColors.parseHex(b.color)
                        SankaCard(padding = 14.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = tint.copy(alpha = 0.16f),
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Radar, contentDescription = null, tint = tint)
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(b.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${if (b.scope == "personal") "Personal Private" else "Shared Group"} • ${b.radiusM.toInt()}m radius",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { vm.toggleBubbleMute(b) }) {
                                    Icon(
                                        imageVector = if (b.muted) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                                        contentDescription = "Mute toggle",
                                        tint = if (b.muted) MaterialTheme.colorScheme.onSurfaceVariant else tint
                                    )
                                }
                                IconButton(onClick = { vm.deleteBubble(b.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete bubble", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (state.bubbleEvents.isEmpty()) {
                SankaCard {
                    Text("No bubble alerts yet", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Arrival and departure notifications will appear here in real time.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.bubbleEvents, key = { it.id }) { ev ->
                        val tint = SankaColors.parseHex(ev.bubbleColor)
                        val verb = if (ev.eventType == "exit") "left" else "arrived at"
                        SankaCard(padding = 14.dp) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = if (ev.eventType == "exit") Icons.Rounded.Logout else Icons.Rounded.Login,
                                    contentDescription = null,
                                    tint = tint
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${ev.subjectName} $verb ${ev.bubbleName}", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        formatRelativeTime(ev.triggeredAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleStudioView(
    state: SankaUiState,
    vm: SankaViewModel,
    isTablet: Boolean,
    darkTheme: Boolean
) {
    val draft = state.bubbleDraft
    val formContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Place Bubble on Map", style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = { vm.updateBubbleDraft { it.copy(active = false) } }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close studio")
                }
            }

            Text(
                "Pan the map to center your bubble, then adjust the radius slider.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = draft.name,
                onValueChange = { v -> vm.updateBubbleDraft { it.copy(name = v) } },
                label = { Text("Bubble Name") },
                placeholder = { Text("Home, Office, Campus…") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Radius Slider (50m – 5,000m) synced live to map polygon!
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Bubble Radius", style = MaterialTheme.typography.labelLarge)
                    Text(formatDistance(draft.radiusM), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = draft.radiusM.toFloat(),
                    onValueChange = { v -> vm.updateBubbleDraft { it.copy(radiusM = v.toDouble()) } },
                    valueRange = 50f..5000f,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Personal Private vs Shared Group scope
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = draft.scope == "personal",
                    onClick = { vm.updateBubbleDraft { it.copy(scope = "personal") } },
                    label = { Text("Personal Private") },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = draft.scope == "group",
                    enabled = state.groups.isNotEmpty(),
                    onClick = { vm.updateBubbleDraft { it.copy(scope = "group", groupId = state.selectedGroupId ?: state.groups.firstOrNull()?.id) } },
                    label = { Text("Shared with Group") },
                    modifier = Modifier.weight(1f)
                )
            }

            // Bubble Color Swatches
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                bubblePalette.forEach { hex ->
                    val selected = draft.color.equals(hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(SankaColors.parseHex(hex))
                            .border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable { vm.updateBubbleDraft { it.copy(color = hex) } }
                    )
                }
            }

            // Arrival / Departure triggers
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Checkbox(
                        checked = draft.triggerOnEnter,
                        onCheckedChange = { v -> vm.updateBubbleDraft { it.copy(triggerOnEnter = v) } }
                    )
                    Text("On Arrive", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Checkbox(
                        checked = draft.triggerOnExit,
                        onCheckedChange = { v -> vm.updateBubbleDraft { it.copy(triggerOnExit = v) } }
                    )
                    Text("On Leave", style = MaterialTheme.typography.bodyMedium)
                }
            }

            Spacer(Modifier.weight(1f))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SankaSecondaryButton(
                    text = "Cancel",
                    onClick = { vm.updateBubbleDraft { it.copy(active = false) } },
                    modifier = Modifier.weight(1f)
                )
                SankaPrimaryButton(
                    text = "Save Bubble",
                    icon = Icons.Rounded.Check,
                    onClick = { vm.saveBubbleDraft() },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    val mapContent: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxSize()) {
            MapLibreMapView(
                serverUrl = state.serverUrl,
                members = state.liveMembers,
                bubbles = state.bubbles,
                showBubbles = true,
                historySegments = emptyList(),
                scrubberPoint = null,
                bubbleDraft = draft,
                cameraTarget = state.cameraTarget,
                darkTheme = darkTheme,
                onCameraIdleCenter = { lat, lng ->
                    vm.updateBubbleDraft { it.copy(centerLat = lat, centerLng = lng) }
                },
                modifier = Modifier.fillMaxSize()
            )
            // Center crosshair pin showing exact bubble anchor
            Icon(
                imageVector = Icons.Rounded.MyLocation,
                contentDescription = "Bubble Center",
                tint = SankaColors.parseHex(draft.color),
                modifier = Modifier.align(Alignment.Center).size(30.dp)
            )
        }
    }

    if (isTablet) {
        Row(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.width(370.dp).fillMaxHeight(),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) { formContent() }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) { mapContent() }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(0.45f).fillMaxWidth()) { mapContent() }
            Surface(
                modifier = Modifier.weight(0.55f).fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) { formContent() }
        }
    }
}
