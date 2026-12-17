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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import com.sanka.app.ui.components.sankaGlass
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.history.PathHistoryPanel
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

    fun animateTo(target: Float) {
        job?.cancel()
        targetPx = target
        job = scope.launch {
            animate(
                initialValue = heightPx,
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
            ) { value, _ -> heightPx = value }
        }
    }

    fun settle(velocityY: Float) {
        val cur = heightPx
        val target = when {
            velocityY < -900f -> anchors.firstOrNull { it > cur + 1f } ?: maxPx
            velocityY > 900f -> anchors.lastOrNull { it < cur - 1f } ?: minPx
            else -> anchors.minByOrNull { abs(it - cur) } ?: minPx
        }
        animateTo(target)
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
    CompositionLocalProvider(LocalMapHaze provides mapHaze) {
        if (isTablet) {
            TabletMapHub(state, vm, darkTheme, onRequestStartTracking)
        } else {
            PhoneMapHub(state, vm, darkTheme, onRequestStartTracking)
        }
    }
}

/** Backdrop recorded from the map so floating controls render as frosted glass. */
private val LocalMapHaze = staticCompositionLocalOf<HazeState?> { null }

@Composable
private fun PhoneMapHub(
    state: SankaUiState,
    vm: SankaViewModel,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit
) {
    val density = LocalDensity.current
    val navState = LocalFloatingNav.current
    val clearance = LocalBottomBarClearance.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val scope = rememberCoroutineScope()
    var focusedMemberId by remember { mutableStateOf<String?>(null) }
    var mapCenter by remember { mutableStateOf(14.5995 to 120.9842) }
    var focusCardHeightPx by remember { mutableIntStateOf(0) }
    val inHistory = state.historyMember != null
    val scrubberCoord = state.allHistoryPoints.getOrNull(state.scrubberIndex)?.second
    val replay = rememberJourneyReplayController()
    val journeySegments = state.selectedJourneySegments
    LaunchedEffect(state.selectedJourneyId, journeySegments.size, journeySegments.firstOrNull()?.startedAt) {
        replay.load(if (state.selectedJourneyId != null) ReplayTrack.fromSegments(journeySegments, state.selectedJourneySegmentIndexes) else null)
    }
    val focusedMember = state.displayMembers.firstOrNull { it.userId == focusedMemberId }
    // While a replay plays, the sheet shrinks to a compact player and the tab bar hides, so the
    // map gets the screen to follow the dot. Pulling the sheet up shows the activities again.
    var replayFocus by remember { mutableStateOf(false) }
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
        val peekPx = with(density) { (PeekContentHeight + clearance).toPx() }.coerceAtMost(totalPx * 0.6f)
        val playerPx = with(density) { (ReplayPlayerHeight + clearance).toPx() }.coerceAtMost(totalPx * 0.5f)
        val bottomPx = if (replayFocus) playerPx else peekPx
        val maxPx = (totalPx - topReservePx).coerceAtLeast(bottomPx + 2f)
        val midPx = (totalPx * if (inHistory) 0.62f else 0.50f).coerceIn(bottomPx + 1f, maxPx - 1f)
        val sheet = remember { MapSheetController(scope, peekPx) }
        sheet.anchors = listOf(bottomPx, midPx, maxPx)
        val expandThresholdPx = peekPx + with(density) { 56.dp.toPx() }
        val expanded by remember(expandThresholdPx) { derivedStateOf { sheet.heightPx > expandThresholdPx } }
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
        LaunchedEffect(inHistory) {
            if (inHistory) {
                focusedMemberId = null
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

        val focusMember: (GroupMemberLiveDto) -> Unit = { m ->
            focusedMemberId = m.userId
            if (sheet.heightPx > peekPx + 1f) sheet.animateTo(peekPx)
            vm.focusOnMember(m)
        }

        MapLibreMapView(
            serverUrl = state.serverUrl,
            currentUserId = state.currentUser?.id,
            members = state.displayMembers,
            bubbles = state.bubbles,
            showBubbles = state.showBubblesOnMap,
            showBubbleRadius = state.showBubbleRadius,
            historySegments = state.historyResponse?.segments.orEmpty(),
            highlightedSegments = state.selectedJourney?.segments?.toSet(),
            replay = replay,
            scrubberPoint = if (replay.active) null else scrubberCoord,
            bubbleDraft = null,
            cameraTarget = state.cameraTarget,
            darkTheme = darkTheme,
            onCameraIdleCenter = { lat, lng -> mapCenter = lat to lng },
            cameraInsets = { MapCameraInsets(top = topReservePx.toInt(), bottom = sheet.targetPx.toInt()) },
            attributionMarginsPx = with(density) {
                MapCameraInsets(left = 14.dp.roundToPx(), top = (statusTop + 66.dp).roundToPx())
            },
            onMemberTap = { uid -> state.displayMembers.firstOrNull { it.userId == uid }?.let(focusMember) },
            viewport = viewport,
            modifier = Modifier.fillMaxSize().then(LocalMapHaze.current?.let { Modifier.haze(it) } ?: Modifier)
        )

        // People whose pins are off screen: small photo chips on the edge, pointing their way
        if (!inHistory) {
            val topBarPx = with(density) { (statusTop + 60.dp).toPx() }
            val cardGapPx = with(density) { 10.dp.toPx() }
            OffscreenMemberIndicators(
                viewport = viewport,
                members = state.displayMembers,
                serverUrl = state.serverUrl,
                selfId = state.currentUser?.id,
                visible = {
                    val card = if (focusedMemberId != null && sheet.heightPx <= expandThresholdPx) focusCardHeightPx + cardGapPx else 0f
                    Rect(0f, topBarPx, widthPx, totalPx - sheet.heightPx - card)
                },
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
            folded = railFolded,
            onUnfold = { railFolded = false },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = statusTop + 66.dp, end = 12.dp)
                .onGloballyPositioned { railRect = it.boundsInRoot() }
        )

        // Activity legend rides on top of the sheet while path history is open
        AnimatedVisibility(
            visible = inHistory,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset { IntOffset(0, -sheet.heightPx.roundToInt()) }
                .padding(start = 12.dp, bottom = 12.dp)
        ) {
            ActivityLegend(darkTheme)
        }

        // Focused member quick card (tap a PhotoPin or avatar)
        AnimatedVisibility(
            visible = focusedMember != null && !expanded && !inHistory,
            enter = fadeIn(tween(180)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) { it / 2 },
            exit = fadeOut(tween(140)) + slideOutVertically { it / 3 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset { IntOffset(0, -sheet.heightPx.roundToInt()) }
                .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                .onSizeChanged { focusCardHeightPx = it.height }
        ) {
            val m = focusedMember
            if (m != null) {
                FocusedMemberCard(
                    member = m,
                    isSelf = m.userId == state.currentUser?.id,
                    serverUrl = state.serverUrl,
                    darkTheme = darkTheme,
                    bubbles = state.bubbles,
                    canOpenHistory = m.sharingVisible && state.selectedGroupId != null,
                    onLocate = { vm.focusOnMember(m) },
                    onHistory = { vm.openMemberHistory(m, 1) },
                    onClose = { focusedMemberId = null },
                    onMessage = { vm.openChatWith(m.userId) }
                )
            }
        }
        val cardVisible = focusedMember != null && !expanded && !inHistory

        // Locate-me button rides above the sheet (and the focused card when shown)
        LocateButton(
            state = state,
            vm = vm,
            darkTheme = darkTheme,
            onRequestStartTracking = onRequestStartTracking,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset {
                    val extra = if (cardVisible) focusCardHeightPx + 10.dp.roundToPx() else 0
                    IntOffset(0, -(sheet.heightPx.roundToInt() + extra))
                }
                .padding(end = 12.dp, bottom = 12.dp)
                .onGloballyPositioned { locateRect = it.boundsInRoot() }
        )

        // Draggable member sheet
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val h = sheet.heightPx.coerceIn(sheet.minPx, sheet.maxPx).roundToInt()
                        .coerceAtMost(constraints.maxHeight)
                    val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                    layout(placeable.width, h) { placeable.place(0, 0) }
                }
                .nestedScroll(sheet.nestedScroll)
                .draggable(
                    state = rememberDraggableState { delta -> sheet.dragBy(delta) },
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity -> sheet.settle(velocity) }
                ),
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, glassHairline(darkTheme)),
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
                            onClose = { vm.closeMemberHistory() },
                            bubbles = state.bubbles,
                            onFocusEntry = { if (it.isJourney) vm.selectJourney(it) else vm.focusTimelineEntry(it) },
                            selectedJourneyId = state.selectedJourneyId,
                            onClearJourney = { vm.clearSelectedJourney() },
                            replay = replay,
                            listBottomPadding = clearance
                        )
                        }
                        }
                    } else {
                        MembersSheetContent(
                            state = state,
                            expanded = expanded,
                            focusedMemberId = focusedMemberId,
                            listBottomPadding = clearance,
                            onFocus = focusMember,
                            onHistory = { m -> vm.openMemberHistory(m, 1) },
                            onMessage = { m -> vm.openChatWith(m.userId) },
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
    onRequestStartTracking: () -> Unit
) {
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val clearance = LocalBottomBarClearance.current
    var mapCenter by remember { mutableStateOf(14.5995 to 120.9842) }
    var focusedMemberId by remember { mutableStateOf<String?>(null) }
    val scrubberCoord = state.allHistoryPoints.getOrNull(state.scrubberIndex)?.second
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
            highlightedSegments = state.selectedJourney?.segments?.toSet(),
            replay = replay,
            scrubberPoint = if (replay.active) null else scrubberCoord,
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
            onMemberTap = { uid ->
                focusedMemberId = uid
                state.displayMembers.firstOrNull { it.userId == uid }?.let { vm.focusOnMember(it) }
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
                onTap = { people ->
                    if (people.size == 1) focusedMemberId = people[0].userId
                    vm.fitMembers(people)
                }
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
                        onClose = { vm.closeMemberHistory() },
                        bubbles = state.bubbles,
                        onFocusEntry = { if (it.isJourney) vm.selectJourney(it) else vm.focusTimelineEntry(it) },
                        selectedJourneyId = state.selectedJourneyId,
                        onClearJourney = { vm.clearSelectedJourney() },
                        replay = replay
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                            GroupSwitcherPill(state = state, vm = vm, darkTheme = darkTheme, elevated = false)
                        }
                        MembersSheetContent(
                            state = state,
                            expanded = true,
                            focusedMemberId = focusedMemberId,
                            listBottomPadding = 16.dp,
                            onFocus = { m ->
                                focusedMemberId = m.userId
                                vm.focusOnMember(m)
                            },
                            onHistory = { m -> vm.openMemberHistory(m, 1) },
                            onMessage = { m -> vm.openChatWith(m.userId) },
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
            AnimatedVisibility(visible = state.historyMember != null) { ActivityLegend(darkTheme) }
            LocateButton(
                state = state,
                vm = vm,
                darkTheme = darkTheme,
                onRequestStartTracking = onRequestStartTracking,
                modifier = Modifier.onGloballyPositioned { locateRect = it.boundsInRoot() }
            )
        }
    }
}

