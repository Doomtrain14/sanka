package com.sanka.app.ui.inbox

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ChatPeerDto
import com.sanka.app.data.model.ChatThreadDto
import com.sanka.app.data.model.GroupInviteDto
import com.sanka.app.data.model.NotificationDto
import com.sanka.app.data.repo.InboxState
import com.sanka.app.data.repo.chatClockTime
import com.sanka.app.data.repo.chatDayLabel
import com.sanka.app.data.repo.chatListTimestamp
import com.sanka.app.data.repo.parseServerInstant
import com.sanka.app.data.repo.preview
import com.sanka.app.ui.InboxSegment
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.navigation.LocalBottomBarClearance
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay

@Composable
fun InboxScreen(
    state: SankaUiState,
    inbox: InboxState,
    vm: SankaViewModel,
    isTablet: Boolean
) {
    var showNewChat by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.inbox.refreshThreads()
        vm.inbox.refreshNotifications()
        vm.loadIncomingGroupInvites()
    }

    val openNewChat = {
        vm.inbox.loadContacts()
        showNewChat = true
    }
    val totalInboxNew = inbox.badgeCount + state.incomingGroupInvites.size

    val listPane: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod.sankaScreenBackground().padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SankaRadarHeroCard(
                title = "Inbox",
                subtitle = "Group chats, direct messages, invitations and alerts",
                icon = Icons.Rounded.Forum,
                badgeText = if (totalInboxNew > 0) "$totalInboxNew new" else null,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            InboxSegmentedControl(
                selected = state.inboxSegment,
                chatsBadge = inbox.unreadChats,
                alertsBadge = inbox.unreadNotifications + state.incomingGroupInvites.size,
                onSelect = { vm.setInboxSegment(it) },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            AnimatedContent(
                targetState = state.inboxSegment,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(tween(240)) { it / 5 * dir } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(tween(240)) { -it / 5 * dir } + fadeOut(tween(140)))
                },
                label = "inboxSegment"
            ) { segment ->
                when (segment) {
                    InboxSegment.CHATS -> ChatsList(
                        state = state,
                        inbox = inbox,
                        vm = vm,
                        selectedThreadId = if (isTablet) state.activeChatThreadId else null,
                        onOpen = { vm.openChat(it) },
                        onNewChat = openNewChat,
                        onToggleMute = { id, muted -> vm.inbox.setMuted(id, muted, vm::showError) },
                        onRemove = { vm.removeChat(it) }
                    )
                    InboxSegment.ALERTS -> AlertsList(state = state, inbox = inbox, vm = vm)
                }
            }
        }
    }

    if (isTablet) {
        Row(Modifier.fillMaxSize()) {
            listPane(Modifier.weight(0.44f).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            Box(Modifier.weight(0.56f).fillMaxHeight()) {
                AnimatedContent(
                    targetState = state.activeChatThreadId,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                    label = "tabletChatPane"
                ) { id ->
                    if (id != null) {
                        ChatConversation(threadId = id, state = state, inbox = inbox, vm = vm, onBack = null)
                    } else {
                        InboxEmptyState(
                            icon = Icons.Rounded.ChatBubbleOutline,
                            title = "Pick a conversation",
                            message = "Choose a chat on the left or start a new one with someone from your groups.",
                            actionLabel = "New chat",
                            onAction = openNewChat,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    } else {
        listPane(Modifier.fillMaxSize())
    }

    if (showNewChat) {
        NewChatSheet(
            contacts = inbox.contacts,
            serverUrl = state.serverUrl,
            onPick = { peer ->
                showNewChat = false
                vm.openChatWith(peer.userId)
            },
            onDismiss = { showNewChat = false }
        )
    }
}

@Composable
private fun InboxSegmentedControl(
    selected: InboxSegment,
    chatsBadge: Int,
    alertsBadge: Int,
    onSelect: (InboxSegment) -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = primary.copy(alpha = 0.08f).compositeOver(MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, primary.copy(alpha = 0.20f)),
        modifier = modifier.fillMaxWidth().height(44.dp)
    ) {
        BoxWithConstraints(Modifier.padding(4.dp)) {
            val segWidth = maxWidth / 2
            val offset by animateDpAsState(
                targetValue = if (selected == InboxSegment.CHATS) 0.dp else segWidth,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                label = "segIndicator"
            )
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = primary,
                shadowElevation = 2.dp,
                modifier = Modifier.offset(x = offset).width(segWidth).fillMaxHeight()
            ) {}
            Row(Modifier.fillMaxSize()) {
                listOf(
                    Triple(InboxSegment.CHATS, "Chats", chatsBadge),
                    Triple(InboxSegment.ALERTS, "Alerts", alertsBadge)
                ).forEach { (seg, label, badge) ->
                    val active = seg == selected
                    val tint by animateColorAsState(
                        if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        label = "segTint"
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(seg) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (seg == InboxSegment.CHATS) Icons.Rounded.ChatBubble else Icons.Rounded.Notifications,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(label, color = tint, style = MaterialTheme.typography.labelLarge)
                        AnimatedVisibility(
                            visible = badge > 0,
                            enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(),
                            exit = scaleOut() + fadeOut()
                        ) {
                            Row {
                                Spacer(Modifier.width(6.dp))
                                CountBadge(badge, color = if (active) Color.White.copy(alpha = 0.28f) else SankaColors.PhotoPinRed)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CountBadge(count: Int, color: Color = SankaColors.PhotoPinRed) {
    Surface(shape = RoundedCornerShape(999.dp), color = color) {
        Text(
            if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsList(
    state: SankaUiState,
    inbox: InboxState,
    vm: SankaViewModel,
    selectedThreadId: String?,
    onOpen: (String) -> Unit,
    onNewChat: () -> Unit,
    onToggleMute: (String, Boolean) -> Unit,
    onRemove: (String) -> Unit
) {
    val threads = inbox.threads.filter { it.isGroup || it.lastMessage != null }
    var confirmRemove by remember { mutableStateOf<ChatThreadDto?>(null) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.incomingGroupInvites.isNotEmpty()) {
            PendingInvitesInboxBanner(
                invites = state.incomingGroupInvites,
                onAccept = { vm.respondInviteFromInbox(it, accept = true) },
                onDecline = { vm.respondInviteFromInbox(it, accept = false) },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (threads.isEmpty()) "Conversations" else "Conversations (${threads.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            SankaPrimaryButton(text = "New chat", icon = Icons.Rounded.AddComment, onClick = onNewChat)
        }
        if (threads.isEmpty()) {
            InboxEmptyState(
                icon = Icons.Rounded.Forum,
                title = if (inbox.loadingThreads && !inbox.loadedThreads) "Loading chats…" else "No conversations yet",
                message = "Join a group to chat with everyone or message a member directly.",
                actionLabel = "Start a chat",
                onAction = onNewChat,
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = LocalBottomBarClearance.current),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(threads, key = { it.id }) { t ->
                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            // Snap back and ask first; removal happens from the dialog.
                            if (value == SwipeToDismissBoxValue.EndToStart) confirmRemove = t
                            false
                        }
                    )
                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromStartToEnd = false,
                        modifier = Modifier.animateItem(),
                        backgroundContent = {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.16f))
                                    .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = if (t.isGroup) "Clear history" else "Remove", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    ) {
                        ChatThreadRow(
                            thread = t,
                            serverUrl = state.serverUrl,
                            myId = state.currentUser?.id,
                            typing = inbox.isPeerTyping(t.id),
                            selected = t.id == selectedThreadId,
                            onClick = { onOpen(t.id) },
                            onToggleMute = { onToggleMute(t.id, !t.muted) },
                            onRemove = { confirmRemove = t }
                        )
                    }
                }
            }
        }
    }

    confirmRemove?.let { t ->
        RemoveChatDialog(
            peerName = t.peer.displayName.ifBlank { t.peer.username },
            isGroup = t.isGroup,
            onConfirm = {
                confirmRemove = null
                onRemove(t.id)
            },
            onDismiss = { confirmRemove = null }
        )
    }
}

@Composable
private fun PendingInvitesInboxBanner(
    invites: List<GroupInviteDto>,
    onAccept: (String) -> Unit,
    onDecline: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Pending Group Invites (${invites.size})",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        invites.forEach { inv ->
            val accent = SankaColors.parseHex(inv.groupAccentColor)
            SankaCard(
                padding = 12.dp,
                modifier = Modifier.semantics {
                    customActions = listOf(
                        CustomAccessibilityAction("Accept and share") { onAccept(inv.id); true },
                        CustomAccessibilityAction("Decline invite") { onDecline(inv.id); true }
                    )
                }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(shape = CircleShape, color = accent.copy(alpha = 0.14f), modifier = Modifier.size(38.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(groupIconVector(inv.groupIcon), contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(inv.groupName.ifBlank { "Private Group" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Invited by ${inv.invitedByName.ifBlank { "a member" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SankaSecondaryButton("Decline", { onDecline(inv.id) }, Modifier.weight(1f))
                    SankaPrimaryButton("Accept & Share", { onAccept(inv.id) }, Modifier.weight(1f), icon = Icons.Rounded.Check)
                }
            }
        }
    }
}

@Composable
fun RemoveChatDialog(peerName: String, isGroup: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(if (isGroup) "Clear group chat history?" else "Remove conversation?") },
        text = {
            Text(
                if (isGroup) "Only your message history in $peerName will be cleared. The group chat stays in your inbox."
                else "This removes your chat with $peerName from your inbox only. $peerName keeps their copy, and new messages will start a fresh conversation."
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(if (isGroup) "Clear" else "Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun ChatAvatar(thread: ChatThreadDto, serverUrl: String, size: Dp) {
    if (thread.isGroup) {
        val primary = MaterialTheme.colorScheme.primary
        Box(
            Modifier.size(size).background(primary.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Groups, contentDescription = "Group chat", tint = primary, modifier = Modifier.size(size * 0.64f))
        }
    } else {
        MemberAvatar(
            displayName = thread.peer.displayName,
            colorHex = thread.peer.avatarColor,
            avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, thread.peer.avatarUrl),
            size = size
        )
    }
}

@Composable
private fun ChatThreadRow(
    thread: ChatThreadDto,
    serverUrl: String,
    myId: String?,
    typing: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onToggleMute: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val unread = thread.unreadCount > 0
    val last = thread.lastMessage
    val preview = if (typing) {
        if (thread.isGroup) "Someone is typing…" else "typing…"
    } else thread.preview(myId)
    val primary = MaterialTheme.colorScheme.primary
    var menuOpen by remember { mutableStateOf(false) }
    val muteLabel = if (thread.muted) "Unmute notifications" else "Mute notifications"
    val removeLabel = if (thread.isGroup) "Clear history" else "Remove conversation"

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = when {
            selected -> primary.copy(alpha = 0.12f).compositeOver(MaterialTheme.colorScheme.surface)
            unread -> primary.copy(alpha = 0.055f).compositeOver(MaterialTheme.colorScheme.surface)
            else -> MaterialTheme.colorScheme.surface
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            1.dp,
            when {
                selected -> primary.copy(alpha = 0.50f)
                unread -> primary.copy(alpha = 0.28f)
                else -> MaterialTheme.colorScheme.outline
            }
        ),
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(muteLabel) { onToggleMute(); true },
                    CustomAccessibilityAction(removeLabel) { onRemove(); true }
                )
            }
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box {
                ChatAvatar(thread, serverUrl, 46.dp)
                if (unread) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 3.dp, end = 3.dp)
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(SankaColors.PhotoPinRed)
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        thread.peer.displayName.ifBlank { thread.peer.username },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (thread.muted) {
                        Icon(Icons.Rounded.NotificationsOff, contentDescription = "Muted", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    if (last != null) {
                        Text(
                            chatListTimestamp(last.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (unread) primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        preview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = when {
                            typing -> primary
                            unread -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (unread && !typing) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (unread) {
                        Spacer(Modifier.width(8.dp))
                        CountBadge(thread.unreadCount, primary)
                    } else if (!thread.canSend) {
                        Icon(Icons.Rounded.Lock, contentDescription = "Read only", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.MoreHoriz,
                        contentDescription = "More actions for ${thread.peer.displayName.ifBlank { thread.peer.username }}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(muteLabel) },
                        leadingIcon = { Icon(if (thread.muted) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff, contentDescription = null) },
                        onClick = { menuOpen = false; onToggleMute() }
                    )
                    DropdownMenuItem(
                        text = { Text(removeLabel, color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menuOpen = false; onRemove() }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertsList(state: SankaUiState, inbox: InboxState, vm: SankaViewModel) {
    var showClearMenu by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var confirmClearRead by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<NotificationDto?>(null) }
    // Alerts that were unread when the list opened stay highlighted after they're marked read.
    val freshIds = remember { mutableStateListOf<String>() }
    LaunchedEffect(inbox.notifications) {
        inbox.notifications.filter { !it.read && it.id !in freshIds }.forEach { freshIds.add(it.id) }
    }
    LaunchedEffect(inbox.unreadNotifications, inbox.loadedNotifications) {
        if (inbox.unreadNotifications > 0 && inbox.loadedNotifications) {
            delay(1_400)
            vm.inbox.markAllNotificationsRead()
        }
    }

    val pendingInviteIds = remember(state.incomingGroupInvites) { state.incomingGroupInvites.map { it.id }.toSet() }
    val visibleNotifications = remember(inbox.notifications, pendingInviteIds) {
        inbox.notifications.filter { n ->
            if (n.type == "group_invite" && (n.data["status"].isNullOrBlank() || n.data["status"] == "pending")) {
                val id = n.data["invite_id"]
                id == null || id !in pendingInviteIds
            } else true
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.incomingGroupInvites.isNotEmpty()) {
            PendingInvitesInboxBanner(
                invites = state.incomingGroupInvites,
                onAccept = { vm.respondInviteFromInbox(it, accept = true) },
                onDecline = { vm.respondInviteFromInbox(it, accept = false) },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Alerts", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (inbox.notifications.isNotEmpty()) {
                Box {
                    TextButton(onClick = { showClearMenu = true }) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear")
                    }
                    DropdownMenu(expanded = showClearMenu, onDismissRequest = { showClearMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Clear read alerts") },
                            leadingIcon = { Icon(Icons.Rounded.DoneAll, contentDescription = null) },
                            onClick = {
                                showClearMenu = false
                                confirmClearRead = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Clear all", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                            onClick = {
                                showClearMenu = false
                                confirmClearAll = true
                            }
                        )
                    }
                }
            }
        }

        if (visibleNotifications.isEmpty() && state.incomingGroupInvites.isEmpty()) {
            InboxEmptyState(
                icon = Icons.Rounded.NotificationsNone,
                title = if (inbox.loadingNotifications && !inbox.loadedNotifications) "Loading alerts…" else "You're all caught up",
                message = "Group invites, new members and place alerts show up here, even if you were offline.",
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        } else {
            // Vertical timeline, newest first, with a header whenever the day changes.
            val rows = remember(visibleNotifications) {
                val out = mutableListOf<Pair<String, NotificationDto?>>()
                var lastDay = ""
                visibleNotifications.forEach { n ->
                    val day = parseServerInstant(n.createdAt)?.let { chatDayLabel(it) } ?: ""
                    if (day.isNotEmpty() && day != lastDay) {
                        out += "day-$day" to null
                        lastDay = day
                    }
                    out += n.id to n
                }
                out
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 12.dp, end = 16.dp, top = 2.dp, bottom = LocalBottomBarClearance.current),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(rows, key = { it.first }) { (rowKey, maybeN) ->
                    if (maybeN == null) {
                        Text(
                            rowKey.removePrefix("day-"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 6.dp).animateItem()
                        )
                        return@items
                    }
                    val n = maybeN
                    val isLastInDay = rows.getOrNull(rows.indexOfFirst { it.first == rowKey } + 1)?.second == null
                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            // Snap back and ask first; deleting happens from the dialog.
                            if (value == SwipeToDismissBoxValue.EndToStart) confirmDelete = n
                            false
                        }
                    )
                    val onMapAction = alertLocation(n)?.let { (lat, lng) ->
                        {
                            vm.inbox.markNotificationRead(n.id)
                            vm.selectTab(SankaTab.MAP)
                            vm.focusOnCoordinate(lat, lng, 16.0)
                        }
                    }
                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromStartToEnd = false,
                        modifier = Modifier.animateItem(),
                        backgroundContent = {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.16f))
                                    .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    ) {
                        AlertTimelineRow(
                            n = n,
                            serverUrl = state.serverUrl,
                            highlighted = n.id in freshIds,
                            lastInDay = isLastInDay,
                            onShowOnMap = onMapAction,
                            onClick = {
                                vm.inbox.markNotificationRead(n.id)
                                when (n.type) {
                                    "member_joined", "removed_from_group" -> vm.selectTab(SankaTab.GROUPS)
                                    "bubble_alert", "sos_alert", "speed_alert", "battery_alert", "inactivity_alert" -> {
                                        if (onMapAction != null) onMapAction()
                                        else {
                                            val loc = alertLocation(n)
                                            if (loc != null) {
                                                vm.focusOnCoordinate(loc.first, loc.second, 15.8)
                                                vm.selectTab(SankaTab.MAP)
                                            } else vm.selectTab(SankaTab.MAP)
                                        }
                                    }
                                }
                            },
                            onAccept = { n.data["invite_id"]?.let { vm.respondInviteFromInbox(it, accept = true) } },
                            onDecline = { n.data["invite_id"]?.let { vm.respondInviteFromInbox(it, accept = false) } },
                            onMessage = n.actor?.takeIf { n.type == "member_joined" }?.let { actor -> { vm.openChatWith(actor.userId) } },
                            onMarkRead = if (!n.read) ({ vm.inbox.markNotificationRead(n.id) }) else null,
                            onDelete = { confirmDelete = n }
                        )
                    }
                }
            }
        }
    }

    confirmDelete?.let { n ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete this alert?") },
            text = { Text("\"${n.body.ifBlank { n.title }}\" will be removed from your inbox.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    vm.inbox.deleteNotification(n.id) { vm.showError(it) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }

    if (confirmClearRead) {
        AlertDialog(
            onDismissRequest = { confirmClearRead = false },
            icon = { Icon(Icons.Rounded.DoneAll, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Clear read alerts?") },
            text = { Text("Alerts you've already seen will be removed from your inbox. Unread ones stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearRead = false
                    vm.inbox.clearNotifications(onlyRead = true) { vm.showError(it) }
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearRead = false }) { Text("Cancel") } }
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Clear all alerts?") },
            text = { Text("Clears your alert history. Pending group invites stay at the top of your Inbox until you respond.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearAll = false
                    vm.inbox.clearNotifications(onlyRead = false) { vm.showError(it) }
                }) { Text("Clear all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text("Cancel") } }
        )
    }
}

private data class AlertVisual(val icon: ImageVector, val color: Color)

@Composable
private fun alertVisual(n: NotificationDto): AlertVisual = when (n.type) {
    "group_invite" -> AlertVisual(Icons.Rounded.GroupAdd, SankaColors.parseHex(n.data["group_color"] ?: "", MaterialTheme.colorScheme.primary))
    "member_joined" -> AlertVisual(Icons.Rounded.PersonAdd, SankaColors.ActivityWalking)
    "removed_from_group" -> AlertVisual(Icons.Rounded.PersonRemove, MaterialTheme.colorScheme.error)
    "bubble_alert" -> AlertVisual(
        if (n.data["event_type"] == "exit") Icons.AutoMirrored.Rounded.Logout else Icons.Rounded.Radar,
        SankaColors.parseHex(n.data["bubble_color"] ?: "", SankaColors.ActivityDriving)
    )
    "sos_alert" -> AlertVisual(Icons.Rounded.Sos, Color(0xFFEA4335))
    "battery_alert" -> AlertVisual(Icons.Rounded.BatteryAlert, SankaColors.BatteryMedium)
    "inactivity_alert" -> AlertVisual(Icons.Rounded.Bedtime, SankaColors.GhostViolet)
    "speed_alert" -> AlertVisual(Icons.Rounded.Speed, Color(0xFFEA580C))
    else -> AlertVisual(Icons.Rounded.Notifications, MaterialTheme.colorScheme.primary)
}

private fun alertLocation(n: NotificationDto): Pair<Double, Double>? {
    val lat = n.data["latitude"]?.toDoubleOrNull() ?: return null
    val lng = n.data["longitude"]?.toDoubleOrNull() ?: return null
    return lat to lng
}

private fun alertTypeLabel(n: NotificationDto): String = when (n.type) {
    "group_invite" -> "Group invite"
    "member_joined" -> "New member"
    "removed_from_group" -> "Removed from group"
    "bubble_alert" -> if (n.data["event_type"] == "exit") "Left a place" else "Arrived at a place"
    "sos_alert" -> if (n.data["priority"] == "true") "Priority SOS" else "Emergency SOS"
    "battery_alert" -> "Low battery"
    "inactivity_alert" -> "Inactivity alert"
    "speed_alert" -> "High speed alert"
    else -> "Alert"
}

/** One alert on the timeline: time, a colored node on the rail, then the details card. */
@Composable
private fun AlertTimelineRow(
    n: NotificationDto,
    serverUrl: String,
    highlighted: Boolean,
    lastInDay: Boolean,
    onShowOnMap: (() -> Unit)?,
    onClick: () -> Unit,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onMessage: (() -> Unit)?,
    onMarkRead: (() -> Unit)?,
    onDelete: () -> Unit
) {
    val visual = alertVisual(n)
    val primary = MaterialTheme.colorScheme.primary
    val rail = MaterialTheme.colorScheme.outline
    val inviteStatus = n.data["status"]
    var menuOpen by remember { mutableStateOf(false) }
    val pendingInvite = n.type == "group_invite" && (inviteStatus.isNullOrBlank() || inviteStatus == "pending")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            // Opaque so the swipe-to-delete background never shows through.
            .background(MaterialTheme.colorScheme.background)
            .semantics {
                val actions = mutableListOf<CustomAccessibilityAction>()
                if (onMarkRead != null) actions += CustomAccessibilityAction("Mark as read") { onMarkRead(); true }
                if (pendingInvite) {
                    actions += CustomAccessibilityAction("Accept and share") { onAccept(); true }
                    actions += CustomAccessibilityAction("Decline invite") { onDecline(); true }
                }
                if (onShowOnMap != null) actions += CustomAccessibilityAction("Show on map") { onShowOnMap(); true }
                if (onMessage != null) actions += CustomAccessibilityAction("Say hi") { onMessage(); true }
                actions += CustomAccessibilityAction("Delete alert") { onDelete(); true }
                customActions = actions
            }
    ) {
        Text(
            chatClockTime(n.createdAt),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(54.dp).padding(top = 14.dp, end = 6.dp)
        )
        Box(Modifier.width(34.dp).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val x = size.width / 2
                val nodeY = 14.dp.toPx() + 13.dp.toPx()
                drawLine(rail, Offset(x, 0f), Offset(x, if (lastInDay) nodeY else size.height), strokeWidth = 2.dp.toPx())
            }
            Box(
                Modifier
                    .padding(top = 14.dp)
                    .align(Alignment.TopCenter)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(visual.color),
                contentAlignment = Alignment.Center
            ) {
                Icon(visual.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
            }
        }
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = if (highlighted) primary.copy(alpha = 0.06f).compositeOver(MaterialTheme.colorScheme.surface) else MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, if (highlighted) primary.copy(alpha = 0.30f) else MaterialTheme.colorScheme.outline),
            modifier = Modifier.weight(1f).padding(top = 6.dp, bottom = 6.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    n.actor?.let { actor ->
                        MemberAvatar(
                            displayName = actor.displayName,
                            colorHex = actor.avatarColor,
                            avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, actor.avatarUrl),
                            size = 36.dp
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                alertTypeLabel(n),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = visual.color,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                formatRelativeTime(n.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!n.read) {
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.size(8.dp).clip(CircleShape).background(SankaColors.PhotoPinRed))
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        Icons.Rounded.MoreHoriz,
                                        contentDescription = "More actions for alert",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    if (onMarkRead != null) {
                                        DropdownMenuItem(
                                            text = { Text("Mark as read") },
                                            leadingIcon = { Icon(Icons.Rounded.CheckCircle, contentDescription = null) },
                                            onClick = { menuOpen = false; onMarkRead() }
                                        )
                                    }
                                    if (pendingInvite) {
                                        DropdownMenuItem(
                                            text = { Text("Accept & Share") },
                                            leadingIcon = { Icon(Icons.Rounded.Check, contentDescription = null) },
                                            onClick = { menuOpen = false; onAccept() }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Decline") },
                                            leadingIcon = { Icon(Icons.Rounded.Close, contentDescription = null) },
                                            onClick = { menuOpen = false; onDecline() }
                                        )
                                    }
                                    if (onShowOnMap != null) {
                                        DropdownMenuItem(
                                            text = { Text("Show on map") },
                                            leadingIcon = { Icon(Icons.Rounded.Map, contentDescription = null) },
                                            onClick = { menuOpen = false; onShowOnMap() }
                                        )
                                    }
                                    if (onMessage != null) {
                                        DropdownMenuItem(
                                            text = { Text("Say hi") },
                                            leadingIcon = { Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null) },
                                            onClick = { menuOpen = false; onMessage() }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Delete alert", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { menuOpen = false; onDelete() }
                                    )
                                }
                            }
                        }
                        Text(n.body.ifBlank { n.title }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }

                // Detail chips: which group or place alert, and what happened
                val chips = buildList {
                    n.data["group_name"]?.takeIf { it.isNotBlank() }?.let { name ->
                        add(Triple(groupIconVector(n.data["group_icon"] ?: ""), name, SankaColors.parseHex(n.data["group_color"] ?: "", primary)))
                    }
                    if (n.type == "bubble_alert") {
                        val exit = n.data["event_type"] == "exit"
                        add(Triple(if (exit) Icons.AutoMirrored.Rounded.Logout else Icons.AutoMirrored.Rounded.Login, if (exit) "Left" else "Arrived", if (exit) SankaColors.BatteryMedium else SankaColors.ActivityWalking))
                        (n.data["bubble_name"] ?: n.title).takeIf { it.isNotBlank() }?.let { name ->
                            add(Triple(bubbleIconVector(n.data["bubble_icon"] ?: "pin"), name, SankaColors.parseHex(n.data["bubble_color"] ?: "", primary)))
                        }
                        if (n.data["bubble_scope"] == "personal") add(Triple(Icons.Rounded.Lock, "Personal alert", MaterialTheme.colorScheme.onSurfaceVariant))
                    }
                }
                if (chips.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        chips.forEach { (icon, text, color) -> DetailChip(icon, text, color) }
                    }
                }

                if (n.type == "group_invite") {
                    when (inviteStatus) {
                        null, "", "pending" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SankaSecondaryButton(text = "Decline", onClick = onDecline, modifier = Modifier.weight(1f))
                            SankaPrimaryButton(text = "Accept & Share", icon = Icons.Rounded.Check, onClick = onAccept, modifier = Modifier.weight(1f))
                        }
                        else -> StatusChip(
                            text = when (inviteStatus) {
                                "accepted" -> "Joined"
                                "declined" -> "Declined"
                                else -> "No longer available"
                            },
                            color = if (inviteStatus == "accepted") SankaColors.ActivityWalking else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (onMessage != null || onShowOnMap != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        onShowOnMap?.let { AlertAction(Icons.Rounded.Map, "Show on map", it) }
                        onMessage?.let { AlertAction(Icons.Rounded.ChatBubbleOutline, "Say hi", it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertAction(icon: ImageVector, text: String, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, primary.copy(alpha = 0.28f), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = primary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = primary)
    }
}

@Composable
private fun DetailChip(icon: ImageVector, text: String, color: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
        }
    }
}
@Composable
private fun StatusChip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f))
    ) {
        Text(text, color = color, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

/** Friendly empty state with a gently floating icon. */
@Composable
fun InboxEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    iconSize: Dp = 28.dp
) {
    val float = rememberInfiniteTransition(label = "emptyFloat")
    val dy by float.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "emptyDy"
    )
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer { translationY = dy * density }
                .size(72.dp)
                .clip(CircleShape)
                .background(primary.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = primary, modifier = Modifier.size(iconSize))
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            SankaPrimaryButton(text = actionLabel, icon = Icons.Rounded.AddComment, onClick = onAction)
        }
        Spacer(Modifier.height(LocalBottomBarClearance.current / 2))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewChatSheet(
    contacts: List<ChatPeerDto>,
    serverUrl: String,
    onPick: (ChatPeerDto) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(contacts, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) contacts else contacts.filter {
            it.displayName.lowercase().contains(q) || it.username.lowercase().contains(q)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("New chat", style = MaterialTheme.typography.titleLarge)
            Text(
                "People who share a group with you",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            if (contacts.size > 6) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search name or @username") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
            }
            if (contacts.isEmpty()) {
                InboxEmptyState(
                    icon = Icons.Rounded.Groups,
                    title = "No group mates yet",
                    message = "Create or join a group first, then you can message its members here.",
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { it.userId }) { peer ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPick(peer) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            MemberAvatar(
                                displayName = peer.displayName,
                                colorHex = peer.avatarColor,
                                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, peer.avatarUrl),
                                size = 40.dp
                            )
                            Column(Modifier.weight(1f)) {
                                Text(peer.displayName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "@${peer.username}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
