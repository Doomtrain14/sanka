package com.sanka.app.ui.admin

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*

@Composable
fun AdminScreen(
    state: SankaUiState,
    vm: SankaViewModel
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var label by remember { mutableStateOf("") }
    var ttlHours by remember { mutableIntStateOf(72) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Admin Console", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(6.dp))
            SankaCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        "Zero-Trust Privacy: Admin accounts manage user creation links and account access only. User locations and device info remain private unless explicitly shared in a mutual group.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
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
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(14.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QrCodeImage(content = latest.inviteUrl, size = 172.dp)
                        Text(latest.shortCode, style = MaterialTheme.typography.titleMedium)
                        Text(
                            latest.inviteUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SankaSecondaryButton(
                                text = "Copy Link",
                                icon = Icons.Rounded.ContentCopy,
                                onClick = { clipboard.setText(AnnotatedString(latest.inviteUrl)) },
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
                                            "Create your Sanka account here:\n${latest.inviteUrl}\n\nOr enter code: ${latest.shortCode}"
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
            Text("Invite Links (${state.adminInvites.size})", style = MaterialTheme.typography.titleMedium)
        }
        items(state.adminInvites, key = { it.id }) { inv ->
            val revoked = inv.revokedAt != null
            val usedUp = inv.useCount >= inv.maxUses
            SankaCard(padding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (inv.label.isNotBlank()) "${inv.shortCode} • ${inv.label}" else inv.shortCode,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            "Used ${inv.useCount}/${inv.maxUses}" +
                                if (revoked) " • Revoked" else if (usedUp) " • Redeemed" else " • Active",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!revoked && !usedUp) {
                        IconButton(onClick = { vm.revokeAdminInvite(inv.id) }) {
                            Icon(Icons.Rounded.Block, contentDescription = "Revoke invite", tint = MaterialTheme.colorScheme.error)
                        }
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
}
