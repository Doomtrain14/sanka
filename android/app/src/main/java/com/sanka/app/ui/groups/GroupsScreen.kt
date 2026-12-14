package com.sanka.app.ui.groups

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.GroupDto
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.SankaColors

private val groupIcons = listOf("people", "family", "car", "work", "heart", "flight")
private val groupPalette = listOf("#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4")

@Composable
fun GroupsScreen(
    state: SankaUiState,
    vm: SankaViewModel
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var inviteTargetGroup by remember { mutableStateOf<GroupDto?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SankaRadarHeroCard(
            title = "Private Groups",
            subtitle = "Invite-only circles with independent location & device sharing controls",
            icon = Icons.Rounded.Groups,
            badgeText = "${state.groups.size} groups"
        )

        // Equal-width aligned action row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SankaPrimaryButton(
                text = "Create Group",
                icon = Icons.Rounded.GroupAdd,
                onClick = { showCreateDialog = true },
                modifier = Modifier.weight(1f)
            )
            SankaSecondaryButton(
                text = "Join by Code",
                icon = Icons.Rounded.Key,
                onClick = { showJoinDialog = true },
                modifier = Modifier.weight(1f)
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Pending incoming invitations requiring explicit user consent
            if (state.incomingGroupInvites.isNotEmpty()) {
                item {
                    Text("Pending Invitations", style = MaterialTheme.typography.titleMedium)
                }
                items(state.incomingGroupInvites, key = { it.id }) { inv ->
                    SankaCard {
                        Text(inv.groupName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Invited by ${inv.invitedByName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SankaSecondaryButton(
                                text = "Decline",
                                onClick = { vm.respondGroupInvite(inv.id, accept = false, sharingEnabled = false) },
                                modifier = Modifier.weight(1f)
                            )
                            SankaPrimaryButton(
                                text = "Accept & Share",
                                icon = Icons.Rounded.Check,
                                onClick = { vm.respondGroupInvite(inv.id, accept = true, sharingEnabled = true) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (state.groups.isEmpty()) {
                item {
                    SankaCard {
                        Text("No groups yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tap Create Group to start a private circle for family, friends, or a roadtrip.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(state.groups, key = { it.id }) { grp ->
                    val accent = SankaColors.parseHex(grp.accentColor)
                    SankaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = accent.copy(alpha = 0.15f),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(groupIconVector(grp.icon), contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(grp.name, style = MaterialTheme.typography.titleMedium)
                                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    "${grp.memberCount} member(s) • ${grp.myRole.replaceFirstChar { it.uppercase() }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = grp.mySharingEnabled,
                                onCheckedChange = { enabled -> vm.toggleGroupSharing(grp.id, enabled) }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (grp.mySharingEnabled) "Sharing my live location & device info in this group"
                            else "Location & device info paused in this group",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SankaSecondaryButton(
                                text = "View Map",
                                icon = Icons.Rounded.Map,
                                onClick = {
                                    vm.selectGroup(grp.id)
                                    vm.selectTab(com.sanka.app.ui.SankaTab.MAP)
                                },
                                modifier = Modifier.weight(1f)
                            )
                            if (grp.myRole == "owner" || grp.myRole == "admin") {
                                SankaPrimaryButton(
                                    text = "Invite",
                                    icon = Icons.Rounded.PersonAdd,
                                    onClick = { inviteTargetGroup = grp },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var pickedIcon by remember { mutableStateOf("people") }
        var pickedColor by remember { mutableStateOf("#0D9488") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Private Group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Group Name") },
                        placeholder = { Text("Family, Roadtrip, Squad…") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        groupIcons.forEach { ic ->
                            val sel = pickedIcon == ic
                            val accent = SankaColors.parseHex(pickedColor)
                            Surface(
                                onClick = { pickedIcon = ic },
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) accent else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.weight(1f).height(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        groupIconVector(ic),
                                        contentDescription = ic,
                                        tint = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        groupPalette.forEach { hex ->
                            val sel = pickedColor == hex
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(SankaColors.parseHex(hex))
                                    .border(if (sel) 2.5.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    .clickable { pickedColor = hex }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Create",
                    onClick = {
                        if (name.isNotBlank()) {
                            vm.createGroup(name, pickedIcon, pickedColor)
                            showCreateDialog = false
                        }
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { showCreateDialog = false })
            }
        )
    }

    if (showJoinDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text("Join Private Group") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = formatAutoHyphenCode(it, allowLinks = false) },
                    label = { Text("Private Join Code") },
                    placeholder = { Text("GRP-XXXX-XXXX") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Join",
                    onClick = {
                        if (code.isNotBlank()) {
                            vm.joinGroupByCode(code, sharingEnabled = true)
                            showJoinDialog = false
                        }
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { showJoinDialog = false })
            }
        )
    }

    val grp = inviteTargetGroup
    if (grp != null) {
        var targetUsername by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {
                inviteTargetGroup = null
                vm.clearLatestJoinCode()
            },
            title = { Text("Invite to ${grp.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    OutlinedTextField(
                        value = targetUsername,
                        onValueChange = { targetUsername = it },
                        label = { Text("Friend's Username (optional)") },
                        placeholder = { Text("Leave blank to generate join code") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    val code = state.latestGroupJoinCode
                    if (!code.isNullOrBlank()) {
                        QrCodeImage(content = code, size = 156.dp)
                        Text(code, style = MaterialTheme.typography.titleMedium)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SankaSecondaryButton(
                                text = "Copy",
                                icon = Icons.Rounded.ContentCopy,
                                onClick = { clipboard.setText(AnnotatedString(code)) },
                                modifier = Modifier.weight(1f)
                            )
                            SankaPrimaryButton(
                                text = "Share",
                                icon = Icons.Rounded.Share,
                                onClick = {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, "Join my private Sanka group '${grp.name}' using code: $code")
                                    }
                                    context.startActivity(Intent.createChooser(share, "Share Group Code"))
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = if (targetUsername.isBlank()) "Generate Code" else "Send Invite",
                    onClick = { vm.inviteToGroup(grp.id, targetUsername) }
                )
            },
            dismissButton = {
                SankaSecondaryButton(
                    text = "Done",
                    onClick = {
                        inviteTargetGroup = null
                        vm.clearLatestJoinCode()
                    }
                )
            }
        )
    }
}
