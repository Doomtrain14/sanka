package com.sanka.app.ui.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ChatMessageDto
import com.sanka.app.data.model.ChatPeerDto
import com.sanka.app.data.repo.InboxState
import com.sanka.app.data.repo.PendingChatMessage
import com.sanka.app.data.repo.chatClockTime
import com.sanka.app.data.repo.chatDayLabel
import com.sanka.app.data.repo.isSameChatCluster
import com.sanka.app.data.repo.isSeenByPeer
import com.sanka.app.data.repo.needsDaySeparator
import com.sanka.app.data.repo.parseServerInstant
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.MemberAvatar
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

private sealed interface ChatRow {
    val key: String

    data class Day(val label: String, override val key: String) : ChatRow
    data class Message(
        val msg: ChatMessageDto,
        val mine: Boolean,
        val clusterTop: Boolean,
        val clusterBottom: Boolean,
        val receipt: String?
    ) : ChatRow {
        override val key: String get() = msg.id
    }
    data class Pending(val pending: PendingChatMessage, val clusterTop: Boolean) : ChatRow {
        override val key: String get() = "pending-" + pending.clientId
    }
    data object Typing : ChatRow {
        override val key: String = "typing"
    }
}

private fun buildChatRows(
    messages: List<ChatMessageDto>,
    pending: List<PendingChatMessage>,
    myId: String?,
    peerLastReadAt: String?,
    peerTyping: Boolean
): List<ChatRow> {
    val rows = ArrayList<ChatRow>(messages.size + pending.size + 8)
    val myNewest = messages.lastOrNull { it.senderId == myId }
    messages.forEachIndexed { i, cur ->
        val prev = messages.getOrNull(i - 1)
        val next = messages.getOrNull(i + 1)
        val daySep = needsDaySeparator(prev, cur)
        if (daySep) {
            val label = parseServerInstant(cur.createdAt)?.let { chatDayLabel(it) } ?: ""
            if (label.isNotBlank()) rows += ChatRow.Day(label, "day-" + cur.id)
        }
        val mine = cur.senderId == myId
        val clusterTop = daySep || !isSameChatCluster(prev, cur)
        val clusterBottom = next == null || needsDaySeparator(cur, next) || !isSameChatCluster(cur, next)
        val receipt = if (mine && cur.id == myNewest?.id && pending.isEmpty()) {
            if (isSeenByPeer(cur, peerLastReadAt)) "Seen" else "Sent"
        } else null
        rows += ChatRow.Message(cur, mine, clusterTop, clusterBottom || receipt != null, receipt)
    }
    pending.forEachIndexed { i, p ->
        val lastMine = messages.lastOrNull()?.senderId == myId
        rows += ChatRow.Pending(p, clusterTop = i == 0 && !lastMine)
    }
    if (peerTyping) rows += ChatRow.Typing
    return rows
}