/**
 * Centers on you; tapped again (before the map is moved) it zooms out to everyone in the group,
 * so it always does something visible. The icon shows what the next tap does.
 */
@Composable
private fun LocateButton(
    state: SankaUiState,
    vm: SankaViewModel,
    darkTheme: Boolean,
    onRequestStartTracking: () -> Unit,
    modifier: Modifier = Modifier
) {
    val showEveryone = state.centeredOnMe
    Surface(
        onClick = {
            if (showEveryone) vm.showEveryone()
            else if (!vm.locateMe()) onRequestStartTracking()
        },
        modifier = modifier.size(48.dp).sankaGlass(LocalMapHaze.current, CircleShape, darkTheme),
        shape = CircleShape,
        color = Color.Transparent,
    ) {
        Crossfade(targetState = showEveryone, label = "locateIcon") { everyone ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    if (everyone) Icons.Rounded.Groups else Icons.Rounded.MyLocation,
                    contentDescription = if (everyone) "Show everyone" else "Center on me",
                    tint = if (everyone || state.ownLocation != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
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
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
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
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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

    Box {
        Surface(
            onClick = { if (state.groups.isEmpty()) vm.selectTab(SankaTab.GROUPS) else menuOpen = true },
            shape = RoundedCornerShape(24.dp),
            color = if (elevated) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (group != null) "$liveCount live · ${members.size} members" else "Private circles only",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (state.groups.isEmpty()) Icons.Rounded.ChevronRight else Icons.Rounded.UnfoldMore,
                    contentDescription = "Switch group",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    state.selectedGroupId?.let { vm.loadGroupLive(it) }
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
    val ghost = state.currentUser?.globalSharingEnabled == false
    // The pill is the live sharing switch: "Share" starts it; "Live" (or "Ghost") opens a menu, so
    // sharing is never switched off by an accidental tap.
    var menuOpen by remember { mutableStateOf(false) }
    Box {
    Surface(
        onClick = { if (!state.trackingEnabled && !ghost) onRequestStartTracking() else menuOpen = true },
        shape = CircleShape,
        color = if (ghost) SankaColors.GhostViolet else Color.Transparent,
        border = if (ghost) BorderStroke(1.dp, glassHairline(darkTheme)) else null,
        modifier = if (ghost) Modifier else Modifier.sankaGlass(LocalMapHaze.current, CircleShape, darkTheme),
    ) {
        Row(
            modifier = Modifier.height(46.dp).padding(start = 14.dp, end = if (state.trackingEnabled || ghost) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            when {
                ghost -> Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                state.trackingEnabled -> PulsingLiveDot(color = SankaColors.ActivityWalking, size = 8.dp)
                else -> Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            }
            Text(
                text = when {
                    ghost -> "Ghost"
                    state.trackingEnabled -> "Live"
                    else -> "Share"
                },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (ghost) Color.White else MaterialTheme.colorScheme.onSurface
            )
            if (state.trackingEnabled || ghost) {
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = "Sharing options",
                    tint = if (ghost) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp).offset(x = (-3).dp)
                )
            }
        }
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, shape = RoundedCornerShape(16.dp)) {
        if (state.trackingEnabled) {
            DropdownMenuItem(
                text = { Text("Center on me") },
                leadingIcon = { Icon(Icons.Rounded.MyLocation, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    vm.locateMe()
                }
            )
        }
        if (ghost) {
            DropdownMenuItem(
                text = { Text("Turn off Ghost mode") },
                leadingIcon = { Icon(Icons.Rounded.Visibility, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    vm.updateGlobalSharing(true)
                }
            )
        }
        if (state.trackingEnabled) {
            DropdownMenuItem(
                text = { Text("Stop live sharing", color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Rounded.GpsOff, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = {
                    menuOpen = false
                    vm.setTrackingEnabled(false)
                }
            )
        } else {
            DropdownMenuItem(
                text = { Text("Start live sharing") },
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
    folded: Boolean,
    onUnfold: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.sankaGlass(LocalMapHaze.current, RoundedCornerShape(18.dp), darkTheme),
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Folded while the map is being moved: one small button that brings the tools back.
            AnimatedVisibility(
                visible = folded,
                enter = fadeIn(tween(160)) + expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)),
                exit = fadeOut(tween(120)) + shrinkVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium))
            ) {
                RailButton(icon = Icons.Rounded.Layers, contentDescription = "Show map tools", active = false, onClick = onUnfold)
            }
            AnimatedVisibility(
                visible = !folded,
                enter = fadeIn(tween(200, delayMillis = 60)) + expandVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut(tween(120)) + shrinkVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium))
            ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RailButton(
                icon = Icons.Rounded.Radar,
                contentDescription = "Show bubbles",
                active = state.showBubblesOnMap,
                onClick = { vm.toggleBubblesOnMap() }
            )
            AnimatedVisibility(visible = state.showBubblesOnMap) {
                RailButton(
                    icon = Icons.Rounded.TripOrigin,
                    contentDescription = if (state.showBubbleRadius) "Hide bubble radius" else "Show bubble radius",
                    active = state.showBubbleRadius,
                    onClick = { vm.toggleBubbleRadius() }
                )
            }
            HorizontalDivider(modifier = Modifier.width(26.dp), color = glassHairline(darkTheme))
            RailButton(
                icon = Icons.Rounded.AddLocationAlt,
                contentDescription = "Create bubble here",
                active = false,
                onClick = onAddBubble
            )
            }
            }
        }
    }
}

@Composable
private fun RailButton(icon: ImageVector, contentDescription: String, active: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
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
                .background(if (active) primary.copy(alpha = 0.16f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = if (active) primary else MaterialTheme.colorScheme.onSurface,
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
private fun FocusedMemberCard(
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    serverUrl: String,
    darkTheme: Boolean,
    bubbles: List<BubbleDto>,
    canOpenHistory: Boolean,
    onLocate: () -> Unit,
    onHistory: () -> Unit,
    onClose: () -> Unit,
    onMessage: (() -> Unit)? = null
) {
    val moving = member.location != null &&
        member.location.activityType != "stationary" &&
        member.location.activityType != "unknown"
    Surface(
        onClick = onLocate,
        shape = RoundedCornerShape(20.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth().sankaGlass(LocalMapHaze.current, RoundedCornerShape(20.dp), darkTheme)
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MemberAvatar(
                displayName = member.displayName,
                colorHex = member.avatarColor,
                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                isMoving = moving,
                size = 42.dp
            )
            // Fixed layout: the text column takes the leftover width so long names ellipsize
            // instead of pushing the buttons or resizing the card.
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val labelMax = maxWidth * 0.55f
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (isSelf) "${member.displayName} (You)" else member.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        MemberActivityPlace(member, bubbles, modifier = Modifier.widthIn(max = labelMax), compact = true)
                    }
                }
                val updated = memberUpdatedLabel(member)
                Text(
                    if (updated.isNotBlank()) "Updated $updated" else " ",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
            if (onMessage != null && !isSelf) {
                Surface(
                    onClick = onMessage,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.ChatBubble, contentDescription = "Message", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                    }
                }
            }
            if (canOpenHistory) {
                Surface(
                    onClick = onHistory,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Timeline, contentDescription = "Path history", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
            }
        }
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
    onOpenGroups: () -> Unit,
    onToggleExpand: (() -> Unit)?,
    onMessage: ((GroupMemberLiveDto) -> Unit)? = null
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
                Text(
                    text = if (group != null) "People in ${group.name}" else "Your people",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (group != null) "$liveCount of ${members.size} sharing live · tap to locate" else "Join a private group to see friends",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            if (onToggleExpand != null && state.groups.isNotEmpty()) {
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(40.dp)) {
                    Icon(
                        if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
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
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = listBottomPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(members, key = { it.userId }) { m ->
                        MemberListRow(
                            member = m,
                            isSelf = m.userId == state.currentUser?.id,
                            focused = m.userId == focusedMemberId,
                            serverUrl = state.serverUrl,
                            bubbles = state.bubbles,
                            onFocus = { onFocus(m) }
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
    val moving = loc != null && loc.activityType != "stationary" && loc.activityType != "unknown"

    val battery = member.device?.batteryLevel ?: -1
    val meta = buildString {
        if (!member.sharingVisible) {
            append("Paused")
        } else {
            if (battery >= 0) append("$battery%")
            val ago = formatCompactRelativeTime(loc?.recordedAt)
            if (ago.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(ago)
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
                activityType = loc?.activityType ?: "stationary",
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
            fontSize = 10.sp,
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
        Text(" ", fontSize = 10.sp)
    }
}

@Composable
private fun MemberListRow(
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    focused: Boolean,
    serverUrl: String,
    bubbles: List<BubbleDto>,
    onFocus: () -> Unit
) {
    val loc = member.location
    val moving = loc != null && loc.activityType != "stationary" && loc.activityType != "unknown"
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onFocus,
        shape = RoundedCornerShape(16.dp),
        color = if (focused) primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, if (focused) primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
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
                        MemberActivityPlace(member, bubbles, modifier = Modifier.widthIn(max = labelMax))
                    }
                }
                if (member.sharingVisible) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MemberDeviceLine(member.device, modifier = Modifier.weight(1f))
                        val updated = memberUpdatedLabel(member)
                        if (updated.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(updated, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
