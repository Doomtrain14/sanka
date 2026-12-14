package com.sanka.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sanka.app.BuildConfig
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.ThemeMode

@Composable
fun SettingsScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    onRequestStartTracking: () -> Unit
) {
    var confirmWipeAll by remember { mutableStateOf(false) }
    val user = state.currentUser

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings & Privacy", style = MaterialTheme.typography.headlineMedium)
        }

        if (user != null) {
            item {
                SankaCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MemberAvatar(user.displayName, user.avatarColor, size = 48.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(user.displayName, style = MaterialTheme.typography.titleLarge)
                            Text(
                                "@${user.username} • ${user.role.replaceFirstChar { it.uppercase() }}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Global Ghost Mode & Timed Pause
            item {
                SankaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Global Location Sharing", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (user.globalSharingEnabled) "Sharing in groups where enabled" else "Ghost Mode active — hidden everywhere",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = user.globalSharingEnabled,
                            onCheckedChange = { vm.updateGlobalSharing(it, null) }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Quick Pause (Ghost Timer)", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SankaSecondaryButton("1h", { vm.updateGlobalSharing(true, 60) }, Modifier.weight(1f))
                        SankaSecondaryButton("4h", { vm.updateGlobalSharing(true, 240) }, Modifier.weight(1f))
                        SankaSecondaryButton("Resume", { vm.updateGlobalSharing(true, 0) }, Modifier.weight(1f))
                    }
                }
            }
        }

        // Background Tracking Controls
        item {
            SankaCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Background Location Service", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Records walking/driving paths & device status",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.trackingEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) onRequestStartTracking() else vm.setTrackingEnabled(false)
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("High Precision GPS", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Sharper walking/driving curves (uses slightly more battery)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.highPrecision,
                        onCheckedChange = { vm.setHighPrecision(it) }
                    )
                }
            }
        }

        // Appearance Theme
        item {
            SankaCard {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark").forEach { (mode, label) ->
                        FilterChip(
                            selected = state.themeMode == mode,
                            onClick = { vm.setThemeMode(mode) },
                            label = { Text(label) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // History Retention & Self-Wipe
        item {
            SankaCard {
                Text("Location History (30-day server retention)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SankaSecondaryButton(
                        text = "Clear >7d",
                        onClick = { vm.clearHistory(hoursAgo = 7 * 24) },
                        modifier = Modifier.weight(1f)
                    )
                    SankaSecondaryButton(
                        text = "Wipe All",
                        tint = MaterialTheme.colorScheme.error,
                        onClick = { confirmWipeAll = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Server Info & Sign Out
        item {
            SankaCard {
                Text("Server & Build", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("Server: ${state.serverUrl}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("App Version: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                SankaSecondaryButton(
                    text = "Sign Out",
                    icon = Icons.Rounded.Logout,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { vm.logout() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (confirmWipeAll) {
        AlertDialog(
            onDismissRequest = { confirmWipeAll = false },
            title = { Text("Delete All Location History?") },
            text = { Text("This permanently deletes all of your recorded walking and driving paths from the server.") },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Delete All",
                    onClick = {
                        vm.clearHistory(null)
                        confirmWipeAll = false
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { confirmWipeAll = false })
            }
        )
    }
}
