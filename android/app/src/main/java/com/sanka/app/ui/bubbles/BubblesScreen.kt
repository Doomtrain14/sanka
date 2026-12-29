package com.sanka.app.ui.bubbles

import com.sanka.app.ui.navigation.LocalBottomBarClearance
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.maphub.MapLibreMapView
import com.sanka.app.ui.theme.SankaColors

private val bubblePalette = listOf("#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4")
private val bubbleIcons = listOf("home", "work", "school", "cafe", "gym", "pin")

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
    var confirmDelete by remember { mutableStateOf<com.sanka.app.data.model.BubbleDto?>(null) }

    confirmDelete?.let { doomed ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${doomed.name}?") },
            text = {
                Text(
                    if (doomed.scope == "group") "It disappears for everyone in ${bubbleGroupName(doomed, state)} and its alerts stop. This can't be undone."
                    else "Its arrival and departure alerts stop. This can't be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = null
                        vm.deleteBubble(doomed.id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { confirmDelete = null })
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SankaRadarHeroCard(
            title = "Place Alerts",
            subtitle = "Mark places like Home or Work for instant arrival & departure alerts",
            icon = Icons.Rounded.Radar,
            badgeText = "${state.bubbles.size} active",
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            contentAlignment = Alignment.TopEnd
        ) {
            SankaPrimaryButton(
                text = "Create Place Alert",
                icon = Icons.Rounded.AddLocationAlt,
                onClick = { vm.startBubbleStudio() },
                modifier = Modifier.fillMaxWidth()
            )
            if (!state.canCreateMoreBubbles) {
                SankaPaidBadge(
                    tier = state.requiredTierForMoreBubbles,
                    compact = true,
                    modifier = Modifier.offset(x = (-6).dp, y = (-6).dp)
                )
            }
        }

        // Aligned equal-width segmented toggle
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!showEventsTab) {
                SankaPrimaryButton("My Places (${state.bubbles.size})", { showEventsTab = false }, Modifier.weight(1f))
                SankaSecondaryButton("Alert History (${state.bubbleEvents.size})", { showEventsTab = true }, Modifier.weight(1f))
            } else {
                SankaSecondaryButton("My Places (${state.bubbles.size})", { showEventsTab = false }, Modifier.weight(1f))
                SankaPrimaryButton("Alert History (${state.bubbleEvents.size})", { showEventsTab = true }, Modifier.weight(1f))
            }
        }

        if (!showEventsTab) {
            if (state.bubbles.isEmpty()) {
                SankaCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text("Create your first place alert", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Mark places on the map (Home, Office, School) to receive instant notifications when group members arrive or leave.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    SankaPrimaryButton(
                        text = "Choose a Place on Map",
                        icon = Icons.Rounded.Radar,
                        onClick = { vm.startBubbleStudio() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = LocalBottomBarClearance.current),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.bubbles, key = { it.id }) { b ->
                        val tint = SankaColors.parseHex(b.color)
                        SankaCard(
                            padding = 12.dp,
                            onClick = { vm.editBubble(b) }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = tint.copy(alpha = 0.16f),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(bubbleIconVector(b.icon), contentDescription = null, tint = tint)
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(b.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${if (b.scope == "personal") "Only you" else "Shared with ${bubbleGroupName(b, state)}"} • ${b.radiusM.toInt()}m radius",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { vm.editBubble(b) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Edit place alert",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(onClick = { vm.toggleBubbleMute(b) }) {
                                    Icon(
                                        imageVector = if (b.muted) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                                        contentDescription = "Mute toggle",
                                        tint = if (b.muted) MaterialTheme.colorScheme.onSurfaceVariant else tint
                                    )
                                }
                                IconButton(onClick = { confirmDelete = b }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete place alert", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (state.bubbleEvents.isEmpty()) {
                SankaCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text("No place alerts yet", style = MaterialTheme.typography.titleMedium)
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
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = LocalBottomBarClearance.current),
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
                                    imageVector = if (ev.eventType == "exit") Icons.AutoMirrored.Rounded.Logout else Icons.AutoMirrored.Rounded.Login,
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

/** Name of the group a shared bubble belongs to ("your group" if it isn't loaded). */
private fun bubbleGroupName(b: com.sanka.app.data.model.BubbleDto, state: SankaUiState): String =
    state.groups.firstOrNull { it.id == b.groupId }?.name ?: "your group"

/**
 * Who sees a bubble: only you, or exactly one of your groups (its members only). Only the
 * bubble's owner can change it; group admins editing someone's bubble see who it's shared with.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BubbleSharingPicker(state: SankaUiState, vm: SankaViewModel) {
    val draft = state.bubbleDraft
    val group = state.groups.firstOrNull { it.id == draft.groupId }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Who sees it", style = MaterialTheme.typography.labelLarge)
        if (!draft.canChangeSharing) {
            Text(
                "Shared with ${group?.name ?: "a group"}. Only the person who made it can change this.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = draft.scope == "personal",
                onClick = { vm.updateBubbleDraft { it.copy(scope = "personal", groupId = null) } },
                label = { Text("Only me") },
                leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
            state.groups.forEach { g ->
                FilterChip(
                    selected = draft.scope == "group" && draft.groupId == g.id,
                    onClick = { vm.updateBubbleDraft { it.copy(scope = "group", groupId = g.id) } },
                    label = { Text(g.name, maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.Groups, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
            }
        }
        Text(
            if (draft.scope == "group" && group != null) "Everyone in ${group.name} sees this place alert and can get its notifications. Nobody outside the group does."
            else "Only you see this place alert and get its notifications.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
    val isEditing = draft.editingBubbleId != null
    val formContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + LocalBottomBarClearance.current),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(if (isEditing) "Edit Place Alert" else "Place Alert on Map", style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = { vm.updateBubbleDraft { it.copy(active = false) } }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close editor")
                }
            }

            OutlinedTextField(
                value = draft.name,
                onValueChange = { v -> vm.updateBubbleDraft { it.copy(name = v) } },
                label = { Text("Place Name") },
                placeholder = { Text("Home, Office, School…") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Icon picker row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                bubbleIcons.forEach { ic ->
                    val selected = draft.icon.equals(ic, ignoreCase = true)
                    val accent = SankaColors.parseHex(draft.color)
                    Surface(
                        onClick = { vm.updateBubbleDraft { it.copy(icon = ic) } },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) accent else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.weight(1f).height(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                bubbleIconVector(ic),
                                contentDescription = ic,
                                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Radius Slider + quick preset chips synced live to map polygon
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Alert Radius", style = MaterialTheme.typography.labelLarge)
                    Text(formatDistance(draft.radiusM), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = draft.radiusM.toFloat(),
                    onValueChange = { v -> vm.updateBubbleDraft { it.copy(radiusM = v.toDouble()) } },
                    valueRange = 50f..5000f,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(100.0 to "100m", 250.0 to "250m", 500.0 to "500m", 1000.0 to "1km").forEach { (rVal, rLbl) ->
                        FilterChip(
                            selected = kotlin.math.abs(draft.radiusM - rVal) < 20.0,
                            onClick = { vm.updateBubbleDraft { it.copy(radiusM = rVal) } },
                            label = { Text(rLbl) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            BubbleSharingPicker(state = state, vm = vm)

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
                    text = if (isEditing) "Save Changes" else "Save Place Alert",
                    icon = Icons.Rounded.Check,
                    onClick = { vm.saveBubbleDraft() },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    val mapContent: @Composable () -> Unit = {
        val pulseTransition = rememberInfiniteTransition(label = "studioRadar")
        val pulseScale by pulseTransition.animateFloat(
            initialValue = 0.7f,
            targetValue = 1.65f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "studioPulse"
        )
        val pulseAlpha by pulseTransition.animateFloat(
            initialValue = 0.55f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "studioPulseAlpha"
        )
        val draftTint = SankaColors.parseHex(draft.color)

        Box(modifier = Modifier.fillMaxSize()) {
            MapLibreMapView(
                serverUrl = state.serverUrl,
                currentUserId = state.currentUser?.id,
                members = state.displayMembers,
                bubbles = state.bubbles,
                showBubbles = true,
                historySegments = emptyList(),
                bubbleDraft = draft,
                cameraTarget = state.cameraTarget,
                darkTheme = darkTheme,
                onCameraIdleCenter = { lat, lng ->
                    vm.updateBubbleDraft { it.copy(centerLat = lat, centerLng = lng) }
                },
                modifier = Modifier.fillMaxSize()
            )
            // Animated pulsing radar crosshair showing exact bubble anchor
            Canvas(modifier = Modifier.align(Alignment.Center).size(72.dp)) {
                drawCircle(
                    color = draftTint.copy(alpha = pulseAlpha),
                    radius = (size.minDimension / 2.6f) * pulseScale,
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
            Surface(
                shape = CircleShape,
                color = draftTint,
                border = BorderStroke(2.5.dp, Color.White),
                modifier = Modifier.align(Alignment.Center).size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = bubbleIconVector(draft.icon),
                        contentDescription = "Place alert center",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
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
