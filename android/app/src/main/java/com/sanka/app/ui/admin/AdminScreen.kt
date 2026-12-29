package com.sanka.app.ui.admin

import com.sanka.app.ui.navigation.LocalBottomBarClearance
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.AdminInviteDto
import com.sanka.app.data.model.AdminUserDto
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*

private enum class AdminSection(val label: String) {
    OVERVIEW("Overview"),
    USERS("Users"),
    INVITES("Invites"),
    CONFIG("Config")
}

@Composable
fun AdminScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var section by remember { mutableStateOf(AdminSection.OVERVIEW) }
    var label by remember { mutableStateOf("") }
    var ttlHours by remember { mutableIntStateOf(72) }
    var userSearch by remember { mutableStateOf("") }
    var showClearMenu by remember { mutableStateOf(false) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var confirmClearLogs by remember { mutableStateOf(false) }
    var confirmDeleteActive by remember { mutableStateOf<AdminInviteDto?>(null) }

    var showCreateUser by remember { mutableStateOf(false) }
    var newUsername by remember { mutableStateOf("") }
    var newDisplayName by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var newRole by remember { mutableStateOf("member") }

    var planTarget by remember { mutableStateOf<AdminUserDto?>(null) }
    var editNameTarget by remember { mutableStateOf<AdminUserDto?>(null) }
    var editNameInput by remember { mutableStateOf("") }
    var resetPwTarget by remember { mutableStateOf<AdminUserDto?>(null) }
    var resetPwInput by remember { mutableStateOf("") }
    var deleteUserTarget by remember { mutableStateOf<AdminUserDto?>(null) }
    var suspendUserTarget by remember { mutableStateOf<AdminUserDto?>(null) }
    var roleChangeTarget by remember { mutableStateOf<AdminUserDto?>(null) }
    var revokePlanTarget by remember { mutableStateOf<AdminUserDto?>(null) }
    var revokeInviteTarget by remember { mutableStateOf<AdminInviteDto?>(null) }

    val inactiveCount = state.adminInvites.count { it.isInactive() }
    val filteredUsers = remember(state.adminUsers, userSearch) {
        val q = userSearch.trim().lowercase()
        if (q.isEmpty()) state.adminUsers
        else state.adminUsers.filter { it.username.lowercase().contains(q) || it.displayName.lowercase().contains(q) }
    }

    LaunchedEffect(Unit) { vm.loadAdminData() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = if (onBack != null) 8.dp else 16.dp, bottom = LocalBottomBarClearance.current),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (onBack != null) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to settings")
                    }
                    Text("Admin Console", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.loadAdminData() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh admin data")
                    }
                }
            }
        }
        item {
            SankaRadarHeroCard(
                title = "Admin Console",
                subtitle = "Zero-trust server health, accounts, plans & audit logs — zero GPS visibility",
                icon = Icons.Rounded.AdminPanelSettings,
                badgeText = state.adminOverview?.version?.takeIf { it.isNotBlank() }?.let { "v$it" } ?: "${state.adminUsers.size} users"
            )
        }

        // Section Selector Chips
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AdminSection.entries.forEach { sec ->
                    FilterChip(
                        selected = section == sec,
                        onClick = { section = sec },
                        label = {
                            Text(sec.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        when (section) {
            AdminSection.OVERVIEW -> {
                val fl = state.adminFakeLocation
                val fakeActive = state.isFakeLocationActive
                item {
                    SankaCard(accent = if (fakeActive) MaterialTheme.colorScheme.primary else null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                SankaSectionHeader(
                                    title = "My Fake Location",
                                    icon = Icons.Rounded.LocationOn,
                                    tint = if (fakeActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    subtitle = if (fakeActive && fl != null) {
                                        String.format(
                                            java.util.Locale.US,
                                            "%.5f, %.5f • %s",
                                            fl.latitude,
                                            fl.longitude,
                                            fl.activityType.replaceFirstChar { it.uppercase() }
                                        )
                                    } else {
                                        "Off — sharing your real GPS when enabled"
                                    }
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = (if (fakeActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = 0.14f)
                            ) {
                                Text(
                                    if (fakeActive) "Active" else "Off",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (fakeActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (fakeActive && !fl?.label.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(fl!!.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SankaPrimaryButton(
                                text = if (fakeActive) "Move on Map" else "Pick on Map",
                                icon = Icons.Rounded.Map,
                                onClick = { vm.startFakeLocationPicker() },
                                modifier = Modifier.weight(1f)
                            )
                            if (fakeActive) {
                                SankaSecondaryButton(
                                    text = "Turn Off",
                                    icon = Icons.Rounded.LocationOff,
                                    tint = MaterialTheme.colorScheme.error,
                                    onClick = { vm.disableFakeLocation() },
                                    modifier = Modifier.weight(1f)
                                )
                            } else if (fl?.hasSavedCoordinates == true) {
                                SankaSecondaryButton(
                                    text = "Last Spot",
                                    icon = Icons.Rounded.Replay,
                                    tint = MaterialTheme.colorScheme.primary,
                                    onClick = { vm.reEnableLastFakeLocation() },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                item {
                    val fj = state.adminFakeJourney
                    val fjActive = state.isFakeJourneyActive
                    LaunchedEffect(fjActive) {
                        if (!fjActive) return@LaunchedEffect
                        while (true) {
                            kotlinx.coroutines.delay(10_000L)
                            vm.refreshFakeJourneyStatus()
                        }
                    }
                    val routeTitle = if (fj != null && fj.status != "none") {
                        "${fj.fromLabel.ifBlank { "Start" }} → ${fj.toLabel.ifBlank { "Destination" }}"
                    } else {
                        "Simulate a natural road-following trip"
                    }
                    SankaCard(accent = if (fjActive) MaterialTheme.colorScheme.primary else null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                SankaSectionHeader(
                                    title = "My Fake Journey",
                                    icon = Icons.Rounded.Route,
                                    tint = if (fjActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    subtitle = when {
                                        fjActive -> "$routeTitle • ${fj?.avgSpeedKmh?.toInt() ?: 40} km/h"
                                        fj?.status == "completed" -> "Arrived: $routeTitle"
                                        else -> "Simulate a natural road-following trip"
                                    }
                                )
                            }
                            val badgeColor = if (fjActive || fj?.status == "completed") {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = badgeColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    when {
                                        fjActive -> "${((fj?.progress ?: 0.0) * 100).toInt()}%"
                                        fj?.status == "completed" -> "Arrived"
                                        else -> "Off"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeColor,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (fjActive && fj != null) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { fj.progress.toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(5.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "${formatFakeJourneyDistance(fj.distanceM)} • ${formatFakeJourneyDuration(fj.remainingSec)} left",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                fj.currentSpeedMps?.let { curSpd ->
                                    Text(
                                        String.format(java.util.Locale.US, "%.0f km/h now", curSpd * 3.6),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SankaPrimaryButton(
                                text = if (fjActive) "New Route" else "Plan Journey",
                                icon = Icons.Rounded.Map,
                                onClick = { vm.startFakeJourneyPicker() },
                                modifier = Modifier.weight(1f)
                            )
                            if (fjActive) {
                                SankaSecondaryButton(
                                    text = "Stop & Stay",
                                    icon = Icons.Rounded.PauseCircle,
                                    tint = MaterialTheme.colorScheme.primary,
                                    onClick = { vm.stopFakeJourney(resumeRealGps = false) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (fjActive) {
                            Spacer(Modifier.height(8.dp))
                            SankaSecondaryButton(
                                text = "Stop & Resume Real GPS",
                                icon = Icons.Rounded.LocationOff,
                                tint = MaterialTheme.colorScheme.error,
                                onClick = { vm.stopFakeJourney(resumeRealGps = true) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
                val ov = state.adminOverview
                val stats = ov?.stats
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AdminStatTile(
                                title = "Users",
                                value = "${stats?.totalUsers ?: state.adminUsers.size}",
                                subtitle = "+${stats?.newUsers7d ?: 0} last 7d",
                                icon = Icons.Rounded.People,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            AdminStatTile(
                                title = "Online Now",
                                value = "${ov?.onlineWsUsers ?: 0}",
                                subtitle = "Live WebSockets",
                                icon = Icons.Rounded.Sensors,
                                tint = SankaColors.ActivityWalking,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AdminStatTile(
                                title = "Pro & Circle",
                                value = "${stats?.totalActiveSubs ?: 0}",
                                subtitle = "${stats?.proIndividualSubs ?: 0} Pro • ${stats?.proCircleSubs ?: 0} Circle",
                                icon = Icons.Rounded.Star,
                                tint = Color(0xFF4F46E5),
                                modifier = Modifier.weight(1f)
                            )
                            AdminStatTile(
                                title = "Groups & Places",
                                value = "${stats?.totalGroups ?: 0} / ${stats?.totalBubbles ?: 0}",
                                subtitle = "${stats?.activeInvites ?: 0} active invites",
                                icon = Icons.Rounded.Hub,
                                tint = Color(0xFF8B5CF6),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                if (ov != null) {
                    item {
                        SankaCard {
                            Text("Live Services & Gateways", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ServiceStatusRow("APNs iOS Push", ov.apnsEnabled, "Active", "Not Configured")
                                ServiceStatusRow("FCM Android Push", ov.fcmEnabled, "Active", "WS Only")
                                ServiceStatusRow("Redis Pub/Sub", ov.redisConnected, "Connected", "Local")
                                ServiceStatusRow("Sign in with Apple", ov.oauthProviders.contains("apple"), "Enabled", "Disabled")
                                ServiceStatusRow("Sign in with Google", ov.oauthProviders.contains("google"), "Enabled", "Disabled")
                                ServiceStatusRow("Cloud Billing", ov.billingEnabled, "Enabled", "Unlimited")
                            }
                        }
                    }
                }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SankaPrimaryButton(
                            text = "Create User",
                            icon = Icons.Rounded.PersonAdd,
                            onClick = { showCreateUser = true },
                            modifier = Modifier.weight(1f)
                        )
                        SankaSecondaryButton(
                            text = "New Invite",
                            icon = Icons.Rounded.AddLink,
                            onClick = { section = AdminSection.INVITES },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            AdminSection.USERS -> {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = userSearch,
                            onValueChange = { userSearch = it },
                            placeholder = { Text("Search users...") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        FilledIconButton(
                            onClick = { showCreateUser = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.PersonAdd, contentDescription = "Create User")
                        }
                    }
                }
                items(filteredUsers, key = { it.id }) { u ->
                    val isSelf = u.id == state.currentUser?.id
                    var menuOpen by remember { mutableStateOf(false) }
                    SankaCard(padding = 13.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            MemberAvatar(
                                displayName = u.displayName,
                                colorHex = u.avatarColor,
                                avatarFullUrl = AvatarImageCache.resolveFullUrl(state.serverUrl, u.avatarUrl),
                                size = 40.dp
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(u.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (u.role == "admin") AdminChip("Admin", MaterialTheme.colorScheme.primary)
                                    if (!u.isActive) AdminChip("Suspended", MaterialTheme.colorScheme.error)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("@${u.username}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (u.subscriptionTier == "pro_circle") AdminChip("Circle", Color(0xFF8B5CF6))
                                    else if (u.subscriptionTier == "pro_individual") AdminChip("Pro", Color(0xFF4F46E5))
                                }
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "User actions")
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Change Display Name") },
                                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                        onClick = { menuOpen = false; editNameInput = u.displayName; editNameTarget = u }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Manage Plan") },
                                        leadingIcon = { Icon(Icons.Rounded.Star, contentDescription = null) },
                                        onClick = { menuOpen = false; planTarget = u }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Reset Password") },
                                        leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null) },
                                        onClick = { menuOpen = false; resetPwInput = ""; resetPwTarget = u }
                                    )
                                    if (!isSelf) {
                                        DropdownMenuItem(
                                            text = { Text(if (u.role == "admin") "Remove Admin" else "Promote to Admin") },
                                            leadingIcon = { Icon(Icons.Rounded.AdminPanelSettings, contentDescription = null) },
                                            onClick = { menuOpen = false; roleChangeTarget = u }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (u.isActive) "Suspend Account" else "Reactivate Account") },
                                            leadingIcon = { Icon(if (u.isActive) Icons.Rounded.Block else Icons.Rounded.CheckCircle, contentDescription = null) },
                                            onClick = {
                                                menuOpen = false
                                                if (u.isActive) suspendUserTarget = u else vm.setUserActive(u.id, true)
                                            }
                                        )
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text("Delete Account", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = { menuOpen = false; deleteUserTarget = u }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            AdminSection.INVITES -> {
                item {
                    SankaCard {
                        Text("Generate User Creation Link", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = label,
                            onValueChange = { label = it },
                            label = { Text("Note / Recipient Label (optional)") },
                            placeholder = { Text("e.g. Marco's iPhone") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(24 to "24h", 72 to "3 days", 168 to "7 days").forEach { (hrs, text) ->
                                FilterChip(
                                    selected = ttlHours == hrs,
                                    onClick = { ttlHours = hrs },
                                    label = { Text(text) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        SankaPrimaryButton(
                            text = "Create User Creation Link",
                            icon = Icons.Rounded.AddLink,
                            onClick = {
                                vm.createAdminInvite(label, ttlHours, maxUses = 1)
                                label = ""
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        val latest = state.latestCreatedInvite
                        if (latest != null) {
                            val base = state.serverUrl.trim().trimEnd('/')
                            val resolvedInviteUrl = when {
                                latest.token.isNotBlank() && base.isNotBlank() -> "$base/invite/${latest.token}"
                                latest.inviteUrl.isNotBlank() && base.isNotBlank() -> {
                                    val tok = extractInviteToken(latest.inviteUrl)
                                    if (tok.isNotBlank()) "$base/invite/$tok" else latest.inviteUrl
                                }
                                else -> latest.inviteUrl
                            }
                            Spacer(Modifier.height(16.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(14.dp))
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                QrCodeImage(content = resolvedInviteUrl, size = 172.dp)
                                Text(latest.shortCode, style = MaterialTheme.typography.titleMedium)
                                Text(resolvedInviteUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SankaSecondaryButton(
                                        text = "Copy Link",
                                        icon = Icons.Rounded.ContentCopy,
                                        onClick = { clipboard.setText(AnnotatedString(resolvedInviteUrl)) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    SankaPrimaryButton(
                                        text = "Share Link",
                                        icon = Icons.Rounded.Share,
                                        onClick = {
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, "Create your Sanka account here:\n$resolvedInviteUrl\n\nOr enter code: ${latest.shortCode}")
                                            }
                                            context.startActivity(Intent.createChooser(share, "Send Sanka Invite Link"))
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Invite Links (${state.adminInvites.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (state.adminInvites.isNotEmpty()) {
                            Box {
                                TextButton(onClick = { showClearMenu = true }) {
                                    Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Clear")
                                }
                                DropdownMenu(expanded = showClearMenu, onDismissRequest = { showClearMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Clear used & expired ($inactiveCount)") },
                                        leadingIcon = { Icon(Icons.Rounded.AutoDelete, contentDescription = null) },
                                        enabled = inactiveCount > 0,
                                        onClick = { showClearMenu = false; vm.clearAdminInvites(onlyInactive = true) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete all links", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { showClearMenu = false; confirmDeleteAll = true }
                                    )
                                }
                            }
                        }
                    }
                }
                items(state.adminInvites, key = { it.id }) { inv ->
                    val status = inv.statusLabel()
                    val statusColor = when (status) {
                        "Active" -> SankaColors.ActivityWalking
                        "Redeemed" -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    SankaCard(padding = 12.dp, modifier = Modifier.animateItem()) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    if (inv.label.isNotBlank()) "${inv.shortCode} • ${inv.label}" else inv.shortCode,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AdminChip(status, statusColor)
                                    Text("Used ${inv.useCount}/${inv.maxUses}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (status == "Active") {
                                IconButton(onClick = { revokeInviteTarget = inv }) {
                                    Icon(Icons.Rounded.Block, contentDescription = "Revoke invite", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            IconButton(onClick = {
                                if (status == "Active") confirmDeleteActive = inv else vm.deleteAdminInvite(inv.id)
                            }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete invite", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            AdminSection.CONFIG -> {
                val ov = state.adminOverview
                if (ov != null) {
                    item {
                        SankaCard {
                            Text("Server Controls", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Allow Username Sign-Up on Cloud", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text("Off by default so Cloud users sign in with Google/Apple", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = ov.allowPasswordSignup, onCheckedChange = { vm.adminUpdateSettings(allowPasswordSignup = it) })
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Allow One-Time Username Change", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text("Lets users rename @username once in Settings", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = ov.allowUsernameChange, onCheckedChange = { vm.adminUpdateSettings(allowUsernameChange = it) })
                            }
                            Spacer(Modifier.height(10.dp))
                            Text("Auto-Clear Activity Logs", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(7 to "7d", 30 to "30d", 90 to "90d", 0 to "Never").forEach { (days, lbl) ->
                                    FilterChip(
                                        selected = ov.auditLogRetentionDays == days,
                                        onClick = { vm.adminUpdateSettings(auditLogRetentionDays = days) },
                                        label = { Text(lbl) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Activity Logs (${state.adminLogs.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (state.adminLogs.isNotEmpty()) {
                            TextButton(onClick = { confirmClearLogs = true }) {
                                Text("Clear All", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                items(state.adminLogs, key = { it.id }) { log ->
                    SankaCard(padding = 12.dp) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AdminChip(log.action, MaterialTheme.colorScheme.primary)
                                Text("@${log.actorUsername}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                if (log.targetLabel.isNotBlank()) {
                                    Text("→ ${log.targetLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (log.details.isNotBlank()) {
                                Text(log.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateUser) {
        AlertDialog(
            onDismissRequest = { showCreateUser = false },
            title = { Text("Create New User") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = newUsername, onValueChange = { newUsername = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = newDisplayName, onValueChange = { newDisplayName = it }, label = { Text("Display Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = newPassword, onValueChange = { newPassword = it }, label = { Text("Password (min 8 chars)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = newRole == "member", onClick = { newRole = "member" }, label = { Text("Member") })
                        FilterChip(selected = newRole == "admin", onClick = { newRole = "admin" }, label = { Text("Admin") })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newUsername.length >= 3 && newDisplayName.isNotBlank() && newPassword.length >= 8,
                    onClick = {
                        vm.adminCreateUser(newUsername, newDisplayName, newPassword, newRole)
                        newUsername = ""; newDisplayName = ""; newPassword = ""; newRole = "member"
                        showCreateUser = false
                    }
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateUser = false }) { Text("Cancel") } }
        )
    }

    editNameTarget?.let { u ->
        AlertDialog(
            onDismissRequest = { editNameTarget = null },
            title = { Text("Change Display Name (@${u.username})") },
            text = {
                OutlinedTextField(
                    value = editNameInput,
                    onValueChange = { editNameInput = it },
                    label = { Text("Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = editNameInput.trim().isNotEmpty(),
                    onClick = {
                        vm.adminSetDisplayName(u.id, editNameInput)
                        editNameTarget = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editNameTarget = null }) { Text("Cancel") } }
        )
    }

    planTarget?.let { u ->
        AlertDialog(
            onDismissRequest = { planTarget = null },
            title = { Text("Manage Plan (@${u.username})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SankaSecondaryButton(text = "Grant Pro (30 days)", onClick = { vm.adminSetSubscription(u.id, "pro_individual", 30); planTarget = null }, modifier = Modifier.fillMaxWidth())
                    SankaSecondaryButton(text = "Grant Pro (1 year)", onClick = { vm.adminSetSubscription(u.id, "pro_individual", 365); planTarget = null }, modifier = Modifier.fillMaxWidth())
                    SankaSecondaryButton(text = "Grant Family Plan (30 days)", onClick = { vm.adminSetSubscription(u.id, "pro_circle", 30); planTarget = null }, modifier = Modifier.fillMaxWidth())
                    SankaSecondaryButton(text = "Grant Lifetime Pro", onClick = { vm.adminSetSubscription(u.id, "pro_individual", 0); planTarget = null }, modifier = Modifier.fillMaxWidth())
                    SankaSecondaryButton(text = "Revoke Manual Plan (Free)", tint = MaterialTheme.colorScheme.error, onClick = { revokePlanTarget = u; planTarget = null }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = { planTarget = null }) { Text("Close") } }
        )
    }

    resetPwTarget?.let { u ->
        AlertDialog(
            onDismissRequest = { resetPwTarget = null },
            title = { Text("Reset Password (@${u.username})") },
            text = {
                OutlinedTextField(
                    value = resetPwInput,
                    onValueChange = { resetPwInput = it },
                    label = { Text("New Password (min 8 chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = resetPwInput.length >= 8,
                    onClick = {
                        vm.adminResetPassword(u.id, resetPwInput)
                        resetPwInput = ""
                        resetPwTarget = null
                    }
                ) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { resetPwTarget = null }) { Text("Cancel") } }
        )
    }

    deleteUserTarget?.let { u ->
        AlertDialog(
            onDismissRequest = { deleteUserTarget = null },
            title = { Text("Delete @${u.username}?") },
            text = { Text("This signs @${u.username} out immediately and permanently erases their account and history.") },
            confirmButton = {
                TextButton(onClick = { vm.adminDeleteUser(u.id); deleteUserTarget = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteUserTarget = null }) { Text("Cancel") } }
        )
    }

    suspendUserTarget?.let { u ->
        AlertDialog(
            onDismissRequest = { suspendUserTarget = null },
            title = { Text("Suspend @${u.username}?") },
            text = { Text("@${u.username} will be signed out immediately and blocked from signing in until reactivated.") },
            confirmButton = {
                TextButton(onClick = { vm.setUserActive(u.id, false); suspendUserTarget = null }) {
                    Text("Suspend", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { suspendUserTarget = null }) { Text("Cancel") } }
        )
    }

    roleChangeTarget?.let { u ->
        val removingAdmin = u.role == "admin"
        val nextRole = if (removingAdmin) "member" else "admin"
        AlertDialog(
            onDismissRequest = { roleChangeTarget = null },
            title = { Text(if (removingAdmin) "Remove Admin access?" else "Promote @${u.username} to Admin?") },
            text = {
                Text(
                    if (removingAdmin) "@${u.username} will lose access to the server admin console."
                    else "@${u.username} will be able to manage user accounts, invite links, and server settings."
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.adminSetUserRole(u.id, nextRole); roleChangeTarget = null }) {
                    Text(
                        if (removingAdmin) "Remove Admin" else "Promote",
                        color = if (removingAdmin) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            },
            dismissButton = { TextButton(onClick = { roleChangeTarget = null }) { Text("Cancel") } }
        )
    }

    revokePlanTarget?.let { u ->
        AlertDialog(
            onDismissRequest = { revokePlanTarget = null },
            title = { Text("Revoke manual plan?") },
            text = { Text("@${u.username} will immediately revert to the Free plan.") },
            confirmButton = {
                TextButton(onClick = { vm.adminSetSubscription(u.id, "free", 0); revokePlanTarget = null }) {
                    Text("Revoke Plan", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { revokePlanTarget = null }) { Text("Cancel") } }
        )
    }

    revokeInviteTarget?.let { inv ->
        AlertDialog(
            onDismissRequest = { revokeInviteTarget = null },
            title = { Text("Revoke invite link?") },
            text = { Text("Anyone with ${inv.shortCode} will no longer be able to use it to create an account.") },
            confirmButton = {
                TextButton(onClick = { vm.revokeAdminInvite(inv.id); revokeInviteTarget = null }) {
                    Text("Revoke", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { revokeInviteTarget = null }) { Text("Cancel") } }
        )
    }

    if (confirmClearLogs) {
        AlertDialog(
            onDismissRequest = { confirmClearLogs = false },
            title = { Text("Clear all activity logs?") },
            text = { Text("This removes every recorded admin audit log from the server.") },
            confirmButton = {
                TextButton(onClick = { confirmClearLogs = false; vm.adminClearLogs() }) {
                    Text("Clear All", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClearLogs = false }) { Text("Cancel") } }
        )
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete all invite links?") },
            text = { Text("Every user creation link and code is removed, including active ones.") },
            confirmButton = {
                TextButton(onClick = { confirmDeleteAll = false; vm.clearAdminInvites(onlyInactive = false) }) {
                    Text("Delete all", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancel") } }
        )
    }

    confirmDeleteActive?.let { inv ->
        AlertDialog(
            onDismissRequest = { confirmDeleteActive = null },
            title = { Text("Delete active link?") },
            text = { Text("${inv.shortCode} still works. Deleting it stops anyone from using it to create an account.") },
            confirmButton = {
                TextButton(onClick = { confirmDeleteActive = null; vm.deleteAdminInvite(inv.id) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteActive = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AdminStatTile(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = tint.copy(alpha = 0.11f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.24f))
    ) {
        Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                Text(title, style = MaterialTheme.typography.labelMedium, color = tint, fontWeight = FontWeight.SemiBold)
            }
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ServiceStatusRow(name: String, active: Boolean, activeLabel: String, inactiveLabel: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        AdminChip(if (active) activeLabel else inactiveLabel, if (active) SankaColors.ActivityWalking else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AdminChip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f))
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

private fun AdminInviteDto.statusLabel(): String = when {
    revokedAt != null -> "Revoked"
    useCount >= maxUses -> "Redeemed"
    com.sanka.app.data.repo.parseServerInstant(expiresAt)?.isBefore(java.time.Instant.now()) == true -> "Expired"
    else -> "Active"
}

private fun AdminInviteDto.isInactive(): Boolean = statusLabel() != "Active"
