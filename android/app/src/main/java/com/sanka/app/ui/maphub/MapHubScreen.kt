package com.sanka.app.ui.maphub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sanka.app.data.local.AvatarImageCache
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import com.sanka.app.ui.components.glassAccentColor
import com.sanka.app.ui.components.glassContentColor
import com.sanka.app.ui.components.glassMutedColor
import com.sanka.app.ui.components.sankaGlass
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.history.MemberPage
import com.sanka.app.ui.history.ReplayMiniPlayer
import com.sanka.app.ui.history.ReplayTrack
import com.sanka.app.ui.history.rememberJourneyReplayController
import com.sanka.app.ui.navigation.LocalBottomBarClearance
import com.sanka.app.ui.navigation.LocalFloatingNav
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Height of the collapsed sheet content (handle + header + avatar strip), excluding tab bar clearance. */
private val PeekContentHeight = 170.dp

/** Sheet height of the compact replay player (handle + journey name + controls). */
private val ReplayPlayerHeight = 154.dp

/**
 * Draggable map bottom sheet with three detents. Drags on the handle/header/strip resize it directly,
 * and the member list hands vertical scrolls to the sheet first (expand) or after reaching the top (collapse).
 */
private class MapSheetController(private val scope: CoroutineScope, initialPx: Float) {
    var heightPx by mutableFloatStateOf(initialPx)
    /** Where the sheet is heading; camera moves use this so targets land in the final visible area. */
    var targetPx: Float = initialPx
        private set
    var anchors: List<Float> = listOf(initialPx)
    /** Called when a drag or fling of the user's settles, with where the sheet is heading. */
    var onUserSettle: ((Float) -> Unit)? = null
    private var job: Job? = null

    val minPx: Float get() = anchors.first()
    val maxPx: Float get() = anchors.last()
    private val isSettled: Boolean get() = anchors.any { abs(it - heightPx) < 1f }

    fun dragBy(deltaY: Float) {
        job?.cancel()
        heightPx = (heightPx - deltaY).coerceIn(minPx, maxPx)
        targetPx = heightPx
    }

    fun animateTo(target: Float, initialVelocity: Float = 0f) {
        job?.cancel()
        targetPx = target
        job = scope.launch {
            animate(
                initialValue = heightPx,
                targetValue = target,
                initialVelocity = initialVelocity,
                animationSpec = spring(dampingRatio = 0.92f, stiffness = Spring.StiffnessMedium)
            ) { value, _ -> heightPx = value }
        }
    }

    fun settle(velocityY: Float) {
        val cur = heightPx
        val target = when {
            velocityY < -450f -> anchors.firstOrNull { it > cur + 1f } ?: maxPx
            velocityY > 450f -> anchors.lastOrNull { it < cur - 1f } ?: minPx
            else -> anchors.minByOrNull { abs(it - cur) } ?: minPx
        }
        animateTo(target, initialVelocity = (-velocityY).coerceIn(-4000f, 4000f))
        onUserSettle?.invoke(target)
    }

    val nestedScroll = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (available.y < 0f && heightPx < maxPx) {
                val before = heightPx
                dragBy(available.y)
                return Offset(0f, -(heightPx - before))
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (available.y > 0f && heightPx > minPx) {
                val before = heightPx
                dragBy(available.y)
                return Offset(0f, before - heightPx)
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (!isSettled) {
                settle(available.y)
                return available
            }
            return Velocity.Zero
        }
    }
}

