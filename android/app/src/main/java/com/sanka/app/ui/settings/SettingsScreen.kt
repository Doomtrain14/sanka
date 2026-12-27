package com.sanka.app.ui.settings

import com.sanka.app.ui.navigation.LocalBottomBarClearance
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import com.sanka.app.BuildConfig
import com.sanka.app.R
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.SANKA_ACCENT_PRESETS
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.ui.theme.TextSizePreference
import com.sanka.app.ui.theme.ThemeMode
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import java.net.URI
import java.time.Instant

@Composable
fun SettingsScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    onRequestStartTracking: () -> Unit
) {
    var confirmWipeAll by remember { mutableStateOf(false) }
    var confirmClearOlder by remember { mutableStateOf(false) }
    var confirmRemoveAvatar by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmDeletePersonalBubble by remember { mutableStateOf<BubbleDto?>(null) }
    var confirmDeleteAccount by remember { mutableStateOf(false) }
    var deletePassword by remember { mutableStateOf("") }
    var showChangeUsername by remember { mutableStateOf(false) }
    var newUsername by remember { mutableStateOf("") }
    val user = state.currentUser
    val uriHandler = LocalUriHandler.current
    val defaultCloudUrl = BuildConfig.SANKA_CLOUD_URL.trimEnd('/')
    val activeServerUrl = state.serverUrl.trim().trimEnd('/')
    val isSelfHosted = activeServerUrl.isNotBlank() && !activeServerUrl.equals(defaultCloudUrl, ignoreCase = true)
    val serverHostLabel = remember(activeServerUrl) {
        if (activeServerUrl.isBlank()) ""
        else runCatching {
            val withScheme = if (activeServerUrl.startsWith("http://") || activeServerUrl.startsWith("https://")) activeServerUrl else "https://$activeServerUrl"
            URI(withScheme).host ?: activeServerUrl
        }.getOrDefault(activeServerUrl)
    }

    val pausedUntilIso = user?.sharingPausedUntil
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(pausedUntilIso) {
        now = Instant.now()
        val until = pausedUntilIso?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
        if (until != null) {
            while (Instant.now().isBefore(until)) {
                delay(1_000L)
                now = Instant.now()
            }
            now = Instant.now()
        }
    }
    val sharingEff = SharingStatusHelper.resolve(
        user = user,
        trackingEnabled = state.trackingEnabled,
        groups = state.groups,
        now = now
    )

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            vm.uploadAvatar(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().sankaScreenBackground(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = LocalBottomBarClearance.current),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (user != null) {
            item {
                val avatarFullUrl = AvatarImageCache.resolveFullUrl(state.serverUrl, user.avatarUrl)
                val sharingActive = !sharingEff.isGloballyPaused && state.trackingEnabled
                SankaRadarHeroBox(centerYFraction = 0.28f) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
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
                                    isMoving = sharingActive,
                                    size = 56.dp
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = Color.White,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                                    modifier = Modifier.align(Alignment.BottomEnd).size(24.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Rounded.PhotoCamera,
                                            contentDescription = "Change profile picture",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(user.displayName, style = MaterialTheme.typography.titleLarge, color = Color.White)
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = Color.White.copy(alpha = 0.22f)
                                    ) {
                                        Text(
                                            user.role.replaceFirstChar { it.uppercase() },
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    "@${user.username}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.90f)
                                )
                                Text(
                                    "Shown on your live map PhotoPin",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.78f)
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = Color.White.copy(alpha = 0.20f))
                        Spacer(Modifier.height(12.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                                enabled = !state.isLoading,
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = MaterialTheme.colorScheme.primary
                                )
                            ) {
                                if (state.isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                } else {
                                    Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (avatarFullUrl != null) "Change Photo" else "Add Profile Photo",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 2
                                    )
                                }
                            }
                            if (avatarFullUrl != null) {
                                OutlinedButton(
                                    onClick = { confirmRemoveAvatar = true },
                                    modifier = Modifier.weight(0.7f).heightIn(min = 44.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.30f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = Color.White.copy(alpha = 0.18f),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Remove", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        if (!user.usernameChanged) {
                            OutlinedButton(
                                onClick = {
                                    newUsername = user.username
                                    showChangeUsername = true
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.30f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = Color.White.copy(alpha = 0.18f),
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(Icons.Rounded.AlternateEmail, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Change Username (One-Time)", style = MaterialTheme.typography.labelLarge, maxLines = 2)
                            }
                        } else {
                            Text(
                                "Username already changed once (locked)",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.80f)
                            )
                        }
                    }
                }
            }
        }

        // Appearance Theme & Accent Presets
        item {
            SankaCard(accent = MaterialTheme.colorScheme.primary) {
                SankaSectionHeader(title = "Appearance", icon = Icons.Rounded.Palette)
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
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Liquid Glass", style = MaterialTheme.typography.labelLarge)
                            androidx.compose.animation.AnimatedContent(
                                targetState = state.liquidGlassEnabled,
                                label = "glassModeBadge"
                            ) { glassOn ->
                                Surface(
                                    shape = CircleShape,
                                    color = if (glassOn) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    else MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        if (glassOn) "Glass" else "Material 3",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (glassOn) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        androidx.compose.animation.AnimatedContent(
                            targetState = state.liquidGlassEnabled,
                            label = "glassModeSubtitle"
                        ) { glassOn ->
                            Text(
                                if (glassOn)
                                    "Translucent floating glass bar & frosted map controls"
                                else
                                    "Pure Android Material 3 navigation bar & tonal surfaces",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = state.liquidGlassEnabled,
                        onCheckedChange = vm::setLiquidGlassEnabled
                    )
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text("Text Size", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        TextSizePreference.entries.forEach { pref ->
                            val selected = state.textSizePreference == pref
                            Surface(
                                onClick = { vm.setTextSizePreference(pref) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        pref.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                val activeScalePct = (LocalDensity.current.fontScale * 100f).roundToInt()
                val textSizeHelp = when (state.textSizePreference) {
                    TextSizePreference.SYSTEM -> "Following phone text size ($activeScalePct%). Change in Android Settings or pick a size above to preview."
                    TextSizePreference.DEFAULT -> "Locked to Sanka's compact layout (100%, ignores phone text size)."
                    TextSizePreference.LARGE -> "Larger text throughout Sanka ($activeScalePct%)."
                    TextSizePreference.EXTRA_LARGE -> "Accessibility text size ($activeScalePct%) with wrapped layouts."
                }
                Text(
                    textSizeHelp,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Location Sharing (Global Visibility) & Live Timed Pause
        if (user != null) {
            item {
                val (summaryTitle, summaryDetail) = SharingStatusHelper.statusSummary(sharingEff)
                val bannerTint = when (sharingEff) {
                    is SharingEffectiveState.PausedIndefinitely, is SharingEffectiveState.PausedTemporarily -> SankaColors.GhostViolet
                    is SharingEffectiveState.GpsOff -> SankaColors.BatteryMedium
                    is SharingEffectiveState.NoGroupsEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
                    is SharingEffectiveState.SharingLive -> SankaColors.ActivityWalking
                }
                val bannerIcon = when (sharingEff) {
                    is SharingEffectiveState.PausedIndefinitely -> Icons.Rounded.VisibilityOff
                    is SharingEffectiveState.PausedTemporarily -> Icons.Rounded.Timer
                    is SharingEffectiveState.GpsOff -> Icons.Rounded.LocationOff
                    is SharingEffectiveState.NoGroupsEnabled -> Icons.Rounded.GroupOff
                    is SharingEffectiveState.SharingLive -> Icons.Rounded.MyLocation
                }
                SankaCard(accent = bannerTint) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = bannerTint.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, bannerTint.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = bannerTint.copy(alpha = 0.18f),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(bannerIcon, contentDescription = null, tint = bannerTint, modifier = Modifier.size(16.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(summaryTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(summaryDetail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Visible to groups", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Master switch — overrides every group toggle on the Groups tab.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = !sharingEff.isGloballyPaused,
                            onCheckedChange = { enabled -> vm.updateGlobalSharing(enabled, if (enabled) 0 else null) }
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(12.dp))

                    Text("Timed pause", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Temporarily hides your location in all groups, then resumes automatically when the timer ends.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (sharingEff is SharingEffectiveState.PausedTemporarily) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SankaColors.GhostViolet.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Timer, contentDescription = null, tint = SankaColors.GhostViolet, modifier = Modifier.size(16.dp))
                                Text(
                                    "${SharingStatusHelper.detailedCountdown(sharingEff.remainingSeconds)} left · resumes at ${SharingStatusHelper.shortTime(sharingEff.until)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SankaColors.GhostViolet
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SankaSecondaryButton("Pause 1h", { vm.updateGlobalSharing(true, 60) }, Modifier.weight(1f))
                        SankaSecondaryButton("Pause 4h", { vm.updateGlobalSharing(true, 240) }, Modifier.weight(1f))
                        if (sharingEff.isGloballyPaused) {
                            SankaPrimaryButton("Resume", { vm.updateGlobalSharing(true, 0) }, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // This Phone's GPS (Background Tracking & Permissions)
        item {
            var showOptions by rememberSaveable { mutableStateOf(false) }
            val gpsTint = if (state.trackingEnabled) MaterialTheme.colorScheme.primary else SankaColors.BatteryMedium
            SankaCard(accent = gpsTint) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SankaSectionHeader(
                        title = "This phone's GPS",
                        icon = Icons.Rounded.MyLocation,
                        tint = gpsTint,
                        subtitle = "Records & uploads location from this device. Doesn't change your group switches.",
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(
                        checked = state.trackingEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) onRequestStartTracking() else vm.setTrackingEnabled(false)
                        }
                    )
                }
                if (sharingEff.isGloballyPaused && state.trackingEnabled) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Global pause is active — your phone's GPS is ready, but nobody in any group can see your location until you resume.",
                        style = MaterialTheme.typography.labelSmall,
                        color = SankaColors.GhostViolet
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

        // History Retention & Self-Wipe
        item {
            SankaCard(accent = MaterialTheme.colorScheme.primary) {
                SankaSectionHeader(title = "Location History", icon = Icons.Rounded.History)
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SankaSecondaryButton(
                        text = "Clear >7d",
                        onClick = { confirmClearOlder = true },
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

        // Personal Place Alerts (Bubbles) — shared group alerts live inside each group
        item {
            val personal = state.bubbles.filter { it.scope == "personal" }
            SankaCard(accent = MaterialTheme.colorScheme.primary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SankaSectionHeader(
                        title = "Personal Place Alerts",
                        icon = Icons.Rounded.Radar,
                        subtitle = "Only visible to you. Shared alerts live inside each group.",
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { vm.startBubbleStudio(scope = "personal", groupId = null) }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                }
                if (personal.isEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Long-press anywhere on the map to create a place alert, or tap Add for a private alert only you see.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Spacer(Modifier.height(8.dp))
                    personal.forEachIndexed { idx, b ->
                        val bTint = SankaColors.parseHex(b.color)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = bTint.copy(alpha = 0.16f),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(bubbleIconVector(b.icon), contentDescription = null, tint = bTint, modifier = Modifier.size(18.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(b.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${b.radiusM.toInt()} m radius${if (b.muted) " • Muted" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { vm.toggleBubbleMute(b) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (b.muted) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                                    contentDescription = if (b.muted) "Unmute ${b.name}" else "Mute ${b.name}",
                                    tint = if (b.muted) MaterialTheme.colorScheme.onSurfaceVariant else bTint,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { vm.editBubble(b) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit ${b.name}", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { confirmDeletePersonalBubble = b }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete ${b.name}", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            }
                        }
                        if (idx < personal.lastIndex) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                        }
                    }
                }
            }
        }

        // App Tour
        item {
            SankaCard(accent = MaterialTheme.colorScheme.primary) {
                SankaSectionHeader(
                    title = "App Tour",
                    icon = Icons.Rounded.Explore,
                    subtitle = "Take a quick animated tour of Sanka's live map, journey replay, and place alerts."
                )
                Spacer(Modifier.height(10.dp))
                SankaSecondaryButton(
                    text = "Take Quick Tour",
                    icon = Icons.Rounded.Explore,
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = { vm.openSetupWizard(startAtTour = true) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Account actions (Admin Console for admin accounts; Delete Account hidden for admin accounts)
        item {
            val isAdmin = user?.role == "admin"
            val activeLinks = state.adminInvites.count { it.revokedAt == null && it.useCount < it.maxUses }
            SankaCard(accent = if (isAdmin) MaterialTheme.colorScheme.primary else null) {
                SankaSectionHeader(title = "Account", icon = Icons.Rounded.ManageAccounts)
                Spacer(Modifier.height(10.dp))
                if (isAdmin) {
                    SankaSecondaryButton(
                        text = if (activeLinks > 0) "Admin Console ($activeLinks active)" else "Admin Console",
                        icon = Icons.Rounded.AdminPanelSettings,
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = { vm.openAdminConsole(true) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                }
                SankaSecondaryButton(
                    text = "Sign Out",
                    icon = Icons.AutoMirrored.Rounded.Logout,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { confirmSignOut = true },
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isAdmin) {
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
        }

        // Centered card-free About footer with app icon, version, and Cloud vs Self-hosted status
        item {
            val pin = ImageBitmap.imageResource(R.drawable.sanka_logo)
            val modeTint = if (isSelfHosted) SankaColors.GhostViolet else SankaColors.ActivityWalking
            val baseLegalUrl = activeServerUrl.ifBlank { defaultCloudUrl }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(15.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.size(56.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val unit = size.minDimension / 108f
                        val c = Offset(54f, 54f)
                        withTransform({
                            scale(unit, unit, pivot = Offset.Zero)
                            scale(1.24f, 1.24f, pivot = c)
                        }) {
                            drawSankaMark(pin)
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Sanka", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Version ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = modeTint.copy(alpha = 0.10f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (isSelfHosted) Icons.Rounded.Dns else Icons.Rounded.Cloud,
                            contentDescription = null,
                            tint = modeTint,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (isSelfHosted) "Self-hosted · $serverHostLabel" else "Sanka Cloud",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = modeTint
                        )
                    }
                }
                if (baseLegalUrl.startsWith("http://") || baseLegalUrl.startsWith("https://")) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Privacy Policy",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { runCatching { uriHandler.openUri("$baseLegalUrl/privacy") } }
                        )
                        Text(
                            "Terms",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { runCatching { uriHandler.openUri("$baseLegalUrl/terms") } }
                        )
                        Text(
                            "Support",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { runCatching { uriHandler.openUri("$baseLegalUrl/support") } }
                        )
                    }
                }
            }
        }
    }

    confirmDeletePersonalBubble?.let { doomed ->
        AlertDialog(
            onDismissRequest = { confirmDeletePersonalBubble = null },
            title = { Text("Delete ${doomed.name}?") },
            text = { Text("Its arrival and departure alerts stop. This can't be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeletePersonalBubble = null
                        vm.deleteBubble(doomed.id)
                    }
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeletePersonalBubble = null }) { Text("Cancel") }
            }
        )
    }

    if (confirmRemoveAvatar) {
        AlertDialog(
            onDismissRequest = { confirmRemoveAvatar = false },
            title = { Text("Remove Profile Photo?") },
            text = { Text("Your map pin will switch back to your initials until you add a new photo.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemoveAvatar = false
                        vm.removeAvatar()
                    }
                ) { Text("Remove Photo", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveAvatar = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign Out?") },
            text = { Text("Live location sharing will pause on this device until you sign back in.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSignOut = false
                        vm.logout()
                    }
                ) { Text("Sign Out", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmClearOlder) {
        AlertDialog(
            onDismissRequest = { confirmClearOlder = false },
            title = { Text("Clear History Older Than 7 Days?") },
            text = { Text("This permanently deletes your recorded paths older than 7 days from the server.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearOlder = false
                        vm.clearHistory(hoursAgo = 7 * 24)
                    }
                ) { Text("Clear >7d", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearOlder = false }) { Text("Cancel") }
            }
        )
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
