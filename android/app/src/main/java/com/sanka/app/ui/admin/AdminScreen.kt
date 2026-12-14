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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.AdminInviteDto
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*

@Composable
fun AdminScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var label by remember { mutableStateOf("") }
    var ttlHours by remember { mutableIntStateOf(72) }
    var showClearMenu by remember { mutableStateOf(false) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var confirmDeleteActive by remember { mutableStateOf<AdminInviteDto?>(null) }
    val inactiveCount = state.adminInvites.count { it.isInactive() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = if (onBack != null) 8.dp else 16.dp, bottom = LocalBottomBarClearance.current),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (onBack != null) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to settings")
                    }
                    Text("Admin Console", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        item {
            SankaRadarHeroCard(
                title = "Admin Console",
                subtitle = "Zero-trust user invites & accounts — locations stay strictly private unless shared in a group",
                icon = Icons.Rounded.AdminPanelSettings,
                badgeText = "${state.adminUsers.size} users"
            )
        }

        // User Creation Link Generator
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
                        Text(
                            resolvedInviteUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
                                        putExtra(
                                            Intent.EXTRA_TEXT,
                                            "Create your Sanka account here:\n$resolvedInviteUrl\n\nOr enter code: ${latest.shortCode}"
                                        )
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

        // Active & Past Invite Links
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Invite Links (${state.adminInvites.size})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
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
                                onClick = {
                                    showClearMenu = false
                                    vm.clearAdminInvites(onlyInactive = true)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete all links", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    showClearMenu = false
                                    confirmDeleteAll = true
                                }
                            )
                        }
                    }
                }
            }
        }
        if (state.adminInvites.isEmpty()) {
            item {
                Text(
                    "No invite links. Create one above to add someone to Sanka.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            if (inv.label.isNotBlank()) "${inv.shortCode} • ${inv.label}" else inv.shortCode,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = statusColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.30f))
                            ) {
                                Text(
                                    status,
                                    color = statusColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                            Text(
                                "Used ${inv.useCount}/${inv.maxUses}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (status == "Active") {
                        IconButton(onClick = { vm.revokeAdminInvite(inv.id) }) {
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

        // Identity-only Users List
        item {
            Text("Accounts (${state.adminUsers.size})", style = MaterialTheme.typography.titleMedium)
        }
        items(state.adminUsers, key = { it.id }) { u ->
            SankaCard(padding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MemberAvatar(
                        displayName = u.displayName,
                        colorHex = u.avatarColor,
                        avatarFullUrl = AvatarImageCache.resolveFullUrl(state.serverUrl, u.avatarUrl),
                        size = 38.dp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(u.displayName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "@${u.username} • ${u.role}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (u.id != state.currentUser?.id) {
                        Switch(
                            checked = u.isActive,
                            onCheckedChange = { active -> vm.setUserActive(u.id, active) }
                        )
                    }
                }
            }
        }
    }
    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete all invite links?") },
            text = { Text("Every user creation link and code is removed, including active ones. People who haven't signed up yet will need a new link.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = false
                    vm.clearAdminInvites(onlyInactive = false)
                }) { Text("Delete all", color = MaterialTheme.colorScheme.error) }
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
                TextButton(onClick = {
                    confirmDeleteActive = null
                    vm.deleteAdminInvite(inv.id)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteActive = null }) { Text("Cancel") } }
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