/** Full conversation with a group mate. [onBack] is null in the tablet two-pane layout. */
@Composable
fun ChatConversation(
    threadId: String,
    state: SankaUiState,
    inbox: InboxState,
    vm: SankaViewModel,
    onBack: (() -> Unit)?
) {
    val thread = inbox.thread(threadId)
    val conv = inbox.conversation(threadId)
    val peer = thread?.peer
    val myId = state.currentUser?.id
    val peerTyping = inbox.isPeerTyping(threadId)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(threadId, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.inbox.openConversation(threadId)
                Lifecycle.Event.ON_PAUSE -> if (vm.inbox.visibleThreadId == threadId) vm.inbox.visibleThreadId = null
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.inbox.closeConversation(threadId)
        }
    }
    if (onBack != null) BackHandler(onBack = onBack)

    val rows = remember(conv.messages, conv.pending, myId, conv.peerLastReadAt, peerTyping) {
        buildChatRows(conv.messages, conv.pending, myId, conv.peerLastReadAt ?: thread?.peerLastReadAt, peerTyping)
    }
    val displayRows = remember(rows) { rows.asReversed() }
    // Only messages that arrive after the first load animate in.
    val initialIds = remember(threadId, conv.loadedOnce) { conv.messages.map { it.id }.toHashSet() }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmDeleteMessage by remember { mutableStateOf<String?>(null) }
    confirmDeleteMessage?.let { messageId ->
        AlertDialog(
            onDismissRequest = { confirmDeleteMessage = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete message?") },
            text = { Text("It will be removed for both of you.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteMessage = null
                    vm.inbox.deleteMessage(threadId, messageId) { vm.showError(it) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteMessage = null }) { Text("Cancel") } }
        )
    }
    if (confirmRemove) {
        RemoveChatDialog(
            peerName = peer?.displayName?.ifBlank { peer.username } ?: "this person",
            onConfirm = {
                confirmRemove = false
                vm.removeChat(threadId)
            },
            onDismiss = { confirmRemove = false }
        )
    }

    LaunchedEffect(listState, threadId) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= listState.layoutInfo.totalItemsCount - 4 && listState.layoutInfo.totalItemsCount > 10 }
            .collect { vm.inbox.loadOlder(threadId) }
    }
    val newestKey = displayRows.firstOrNull()?.key
    LaunchedEffect(newestKey) {
        if (listState.firstVisibleItemIndex <= 2) listState.animateScrollToItem(0)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        ChatHeader(
            peer = peer,
            serverUrl = state.serverUrl,
            typing = peerTyping,
            connected = inbox.connected,
            onBack = onBack,
            standalone = onBack != null,
            onRemove = { confirmRemove = true }
        )

        AnimatedVisibility(
            visible = conv.error != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(conv.error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.inbox.clearConversationError(threadId) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (conv.messages.isEmpty() && conv.pending.isEmpty()) {
                Crossfade(targetState = conv.loading && !conv.loadedOnce, label = "chatEmpty") { loading ->
                    if (loading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                        }
                    } else {
                        InboxEmptyState(
                            icon = Icons.Rounded.WavingHand,
                            title = "Say hi to ${peer?.displayName?.ifBlank { null } ?: "your group mate"}",
                            message = "Messages are private between the two of you.",
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val maxBubble = maxWidth * 0.76f
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        items(displayRows, key = { it.key }) { row ->
                            when (row) {
                                is ChatRow.Day -> DaySeparator(row.label, Modifier.animateItem())
                                is ChatRow.Message -> MessageBubbleRow(
                                    row = row,
                                    peer = peer,
                                    serverUrl = state.serverUrl,
                                    maxBubble = maxBubble,
                                    animateIn = row.msg.id !in initialIds,
                                    onDelete = { confirmDeleteMessage = row.msg.id },
                                    modifier = Modifier.animateItem()
                                )
                                is ChatRow.Pending -> PendingBubbleRow(
                                    pending = row.pending,
                                    clusterTop = row.clusterTop,
                                    maxBubble = maxBubble,
                                    onRetry = { vm.inbox.retry(threadId, row.pending.clientId) },
                                    onDiscard = { vm.inbox.discardPending(threadId, row.pending.clientId) },
                                    modifier = Modifier.animateItem()
                                )
                                ChatRow.Typing -> TypingBubble(peer, state.serverUrl, Modifier.animateItem())
                            }
                        }
                        if (conv.loadingOlder) {
                            item(key = "older-loading") {
                                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (conv.canSend && (thread?.canSend != false)) {
            ChatComposer(
                onTyping = { typing -> vm.inbox.setTyping(threadId, typing) },
                onSend = { text ->
                    vm.inbox.send(threadId, text)
                    scope.launch { listState.animateScrollToItem(0) }
                }
            )
        } else {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "You can't reply because you no longer share a group with ${peer?.displayName ?: "this person"}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatHeader(
    peer: ChatPeerDto?,
    serverUrl: String,
    typing: Boolean,
    connected: Boolean,
    onBack: (() -> Unit)?,
    standalone: Boolean,
    onRemove: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
      Column {
        Row(
            modifier = Modifier
                .then(if (standalone) Modifier.statusBarsPadding() else Modifier)
                .height(60.dp)
                .padding(start = if (onBack != null) 4.dp else 14.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
            }
            if (peer != null) {
                MemberAvatar(
                    displayName = peer.displayName,
                    colorHex = peer.avatarColor,
                    avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, peer.avatarUrl),
                    size = 38.dp
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    peer?.displayName?.ifBlank { peer.username } ?: "Chat",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Crossfade(
                    targetState = when {
                        typing -> 0
                        !connected -> 1
                        else -> 2
                    },
                    label = "chatSubtitle"
                ) { mode ->
                    when (mode) {
                        0 -> Row(verticalAlignment = Alignment.CenterVertically) {
                            TypingDots(color = MaterialTheme.colorScheme.primary, dotSize = 5.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("typing…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        1 -> Text("Connecting…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> Text(
                            peer?.username?.let { "@$it" } ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Icon(
                Icons.Rounded.Lock,
                contentDescription = "Private conversation",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Remove conversation", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuOpen = false
                            onRemove()
                        }
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
      }
    }
}

@Composable
private fun DaySeparator(label: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
    }
}

private fun bubbleShape(mine: Boolean, clusterTop: Boolean, clusterBottom: Boolean): RoundedCornerShape {
    val big = 18.dp
    val small = 5.dp
    val sideTop = if (clusterTop) big else small
    // The newest bubble of a cluster gets the tightest corner, like a speech-bubble tail.
    val sideBottom = if (clusterBottom) 4.dp else small
    return if (mine) {
        RoundedCornerShape(topStart = big, topEnd = sideTop, bottomEnd = sideBottom, bottomStart = big)
    } else {
        RoundedCornerShape(topStart = sideTop, topEnd = big, bottomEnd = big, bottomStart = sideBottom)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubbleRow(
    row: ChatRow.Message,
    peer: ChatPeerDto?,
    serverUrl: String,
    maxBubble: androidx.compose.ui.unit.Dp,
    animateIn: Boolean,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    val visibleState = remember(row.msg.id) { MutableTransitionState(!animateIn).apply { targetState = true } }
    val primary = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (row.clusterTop) 8.dp else 2.dp),
        horizontalAlignment = if (row.mine) Alignment.End else Alignment.Start
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.86f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
            ) + slideInVertically(tween(220)) { it / 3 }
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                if (!row.mine) {
                    if (row.clusterBottom && peer != null) {
                        MemberAvatar(
                            displayName = peer.displayName,
                            colorHex = peer.avatarColor,
                            avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, peer.avatarUrl),
                            size = 26.dp
                        )
                    } else {
                        Spacer(Modifier.width(34.dp))
                    }
                    Spacer(Modifier.width(2.dp))
                }
                Box {
                    Surface(
                        shape = bubbleShape(row.mine, row.clusterTop, row.clusterBottom),
                        color = if (row.mine) primary else MaterialTheme.colorScheme.surface,
                        border = if (row.mine) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .widthIn(max = maxBubble)
                            .clip(bubbleShape(row.mine, row.clusterTop, row.clusterBottom))
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    menuOpen = true
                                }
                            )
                    ) {
                        Text(
                            row.msg.body,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (row.mine) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Copy") },
                            leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                            onClick = {
                                clipboard.setText(AnnotatedString(row.msg.body))
                                menuOpen = false
                            }
                        )
                        if (row.mine) {
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuOpen = false
                                    onDelete()
                                }
                            )
                        }
                    }
                }
            }
        }
        if (row.clusterBottom) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 3.dp, start = if (row.mine) 0.dp else 40.dp, end = 4.dp)
            ) {
                Text(
                    chatClockTime(row.msg.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (row.receipt != null) {
                    val seen = row.receipt == "Seen"
                    val tint by animateColorAsState(if (seen) primary else MaterialTheme.colorScheme.onSurfaceVariant, label = "receipt")
                    Text(" · ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(
                        if (seen) Icons.Rounded.DoneAll else Icons.Rounded.Done,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(row.receipt, style = MaterialTheme.typography.labelSmall, color = tint)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PendingBubbleRow(
    pending: PendingChatMessage,
    clusterTop: Boolean,
    maxBubble: androidx.compose.ui.unit.Dp,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    Column(
        modifier = modifier.fillMaxWidth().padding(top = if (clusterTop) 8.dp else 2.dp),
        horizontalAlignment = Alignment.End
    ) {
        Box {
            Surface(
                shape = bubbleShape(mine = true, clusterTop = clusterTop, clusterBottom = true),
                color = if (pending.failed) error.copy(alpha = 0.14f) else primary.copy(alpha = 0.62f),
                border = if (pending.failed) BorderStroke(1.dp, error.copy(alpha = 0.5f)) else null,
                modifier = Modifier
                    .widthIn(max = maxBubble)
                    .clip(bubbleShape(mine = true, clusterTop = clusterTop, clusterBottom = true))
                    .combinedClickable(
                        onClick = { if (pending.failed) onRetry() },
                        onLongClick = { menuOpen = true }
                    )
            ) {
                Text(
                    pending.body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (pending.failed) MaterialTheme.colorScheme.onSurface else Color.White,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Retry") }, leadingIcon = { Icon(Icons.Rounded.Refresh, null) }, onClick = {
                    menuOpen = false
                    onRetry()
                })
                DropdownMenuItem(text = { Text("Discard") }, leadingIcon = { Icon(Icons.Rounded.Close, null) }, onClick = {
                    menuOpen = false
                    onDiscard()
                })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp, end = 4.dp)) {
            if (pending.failed) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = error, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("Not sent · Tap to retry", style = MaterialTheme.typography.labelSmall, color = error)
            } else {
                Icon(Icons.Rounded.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
                Text("Sending…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TypingBubble(peer: ChatPeerDto?, serverUrl: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
        if (peer != null) {
            MemberAvatar(
                displayName = peer.displayName,
                colorHex = peer.avatarColor,
                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, peer.avatarUrl),
                size = 26.dp
            )
            Spacer(Modifier.width(2.dp))
        }
        Surface(
            shape = bubbleShape(mine = false, clusterTop = true, clusterBottom = true),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                TypingDots(color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Three bouncing dots. */
@Composable
fun TypingDots(color: Color, dotSize: androidx.compose.ui.unit.Dp = 7.dp) {
    val transition = rememberInfiniteTransition(label = "typingDots")
    Row(horizontalArrangement = Arrangement.spacedBy(dotSize * 0.55f), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val phase by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 900, delayMillis = 0, easing = androidx.compose.animation.core.LinearEasing),
                    repeatMode = RepeatMode.Restart,
                    initialStartOffset = androidx.compose.animation.core.StartOffset(i * 150)
                ),
                label = "dot$i"
            )
            val lift = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
            Box(
                Modifier
                    .graphicsLayer { translationY = -lift * dotSize.toPx() * 0.6f }
                    .size(dotSize)
                    .alpha(0.45f + 0.55f * lift)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
private fun ChatComposer(onTyping: (Boolean) -> Unit, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val haptics = LocalHapticFeedback.current
    val canSend = text.isNotBlank()
    val primary = MaterialTheme.colorScheme.primary
    val sendScale by animateFloatAsState(
        targetValue = if (canSend) 1f else 0.88f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "sendScale"
    )
    val sendColor by animateColorAsState(if (canSend) primary else MaterialTheme.colorScheme.surfaceVariant, label = "sendColor")

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
      Column {
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
        Row(
            // One bottom inset: the keyboard when it's open, otherwise the navigation bar.
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp)
            ) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) {
                        Text("Message", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = {
                            if (it.length <= 2000) {
                                text = it
                                onTyping(it.isNotBlank())
                            }
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(primary),
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                onClick = {
                    if (canSend) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSend(text)
                        text = ""
                    }
                },
                enabled = canSend,
                shape = CircleShape,
                color = sendColor,
                modifier = Modifier.size(44.dp).scale(sendScale)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        tint = if (canSend) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp).padding(start = 2.dp)
                    )
                }
            }
        }
      }
    }
}