@Composable
fun MapHubScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    isTablet: Boolean,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit
) {
    val mapHaze = remember { HazeState() }
    var showSosDialog by remember { mutableStateOf(false) }
    var sosNote by remember { mutableStateOf("") }
    CompositionLocalProvider(LocalMapHaze provides mapHaze) {
        if (isTablet) {
            TabletMapHub(
                state, vm, darkTheme, onRequestStartTracking,
                onTriggerSos = { showSosDialog = true }
            )
        } else {
            PhoneMapHub(
                state, vm, darkTheme, onRequestStartTracking,
                onTriggerSos = { showSosDialog = true }
            )
        }
    }

    if (showSosDialog) {
        val activeGroupName = state.groups.firstOrNull { it.id == state.selectedGroupId }?.name
        AlertDialog(
            onDismissRequest = { if (!state.sendingSOS) showSosDialog = false },
            icon = { Icon(Icons.Rounded.Sos, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (state.canUsePrioritySos) "Send Priority SOS" else "Send SOS Alert")
                    if (state.canUsePrioritySos) SankaPaidBadge(SankaPaidTier.PLUS, compact = true)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (activeGroupName != null) {
                            "Alerts everyone in $activeGroupName with your current location."
                        } else {
                            "Alerts everyone in your private groups with your current location."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = sosNote,
                        onValueChange = { sosNote = it.take(200) },
                        label = { Text("Optional note (e.g. Flat tire)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!state.canUsePrioritySos && state.isBillingEnforced) {
                        Surface(
                            onClick = {
                                showSosDialog = false
                                vm.openPaywall(
                                    featurePrompt = "Basic SOS is always free. Upgrade to Sanka Plus or Pro for Priority SOS and safety alerts.",
                                    preferredPlan = SankaPaidTier.PLUS
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = SankaPaidTier.PLUS.tint.copy(alpha = 0.10f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("Upgrade for Priority SOS", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                SankaPaidBadge(SankaPaidTier.PLUS, compact = true)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !state.sendingSOS,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        vm.triggerSOS(groupId = state.selectedGroupId, message = sosNote) { ok ->
                            if (ok) {
                                sosNote = ""
                                showSosDialog = false
                            }
                        }
                    }
                ) {
                    Text(if (state.sendingSOS) "Sending…" else "Send SOS Now")
                }
            },
            dismissButton = {
                TextButton(enabled = !state.sendingSOS, onClick = { showSosDialog = false }) { Text("Cancel") }
            }
        )
    }
}

/** Backdrop recorded from the map so floating controls render as frosted glass. */
private val LocalMapHaze = staticCompositionLocalOf<HazeState?> { null }

@Composable
private fun PhoneMapHub(
    state: SankaUiState,
    vm: SankaViewModel,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit,
    onTriggerSos: () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val navState = LocalFloatingNav.current
    val clearance = LocalBottomBarClearance.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val scope = rememberCoroutineScope()
    var mapCenter by remember { mutableStateOf(14.5995 to 120.9842) }
    val inHistory = state.historyMember != null
    val replay = rememberJourneyReplayController()
    val journeySegments = state.selectedJourneySegments
    LaunchedEffect(state.selectedJourneyId, journeySegments.size, journeySegments.firstOrNull()?.startedAt) {
        replay.load(if (state.selectedJourneyId != null) ReplayTrack.fromSegments(journeySegments, state.selectedJourneySegmentIndexes) else null)
    }
    // While a replay plays, the sheet shrinks to a compact player and the tab bar hides, so the
    // map gets the screen to follow the dot. Pulling the sheet up shows the activities again.
    var replayFocus by remember { mutableStateOf(false) }
    val messageMember = state.historyMember?.takeUnless { replayFocus || it.userId == state.currentUser?.id }
    val replayFinished by remember(replay) { derivedStateOf { !replay.playing && replay.progress >= 1f } }
    LaunchedEffect(replay.playing) {
        if (replay.playing && state.selectedJourneyId != null) replayFocus = true
    }
    LaunchedEffect(inHistory, state.selectedJourneyId) {
        if (!inHistory || state.selectedJourneyId == null) replayFocus = false
    }
    LaunchedEffect(replayFocus) { navState.hidden = replayFocus }
    DisposableEffect(Unit) { onDispose { navState.hidden = false } }
    val viewport = rememberMapViewport()
    // Moving the map by hand folds the tool rail out of the way; it comes back once the map settles.
    var railFolded by remember { mutableStateOf(false) }
    LaunchedEffect(viewport.userMoving) {
        if (viewport.userMoving) {
            railFolded = true
            vm.mapMovedByUser()
        } else if (railFolded) {
            delay(1200L)
            railFolded = false
        }
    }
    var railRect by remember { mutableStateOf<Rect?>(null) }
    var locateRect by remember { mutableStateOf<Rect?>(null) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val totalPx = constraints.maxHeight.toFloat()
        val widthPx = constraints.maxWidth.toFloat()
        val topReservePx = with(density) { (statusTop + 70.dp).toPx() }
        val railClearancePx = topReservePx + with(density) { 266.dp.toPx() }
        val peekPx = with(density) { (PeekContentHeight + clearance).toPx() }.coerceAtMost(totalPx * 0.6f)
        val playerPx = with(density) { (ReplayPlayerHeight + clearance).toPx() }.coerceAtMost(totalPx * 0.5f)
        val bottomPx = if (replayFocus) playerPx else peekPx
        val maxPx = (totalPx - topReservePx).coerceAtLeast(bottomPx + 2f)
        // A member's page opens half way: the map still shows them, their info fills the sheet.
        val midPx = (totalPx * 0.50f).coerceIn(bottomPx + 1f, maxPx - 1f)
        val sheet = remember { MapSheetController(scope, peekPx) }
        sheet.anchors = listOf(bottomPx, midPx, maxPx)
        val expandThresholdPx = peekPx + with(density) { 56.dp.toPx() }
        val expanded by remember(expandThresholdPx) { derivedStateOf { sheet.heightPx > expandThresholdPx } }
        // Pulled up past half way, the sheet nears the top bar: the buttons riding on it step aside.
        val sheetHigh by remember(midPx) { derivedStateOf { sheet.heightPx > midPx + 40f } }
        val exitReplayFocus: () -> Unit = {
            replayFocus = false
            sheet.animateTo(midPx)
        }
        // After a replay the camera is wherever the dot ended; frame the whole journey again.
        val reframeJourney: () -> Unit = { state.selectedJourney?.let { vm.focusTimelineEntry(it) } }
        sheet.onUserSettle = { target -> if (replayFocus && target > playerPx + 1f) replayFocus = false }
        // Back from the compact replay player brings the journey's activities back first.
        androidx.activity.compose.BackHandler(enabled = replayFocus, onBack = exitReplayFocus)

        LaunchedEffect(bottomPx, maxPx) {
            if (sheet.targetPx < bottomPx || sheet.targetPx > maxPx) sheet.animateTo(sheet.targetPx.coerceIn(bottomPx, maxPx))
        }
        // Re-run when the player height settles (it changes as the tab bar hides).
        LaunchedEffect(replayFocus, playerPx) {
            if (replayFocus) sheet.animateTo(playerPx)
        }
        LaunchedEffect(replayFinished) {
            if (replayFinished && replayFocus) {
                delay(900L)
                if (!replay.playing && replayFocus) {
                    exitReplayFocus()
                    reframeJourney()
                }
            }
        }
        // Picking a journey with the sheet pulled up brings it down so the route shows on the map.
        LaunchedEffect(state.selectedJourneyId) {
            if (state.selectedJourneyId != null && !replayFocus && sheet.heightPx > midPx + 1f) sheet.animateTo(midPx)
        }
        LaunchedEffect(inHistory) {
            if (inHistory) {
                sheet.animateTo(midPx)
            } else if (sheet.heightPx > peekPx + 1f) {
                sheet.animateTo(peekPx)
            }
        }
        // Reddit-style: the floating tab bar minimizes while the sheet is pulled up over the map
        LaunchedEffect(sheet) {
            snapshotFlow { sheet.heightPx > (sheet.anchors.getOrNull(1) ?: Float.MAX_VALUE) - 32f }
                .distinctUntilChanged()
                .collect { navState.minimized = it }
        }

        // Tapping someone (avatar, pin or edge chip) opens their page and takes the map to them.
        val focusMember: (GroupMemberLiveDto) -> Unit = { m -> vm.openMemberHistory(m) }

        MapLibreMapView(
            serverUrl = state.serverUrl,
            currentUserId = state.currentUser?.id,
            members = state.displayMembers,
            bubbles = state.bubbles,
            showBubbles = state.showBubblesOnMap,
            showBubbleRadius = state.showBubbleRadius,
            historySegments = state.historyResponse?.segments.orEmpty(),
            // Routes show only for a picked journey; a member's page alone keeps the map clear.
            highlightedSegments = state.selectedJourney?.segments?.toSet() ?: emptySet(),
            replay = replay,
            replayMember = state.historyMember?.let { h -> state.displayMembers.firstOrNull { it.userId == h.userId } ?: h },
            bubbleDraft = null,
            cameraTarget = state.cameraTarget,
            darkTheme = darkTheme,
            onCameraIdleCenter = { lat, lng -> mapCenter = lat to lng },
            cameraInsets = {
                val settledBottom = if (replayFocus || replay.isInIntro) playerPx else sheet.targetPx.coerceAtMost(midPx)
                MapCameraInsets(top = topReservePx.toInt(), bottom = settledBottom.toInt())
            },
            attributionMarginsPx = with(density) {
                MapCameraInsets(left = 14.dp.roundToPx(), top = (statusTop + 66.dp).roundToPx())
            },
            onMemberTap = { uid -> state.displayMembers.firstOrNull { it.userId == uid }?.let(focusMember) },
            onMapLongPress = { lat, lng ->
                if (!inHistory) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.startBubbleStudio(
                        centerLat = lat,
                        centerLng = lng,
                        scope = if (state.selectedGroupId != null) "group" else "personal",
                        groupId = state.selectedGroupId
                    )
                }
            },
            viewport = viewport,
            modifier = Modifier.fillMaxSize().then(LocalMapHaze.current?.let { Modifier.haze(it) } ?: Modifier)
        )

        // People whose pins are off screen: small photo chips on the edge, pointing their way
        if (!inHistory) {
            val topBarPx = with(density) { (statusTop + 60.dp).toPx() }
            OffscreenMemberIndicators(
                viewport = viewport,
                members = state.displayMembers,
                serverUrl = state.serverUrl,
                selfId = state.currentUser?.id,
                visible = { Rect(0f, topBarPx, widthPx, totalPx - sheet.heightPx) },
                avoid = { listOfNotNull(railRect, locateRect) },
                onTap = { people -> if (people.size == 1) focusMember(people[0]) else vm.fitMembers(people) }
            )
        }

        // Top: group switcher + live sharing status
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusTop + 8.dp, start = 12.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                GroupSwitcherPill(state = state, vm = vm, darkTheme = darkTheme)
            }
            Spacer(Modifier.width(8.dp))
            LiveStatusPill(state = state, vm = vm, darkTheme = darkTheme, onRequestStartTracking = onRequestStartTracking)
        }

        MapControlRail(
            state = state,
            vm = vm,
            darkTheme = darkTheme,
            onAddBubble = { vm.startBubbleStudio(mapCenter.first, mapCenter.second) },
            onTriggerSos = onTriggerSos,
            folded = railFolded,
            onUnfold = { railFolded = false },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset {
                    // Leave a separate column for the message and locate buttons on short maps.
                    val shortMap = totalPx - sheet.heightPx < railClearancePx
                    IntOffset(if (messageMember != null && shortMap) -58.dp.roundToPx() else 0, 0)
                }
                .padding(top = statusTop + 66.dp, end = 12.dp)
                .onGloballyPositioned { railRect = it.boundsInRoot() }
        )

        // Activity legend rides on top of the sheet while path history is open
        AnimatedVisibility(
            visible = inHistory && state.selectedJourney != null && !sheetHigh,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset { IntOffset(0, -sheet.heightPx.roundToInt()) }
                .padding(start = 12.dp, bottom = 12.dp)
        ) {
            ActivityLegend(darkTheme)
        }

        // Member actions ride above the sheet (translated in placement phase; no per-frame re-measure).
        AnimatedVisibility(
            visible = !sheetHigh,
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .zIndex(1f)
                .offset { IntOffset(0, -sheet.heightPx.roundToInt()) }
                .padding(end = 12.dp, bottom = 12.dp)
        ) {
            MapActions(
                state = state,
                vm = vm,
                messageMember = messageMember,
                darkTheme = darkTheme,
                onRequestStartTracking = onRequestStartTracking,
                modifier = Modifier.onGloballyPositioned { locateRect = it.boundsInRoot() }
            )
        }

        // Draggable member sheet: fixed at maxPx height and translated in the placement phase
        // so expanding or dragging never re-measures the sheet or its LazyColumn on every frame.
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(with(density) { maxPx.toDp() })
                .offset {
                    val h = sheet.heightPx.coerceIn(sheet.minPx, sheet.maxPx)
                    IntOffset(0, (maxPx - h).roundToInt().coerceAtLeast(0))
                }
                .nestedScroll(sheet.nestedScroll)
                .draggable(
                    state = rememberDraggableState { delta -> sheet.dragBy(delta) },
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity -> sheet.settle(velocity) }
                ),
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (darkTheme) 0.30f else 0.22f)),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                SheetHandle(onClick = {
                    when {
                        replayFocus -> exitReplayFocus()
                        sheet.heightPx > peekPx + 1f -> sheet.animateTo(peekPx)
                        else -> sheet.animateTo(midPx)
                    }
                })
                AnimatedContent(
                    targetState = state.historyMember,
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)) { it / 5 } + fadeIn(tween(220))) togetherWith
                            fadeOut(tween(140))
                    },
                    label = "sheetHistorySwap"
                ) { histMember ->
                    if (histMember != null) {
                        AnimatedContent(
                            targetState = replayFocus,
                            transitionSpec = {
                                (fadeIn(tween(220, delayMillis = 60)) + slideInVertically(tween(260)) { it / 8 }) togetherWith fadeOut(tween(120))
                            },
                            label = "replayFocusSwap"
                        ) { focus ->
                        if (focus) {
                            ReplayMiniPlayer(
                                serverUrl = state.serverUrl,
                                member = histMember,
                                journey = state.selectedJourney,
                                bubbles = state.bubbles,
                                replay = replay,
                                places = state.journeyPlaces,
                                onExpand = exitReplayFocus,
                                onEnd = {
                                    replay.stop()
                                    exitReplayFocus()
                                    reframeJourney()
                                }
                            )
                        } else {
                        val live = state.displayMembers.firstOrNull { it.userId == histMember.userId } ?: histMember
                        val isSelf = live.userId == state.currentUser?.id
                        val selfPaused = SharingStatusHelper.resolve(state.currentUser, state.trackingEnabled, state.groups).isGloballyPaused
                        MemberPage(
                            serverUrl = state.serverUrl,
                            member = live,
                            isSelf = isSelf,
                            selfTrackingEnabled = state.trackingEnabled,
                            selfPermissionDenied = !vm.hasLocationPermission(),
                            selfGloballyPaused = selfPaused,
                            myLocation = state.effectiveOwnLocation,
                            history = state.historyResponse,
                            historyError = state.historyError,
                            checkingLocation = live.userId in state.checkingMemberIds,
                            locationCheckTimedOut = live.userId in state.timedOutMemberIds,
                            onRetryLocationCheck = { vm.retryMemberCheck(live) },
                            onRetryHistory = { vm.openMemberHistory(live) },
                            onFocusMember = { vm.focusOnMember(live) },
                            onFocusSegment = { seg -> vm.focusOnCoordinate(seg.centerLat, seg.centerLng, 15.5) },
                            onClose = { vm.closeMemberHistory() },
                            bubbles = state.bubbles,
                            onFocusEntry = { if (it.isJourney) vm.selectJourney(it) else vm.focusTimelineEntry(it) },
                            selectedJourneyId = state.selectedJourneyId,
                            onClearJourney = { vm.clearSelectedJourney() },
                            replay = replay,
                            encounters = state.encounters,
                            eta = state.memberEta?.takeIf { it.userId == live.userId },
                            onNeedEta = { vm.refreshMemberEta(live) },
                            isBillingEnforced = state.isBillingEnforced,
                            hasPlusOrHigher = state.hasPlusOrHigher,
                            hasFamilyPro = state.hasFamilyPro,
                            canReplaySelectedJourney = state.canReplayJourney(isSelf = isSelf, startedAtIso = state.selectedJourney?.startedAt),
                            replayDaysLimit = state.entitlements?.effectiveReplayDays ?: 30,
                            canUseDrivingReports = state.canUseDrivingReports,
                            drivingSummary = state.drivingSummary,
                            onRequestUpgrade = { prompt, tier -> vm.openPaywall(prompt, tier) },
                            listBottomPadding = clearance + 16.dp
                        )
                        }
                        }
                    } else {
                        MembersSheetContent(
                            state = state,
                            expanded = expanded,
                            focusedMemberId = null,
                            listBottomPadding = clearance + 16.dp,
                            onFocus = focusMember,
                            onHistory = { m -> vm.openMemberHistory(m) },
                            onRetryGroupLive = {
                                state.selectedGroupId?.let { vm.loadGroupLive(it, refreshTrigger = "manual") }
                            },
                            onRetryMemberCheck = { m -> vm.retryMemberCheck(m) },
                            onOpenGroups = { vm.selectTab(SankaTab.GROUPS) },
                            onToggleExpand = {
                                if (sheet.heightPx > peekPx + 1f) sheet.animateTo(peekPx) else sheet.animateTo(midPx)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabletMapHub(
    state: SankaUiState,
    vm: SankaViewModel,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit,
    onTriggerSos: () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val clearance = LocalBottomBarClearance.current
    var mapCenter by remember { mutableStateOf(14.5995 to 120.9842) }
    val replay = rememberJourneyReplayController()
    val journeySegments = state.selectedJourneySegments
    LaunchedEffect(state.selectedJourneyId, journeySegments.size, journeySegments.firstOrNull()?.startedAt) {
        replay.load(if (state.selectedJourneyId != null) ReplayTrack.fromSegments(journeySegments, state.selectedJourneySegmentIndexes) else null)
    }
    val panelWidth by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (state.historyMember != null) 420.dp else 372.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "tabletPanelWidth"
    )
    val viewport = rememberMapViewport()
    var railFolded by remember { mutableStateOf(false) }
    LaunchedEffect(viewport.userMoving) {
        if (viewport.userMoving) {
            railFolded = true
            vm.mapMovedByUser()
        } else if (railFolded) {
            delay(1200L)
            railFolded = false
        }
    }
    var controlsRect by remember { mutableStateOf<Rect?>(null) }
    var locateRect by remember { mutableStateOf<Rect?>(null) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        MapLibreMapView(
            serverUrl = state.serverUrl,
            currentUserId = state.currentUser?.id,
            members = state.displayMembers,
            bubbles = state.bubbles,
            showBubbles = state.showBubblesOnMap,
            showBubbleRadius = state.showBubbleRadius,
            historySegments = state.historyResponse?.segments.orEmpty(),
            // Routes show only for a picked journey; a member's page alone keeps the map clear.
            highlightedSegments = state.selectedJourney?.segments?.toSet() ?: emptySet(),
            replay = replay,
            replayMember = state.historyMember?.let { h -> state.displayMembers.firstOrNull { it.userId == h.userId } ?: h },
            bubbleDraft = null,
            cameraTarget = state.cameraTarget,
            darkTheme = darkTheme,
            onCameraIdleCenter = { lat, lng -> mapCenter = lat to lng },
            cameraInsets = {
                with(density) { MapCameraInsets(left = (panelWidth + 32.dp).roundToPx(), top = (statusTop + 24.dp).roundToPx()) }
            },
            attributionMarginsPx = with(density) {
                MapCameraInsets(left = (panelWidth + 32.dp).roundToPx(), top = (statusTop + 16.dp).roundToPx())
            },
            onMemberTap = { uid -> state.displayMembers.firstOrNull { it.userId == uid }?.let { vm.openMemberHistory(it) } },
            onMapLongPress = { lat, lng ->
                if (state.historyMember == null) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.startBubbleStudio(
                        centerLat = lat,
                        centerLng = lng,
                        scope = if (state.selectedGroupId != null) "group" else "personal",
                        groupId = state.selectedGroupId
                    )
                }
            },
            viewport = viewport,
            modifier = Modifier.fillMaxSize().then(LocalMapHaze.current?.let { Modifier.haze(it) } ?: Modifier)
        )

        if (state.historyMember == null) {
            OffscreenMemberIndicators(
                viewport = viewport,
                members = state.displayMembers,
                serverUrl = state.serverUrl,
                selfId = state.currentUser?.id,
                visible = {
                    with(density) {
                        Rect((panelWidth + 32.dp).toPx(), (statusTop + 8.dp).toPx(), widthPx, heightPx - (clearance + 4.dp).toPx())
                    }
                },
                avoid = { listOfNotNull(controlsRect, locateRect) },
                onTap = { people -> if (people.size == 1) vm.openMemberHistory(people[0]) else vm.fitMembers(people) }
            )
        }

        // Floating glass side panel keeps the map edge-to-edge behind it
        Surface(
            modifier = Modifier
                .padding(start = 16.dp, top = statusTop + 16.dp, bottom = clearance + 4.dp)
                .width(panelWidth)
                .fillMaxHeight(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            border = BorderStroke(1.dp, glassHairline(darkTheme)),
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
                    val live = state.displayMembers.firstOrNull { it.userId == histMember.userId } ?: histMember
                    val isSelf = live.userId == state.currentUser?.id
                    val selfPaused = SharingStatusHelper.resolve(state.currentUser, state.trackingEnabled, state.groups).isGloballyPaused
                    MemberPage(
                        serverUrl = state.serverUrl,
                        member = live,
                        isSelf = isSelf,
                        selfTrackingEnabled = state.trackingEnabled,
                        selfPermissionDenied = !vm.hasLocationPermission(),
                        selfGloballyPaused = selfPaused,
                        myLocation = state.effectiveOwnLocation,
                        history = state.historyResponse,
                        historyError = state.historyError,
                        checkingLocation = live.userId in state.checkingMemberIds,
                        locationCheckTimedOut = live.userId in state.timedOutMemberIds,
                        onRetryLocationCheck = { vm.retryMemberCheck(live) },
                        onRetryHistory = { vm.openMemberHistory(live) },
                        onFocusMember = { vm.focusOnMember(live) },
                        onFocusSegment = { seg -> vm.focusOnCoordinate(seg.centerLat, seg.centerLng, 15.5) },
                        onClose = { vm.closeMemberHistory() },
                        bubbles = state.bubbles,
                        onFocusEntry = { if (it.isJourney) vm.selectJourney(it) else vm.focusTimelineEntry(it) },
                        selectedJourneyId = state.selectedJourneyId,
                        onClearJourney = { vm.clearSelectedJourney() },
                        replay = replay,
                        encounters = state.encounters,
                        eta = state.memberEta?.takeIf { it.userId == live.userId },
                        onNeedEta = { vm.refreshMemberEta(live) },
                        isBillingEnforced = state.isBillingEnforced,
                        hasPlusOrHigher = state.hasPlusOrHigher,
                        hasFamilyPro = state.hasFamilyPro,
                        canReplaySelectedJourney = state.canReplayJourney(isSelf = isSelf, startedAtIso = state.selectedJourney?.startedAt),
                        replayDaysLimit = state.entitlements?.effectiveReplayDays ?: 30,
                        canUseDrivingReports = state.canUseDrivingReports,
                        drivingSummary = state.drivingSummary,
                        onRequestUpgrade = { prompt, tier -> vm.openPaywall(prompt, tier) },
                        listBottomPadding = 12.dp
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                            GroupSwitcherPill(state = state, vm = vm, darkTheme = darkTheme, elevated = false)
                        }
                        MembersSheetContent(
                            state = state,
                            expanded = true,
                            focusedMemberId = null,
                            listBottomPadding = 16.dp,
                            onFocus = { m -> vm.openMemberHistory(m) },
                            onHistory = { m -> vm.openMemberHistory(m) },
                            onRetryGroupLive = {
                                state.selectedGroupId?.let { vm.loadGroupLive(it, refreshTrigger = "manual") }
                            },
                            onRetryMemberCheck = { m -> vm.retryMemberCheck(m) },
                            onOpenGroups = { vm.selectTab(SankaTab.GROUPS) },
                            onToggleExpand = null
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = statusTop + 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiveStatusPill(state = state, vm = vm, darkTheme = darkTheme, onRequestStartTracking = onRequestStartTracking)
            MapControlRail(
                state = state,
                vm = vm,
                darkTheme = darkTheme,
                onAddBubble = { vm.startBubbleStudio(mapCenter.first, mapCenter.second) },
                onTriggerSos = onTriggerSos,
                folded = railFolded,
                onUnfold = { railFolded = false },
                modifier = Modifier.onGloballyPositioned { controlsRect = it.boundsInRoot() }
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = clearance + 4.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(visible = state.historyMember != null && state.selectedJourney != null) { ActivityLegend(darkTheme) }
            MapActions(
                state = state,
                vm = vm,
                messageMember = state.historyMember?.takeUnless { it.userId == state.currentUser?.id },
                darkTheme = darkTheme,
                onRequestStartTracking = onRequestStartTracking,
                modifier = Modifier.onGloballyPositioned { locateRect = it.boundsInRoot() }
            )
        }
    }
}

@Composable
private fun MapActions(
    state: SankaUiState,
    vm: SankaViewModel,
    messageMember: GroupMemberLiveDto?,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (messageMember != null) {
            val opening = state.openingChatUserId == messageMember.userId
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (opening) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Transparent,
                        contentColor = glassContentColor(darkTheme),
                        modifier = Modifier.sankaGlass(LocalMapHaze.current, CircleShape, darkTheme)
                    ) {
                        SankaStagedLoader(
                            label = "Opening chat…",
                            stillTryingLabel = "Still trying…",
                            timeoutReason = "Couldn't open chat.",
                            style = SankaLoaderStyle.INLINE,
                            retryKey = messageMember.userId,
                            onRetry = { vm.openChatWith(messageMember.userId) },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                MapActionButton(darkTheme, onClick = { if (!opening) vm.openChatWith(messageMember.userId) }) {
                    Icon(
                        Icons.Rounded.ChatBubble,
                        contentDescription = if (opening) "Opening chat with ${messageMember.displayName}" else "Message ${messageMember.displayName}",
                        tint = glassAccentColor(darkTheme).copy(alpha = if (opening) 0.45f else 1f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
        MapActionButton(darkTheme, onClick = {
            if (state.centeredOnMe) vm.showEveryone()
            else if (!vm.locateMe()) onRequestStartTracking()
        }) {
            Crossfade(targetState = state.centeredOnMe, label = "locateIcon") { everyone ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        if (everyone) Icons.Rounded.Groups else Icons.Rounded.MyLocation,
                        contentDescription = if (everyone) "Show everyone" else "Center on me",
                        tint = if (everyone || state.ownLocation != null) glassAccentColor(darkTheme) else glassContentColor(darkTheme),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MapActionButton(darkTheme: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(48.dp).sankaGlass(LocalMapHaze.current, CircleShape, darkTheme),
        shape = CircleShape,
        color = Color.Transparent
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
    }
}

// ---------- Shared glass building blocks ----------

private fun glassColor(darkTheme: Boolean): Color =
    if (darkTheme) Color(0xFF21252B).copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)

private fun glassHairline(darkTheme: Boolean): Color =
    if (darkTheme) Color.White.copy(alpha = 0.16f) else Color(0xFF0F131A).copy(alpha = 0.14f)

@Composable
private fun SheetHandle(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(top = 9.dp, bottom = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(5.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.38f))
        )
    }
}

@Composable
private fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    darkTheme: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false
) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(48.dp).sankaGlass(LocalMapHaze.current, CircleShape, darkTheme),
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = glassContentColor(darkTheme),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = if (active) glassAccentColor(darkTheme) else glassContentColor(darkTheme),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun GroupSwitcherPill(
    state: SankaUiState,
    vm: SankaViewModel,
    darkTheme: Boolean,
    elevated: Boolean = true
) {
    var menuOpen by remember { mutableStateOf(false) }
    val group = state.groups.firstOrNull { it.id == state.selectedGroupId }
    val members = state.displayMembers
    val liveCount = members.count { it.sharingVisible && it.location != null }
    val accent = group?.let { SankaColors.parseHex(it.accentColor) } ?: MaterialTheme.colorScheme.primary

    val inkColor = if (elevated) glassContentColor(darkTheme) else MaterialTheme.colorScheme.onSurface
    val subColor = if (elevated) glassMutedColor(darkTheme) else MaterialTheme.colorScheme.onSurfaceVariant

    Box {
        Surface(
            onClick = { if (state.groups.isEmpty()) vm.selectTab(SankaTab.GROUPS) else menuOpen = true },
            shape = RoundedCornerShape(24.dp),
            color = if (elevated) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = inkColor,
            border = if (elevated) null else BorderStroke(1.dp, glassHairline(darkTheme)),
            modifier = if (elevated) Modifier.sankaGlass(LocalMapHaze.current, RoundedCornerShape(24.dp), darkTheme) else Modifier
        ) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (group != null) groupIconVector(group.icon) else Icons.Rounded.GroupAdd,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = group?.name ?: "Create or join a group",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = inkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (group != null) "$liveCount live · ${members.size} members" else "Private circles only",
                        style = MaterialTheme.typography.labelSmall,
                        color = subColor,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (state.groups.isEmpty()) Icons.Rounded.ChevronRight else Icons.Rounded.UnfoldMore,
                    contentDescription = "Switch group",
                    tint = subColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            shape = RoundedCornerShape(16.dp)
        ) {
            state.groups.forEach { g ->
                val selected = g.id == state.selectedGroupId
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(g.name, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                            Text(
                                "${g.memberCount} members",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    leadingIcon = {
                        Icon(groupIconVector(g.icon), contentDescription = null, tint = SankaColors.parseHex(g.accentColor))
                    },
                    trailingIcon = {
                        if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    onClick = {
                        menuOpen = false
                        vm.selectGroup(g.id)
                    }
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Refresh locations") },
                leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    vm.fetchOwnLocationOnce(centerCamera = false, uploadToServer = true)
                    state.selectedGroupId?.let { vm.loadGroupLive(it, refreshTrigger = "manual") }
                }
            )
            DropdownMenuItem(
                text = { Text("Manage groups") },
                leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    vm.selectTab(SankaTab.GROUPS)
                }
            )
        }
    }
}

@Composable
private fun LiveStatusPill(
    state: SankaUiState,
    vm: SankaViewModel,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit
) {
    val pausedUntilIso = state.currentUser?.sharingPausedUntil
    var now by remember { mutableStateOf(java.time.Instant.now()) }
    LaunchedEffect(pausedUntilIso) {
        now = java.time.Instant.now()
        val until = pausedUntilIso?.takeIf { it.isNotBlank() }?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
        if (until != null) {
            while (java.time.Instant.now().isBefore(until)) {
                delay(1_000L)
                now = java.time.Instant.now()
            }
            now = java.time.Instant.now()
        }
    }

    val eff = SharingStatusHelper.resolve(
        user = state.currentUser,
        trackingEnabled = state.trackingEnabled,
        groups = state.groups,
        now = now
    )
    val paused = eff.isGloballyPaused
    val (summaryTitle, summaryDetail) = SharingStatusHelper.statusSummary(eff)
    var menuOpen by remember { mutableStateOf(false) }

    val pillInk = glassContentColor(darkTheme)
    val pillMuted = glassMutedColor(darkTheme)

    Box {
        Surface(
            onClick = { menuOpen = true },
            shape = CircleShape,
            color = if (paused) SankaColors.GhostViolet else Color.Transparent,
            contentColor = if (paused) Color.White else pillInk,
            border = if (paused) BorderStroke(1.dp, glassHairline(darkTheme)) else null,
            modifier = if (paused) Modifier else Modifier.sankaGlass(LocalMapHaze.current, CircleShape, darkTheme),
        ) {
            Row(
                modifier = Modifier.height(46.dp).padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                when (eff) {
                    is SharingEffectiveState.PausedIndefinitely ->
                        Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    is SharingEffectiveState.PausedTemporarily ->
                        Icon(Icons.Rounded.Timer, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    is SharingEffectiveState.GpsOff ->
                        Icon(Icons.Rounded.LocationOff, contentDescription = null, tint = SankaColors.BatteryMedium, modifier = Modifier.size(16.dp))
                    is SharingEffectiveState.NoGroupsEnabled ->
                        Icon(Icons.Rounded.GroupOff, contentDescription = null, tint = pillMuted, modifier = Modifier.size(16.dp))
                    is SharingEffectiveState.SharingLive ->
                        PulsingLiveDot(color = SankaColors.ActivityWalking, size = 8.dp)
                }
                Text(
                    text = SharingStatusHelper.mapPillTitle(eff),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (paused) Color.White else pillInk
                )
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = "Sharing options",
                    tint = if (paused) Color.White else pillMuted,
                    modifier = Modifier.size(16.dp).offset(x = (-3).dp)
                )
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp).widthIn(max = 260.dp)) {
                Text(summaryTitle, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(summaryDetail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
            Text(
                "Visibility (all groups)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp)
            )
            if (paused) {
                DropdownMenuItem(
                    text = { Text("Resume sharing now") },
                    leadingIcon = { Icon(Icons.Rounded.Visibility, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        vm.updateGlobalSharing(true, 0)
                    }
                )
            } else {
                DropdownMenuItem(
                    text = { Text("Pause for 1 hour") },
                    leadingIcon = { Icon(Icons.Rounded.Timer, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        vm.updateGlobalSharing(true, 60)
                    }
                )
                DropdownMenuItem(
                    text = { Text("Pause for 4 hours") },
                    leadingIcon = { Icon(Icons.Rounded.Timer, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        vm.updateGlobalSharing(true, 240)
                    }
                )
                DropdownMenuItem(
                    text = { Text("Pause until I resume") },
                    leadingIcon = { Icon(Icons.Rounded.VisibilityOff, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        vm.updateGlobalSharing(false, null)
                    }
                )
            }
            HorizontalDivider()
            Text(
                "This phone's GPS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp)
            )
            if (state.trackingEnabled) {
                DropdownMenuItem(
                    text = { Text("Center on me") },
                    leadingIcon = { Icon(Icons.Rounded.MyLocation, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        vm.locateMe()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Turn off GPS on this phone", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Rounded.GpsOff, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = {
                        menuOpen = false
                        vm.setTrackingEnabled(false)
                    }
                )
            } else {
                DropdownMenuItem(
                    text = { Text("Turn on GPS on this phone") },
                    leadingIcon = { Icon(Icons.Rounded.GpsFixed, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onRequestStartTracking()
                    }
                )
            }
        }
    }
}

@Composable
private fun MapControlRail(
    state: SankaUiState,
    vm: SankaViewModel,
    darkTheme: Boolean,
    onAddBubble: () -> Unit,
    onTriggerSos: () -> Unit,
    folded: Boolean,
    onUnfold: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.sankaGlass(LocalMapHaze.current, RoundedCornerShape(18.dp), darkTheme),
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        contentColor = glassContentColor(darkTheme),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Folded while the map is being moved: one small button that brings the tools back.
            AnimatedVisibility(
                visible = folded,
                enter = fadeIn(tween(160)) + expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)),
                exit = fadeOut(tween(120)) + shrinkVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium))
            ) {
                RailButton(icon = Icons.Rounded.Layers, contentDescription = "Show map tools", active = false, darkTheme = darkTheme, onClick = onUnfold)
            }
            AnimatedVisibility(
                visible = !folded,
                enter = fadeIn(tween(200, delayMillis = 60)) + expandVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut(tween(120)) + shrinkVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium))
            ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RailButton(
                icon = Icons.Rounded.Radar,
                contentDescription = "Show place alerts",
                active = state.showBubblesOnMap,
                darkTheme = darkTheme,
                onClick = { vm.toggleBubblesOnMap() }
            )
            AnimatedVisibility(visible = state.showBubblesOnMap) {
                RailButton(
                    icon = Icons.Rounded.TripOrigin,
                    contentDescription = if (state.showBubbleRadius) "Hide place alert circles" else "Show place alert circles",
                    active = state.showBubbleRadius,
                    darkTheme = darkTheme,
                    onClick = { vm.toggleBubbleRadius() }
                )
            }
            HorizontalDivider(modifier = Modifier.width(26.dp), color = glassHairline(darkTheme))
            Box(contentAlignment = Alignment.TopEnd) {
                RailButton(
                    icon = Icons.Rounded.AddLocationAlt,
                    contentDescription = "Create place alert here",
                    active = false,
                    darkTheme = darkTheme,
                    onClick = onAddBubble
                )
                if (!state.canCreateMoreBubbles) {
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp, end = 4.dp)
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(state.requiredTierForMoreBubbles.tint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(9.dp))
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.width(26.dp), color = glassHairline(darkTheme))
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onTriggerSos),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Sos,
                    contentDescription = "Send emergency SOS alert",
                    tint = Color(0xFFEA4335),
                    modifier = Modifier.size(22.dp)
                )
            }
            }
            }
        }
    }
}

@Composable
private fun RailButton(icon: ImageVector, contentDescription: String, active: Boolean, darkTheme: Boolean, onClick: () -> Unit) {
    val accent = glassAccentColor(darkTheme)
    val ink = glassContentColor(darkTheme)
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (active) accent.copy(alpha = if (darkTheme) 0.24f else 0.16f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = if (active) accent else ink,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ActivityLegend(darkTheme: Boolean) {
    Surface(
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = glassContentColor(darkTheme),
        modifier = Modifier.sankaGlass(LocalMapHaze.current, CircleShape, darkTheme),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LegendItem("Walk", "walking")
            LegendItem("Run", "running")
            LegendItem("Drive", "driving")
            LegendItem("Stop", "stationary")
        }
    }
}

@Composable
private fun LegendItem(label: String, activity: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        ActivityStatusBadge(activity, size = 18.dp)
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun MembersSheetContent(
    state: SankaUiState,
    expanded: Boolean,
    focusedMemberId: String?,
    listBottomPadding: Dp,
    onFocus: (GroupMemberLiveDto) -> Unit,
    onHistory: (GroupMemberLiveDto) -> Unit,
    onRetryGroupLive: () -> Unit,
    onRetryMemberCheck: (GroupMemberLiveDto) -> Unit,
    onOpenGroups: () -> Unit,
    onToggleExpand: (() -> Unit)?
) {
    val group = state.groups.firstOrNull { it.id == state.selectedGroupId }
    val members = state.displayMembers
    val liveCount = members.count { it.sharingVisible && it.location != null }
    val canInvite = group != null && (group.myRole == "owner" || group.myRole == "admin")

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = if (group != null) "People in ${group.name}" else "Your people",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (group != null && liveCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
                        ) {
                            Text(
                                "$liveCount live",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = if (group != null) "$liveCount of ${members.size} sharing live · tap to locate" else "Join a private group to see friends",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            if (onToggleExpand != null && state.groups.isNotEmpty()) {
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(40.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                                contentDescription = if (expanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        if (state.groups.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                SankaPrimaryButton(
                    text = "Create or Join a Private Group",
                    icon = Icons.Rounded.GroupAdd,
                    onClick = onOpenGroups,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            return
        }

        if (members.isEmpty() && (state.isLoadingGroupLive || state.groupLiveError != null)) {
            SankaStagedLoader(
                label = "Loading group members…",
                stillTryingLabel = "Still trying…",
                timeoutReason = "Couldn't load your group's locations right now.",
                explicitError = state.groupLiveError,
                style = if (expanded) SankaLoaderStyle.CENTERED else SankaLoaderStyle.INLINE,
                retryKey = state.selectedGroupId ?: "map",
                onRetry = onRetryGroupLive,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
            )
            return
        }

        AnimatedContent(
            targetState = expanded,
            transitionSpec = { fadeIn(tween(200)) + scaleIn(initialScale = 0.98f) togetherWith fadeOut(tween(120)) + scaleOut(targetScale = 0.98f) },
            label = "stripListSwap"
        ) { showList ->
            if (!showList) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(members, key = { it.userId }) { m ->
                        MemberStripChip(
                            member = m,
                            isSelf = m.userId == state.currentUser?.id,
                            focused = m.userId == focusedMemberId,
                            serverUrl = state.serverUrl,
                            onClick = { onFocus(m) }
                        )
                    }
                    if (canInvite) {
                        item(key = "invite") { InviteStripChip(onClick = onOpenGroups) }
                    }
                }
            } else {
                val selfPaused = SharingStatusHelper.resolve(state.currentUser, state.trackingEnabled, state.groups).isGloballyPaused
                val selfPermDenied = state.ownDevice?.locationPermission?.lowercase() in setOf("denied", "restricted")
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = listBottomPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(members, key = { it.userId }) { m ->
                        MemberListRow(
                            member = m,
                            checking = m.userId in state.checkingMemberIds,
                            timedOut = m.userId in state.timedOutMemberIds,
                            isSelf = m.userId == state.currentUser?.id,
                            selfTrackingEnabled = state.trackingEnabled,
                            selfPermissionDenied = selfPermDenied,
                            selfGloballyPaused = selfPaused,
                            focused = m.userId == focusedMemberId,
                            serverUrl = state.serverUrl,
                            bubbles = state.bubbles,
                            onFocus = { onFocus(m) },
                            onRetryCheck = { onRetryMemberCheck(m) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberStripChip(
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    focused: Boolean,
    serverUrl: String,
    onClick: () -> Unit
) {
    val loc = member.location
    val displayAct = loc?.displayActivity() ?: "unknown"
    val moving = displayAct != "stationary" && displayAct != "unknown"

    val battery = member.device?.batteryLevel ?: -1
    val meta = buildString {
        if (!member.sharingVisible) {
            append("Paused")
        } else {
            val ago = formatRelativeTime(loc?.recordedAt)
            if (ago.isNotBlank()) {
                append(ago)
            } else if (battery >= 0) {
                append("$battery%")
            }
        }
    }
    Column(
        modifier = Modifier
            .width(72.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .border(if (focused) 2.5.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
            )
            MemberAvatar(
                displayName = member.displayName,
                colorHex = member.avatarColor,
                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                isMoving = moving,
                size = 48.dp
            )
            ActivityStatusBadge(
                activityType = displayAct,
                paused = !member.sharingVisible,
                size = 20.dp,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = (-1).dp, y = (-1).dp)
            )
        }
        Text(
            text = if (isSelf) "You" else member.displayName.substringBefore(' '),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = meta.ifBlank { " " },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun InviteStripChip(onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(72.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                    .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.PersonAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            }
        }
        Text("Invite", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Text(" ", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MemberListRow(
    member: GroupMemberLiveDto,
    checking: Boolean,
    timedOut: Boolean,
    isSelf: Boolean,
    selfTrackingEnabled: Boolean,
    selfPermissionDenied: Boolean,
    selfGloballyPaused: Boolean,
    focused: Boolean,
    serverUrl: String,
    bubbles: List<BubbleDto>,
    onFocus: () -> Unit,
    onRetryCheck: () -> Unit
) {
    val loc = member.location
    val displayAct = loc?.displayActivity() ?: "unknown"
    val moving = displayAct != "stationary" && displayAct != "unknown"
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onFocus,
        shape = RoundedCornerShape(16.dp),
        // Like iOS: a soft fill, outlined only when focused.
        color = if (focused) primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        border = if (focused) BorderStroke(1.dp, primary.copy(alpha = 0.35f)) else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MemberAvatar(
                displayName = member.displayName,
                colorHex = member.avatarColor,
                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                isMoving = moving,
                size = 44.dp
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val labelMax = maxWidth * 0.55f
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (isSelf) "${member.displayName} (You)" else member.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(10.dp))
                        MemberActivityPlace(
                            member = member,
                            bubbles = bubbles,
                            modifier = Modifier.widthIn(max = labelMax),
                            isSelf = isSelf,
                            selfTrackingEnabled = selfTrackingEnabled,
                            selfPermissionDenied = selfPermissionDenied,
                            selfGloballyPaused = selfGloballyPaused
                        )
                    }
                }
                if (member.sharingVisible) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MemberDeviceLine(member.device, modifier = Modifier.weight(1f))
                        val updated = memberUpdatedLabel(member)
                        if (updated.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(updated, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                    if (checking || timedOut) {
                        val reason = memberNoCheckInReason(member.displayName, loc?.recordedAt)
                        SankaStagedLoader(
                            label = "Checking for an update…",
                            stillTryingLabel = "Still trying…",
                            timeoutReason = reason,
                            explicitError = if (timedOut) reason else null,
                            style = SankaLoaderStyle.INLINE,
                            retryKey = "${member.userId}-$timedOut",
                            onRetry = onRetryCheck
                        )
                    }
                }
            }
        }
    }
}
