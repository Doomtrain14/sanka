package com.sanka.app.ui.navigation

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.admin.AdminScreen
import com.sanka.app.ui.bubbles.BubblesScreen
import com.sanka.app.ui.groups.GroupsScreen
import com.sanka.app.ui.maphub.MapHubScreen
import com.sanka.app.ui.onboarding.OnboardingScreen
import com.sanka.app.ui.settings.SettingsScreen
import com.sanka.app.ui.theme.ThemeMode

private data class NavDestination(val tab: SankaTab, val label: String, val icon: ImageVector)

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
            add(NavDestination(SankaTab.MAP, "Map", Icons.Rounded.Map))
            add(NavDestination(SankaTab.GROUPS, "Groups", Icons.Rounded.Groups))
            add(NavDestination(SankaTab.BUBBLES, "Bubbles", Icons.Rounded.Radar))
            if (state.currentUser?.role == "admin") {
                add(NavDestination(SankaTab.ADMIN, "Admin", Icons.Rounded.AdminPanelSettings))
            }
            add(NavDestination(SankaTab.SETTINGS, "Settings", Icons.Rounded.Settings))
        }
    }

    val contentBody: @Composable (Modifier) -> Unit = { mod ->
        Crossfade(targetState = state.activeTab, modifier = mod, label = "tabCrossfade") { tab ->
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

    if (isTablet) {
        // Tablet Adaptive NavigationRail on left + full workspace
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    Spacer(Modifier.weight(1f))
                    destinations.forEach { dest ->
                        NavigationRailItem(
                            selected = state.activeTab == dest.tab,
                            onClick = { vm.selectTab(dest.tab) },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
                contentBody(Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else {
        // Phone Adaptive Bottom NavigationBar
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    destinations.forEach { dest ->
                        NavigationBarItem(
                            selected = state.activeTab == dest.tab,
                            onClick = { vm.selectTab(dest.tab) },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            contentBody(Modifier.fillMaxSize().padding(innerPadding))
        }
    }
}
