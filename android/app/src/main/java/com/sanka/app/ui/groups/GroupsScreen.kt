package com.sanka.app.ui.groups

import com.sanka.app.ui.navigation.LocalBottomBarClearance
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.GroupDto
import com.sanka.app.data.model.GroupMemberDto
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay
import java.time.Instant
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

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
    var manageTargetGroup by remember { mutableStateOf<GroupDto?>(null) }
    var confirmLeaveGroup by remember { mutableStateOf<GroupDto?>(null) }
    var confirmDeleteGroup by remember { mutableStateOf<GroupDto?>(null) }
    var confirmRemoveMember by remember { mutableStateOf<Pair<GroupDto, GroupMemberDto>?>(null) }
    var confirmDeleteBubble by remember { mutableStateOf<BubbleDto?>(null) }

    val pausedUntilIso = state.currentUser?.sharingPausedUntil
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
        user = state.currentUser,
        trackingEnabled = state.trackingEnabled,
        groups = state.groups,
        now = now
    )

    Column(
        modifier = Modifier.fillMaxSize().sankaScreenBackground().padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SankaRadarHeroCard(
            title = "Private Groups",
            subtitle = "Invite-only circles with independent location & device sharing controls",
            icon = Icons.Rounded.Groups,
            badgeText = "${state.groups.size} groups",
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        // Equal-width aligned action row + one-tap QR scan to join
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.TopEnd) {
                SankaPrimaryButton(
                    text = "Create",
                    icon = Icons.Rounded.GroupAdd,
                    onClick = {
                        if (state.canCreateMoreGroups) {
                            showCreateDialog = true
                        } else {
                            vm.openPaywall(
                                featurePrompt = "Free plan includes 1 private group. Upgrade to Sanka Plus or Pro for unlimited groups.",
                                preferredPlan = SankaPaidTier.PLUS
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (!state.canCreateMoreGroups) {
                    SankaPaidBadge(
                        tier = SankaPaidTier.PLUS,
                        compact = true,
                        modifier = Modifier.offset(x = 4.dp, y = (-6).dp)
                    )
                }
            }
            SankaSecondaryButton(
                text = "Join Code",
                icon = Icons.Rounded.Key,
                onClick = { showJoinDialog = true },
                modifier = Modifier.weight(1f)
            )
            Surface(
                onClick = {
                    launchGroupQrScanner(
                        context = context,
                        onScanned = { raw -> vm.joinGroupFromScan(raw) },
                        onError = { msg -> vm.showError(msg) }
                    )
                },
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.QrCodeScanner,
                        contentDescription = "Scan group QR code",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = LocalBottomBarClearance.current),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (sharingEff.isGloballyPaused) {
                val (pTitle, pDetail) = SharingStatusHelper.statusSummary(sharingEff)
                item(key = "global-pause-banner") {
                    SankaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = SankaColors.GhostViolet.copy(alpha = 0.16f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        if (sharingEff.timedPauseUntil != null) Icons.Rounded.Timer else Icons.Rounded.VisibilityOff,
                                        contentDescription = null,
                                        tint = SankaColors.GhostViolet,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pTitle, style = MaterialTheme.typography.titleSmall)
                                Text(pDetail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            FilledTonalButton(
                                onClick = { vm.updateGlobalSharing(true, 0) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = SankaColors.GhostViolet,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Resume", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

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
                    val alertCount = state.bubbles.count { it.scope == "group" && it.groupId == grp.id }
                    SankaCard(accent = accent) {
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
                                    "${grp.memberCount} ${if (grp.memberCount == 1) "member" else "members"} • $alertCount place ${if (alertCount == 1) "alert" else "alerts"} • ${grp.myRole.replaceFirstChar { it.uppercase() }}",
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
                            text = when {
                                !grp.mySharingEnabled -> "Location & device info paused in this group"
                                sharingEff.isGloballyPaused -> "On for this group · hidden while global pause is active"
                                else -> "Sharing my live location & device info in this group"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sharingEff.isGloballyPaused && grp.mySharingEnabled) SankaColors.GhostViolet else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        SankaSecondaryButton(
                            text = "Group Chat",
                            icon = Icons.Rounded.Forum,
                            onClick = { vm.openGroupChat(grp.id) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SankaSecondaryButton(
                                text = "Map",
                                icon = Icons.Rounded.Map,
                                onClick = {
                                    vm.selectGroup(grp.id)
                                    vm.selectTab(com.sanka.app.ui.SankaTab.MAP)
                                },
                                modifier = Modifier.weight(1f)
                            )
                            SankaSecondaryButton(
                                text = "Manage",
                                icon = Icons.Rounded.Tune,
                                onClick = {
                                    vm.clearManagingGroupDetail()
                                    manageTargetGroup = grp
                                    vm.loadGroupDetail(grp.id)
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
        var joinError by remember { mutableStateOf<String?>(null) }
        var joining by remember { mutableStateOf(false) }
        val submitJoin = {
            if (code.length >= 8 && !joining) {
                joining = true
                joinError = null
                vm.joinGroupByCode(code, sharingEnabled = true) { err ->
                    joining = false
                    if (err == null) showJoinDialog = false else joinError = err
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text("Join Private Group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter the code shared by a group owner. Hyphens are added for you.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SankaCodeField(
                        value = code,
                        onValueChange = {
                            code = it
                            joinError = null
                        },
                        label = "Private Join Code",
                        placeholder = "GRP-XXXX-XXXX",
                        allowLinks = false,
                        errorText = joinError,
                        onDone = submitJoin,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                launchGroupQrScanner(
                                    context = context,
                                    onScanned = { raw ->
                                        val scanned = extractGroupJoinCode(raw)
                                        if (scanned == null) {
                                            joinError = "That QR code isn't a Sanka group code"
                                        } else {
                                            code = scanned.replace("-", "")
                                            submitJoin()
                                        }
                                    },
                                    onError = { msg -> joinError = msg }
                                )
                            }
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan QR")
                        }
                        TextButton(
                            onClick = {
                                clipboard.getText()?.text?.let { pasted ->
                                    code = sanitizeCodeInput(
                                        androidx.compose.ui.text.input.TextFieldValue(pasted),
                                        allowLinks = false
                                    ).text
                                    joinError = null
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Paste")
                        }
                    }
                    if (joining) {
                        SankaStagedLoader(
                            label = "Joining group…",
                            stillTryingLabel = "Still trying…",
                            timeoutReason = "Couldn't reach the server to join this group.",
                            style = SankaLoaderStyle.INLINE,
                            retryKey = code,
                            onRetry = {
                                joining = false
                                submitJoin()
                            }
                        )
                    }
                }
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = if (joining) "Joining…" else "Join",
                    enabled = code.length >= 8 && !joining,
                    onClick = submitJoin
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
                        QrCodeImage(content = groupJoinDeepLink(code), size = 156.dp)
                        Text(code, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Scan in Sanka (Groups › QR) or with the phone camera · up to $JOIN_CODE_MAX_USES people · 3 days",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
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

    val mGrp = manageTargetGroup?.takeIf { group -> state.groups.any { it.id == group.id } }
    if (mGrp != null) {
        val canEdit = mGrp.myRole == "owner" || mGrp.myRole == "admin"
        val isOwner = mGrp.myRole == "owner"
        var editName by remember(mGrp.id) { mutableStateOf(mGrp.name) }
        var editIcon by remember(mGrp.id) { mutableStateOf(mGrp.icon) }
        var editColor by remember(mGrp.id) { mutableStateOf(mGrp.accentColor) }
        val detail = state.managingGroupDetail?.takeIf { it.id == mGrp.id }

        AlertDialog(
            onDismissRequest = {
                manageTargetGroup = null
                vm.clearManagingGroupDetail()
            },
            title = { Text("Manage ${mGrp.name}") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (canEdit) {
                        OutlinedTextField(
                            value = editName,
                            onValueChange = { editName = it },
                            label = { Text("Group Name") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            groupIcons.forEach { ic ->
                                val sel = editIcon == ic
                                val accent = SankaColors.parseHex(editColor)
                                Surface(
                                    onClick = { editIcon = ic },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (sel) accent else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.weight(1f).height(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            groupIconVector(ic),
                                            contentDescription = ic,
                                            tint = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            groupPalette.forEach { hex ->
                                val sel = editColor.equals(hex, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(SankaColors.parseHex(hex))
                                        .border(if (sel) 2.5.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                        .clickable { editColor = hex }
                                )
                            }
                        }
                        SankaPrimaryButton(
                            text = "Save Group Details",
                            icon = Icons.Rounded.Check,
                            onClick = {
                                if (editName.isNotBlank()) {
                                    vm.updateGroup(mGrp.id, editName, editIcon, editColor)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        HorizontalDivider()
                    }

                    Text(
                        "Members (${detail?.members?.size ?: mGrp.memberCount})",
                        style = MaterialTheme.typography.titleSmall
                    )

                    if (detail == null) {
                        SankaStagedLoader(
                            label = "Loading members…",
                            stillTryingLabel = "Still trying…",
                            timeoutReason = "Couldn't load group members right now.",
                            explicitError = state.groupDetailError,
                            style = SankaLoaderStyle.INLINE,
                            retryKey = mGrp.id,
                            onRetry = { vm.loadGroupDetail(mGrp.id) }
                        )
                    } else {
                        detail.members.forEach { member ->
                            val isSelf = member.userId == state.currentUser?.id
                            val avatarUrl = AvatarImageCache.resolveFullUrl(state.serverUrl, member.avatarUrl)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MemberAvatar(
                                    displayName = member.displayName,
                                    colorHex = member.avatarColor,
                                    avatarFullUrl = avatarUrl,
                                    size = 34.dp
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        if (isSelf) "${member.displayName} (You)" else member.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "@${member.username} • ${member.role.replaceFirstChar { it.uppercase() }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!isSelf) {
                                    IconButton(
                                        onClick = {
                                            manageTargetGroup = null
                                            vm.clearManagingGroupDetail()
                                            vm.openChatWith(member.userId)
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.ChatBubbleOutline,
                                            contentDescription = "Message ${member.displayName}",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                if (canEdit && !isSelf && member.role != "owner") {
                                    IconButton(
                                        onClick = { confirmRemoveMember = mGrp to member },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.PersonRemove,
                                            contentDescription = "Remove member",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    val groupAlerts = state.bubbles.filter { it.scope == "group" && it.groupId == mGrp.id }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Place Alerts (${groupAlerts.size})", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Shared arrival & departure alerts for ${mGrp.name}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = {
                            manageTargetGroup = null
                            vm.clearManagingGroupDetail()
                            vm.startBubbleStudio(scope = "group", groupId = mGrp.id)
                        }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add")
                            if (!state.canCreateMoreBubbles) {
                                Spacer(Modifier.width(5.dp))
                                SankaPaidBadge(state.requiredTierForMoreBubbles, compact = true)
                            }
                        }
                    }

                    if (groupAlerts.isEmpty()) {
                        Text(
                            "No place alerts for this group yet. Long-press anywhere on the map or tap Add.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        groupAlerts.forEach { b ->
                            val bTint = SankaColors.parseHex(b.color)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = bTint.copy(alpha = 0.16f),
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(bubbleIconVector(b.icon), contentDescription = null, tint = bTint, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(b.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                IconButton(onClick = {
                                    manageTargetGroup = null
                                    vm.clearManagingGroupDetail()
                                    vm.editBubble(b)
                                }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit ${b.name}", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { confirmDeleteBubble = b }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete ${b.name}", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    SankaSecondaryButton(
                        text = "Leave Group",
                        icon = Icons.Rounded.Logout,
                        onClick = { confirmLeaveGroup = mGrp },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isOwner) {
                        Button(
                            onClick = { confirmDeleteGroup = mGrp },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Delete Group")
                        }
                    }
                }
            },
            confirmButton = {
                SankaSecondaryButton(
                    text = "Done",
                    onClick = {
                        manageTargetGroup = null
                        vm.clearManagingGroupDetail()
                    }
                )
            }
        )
    }

    confirmDeleteBubble?.let { doomed ->
        AlertDialog(
            onDismissRequest = { confirmDeleteBubble = null },
            title = { Text("Delete ${doomed.name}?") },
            text = { Text("It disappears for everyone in this group and its alerts stop. This can't be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteBubble = null
                        vm.deleteBubble(doomed.id)
                    }
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteBubble = null }) { Text("Cancel") }
            }
        )
    }

    val remPair = confirmRemoveMember
    if (remPair != null) {
        val (g, m) = remPair
        AlertDialog(
            onDismissRequest = { confirmRemoveMember = null },
            title = { Text("Remove ${m.displayName}?") },
            text = { Text("They will be removed from ${g.name} and will no longer see group locations.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemoveMember = null
                        vm.removeGroupMember(g.id, m.userId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Remove") }
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { confirmRemoveMember = null })
            }
        )
    }

    val leaveGrp = confirmLeaveGroup
    if (leaveGrp != null) {
        AlertDialog(
            onDismissRequest = { confirmLeaveGroup = null },
            title = { Text("Leave ${leaveGrp.name}?") },
            text = {
                Text(
                    if (leaveGrp.myRole == "owner")
                        "You are the owner. Leaving transfers ownership to the earliest remaining member (or deletes the group if empty)."
                    else
                        "You will stop sharing your location with this group and lose access to its map."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmLeaveGroup = null
                        vm.leaveGroup(leaveGrp.id) { manageTargetGroup = null }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Leave") }
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { confirmLeaveGroup = null })
            }
        )
    }

    val delGrp = confirmDeleteGroup
    if (delGrp != null) {
        AlertDialog(
            onDismissRequest = { confirmDeleteGroup = null },
            title = { Text("Delete ${delGrp.name}?") },
            text = { Text("This permanently deletes the group and removes all members.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteGroup = null
                        vm.deleteGroup(delGrp.id) { manageTargetGroup = null }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete Group") }
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = { confirmDeleteGroup = null })
            }
        )
    }
}

/** Opens Google's code scanner (no camera permission needed) and returns the raw QR text. */
private fun launchGroupQrScanner(
    context: android.content.Context,
    onScanned: (String) -> Unit,
    onError: (String) -> Unit
) {
    val options = GmsBarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .enableAutoZoom()
        .build()
    GmsBarcodeScanning.getClient(context, options)
        .startScan()
        .addOnSuccessListener { barcode ->
            val value = barcode.rawValue
            if (value.isNullOrBlank()) onError("Couldn't read that QR code") else onScanned(value)
        }
        .addOnFailureListener { e ->
            onError(e.localizedMessage?.takeIf { it.isNotBlank() } ?: "QR scanner isn't available on this device")
        }
}