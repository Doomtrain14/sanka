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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.admin.AdminScreen
import com.sanka.app.ui.bubbles.BubblesScreen
import com.sanka.app.ui.groups.GroupsScreen
import com.sanka.app.ui.maphub.MapHubScreen
import com.sanka.app.ui.onboarding.OnboardingScreen
import com.sanka.app.ui.settings.SettingsScreen
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.ui.theme.ThemeMode

@Composable
fun SankaAppShell(
    state: SankaUiState,
    vm: SankaViewModel,
    widthSizeClass: WindowWidthSizeClass,
    onRequestStartTracking: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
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
            onRegisterInvite = { tok, u, d, p -> vm.registerWithInvite(tok, u, d, p) }
        )
        return
    }

    val isTablet = widthSizeClass != WindowWidthSizeClass.Compact
    val destinations = remember(state.currentUser?.role) {
        buildList {
            add(FloatingNavItem(SankaTab.MAP, "Map", Icons.Rounded.Map, Icons.Outlined.Map))
            add(FloatingNavItem(SankaTab.GROUPS, "Groups", Icons.Rounded.Groups, Icons.Outlined.Groups))
            add(FloatingNavItem(SankaTab.BUBBLES, "Bubbles", Icons.Rounded.Radar, Icons.Outlined.Radar))
            if (state.currentUser?.role == "admin") {
                add(FloatingNavItem(SankaTab.ADMIN, "Admin", Icons.Rounded.AdminPanelSettings, Icons.Outlined.AdminPanelSettings))
            }
            add(FloatingNavItem(SankaTab.SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings))
        }
    }
    val navState = remember { FloatingNavState() }
    val navScroll = rememberFloatingNavScrollConnection(navState)
    LaunchedEffect(state.activeTab) { navState.minimized = false }

    // Smooth directional slide + fade transition when switching tabs.
    // The map draws edge-to-edge under the status bar; other tabs sit below it.
    val contentBody: @Composable (Modifier) -> Unit = { mod ->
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
                SankaTab.GROUPS -> Box(Modifier.fillMaxSize().statusBarsPadding()) { GroupsScreen(state = state, vm = vm) }
                SankaTab.BUBBLES -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
                    BubblesScreen(state = state, vm = vm, isTablet = isTablet, darkTheme = darkTheme)
                }
                SankaTab.ADMIN -> Box(Modifier.fillMaxSize().statusBarsPadding()) { AdminScreen(state = state, vm = vm) }
                SankaTab.SETTINGS -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
                    SettingsScreen(state = state, vm = vm, onRequestStartTracking = onRequestStartTracking)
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
                    NavigationRailItem(
                        selected = active,
                        onClick = { vm.selectTab(dest.tab) },
                        icon = { Icon(if (active) dest.selectedIcon else dest.unselectedIcon, contentDescription = dest.label) },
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
                snackbar(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp))
            }
        }
    } else {
        // Floating glass tab bar that minimizes on scroll down and restores on scroll up (Reddit-style)
        val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val barHidden = state.bubbleDraft.active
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
                contentBody(Modifier.fillMaxSize())
            }
            AnimatedVisibility(
                visible = !barHidden,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                SankaFloatingNavBar(
                    items = destinations,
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
            snackbar(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp))
        }
    }
}
