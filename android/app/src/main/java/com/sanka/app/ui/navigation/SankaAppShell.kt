package com.sanka.app.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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

private data class NavDestination(
    val tab: SankaTab,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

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

    LaunchedEffect(state.errorMessage, state.bannerMessage) {
        val msg = state.errorMessage ?: state.bannerMessage
        if (!msg.isNullOrBlank()) {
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
            add(NavDestination(SankaTab.MAP, "Map", Icons.Rounded.Map, Icons.Outlined.Map))
            add(NavDestination(SankaTab.GROUPS, "Groups", Icons.Rounded.Groups, Icons.Outlined.Groups))
            add(NavDestination(SankaTab.BUBBLES, "Bubbles", Icons.Rounded.Radar, Icons.Outlined.Radar))
            if (state.currentUser?.role == "admin") {
                add(NavDestination(SankaTab.ADMIN, "Admin", Icons.Rounded.AdminPanelSettings, Icons.Outlined.AdminPanelSettings))
            }
            add(NavDestination(SankaTab.SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings))
        }
    }

    // Smooth directional slide + fade transition when switching tabs
    val contentBody: @Composable (Modifier) -> Unit = { mod ->
        AnimatedContent(
            targetState = state.activeTab,
            modifier = mod,
            transitionSpec = {
                val fromIdx = destinations.indexOfFirst { it.tab == initialState }.coerceAtLeast(0)
                val toIdx = destinations.indexOfFirst { it.tab == targetState }.coerceAtLeast(0)
                val dir = if (toIdx >= fromIdx) 1 else -1
                val specInt = tween<androidx.compose.ui.unit.IntOffset>(240, easing = FastOutSlowInEasing)
                val specFade = tween<Float>(200)
                (slideInHorizontally(specInt) { it / 7 * dir } + fadeIn(specFade)) togetherWith
                    (slideOutHorizontally(specInt) { -it / 7 * dir } + fadeOut(tween(150)))
            },
            label = "piksTabTransition"
        ) { tab ->
            when (tab) {
                SankaTab.MAP -> MapHubScreen(
                    state = state,
                    vm = vm,
                    isTablet = isTablet,
                    darkTheme = darkTheme,
                    onRequestStartTracking = onRequestStartTracking
                )
                SankaTab.GROUPS -> GroupsScreen(state = state, vm = vm)
                SankaTab.BUBBLES -> BubblesScreen(state = state, vm = vm, isTablet = isTablet, darkTheme = darkTheme)
                SankaTab.ADMIN -> AdminScreen(state = state, vm = vm)
                SankaTab.SETTINGS -> SettingsScreen(state = state, vm = vm, onRequestStartTracking = onRequestStartTracking)
            }
        }
    }

    val primary = MaterialTheme.colorScheme.primary
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant

    if (isTablet) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                NavigationRail(containerColor = chromeBg) {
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
                contentBody(Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else {
        // Exact Piks-style Bottom Tab Bar (1dp top hairline, flat chrome, 14% accent pill indicator)
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
                    NavigationBar(
                        containerColor = chromeBg,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        tonalElevation = 0.dp
                    ) {
                        destinations.forEach { dest ->
                            val active = state.activeTab == dest.tab
                            NavigationBarItem(
                                selected = active,
                                onClick = { vm.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (active) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = {
                                    Text(
                                        text = dest.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = primary,
                                    selectedTextColor = primary,
                                    indicatorColor = primary.copy(alpha = 0.14f),
                                    unselectedIconColor = subtle,
                                    unselectedTextColor = subtle
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            contentBody(Modifier.fillMaxSize().padding(innerPadding))
        }
    }
}
