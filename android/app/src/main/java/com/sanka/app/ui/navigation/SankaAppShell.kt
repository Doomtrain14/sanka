package com.sanka.app.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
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

    LaunchedEffect(state.errorMessage, state.bannerMessage, state.isAuthenticated) {
        val msg = state.errorMessage ?: state.bannerMessage
        // Signed-out screens show errors inline; only the signed-in shell has a snackbar host.
        if (!msg.isNullOrBlank() && state.isAuthenticated) {
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            vm.clearMessages()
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
    // The admin console lives in Settings so every account gets the same five tabs.
    val destinations = remember {
        listOf(
            FloatingNavItem(SankaTab.MAP, "Map", Icons.Rounded.Map, Icons.Outlined.Map),
            FloatingNavItem(SankaTab.GROUPS, "Groups", Icons.Rounded.Groups, Icons.Outlined.Groups),
            FloatingNavItem(SankaTab.INBOX, "Inbox", Icons.Rounded.Forum, Icons.Outlined.Forum),
            FloatingNavItem(SankaTab.BUBBLES, "Places", Icons.Rounded.Radar, Icons.Outlined.Radar),
            FloatingNavItem(SankaTab.SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
        )
    }
    val badges = mapOf(SankaTab.INBOX to inboxState.badgeCount)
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

    // Smooth directional slide + fade transition when switching tabs.
    // The map draws edge-to-edge under the status bar; other tabs sit below it.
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
                val specInt = tween<androidx.compose.ui.unit.IntOffset>(260, easing = FastOutSlowInEasing)
                val specFade = tween<Float>(220)
                (slideInHorizontally(specInt) { it / 6 * dir } + fadeIn(specFade)) togetherWith
                    (slideOutHorizontally(specInt) { -it / 6 * dir } + fadeOut(tween(150)))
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

    // Pushed screens that slide over the tabs: a chat conversation and the admin console.
    val overlays: @Composable () -> Unit = {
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
        SnackbarHost(snackbarHostState, modifier = mod) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(14.dp),
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface
            )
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
        // Floating glass tab bar that minimizes on scroll down and restores on scroll up (Reddit-style)
        val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val barHidden = state.bubbleDraft.active || (navState.hidden && state.activeTab == SankaTab.MAP)
        val shellHaze = remember { HazeState() }
        val clearance = if (barHidden) navInset + 12.dp else navInset + FloatingNavBarHeight + FloatingNavBarBottomMargin + 12.dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .nestedScroll(navScroll)
        ) {
            CompositionLocalProvider(
                LocalFloatingNav provides navState,
                LocalBottomBarClearance provides clearance
            ) {
                contentBody(Modifier.fillMaxSize().haze(shellHaze))
            }
            AnimatedVisibility(
                visible = !barHidden,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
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
