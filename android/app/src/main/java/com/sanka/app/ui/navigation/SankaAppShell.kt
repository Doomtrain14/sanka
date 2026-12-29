package com.sanka.app.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.components.LocalShellHaze
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.admin.AdminScreen
import com.sanka.app.ui.bubbles.BubblesScreen
import com.sanka.app.ui.groups.GroupsScreen
import com.sanka.app.ui.inbox.ChatConversation
import com.sanka.app.ui.inbox.InboxScreen
import com.sanka.app.ui.maphub.MapHubScreen
import com.sanka.app.ui.onboarding.AlwaysLocationPromptDialog
import com.sanka.app.ui.onboarding.OnboardingScreen
import com.sanka.app.ui.onboarding.PlaceAlertNotificationDialog
import com.sanka.app.ui.onboarding.SetupWizardScreen
import com.sanka.app.ui.settings.SettingsScreen
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.ui.theme.ThemeMode

@Composable
fun SankaAppShell(
    state: SankaUiState,
    vm: SankaViewModel,
    widthSizeClass: WindowWidthSizeClass,
    onRequestForegroundLocation: () -> Unit,
    onRequestAlwaysLocation: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestStartTracking: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val inboxState by vm.inboxState.collectAsState()
    val darkTheme = when (state.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val chromeBg = if (darkTheme) SankaColors.ChromeDark else SankaColors.SurfaceLight

    // Success/info banners auto-dismiss; errors render in a persistent dismissible banner announced by TalkBack.
    LaunchedEffect(state.bannerMessage, state.isAuthenticated) {
        val msg = state.bannerMessage
        if (!msg.isNullOrBlank() && state.isAuthenticated) {
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            vm.clearBanner()
        }
    }

    if (!state.isAuthenticated) {
        OnboardingScreen(
            state = state,
            onCheckServer = { vm.checkServer(it) },
            onBootstrapAdmin = { u, d, p -> vm.bootstrapAdmin(u, d, p) },
            onLogin = { u, p -> vm.login(u, p) },
            onRegisterOpen = { u, d, p -> vm.registerOpen(u, d, p) },
            onRegisterInvite = { tok, u, d, p -> vm.registerWithInvite(tok, u, d, p) },
            onOAuthSignIn = { provider, idToken, displayName, invite ->
                vm.signInWithOAuth(provider, idToken, displayName, invite)
            },
            onOAuthError = { vm.setAuthError(it) }
        )
        return
    }

    if (state.showSetupWizard) {
        SetupWizardScreen(
            state = state,
            initialStep = state.setupWizardInitialStep,
            onSelectTheme = { vm.setThemeMode(it) },
            onSelectAccent = { vm.setAccentColor(it) },
            onFinish = { vm.completeSetupWizard() }
        )
        return
    }

    val isTablet = widthSizeClass != WindowWidthSizeClass.Compact
    // Four focused consumer tabs: Map, Groups, Inbox, Me (place alerts live on the map & inside each group).
    val destinations = remember {
        SankaTab.consumerTabs.map { tab ->
            when (tab) {
                SankaTab.MAP -> FloatingNavItem(tab, "Map", Icons.Rounded.Map, Icons.Outlined.Map)
                SankaTab.GROUPS -> FloatingNavItem(tab, "Groups", Icons.Rounded.Groups, Icons.Outlined.Groups)
                SankaTab.INBOX -> FloatingNavItem(tab, "Inbox", Icons.Rounded.Forum, Icons.Outlined.Forum)
                else -> FloatingNavItem(tab, "Me", Icons.Rounded.Person, Icons.Outlined.Person)
            }
        }
    }
    val badges = mapOf(SankaTab.INBOX to (inboxState.badgeCount + state.incomingGroupInvites.size))
    val chatOverlayId = state.activeChatThreadId.takeUnless { isTablet && state.activeTab == SankaTab.INBOX }
    var lastChatOverlayId by remember { mutableStateOf<String?>(null) }
    if (chatOverlayId != null) lastChatOverlayId = chatOverlayId
    val navState = remember { FloatingNavState() }
    val navScroll = rememberFloatingNavScrollConnection(navState)
    LaunchedEffect(state.activeTab) { navState.minimized = false }
    // Ask for "While Using" location only the first time the user lands on the Map.
    LaunchedEffect(state.isAuthenticated, state.showSetupWizard, state.activeTab) {
        if (state.isAuthenticated && !state.showSetupWizard && state.activeTab == SankaTab.MAP) {
            if (vm.consumeFirstMapLocationPrompt()) {
                onRequestForegroundLocation()
            }
        }
    }

    // Smooth directional slide + fade transition matching iOS's 28pt slide + fade.
    // The map draws edge-to-edge under the status bar; other tabs sit below it.
    val tabSlidePx = with(androidx.compose.ui.platform.LocalDensity.current) { 28.dp.roundToPx() }
    val contentBody: @Composable (Modifier) -> Unit = { mod ->
      // Text outside a Surface would otherwise default to black, which is unreadable in dark mode.
      CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        AnimatedContent(
            targetState = state.activeTab,
            modifier = mod,
            transitionSpec = {
                val fromIdx = destinations.indexOfFirst { it.tab == initialState }.coerceAtLeast(0)
                val toIdx = destinations.indexOfFirst { it.tab == targetState }.coerceAtLeast(0)
                val dir = if (toIdx >= fromIdx) 1 else -1
                val specInt = tween<androidx.compose.ui.unit.IntOffset>(280, easing = FastOutSlowInEasing)
                val specFade = tween<Float>(220)
                (slideInHorizontally(specInt) { tabSlidePx * dir } + fadeIn(specFade)) togetherWith
                    (slideOutHorizontally(specInt) { -tabSlidePx * dir } + fadeOut(tween(150)))
            },
            label = "sankaTabTransition"
        ) { tab ->
            when (tab) {
                SankaTab.MAP -> MapHubScreen(
                    state = state,
                    vm = vm,
                    isTablet = isTablet,
                    darkTheme = darkTheme,
                    onRequestStartTracking = onRequestStartTracking
                )
                SankaTab.GROUPS -> Box(Modifier.fillMaxSize().statusBarsPadding().imePadding()) { GroupsScreen(state = state, vm = vm) }
                SankaTab.INBOX -> Box(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
                    InboxScreen(state = state, inbox = inboxState, vm = vm, isTablet = isTablet)
                }
                SankaTab.BUBBLES -> Box(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
                    BubblesScreen(state = state, vm = vm, isTablet = isTablet, darkTheme = darkTheme)
                }
                SankaTab.ADMIN -> Box(Modifier.fillMaxSize().statusBarsPadding().imePadding()) { AdminScreen(state = state, vm = vm) }
                SankaTab.SETTINGS -> Box(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
                    SettingsScreen(state = state, vm = vm, onRequestStartTracking = onRequestStartTracking)
                }
            }
        }
      }
    }

    // Pushed screens that slide over the tabs: Place Alert Studio, chat conversation, and admin console.
    val overlays: @Composable () -> Unit = {
        AnimatedVisibility(
            visible = state.bubbleDraft.active,
            enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 4 } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(160))
        ) {
            BackHandler { vm.updateBubbleDraft { it.copy(active = false) } }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .imePadding()
            ) {
                CompositionLocalProvider(
                    LocalBottomBarClearance provides WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground
                ) {
                    BubblesScreen(state = state, vm = vm, isTablet = isTablet, darkTheme = darkTheme)
                }
            }
        }
        AnimatedVisibility(
            visible = state.fakeLocationDraft.active && state.currentUser?.role == "admin",
            enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 4 } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(160))
        ) {
            BackHandler { vm.updateFakeLocationDraft { it.copy(active = false) } }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .imePadding()
            ) {
                CompositionLocalProvider(
                    LocalBottomBarClearance provides WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground
                ) {
                    com.sanka.app.ui.admin.FakeLocationPickerScreen(
                        state = state,
                        vm = vm,
                        isTablet = isTablet,
                        darkTheme = darkTheme
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = state.fakeJourneyDraft.active && state.currentUser?.role == "admin",
            enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 4 } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(160))
        ) {
            BackHandler { vm.updateFakeJourneyDraft { it.copy(active = false) } }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .imePadding()
            ) {
                CompositionLocalProvider(
                    LocalBottomBarClearance provides WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground
                ) {
                    com.sanka.app.ui.admin.FakeJourneyPickerScreen(
                        state = state,
                        vm = vm,
                        isTablet = isTablet,
                        darkTheme = darkTheme
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = state.showAdminConsole && state.currentUser?.role == "admin",
            enter = slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(180))
        ) {
            BackHandler { vm.openAdminConsole(false) }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .imePadding()
            ) {
                CompositionLocalProvider(
                    LocalBottomBarClearance provides WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp,
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground
                ) {
                    AdminScreen(state = state, vm = vm, onBack = { vm.openAdminConsole(false) })
                }
            }
        }
        AnimatedVisibility(
            visible = chatOverlayId != null,
            enter = slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(180))
        ) {
            lastChatOverlayId?.let { id ->
                key(id) {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        ChatConversation(threadId = id, state = state, inbox = inboxState, vm = vm, onBack = { vm.closeChat() })
                    }
                }
            }
        }
    }

    val primary = MaterialTheme.colorScheme.primary
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val snackbar: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod.padding(horizontal = 14.dp).widthIn(max = 460.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedVisibility(
                visible = !state.errorMessage.isNullOrBlank(),
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut()
            ) {
                val errText = state.errorMessage.orEmpty()
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SankaColors.PhotoPinRed,
                    contentColor = Color.White,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Assertive }
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = errText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { vm.clearError() }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss error", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(14.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            }
        }
    }

    if (isTablet) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            NavigationRail(
                containerColor = chromeBg,
                modifier = Modifier.fillMaxHeight().systemBarsPadding()
            ) {
                Spacer(Modifier.weight(1f))
                destinations.forEach { dest ->
                    val active = state.activeTab == dest.tab
                    val badge = badges[dest.tab] ?: 0
                    NavigationRailItem(
                        selected = active,
                        onClick = { vm.selectTab(dest.tab) },
                        icon = {
                            BadgedBox(badge = {
                                if (badge > 0) Badge(containerColor = SankaColors.PhotoPinRed) { Text(if (badge > 99) "99+" else badge.toString()) }
                            }) {
                                Icon(if (active) dest.selectedIcon else dest.unselectedIcon, contentDescription = dest.label)
                            }
                        },
                        label = {
                            Text(
                                dest.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                            )
                        },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = primary,
                            selectedTextColor = primary,
                            indicatorColor = primary.copy(alpha = 0.14f),
                            unselectedIconColor = subtle,
                            unselectedTextColor = subtle
                        )
                    )
                }
                Spacer(Modifier.weight(1f))
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(
                    LocalBottomBarClearance provides WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 12.dp
                ) {
                    contentBody(Modifier.fillMaxSize())
                }
                overlays()
                snackbar(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp))
            }
        }
    } else {
        // Unified phone shell so toggling Liquid Glass ↔ pure Material 3 animates smoothly
        // without remounting the active screen or losing scroll position.
        val density = LocalDensity.current
        val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val barHidden = state.bubbleDraft.active || state.fakeLocationDraft.active || (navState.hidden && state.activeTab == SankaTab.MAP)
        val shellHaze = remember { HazeState() }
        var m3BarHeightPx by remember { mutableIntStateOf(0) }
        val m3BarHeightDp = if (m3BarHeightPx > 0) with(density) { m3BarHeightPx.toDp() } else 80.dp + navInset

        val dockedContentPad by animateDpAsState(
            targetValue = if (!state.liquidGlassEnabled && !barHidden) m3BarHeightDp else 0.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "m3DockedPad"
        )
        val floatingClearance = if (barHidden) navInset + 12.dp else navInset + FloatingNavBarHeight + FloatingNavBarBottomMargin + 12.dp
        val effectiveClearance by animateDpAsState(
            targetValue = if (state.liquidGlassEnabled) floatingClearance else 16.dp,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "bottomBarClearance"
        )

        LaunchedEffect(state.liquidGlassEnabled) {
            if (!state.liquidGlassEnabled) navState.minimized = false
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .then(if (state.liquidGlassEnabled) Modifier.nestedScroll(navScroll) else Modifier)
        ) {
            CompositionLocalProvider(
                LocalFloatingNav provides navState,
                LocalBottomBarClearance provides effectiveClearance.coerceAtLeast(0.dp)
            ) {
                contentBody(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = dockedContentPad.coerceAtLeast(0.dp))
                        .haze(shellHaze)
                )
            }

            // Floating Liquid Glass capsule
            AnimatedVisibility(
                visible = !barHidden && state.liquidGlassEnabled,
                enter = slideInVertically(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) { it } +
                    scaleIn(initialScale = 0.88f, animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                    fadeIn(tween(240)),
                exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it } +
                    scaleOut(targetScale = 0.90f, animationSpec = tween(180)) +
                    fadeOut(tween(170)),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                CompositionLocalProvider(LocalShellHaze provides shellHaze) {
                    SankaFloatingNavBar(
                        items = destinations,
                        badges = badges,
                        activeTab = state.activeTab,
                        minimized = navState.minimized,
                        darkTheme = darkTheme,
                        onSelect = { tab ->
                            if (tab == state.activeTab) navState.minimized = false else vm.selectTab(tab)
                        },
                        onExpand = { navState.minimized = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = FloatingNavBarBottomMargin)
                    )
                }
            }

            // Pure Android Material 3 docked NavigationBar
            AnimatedVisibility(
                visible = !barHidden && !state.liquidGlassEnabled,
                enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)) { it } +
                    fadeIn(tween(240)),
                exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it } +
                    fadeOut(tween(170)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { if (it.height > 0) m3BarHeightPx = it.height }
            ) {
                SankaMaterial3NavBar(
                    items = destinations,
                    badges = badges,
                    activeTab = state.activeTab,
                    onSelect = { tab -> vm.selectTab(tab) }
                )
            }

            overlays()
            snackbar(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp))
        }
    }

    if (state.showAlwaysLocationPrompt) {
        AlwaysLocationPromptDialog(
            groupName = state.alwaysLocationPromptGroupName,
            needsForegroundFirst = !vm.hasForegroundLocationPermission(),
            onAllow = {
                vm.clearAlwaysLocationPrompt()
                onRequestAlwaysLocation()
            },
            onNotNow = { vm.dismissAlwaysLocationPrompt() }
        )
    }

    if (state.showPlaceAlertNotificationPrompt) {
        PlaceAlertNotificationDialog(
            placeName = state.placeAlertNotificationPlaceName,
            onAllow = {
                vm.dismissPlaceAlertNotificationPrompt()
                onRequestNotifications()
            },
            onNotNow = { vm.dismissPlaceAlertNotificationPrompt() }
        )
    }
}
