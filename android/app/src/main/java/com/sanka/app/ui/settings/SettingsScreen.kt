package com.sanka.app.ui.settings

import com.sanka.app.ui.navigation.LocalBottomBarClearance
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import com.sanka.app.BuildConfig
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.SANKA_ACCENT_PRESETS
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.ui.theme.ThemeMode

@Composable
fun SettingsScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    onRequestStartTracking: () -> Unit
) {
    var confirmWipeAll by remember { mutableStateOf(false) }
    var confirmDeleteAccount by remember { mutableStateOf(false) }
    var deletePassword by remember { mutableStateOf("") }
    var showChangeUsername by remember { mutableStateOf(false) }
    var newUsername by remember { mutableStateOf("") }
    val user = state.currentUser

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            vm.uploadAvatar(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = LocalBottomBarClearance.current),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings & Privacy", style = MaterialTheme.typography.headlineMedium)
        }

        if (user != null) {
            item {
                val avatarFullUrl = AvatarImageCache.resolveFullUrl(state.serverUrl, user.avatarUrl)
                SankaCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(bounded = false, radius = 32.dp)
                            ) {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        ) {
                            MemberAvatar(
                                displayName = user.displayName,
                                colorHex = user.avatarColor,
                                avatarFullUrl = avatarFullUrl,
                                size = 56.dp
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.BottomEnd).size(22.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.PhotoCamera,
                                        contentDescription = "Change profile picture",
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(user.displayName, style = MaterialTheme.typography.titleLarge)
                            Text(
                                "@${user.username} • ${user.role.replaceFirstChar { it.uppercase() }}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "Shown on your live map PhotoPin",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SankaPrimaryButton(
                            text = if (avatarFullUrl != null) "Change Photo" else "Add Profile Photo",
                            icon = Icons.Rounded.PhotoCamera,
                            loading = state.isLoading,
                            onClick = {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (avatarFullUrl != null) {
                            SankaSecondaryButton(
                                text = "Remove",
                                icon = Icons.Rounded.DeleteOutline,
                                tint = MaterialTheme.colorScheme.error,
                                onClick = { vm.removeAvatar() },
                                modifier = Modifier.weight(0.7f)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (!user.usernameChanged) {
                        SankaSecondaryButton(
                            text = "Change Username (One-Time)",
                            icon = Icons.Rounded.AlternateEmail,
                            onClick = {
                                newUsername = user.username
                                showChangeUsername = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            "Username already changed once (locked)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Location Sharing & Timed Pause
            item {
                SankaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Share Location", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (user.globalSharingEnabled) "Sharing in groups where enabled" else "Sharing paused — hidden in all groups",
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
                    Text("Pause sharing temporarily", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SankaSecondaryButton("Pause 1h", { vm.updateGlobalSharing(true, 60) }, Modifier.weight(1f))
                        SankaSecondaryButton("Pause 4h", { vm.updateGlobalSharing(true, 240) }, Modifier.weight(1f))
                        SankaSecondaryButton("Resume", { vm.updateGlobalSharing(true, 0) }, Modifier.weight(1f))
                    }
                }
            }
        }

        // Background Tracking Controls
        item {
            var showOptions by rememberSaveable { mutableStateOf(false) }
            SankaCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Background tracking", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Records location, motion and device status.",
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
                TextButton(onClick = { showOptions = !showOptions }, modifier = Modifier.fillMaxWidth()) {
                    Text("Tracking options")
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${if (state.highPrecision) "High precision" else "Standard"} · Requests ${if (state.allowLocationRequests) "on" else "off"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        if (showOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showOptions) "Collapse" else "Expand"
                    )
                }
                if (showOptions) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("High precision GPS", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (state.highPrecision) "Updates every 2–4 seconds while moving. Uses more battery."
                                else "Updates every 10 seconds driving or 20 seconds walking.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = state.highPrecision, onCheckedChange = vm::setHighPrecision)
                    }
                    Spacer(Modifier.height(10.dp))
                    val canAnswer = vm.canAnswerLocationRequests()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Allow one-time location requests", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "People you share with can refresh your location, activity and battery. Not saved to journeys.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!canAnswer) {
                                Text(
                                    "Requests need HTTPS, background tracking, and Allow all the time precise location.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = state.allowLocationRequests,
                            enabled = canAnswer || state.allowLocationRequests,
                            onCheckedChange = vm::setAllowLocationRequests
                        )
                    }
                }
                if (state.trackingEnabled) TrackingHealthSection(showDetails = showOptions)
            }
        }

        // Appearance Theme & 8 Piks Accent Presets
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
                Spacer(Modifier.height(12.dp))
                Text("Accent Color", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SANKA_ACCENT_PRESETS.forEach { preset ->
                        val selected = state.accentColorHex.equals(preset.hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(SankaColors.parseHex(preset.hex))
                                .border(if (selected) 2.5.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .clickable { vm.setAccentColor(preset.hex) },
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(Icons.Rounded.Check, contentDescription = preset.name, tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }
        }

        // Theme Picker & Quick Tour
        item {
            SankaCard {
                Text("Theme & App Tour", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Customize light or dark appearance or take a quick tour of Sanka's features.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SankaSecondaryButton(
                        text = "Theme Picker",
                        icon = Icons.Rounded.Palette,
                        onClick = { vm.openSetupWizard(startAtTour = false) },
                        modifier = Modifier.weight(1f)
                    )
                    SankaSecondaryButton(
                        text = "Quick Tour",
                        icon = Icons.Rounded.Explore,
                        onClick = { vm.openSetupWizard(startAtTour = true) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // History Retention & Self-Wipe
        item {
            SankaCard {
                Text("Location History", style = MaterialTheme.typography.titleMedium)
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

        // Account actions
        item {
            SankaCard {
                Text("Account", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                SankaSecondaryButton(
                    text = "Sign Out",
                    icon = Icons.AutoMirrored.Rounded.Logout,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { vm.logout() },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                SankaSecondaryButton(
                    text = "Delete Account",
                    icon = Icons.Rounded.DeleteForever,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        deletePassword = ""
                        confirmDeleteAccount = true
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // About & Advanced (version, server URL, and Admin Console tucked away from privacy controls)
        item {
            var showAboutAdvanced by rememberSaveable { mutableStateOf(false) }
            SankaCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAboutAdvanced = !showAboutAdvanced }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("About & Advanced", style = MaterialTheme.typography.titleMedium)
                    Icon(
                        if (showAboutAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showAboutAdvanced) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (showAboutAdvanced) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(10.dp))
                    Text("App Version: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text("Server: ${state.serverUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (user?.role == "admin") {
                        val activeLinks = state.adminInvites.count { it.revokedAt == null && it.useCount < it.maxUses }
                        Spacer(Modifier.height(12.dp))
                        SankaSecondaryButton(
                            text = if (activeLinks > 0) "Admin Console ($activeLinks active)" else "Admin Console",
                            icon = Icons.Rounded.AdminPanelSettings,
                            tint = MaterialTheme.colorScheme.primary,
                            onClick = { vm.openAdminConsole(true) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    if (showChangeUsername) {
        AlertDialog(
            onDismissRequest = { showChangeUsername = false },
            title = { Text("Change Username (One-Time)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("You can only change your @username once. Use 3–32 letters, numbers, _, ., or -.")
                    OutlinedTextField(
                        value = newUsername,
                        onValueChange = { newUsername = it },
                        label = { Text("New Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Change Username",
                    onClick = {
                        val candidate = newUsername
                        showChangeUsername = false
                        vm.changeUsernameOnce(candidate)
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { showChangeUsername = false })
            }
        )
    }

    if (confirmDeleteAccount) {
        val hasPassword = state.currentUser?.hasPassword ?: true
        AlertDialog(
            onDismissRequest = { confirmDeleteAccount = false },
            title = { Text("Permanently Delete Account?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (hasPassword) {
                            "Enter your password to permanently erase your account, profile photo, location history, place alerts (Bubbles), and chats."
                        } else {
                            "Type DELETE to permanently erase your account, profile photo, location history, place alerts (Bubbles), and chats."
                        }
                    )
                    OutlinedTextField(
                        value = deletePassword,
                        onValueChange = { deletePassword = it },
                        label = { Text(if (hasPassword) "Confirm Password" else "Type DELETE") },
                        visualTransformation = if (hasPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Delete Forever",
                    onClick = {
                        val input = deletePassword
                        deletePassword = ""
                        confirmDeleteAccount = false
                        if (hasPassword) {
                            vm.deleteAccount(password = input)
                        } else {
                            vm.deleteAccount(password = "", confirm = input)
                        }
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { confirmDeleteAccount = false })
            }
        )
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
