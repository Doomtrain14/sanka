package com.sanka.app.ui.maphub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.history.PathHistoryPanel
import com.sanka.app.ui.theme.SankaColors

@Composable
fun MapHubScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    isTablet: Boolean,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit
) {
    val scrubberCoord = state.allHistoryPoints.getOrNull(state.scrubberIndex)?.second

    if (isTablet) {
        // Adaptive Tablet Dual-Pane Layout: expands smoothly to 420dp when Path History is open
        val sidebarWidth by animateDpAsState(
            targetValue = if (state.historyMember != null) 420.dp else 360.dp,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
            label = "tabletPanelWidth"
        )
        Row(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.width(sidebarWidth).fillMaxHeight(),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                AnimatedContent(
                    targetState = state.historyMember,
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it / 4 } + fadeIn(tween(220))) togetherWith
                            (slideOutVertically(tween(180)) { it / 6 } + fadeOut(tween(150)))
                    },
                    label = "tabletHistoryAnim"
                ) { histMember ->
                    if (histMember != null) {
                        PathHistoryPanel(
                            serverUrl = state.serverUrl,
                            member = histMember,
                            selectedDays = state.historyDays,
                            history = state.historyResponse,
                            scrubberIndex = state.scrubberIndex,
                            allPoints = state.allHistoryPoints,
                            onChangeDays = { vm.openMemberHistory(histMember, it) },
                            onScrub = { vm.setScrubberIndex(it) },
                            onFocusSegment = { seg -> vm.focusOnCoordinate(seg.centerLat, seg.centerLng, 15.5) },
                            onClose = { vm.closeMemberHistory() }
                        )
                    } else {
                        FriendsPanelContent(
                            state = state,
                            onSelectGroup = { vm.selectGroup(it) },
                            onFocusMember = { vm.focusOnMember(it) },
                            onOpenHistory = { vm.openMemberHistory(it, 1) },
                            onOpenGroups = { vm.selectTab(com.sanka.app.ui.SankaTab.GROUPS) }
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                MapCanvasWithControls(
                    state = state,
                    vm = vm,
                    scrubberCoord = scrubberCoord,
                    darkTheme = darkTheme,
                    onRequestStartTracking = onRequestStartTracking
                )
            }
        }
    } else {
        // Phone Adaptive Layout: Smoothly animates Path History sheet up to 72% height for roomy activities list
        var panelExpanded by remember { mutableStateOf(false) }
        val targetMapWeight = when {
            state.historyMember != null -> 0.28f
            panelExpanded -> 0.42f
            else -> 0.58f
        }
        val mapWeight by animateFloatAsState(
            targetValue = targetMapWeight,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            label = "phoneMapWeight"
        )

        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(mapWeight).fillMaxWidth()) {
                MapCanvasWithControls(
                    state = state,
                    vm = vm,
                    scrubberCoord = scrubberCoord,
                    darkTheme = darkTheme,
                    onRequestStartTracking = onRequestStartTracking
                )
            }

            Surface(
                modifier = Modifier.weight(1f - mapWeight).fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shadowElevation = 8.dp
            ) {
                AnimatedContent(
                    targetState = state.historyMember,
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)) { it / 3 } + fadeIn(tween(240))) togetherWith
                            (slideOutVertically(tween(180)) { it / 4 } + fadeOut(tween(150)))
                    },
                    label = "phoneHistoryAnim"
                ) { histMember ->
                    if (histMember != null) {
                        PathHistoryPanel(
                            serverUrl = state.serverUrl,
                            member = histMember,
                            selectedDays = state.historyDays,
                            history = state.historyResponse,
                            scrubberIndex = state.scrubberIndex,
                            allPoints = state.allHistoryPoints,
                            onChangeDays = { vm.openMemberHistory(histMember, it) },
                            onScrub = { vm.setScrubberIndex(it) },
                            onFocusSegment = { seg -> vm.focusOnCoordinate(seg.centerLat, seg.centerLng, 15.5) },
                            onClose = { vm.closeMemberHistory() }
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { panelExpanded = !panelExpanded }
                                    .padding(top = 8.dp, bottom = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    modifier = Modifier.width(42.dp).height(4.dp),
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.outline
                                ) {}
                            }
                            FriendsPanelContent(
                                state = state,
                                onSelectGroup = { vm.selectGroup(it) },
                                onFocusMember = { vm.focusOnMember(it) },
                                onOpenHistory = { vm.openMemberHistory(it, 1) },
                                onOpenGroups = { vm.selectTab(com.sanka.app.ui.SankaTab.GROUPS) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.MapCanvasWithControls(
    state: SankaUiState,
    vm: SankaViewModel,
    scrubberCoord: com.sanka.app.data.model.PathCoordinateDto?,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit
) {
    var mapCenter by remember { mutableStateOf(14.5995 to 120.9842) }

    MapLibreMapView(
        serverUrl = state.serverUrl,
        currentUserId = state.currentUser?.id,
        members = state.displayMembers,
        bubbles = state.bubbles,
        showBubbles = state.showBubblesOnMap,
        historySegments = state.historyResponse?.segments.orEmpty(),
        scrubberPoint = scrubberCoord,
        bubbleDraft = null,
        cameraTarget = state.cameraTarget,
        darkTheme = darkTheme,
        onCameraIdleCenter = { lat, lng -> mapCenter = lat to lng },
        modifier = Modifier.fillMaxSize()
    )

    // Top Status Pill (Ghost Mode / Animated Pulsing Live Sharing)
    val sharingOff = state.currentUser?.globalSharingEnabled == false
    Row(
        modifier = Modifier.align(Alignment.TopStart).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = {
                if (!state.trackingEnabled) onRequestStartTracking() else vm.locateMe()
            },
            shape = RoundedCornerShape(999.dp),
            color = if (sharingOff) SankaColors.GhostViolet else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
            shadowElevation = 5.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (sharingOff) {
                    Icon(
                        imageVector = Icons.Rounded.VisibilityOff,
                        contentDescription = null,
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                } else if (state.trackingEnabled) {
                    PulsingLiveDot(color = SankaColors.ActivityWalking, size = 8.dp)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = if (sharingOff) "Ghost Mode" else if (state.trackingEnabled) "Sharing Live" else "Tap to Share",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (sharingOff) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }

    // Vertically Aligned Floating Map Controls (44dp uniform buttons, 10dp spacing)
    Column(
        modifier = Modifier.align(Alignment.TopEnd).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        FloatingMapActionButton(
            icon = Icons.Rounded.MyLocation,
            contentDescription = "Center on My PhotoPin",
            active = state.ownLocation != null,
            onClick = {
                if (!vm.locateMe()) onRequestStartTracking()
            }
        )
        FloatingMapActionButton(
            icon = if (state.trackingEnabled) Icons.Rounded.GpsFixed else Icons.Rounded.GpsOff,
            contentDescription = "Toggle Live Tracking",
            active = state.trackingEnabled,
            onClick = {
                if (state.trackingEnabled) vm.setTrackingEnabled(false) else onRequestStartTracking()
            }
        )
        FloatingMapActionButton(
            icon = Icons.Rounded.Radar,
            contentDescription = "Toggle Bubble Spaces",
            active = state.showBubblesOnMap,
            onClick = { vm.toggleBubblesOnMap() }
        )
        FloatingMapActionButton(
            icon = Icons.Rounded.AddLocationAlt,
            contentDescription = "Create Bubble Here",
            onClick = { vm.startBubbleStudio(mapCenter.first, mapCenter.second) }
        )
        FloatingMapActionButton(
            icon = Icons.Rounded.Refresh,
            contentDescription = "Refresh Group",
            onClick = {
                vm.fetchOwnLocationOnce(centerCamera = false, uploadToServer = true)
                state.selectedGroupId?.let { vm.loadGroupLive(it) }
            }
        )
    }

    AnimatedVisibility(
        visible = state.historyMember != null,
        modifier = Modifier.align(Alignment.BottomStart).padding(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDot("Walk", SankaColors.ActivityWalking)
                LegendDot("Drive", SankaColors.ActivityDriving)
                LegendDot("Cycle", SankaColors.ActivityCycling)
                LegendDot("Stop", SankaColors.ActivityStationary)
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(modifier = Modifier.size(9.dp), shape = RoundedCornerShape(999.dp), color = color) {}
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun FriendsPanelContent(
    state: SankaUiState,
    onSelectGroup: (String) -> Unit,
    onFocusMember: (GroupMemberLiveDto) -> Unit,
    onOpenHistory: (GroupMemberLiveDto) -> Unit,
    onOpenGroups: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Group Selector Row
        if (state.groups.isEmpty()) {
            SankaRadarHeroCard(
                title = "Welcome to Sanka",
                subtitle = "Create a private group or join with a code to see friends' PhotoPins and live activity.",
                icon = Icons.Rounded.Groups
            )
            SankaPrimaryButton(
                text = "Create or Join Private Group",
                icon = Icons.Rounded.GroupAdd,
                onClick = onOpenGroups,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.groups, key = { it.id }) { grp ->
                    FilterChip(
                        selected = grp.id == state.selectedGroupId,
                        onClick = { onSelectGroup(grp.id) },
                        label = { Text("${grp.name} (${grp.memberCount})") },
                        leadingIcon = {
                            Icon(groupIconVector(grp.icon), contentDescription = null, modifier = Modifier.size(15.dp))
                        }
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(state.displayMembers, key = { it.userId }) { member ->
                val isSelf = member.userId == state.currentUser?.id
                val isMoving = member.location != null &&
                    member.location.activityType != "stationary" &&
                    member.location.activityType != "unknown"

                // Compact 1-row Member Card: tap avatar/row to locate on map; single sleek History button on right
                SankaCard(
                    padding = 10.dp,
                    modifier = Modifier.clickable { onFocusMember(member) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(modifier = Modifier.clickable { onFocusMember(member) }) {
                            MemberAvatar(
                                displayName = member.displayName,
                                colorHex = member.avatarColor,
                                avatarFullUrl = AvatarImageCache.resolveFullUrl(state.serverUrl, member.avatarUrl),
                                isMoving = isMoving,
                                size = 38.dp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (isSelf) "${member.displayName} (You)" else member.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (member.sharingVisible && member.location != null) {
                                    ActivityBadge(member.location.activityType, member.location.speedMps)
                                } else if (!member.sharingVisible) {
                                    Text(
                                        "Paused",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SankaColors.GhostViolet
                                    )
                                }
                            }

                            if (member.sharingVisible) {
                                DeviceInfoChipsRow(member.device, member.location?.recordedAt)
                            }
                        }

                        if (member.sharingVisible && state.selectedGroupId != null) {
                            Surface(
                                onClick = { onOpenHistory(member) },
                                shape = RoundedCornerShape(9.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Timeline,
                                        contentDescription = "Path History",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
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
