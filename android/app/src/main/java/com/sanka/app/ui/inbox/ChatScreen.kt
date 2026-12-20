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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ChatMessageDto
import com.sanka.app.data.model.ChatPeerDto
import com.sanka.app.data.model.ChatThreadDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.data.repo.InboxState
import com.sanka.app.data.repo.PendingChatMessage
import com.sanka.app.data.repo.chatClockTime
import com.sanka.app.data.repo.chatDayLabel
import com.sanka.app.data.repo.chatReactionChoices
import com.sanka.app.data.repo.groupSender
import com.sanka.app.data.repo.isSameChatCluster
import com.sanka.app.data.repo.isSeenByPeer
import com.sanka.app.data.repo.myReaction
import com.sanka.app.data.repo.needsDaySeparator
import com.sanka.app.data.repo.parseServerInstant
import com.sanka.app.data.repo.toggleReaction
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.theme.SankaColors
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
    peerTyping: Boolean,
    isGroup: Boolean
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
        val receipt = if (!isGroup && mine && cur.id == myNewest?.id && pending.isEmpty()) {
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

private sealed interface ActiveChatAction {
    val bubbleRect: Rect
    data class Message(val row: ChatRow.Message, override val bubbleRect: Rect) : ActiveChatAction
    data class Pending(val pending: PendingChatMessage, val clusterTop: Boolean, override val bubbleRect: Rect) : ActiveChatAction
}

internal data class AnchoredOverlayPlacement(
    val pillOffset: IntOffset?,
    val cardOffset: IntOffset
)

internal fun computeAnchoredOverlayPlacement(
    bubbleRect: Rect,
    containerSize: IntSize,
    mine: Boolean,
    pillSize: IntSize?,
    cardSize: IntSize,
    marginPx: Int,
    gapPx: Int
): AnchoredOverlayPlacement {
    val containerW = containerSize.width
    val containerH = containerSize.height
    val topEdge = marginPx
    val bottomEdge = (containerH - marginPx).coerceAtLeast(topEdge)

    fun clampX(w: Int): Int {
        val raw = if (mine) bubbleRect.right.roundToInt() - w else bubbleRect.left.roundToInt()
        val maxX = containerW - w - marginPx
        return if (maxX < marginPx) ((containerW - w) / 2).coerceAtLeast(0)
        else raw.coerceIn(marginPx, maxX)
    }

    val bubbleTop = bubbleRect.top.roundToInt()
    val bubbleBottom = bubbleRect.bottom.roundToInt()

    val cardW = cardSize.width
    val cardH = cardSize.height
    val cardX = clampX(cardW)

    if (pillSize == null) {
        val belowY = bubbleBottom + gapPx
        val aboveY = bubbleTop - gapPx - cardH
        val cardY = when {
            belowY + cardH <= bottomEdge -> belowY.coerceAtLeast(topEdge)
            aboveY >= topEdge -> aboveY.coerceAtMost((bottomEdge - cardH).coerceAtLeast(topEdge))
            else -> (bottomEdge - cardH).coerceAtLeast(topEdge)
        }
        return AnchoredOverlayPlacement(
            pillOffset = null,
            cardOffset = IntOffset(cardX, cardY)
        )
    }

    val pillW = pillSize.width
    val pillH = pillSize.height
    val pillX = clampX(pillW)

    val pillAboveY = bubbleTop - gapPx - pillH
    val cardBelowY = bubbleBottom + gapPx
    val pillFitsAbove = pillAboveY >= topEdge && pillAboveY + pillH <= bottomEdge
    val cardFitsBelow = cardBelowY >= topEdge && cardBelowY + cardH <= bottomEdge

    val (pillY, cardY) = when {
        pillFitsAbove && cardFitsBelow -> pillAboveY to cardBelowY
        pillFitsAbove && !cardFitsBelow -> {
            val stackedCardY = pillAboveY - gapPx - cardH
            if (stackedCardY >= topEdge) {
                pillAboveY to stackedCardY
            } else {
                val bottomCardY = (bottomEdge - cardH).coerceAtLeast(topEdge)
                if (pillAboveY + pillH + gapPx <= bottomCardY) {
                    pillAboveY to bottomCardY
                } else {
                    val stackedPillY = (bottomCardY - gapPx - pillH).coerceAtLeast(topEdge)
                    stackedPillY to bottomCardY
                }
            }
        }
        !pillFitsAbove && cardFitsBelow -> {
            val pillBelowY = bubbleBottom + gapPx
            val stackedCardBelowY = pillBelowY + pillH + gapPx
            if (stackedCardBelowY + cardH <= bottomEdge) {
                pillBelowY to stackedCardBelowY
            } else if (topEdge + pillH + gapPx <= cardBelowY) {
                topEdge to cardBelowY
            } else {
                val bottomCardY = (bottomEdge - cardH).coerceAtLeast(topEdge)
                val stackedPillY = (bottomCardY - gapPx - pillH).coerceAtLeast(topEdge)
                stackedPillY to bottomCardY
            }
        }
        else -> {
            val bottomCardY = (bottomEdge - cardH).coerceAtLeast(topEdge)
            val stackedPillY = (bottomCardY - gapPx - pillH).coerceAtLeast(topEdge)
            stackedPillY to bottomCardY
        }
    }

    return AnchoredOverlayPlacement(
        pillOffset = IntOffset(pillX, pillY),
        cardOffset = IntOffset(cardX, cardY)
    )
}

/** [onBack] is null in the tablet two-pane layout. */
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
    val isGroup = thread?.isGroup == true
    val canSend = conv.canSend && thread?.canSend == true
    val myId = state.currentUser?.id
    val peerTyping = inbox.isPeerTyping(threadId)
    val clipboard = LocalClipboardManager.current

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

    val readAt = conv.peerLastReadAt ?: thread?.peerLastReadAt
    val rows = remember(conv.messages, conv.pending, myId, readAt, peerTyping, isGroup) {
        buildChatRows(conv.messages, conv.pending, myId, readAt, peerTyping, isGroup)
    }
    val displayRows = remember(rows) { rows.asReversed() }
    val membersById = remember(state.displayMembers) { state.displayMembers.associateBy { it.userId } }
    val contactsById = remember(inbox.contacts) { inbox.contacts.associateBy { it.userId } }
    // Only messages that arrive after the first load animate in.
    val initialIds = remember(threadId, conv.loadedOnce) { conv.messages.map { it.id }.toHashSet() }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmDeleteMessage by remember { mutableStateOf<String?>(null) }
    var activeAction by remember(threadId) { mutableStateOf<ActiveChatAction?>(null) }
    var containerOrigin by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    fun bubbleRectInContainer(coords: LayoutCoordinates?): Rect {
        val attached = coords?.takeIf { it.isAttached }
        if (attached != null) {
            return attached.boundsInRoot().translate(-containerOrigin.x, -containerOrigin.y)
        }
        val cx = containerSize.width / 2f
        val cy = containerSize.height / 2f
        return Rect(cx - 80f, cy - 24f, cx + 80f, cy + 24f)
    }
    val currentAction = when (val a = activeAction) {
        is ActiveChatAction.Message -> rows.filterIsInstance<ChatRow.Message>()
            .firstOrNull { it.msg.id == a.row.msg.id }
            ?.let { ActiveChatAction.Message(it, a.bubbleRect) }
        is ActiveChatAction.Pending -> conv.pending
            .firstOrNull { it.clientId == a.pending.clientId }
            ?.let { ActiveChatAction.Pending(it, a.clusterTop, a.bubbleRect) }
        null -> null
    }
    LaunchedEffect(currentAction) {
        if (activeAction != null && currentAction == null) activeAction = null
    }

    if (onBack != null) BackHandler(onBack = onBack)
    BackHandler(enabled = currentAction != null) { activeAction = null }

    confirmDeleteMessage?.let { messageId ->
        AlertDialog(
            onDismissRequest = { confirmDeleteMessage = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete message?") },
            text = { Text(if (isGroup) "It will be removed for everyone in the group." else "It will be removed for both of you.") },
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
            isGroup = isGroup,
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
        if (currentAction == null && listState.firstVisibleItemIndex <= 2) listState.animateScrollToItem(0)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        ChatHeader(
            thread = thread,
            serverUrl = state.serverUrl,
            typing = peerTyping,
            connected = inbox.connected,
            onBack = onBack,
            standalone = onBack != null,
            onMute = { muted -> vm.inbox.setMuted(threadId, muted, vm::showError) },
            onRemove = { confirmRemove = true }
        )
        if (thread == null) {
            if (conv.error != null) {
                InboxEmptyState(
                    icon = Icons.Rounded.ErrorOutline,
                    title = "Couldn't open chat",
                    message = conv.error,
                    actionLabel = "Retry",
                    onAction = { vm.inbox.openConversation(threadId) },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                }
            }
        } else {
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

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        containerOrigin = coords.positionInRoot()
                        containerSize = coords.size
                    }
            ) {
                if (conv.messages.isEmpty() && conv.pending.isEmpty()) {
                    Crossfade(targetState = conv.loading && !conv.loadedOnce, label = "chatEmpty") { loading ->
                        if (loading) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                            }
                        } else {
                            InboxEmptyState(
                                icon = Icons.Rounded.WavingHand,
                                title = if (isGroup) "Start the group chat" else "Say hi to ${peer?.displayName?.ifBlank { null } ?: "your group mate"}",
                                message = if (isGroup) "Everyone in ${thread.peer.displayName} can see messages here." else "Messages are private between the two of you.",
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
                            userScrollEnabled = currentAction == null,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                        ) {
                            items(displayRows, key = { it.key }) { row ->
                                when (row) {
                                    is ChatRow.Day -> DaySeparator(row.label, Modifier.animateItem())
                                    is ChatRow.Message -> MessageBubbleRow(
                                        row = row,
                                        thread = thread,
                                        myId = myId,
                                        canReact = canSend,
                                        senderAvatar = if (row.mine) null else resolveSenderAvatar(
                                            msg = row.msg,
                                            thread = thread,
                                            membersById = membersById,
                                            contactsById = contactsById,
                                            serverUrl = state.serverUrl
                                        ),
                                        maxBubble = maxBubble,
                                        animateIn = row.msg.id !in initialIds,
                                        onLongPress = { coords ->
                                            activeAction = ActiveChatAction.Message(row, bubbleRectInContainer(coords))
                                        },
                                        onReact = { emoji ->
                                            vm.inbox.setReaction(threadId, row.msg.id, row.msg.toggleReaction(myId, emoji), vm::showError)
                                        },
                                        modifier = Modifier.animateItem()
                                    )
                                    is ChatRow.Pending -> PendingBubbleRow(
                                        pending = row.pending,
                                        clusterTop = row.clusterTop,
                                        maxBubble = maxBubble,
                                        onRetry = { vm.inbox.retry(threadId, row.pending.clientId) },
                                        onLongPress = { coords ->
                                            activeAction = ActiveChatAction.Pending(
                                                row.pending,
                                                row.clusterTop,
                                                bubbleRectInContainer(coords)
                                            )
                                        },
                                        modifier = Modifier.animateItem()
                                    )
                                    ChatRow.Typing -> TypingBubble(peer.takeUnless { isGroup }, state.serverUrl, Modifier.animateItem())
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

                // In-tree overlay inside the messages-area Box (above ChatComposer in the same Activity Window — zero Dialog/Popup so the keyboard stays open).
                androidx.compose.animation.AnimatedVisibility(
                    visible = currentAction != null,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(120)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    var lastAction by remember { mutableStateOf(currentAction) }
                    if (currentAction != null) lastAction = currentAction
                    val displayed = lastAction ?: return@AnimatedVisibility
                    ChatActionOverlay(
                        action = displayed,
                        myId = myId,
                        canReact = canSend,
                        onReact = { msg, emoji ->
                            vm.inbox.setReaction(threadId, msg.id, msg.toggleReaction(myId, emoji), vm::showError)
                        },
                        onCopy = { body -> clipboard.setText(AnnotatedString(body)) },
                        onDelete = { msgId -> confirmDeleteMessage = msgId },
                        onRetry = { clientId -> vm.inbox.retry(threadId, clientId) },
                        onDiscard = { clientId -> vm.inbox.discardPending(threadId, clientId) },
                        onDismiss = { activeAction = null }
                    )
                }
            }

            if (canSend) {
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
                            if (isGroup) "You can't send messages to this group."
                            else "You can't reply because you no longer share a group with ${peer?.displayName ?: "this person"}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatHeader(
    thread: ChatThreadDto?,
    serverUrl: String,
    typing: Boolean,
    connected: Boolean,
    onBack: (() -> Unit)?,
    standalone: Boolean,
    onMute: (Boolean) -> Unit,
    onRemove: () -> Unit
) {
    val peer = thread?.peer
    val isGroup = thread?.isGroup == true
    val muted = thread?.muted == true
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
            if (thread != null) {
                ChatAvatar(thread, serverUrl, 38.dp)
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
                            Text(if (isGroup) "Someone is typing…" else "typing…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        1 -> Text("Connecting…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> Text(
                            if (isGroup) "Group chat" else peer?.username?.takeIf { it.isNotBlank() }?.let { "Direct · @$it" } ?: "Direct message",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (thread == null) return@Row
            if (muted || !isGroup) {
                Icon(
                    if (muted) Icons.Rounded.NotificationsOff else Icons.Rounded.Lock,
                    contentDescription = if (muted) "Muted" else "Private conversation",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (muted) "Unmute notifications" else "Mute notifications") },
                        leadingIcon = { Icon(if (muted) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onMute(!muted)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (isGroup) "Clear history" else "Remove conversation", color = MaterialTheme.colorScheme.error) },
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

private val ChatAvatarSlot = 28.dp
private val ChatAvatarGap = 6.dp
private val ChatLeadingIndent = ChatAvatarSlot + ChatAvatarGap

private data class SenderAvatarInfo(
    val displayName: String,
    val colorHex: String,
    val avatarFullUrl: String?
)

private fun resolveSenderAvatar(
    msg: ChatMessageDto,
    thread: ChatThreadDto,
    membersById: Map<String, GroupMemberLiveDto>,
    contactsById: Map<String, ChatPeerDto>,
    serverUrl: String
): SenderAvatarInfo {
    if (thread.isGroup) {
        val member = membersById[msg.senderId]
        val contact = contactsById[msg.senderId]
        val name = msg.senderName?.takeIf { it.isNotBlank() }
            ?: member?.displayName?.takeIf { it.isNotBlank() }
            ?: contact?.displayName?.takeIf { it.isNotBlank() }
            ?: contact?.username?.takeIf { it.isNotBlank() }
            ?: msg.groupSender()
        val color = msg.senderAvatarColor?.takeIf { it.isNotBlank() }
            ?: member?.avatarColor?.takeIf { it.isNotBlank() }
            ?: contact?.avatarColor?.takeIf { it.isNotBlank() }
            ?: "#448AFF"
        val rawUrl = msg.senderAvatarUrl?.takeIf { it.isNotBlank() }
            ?: member?.avatarUrl?.takeIf { it.isNotBlank() }
            ?: contact?.avatarUrl?.takeIf { it.isNotBlank() }
        return SenderAvatarInfo(
            displayName = name,
            colorHex = color,
            avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, rawUrl)
        )
    }
    val name = thread.peer.displayName.ifBlank { thread.peer.username }.ifBlank { msg.groupSender() }
    val color = thread.peer.avatarColor.takeIf { it.isNotBlank() }
        ?: msg.senderAvatarColor?.takeIf { it.isNotBlank() }
        ?: "#448AFF"
    val rawUrl = thread.peer.avatarUrl?.takeIf { it.isNotBlank() }
        ?: msg.senderAvatarUrl?.takeIf { it.isNotBlank() }
    return SenderAvatarInfo(
        displayName = name,
        colorHex = color,
        avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, rawUrl)
    )
}

/** Exact-width compact chat avatar with no pulse padding so consecutive cluster bubbles never shift. */
@Composable
private fun ChatSenderAvatar(
    displayName: String,
    colorHex: String,
    avatarFullUrl: String?,
    size: Dp = ChatAvatarSlot
) {
    val bgColor = SankaColors.parseHex(colorHex)
    val initials = displayName.trim()
        .split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "?" }

    var loadedBitmap by remember(avatarFullUrl) { mutableStateOf(AvatarImageCache.getCached(avatarFullUrl)) }
    LaunchedEffect(avatarFullUrl) {
        loadedBitmap = if (!avatarFullUrl.isNullOrBlank()) AvatarImageCache.load(avatarFullUrl) else null
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        val bmp = loadedBitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape)
            )
        } else {
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.38f).coerceIn(10f, 16f).sp,
                maxLines = 1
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
    thread: ChatThreadDto,
    myId: String?,
    canReact: Boolean,
    senderAvatar: SenderAvatarInfo?,
    maxBubble: Dp,
    animateIn: Boolean,
    onLongPress: (LayoutCoordinates?) -> Unit,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val visibleState = remember(row.msg.id) { MutableTransitionState(!animateIn).apply { targetState = true } }
    val primary = MaterialTheme.colorScheme.primary
    val selectedReaction = row.msg.myReaction(myId)
    val hasReactions = !row.msg.reactions.isNullOrEmpty()
    val indent = if (row.mine) 0.dp else ChatLeadingIndent
    var bubbleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (row.clusterTop) 8.dp else 2.dp),
        horizontalAlignment = if (row.mine) Alignment.End else Alignment.Start
    ) {
        if (thread.isGroup && !row.mine && row.clusterTop) {
            Text(
                senderAvatar?.displayName ?: row.msg.groupSender(),
                color = primary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = maxBubble).padding(start = indent, bottom = 3.dp)
            )
        }
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.86f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
            ) + slideInVertically(tween(220)) { it / 3 }
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                if (!row.mine) {
                    if (row.clusterBottom) {
                        ChatSenderAvatar(
                            displayName = senderAvatar?.displayName ?: row.msg.groupSender(),
                            colorHex = senderAvatar?.colorHex ?: "#448AFF",
                            avatarFullUrl = senderAvatar?.avatarFullUrl,
                            size = ChatAvatarSlot
                        )
                    } else {
                        Spacer(Modifier.width(ChatAvatarSlot))
                    }
                    Spacer(Modifier.width(ChatAvatarGap))
                }
                Box {
                    Surface(
                        shape = bubbleShape(row.mine, row.clusterTop, row.clusterBottom),
                        color = if (row.mine) primary else MaterialTheme.colorScheme.surface,
                        border = if (row.mine) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .align(if (row.mine) Alignment.TopEnd else Alignment.TopStart)
                            .widthIn(max = maxBubble)
                            .onGloballyPositioned { bubbleCoords = it }
                            .clip(bubbleShape(row.mine, row.clusterTop, row.clusterBottom))
                            .combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLongPress(bubbleCoords)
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
                    if (hasReactions) {
                        OverlaidReactionBadge(
                            message = row.msg,
                            selectedReaction = selectedReaction,
                            enabled = canReact,
                            onReact = onReact,
                            modifier = Modifier
                                .align(if (row.mine) Alignment.BottomStart else Alignment.BottomEnd)
                                .offset(x = if (row.mine) (-4).dp else 4.dp, y = 10.dp)
                        )
                    }
                }
            }
        }
        if (hasReactions) {
            Spacer(Modifier.height(14.dp))
        }
        if (row.clusterBottom) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 3.dp, start = indent, end = 4.dp)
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

@Composable
private fun ChatActionOverlay(
    action: ActiveChatAction,
    myId: String?,
    canReact: Boolean,
    onReact: (ChatMessageDto, String) -> Unit,
    onCopy: (String) -> Unit,
    onDelete: (String) -> Unit,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val marginPx = with(density) { 12.dp.roundToPx() }
    val gapPx = with(density) { 8.dp.roundToPx() }
    val mine = when (action) {
        is ActiveChatAction.Message -> action.row.mine
        is ActiveChatAction.Pending -> true
    }
    val showPill = action is ActiveChatAction.Message && canReact

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.18f))
            .focusProperties { canFocus = false }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
    ) {
        Layout(
            content = {
                if (showPill) {
                    val row = (action as ActiveChatAction.Message).row
                    val selectedReaction = row.msg.myReaction(myId)
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .focusProperties { canFocus = false }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            chatReactionChoices.forEach { emoji ->
                                val selected = selectedReaction == emoji
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) primary.copy(alpha = 0.18f) else Color.Transparent)
                                        .then(
                                            if (selected) Modifier.border(1.5.dp, primary.copy(alpha = 0.65f), CircleShape)
                                            else Modifier
                                        )
                                        .focusProperties { canFocus = false }
                                        .selectable(selected) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onReact(row.msg, emoji)
                                            onDismiss()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(emoji, fontSize = 23.sp)
                                }
                            }
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .width(196.dp)
                        .focusProperties { canFocus = false }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    Column {
                        when (action) {
                            is ActiveChatAction.Message -> {
                                val row = action.row
                                ChatActionRow(
                                    icon = Icons.Rounded.ContentCopy,
                                    label = "Copy",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    onClick = {
                                        onCopy(row.msg.body)
                                        onDismiss()
                                    }
                                )
                                if (row.mine) {
                                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                    ChatActionRow(
                                        icon = Icons.Rounded.DeleteOutline,
                                        label = "Delete",
                                        tint = error,
                                        onClick = {
                                            onDismiss()
                                            onDelete(row.msg.id)
                                        }
                                    )
                                }
                            }
                            is ActiveChatAction.Pending -> {
                                val pending = action.pending
                                ChatActionRow(
                                    icon = Icons.Rounded.Refresh,
                                    label = "Retry",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    onClick = {
                                        onDismiss()
                                        onRetry(pending.clientId)
                                    }
                                )
                                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                ChatActionRow(
                                    icon = Icons.Rounded.Close,
                                    label = "Discard",
                                    tint = error,
                                    onClick = {
                                        onDismiss()
                                        onDiscard(pending.clientId)
                                    }
                                )
                            }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        ) { measurables, constraints ->
            val layoutW = constraints.maxWidth
            val layoutH = constraints.maxHeight
            val loose = Constraints(
                minWidth = 0,
                maxWidth = (layoutW - marginPx * 2).coerceAtLeast(0),
                minHeight = 0,
                maxHeight = (layoutH - marginPx * 2).coerceAtLeast(0)
            )
            val pillPlaceable = if (showPill) measurables[0].measure(loose) else null
            val cardPlaceable = measurables[if (showPill) 1 else 0].measure(loose)
            val placement = computeAnchoredOverlayPlacement(
                bubbleRect = action.bubbleRect,
                containerSize = IntSize(layoutW, layoutH),
                mine = mine,
                pillSize = pillPlaceable?.let { IntSize(it.width, it.height) },
                cardSize = IntSize(cardPlaceable.width, cardPlaceable.height),
                marginPx = marginPx,
                gapPx = gapPx
            )
            layout(layoutW, layoutH) {
                pillPlaceable?.let { p ->
                    placement.pillOffset?.let { off -> p.place(off.x, off.y) }
                }
                cardPlaceable.place(placement.cardOffset.x, placement.cardOffset.y)
            }
        }
    }
}

@Composable
private fun ChatActionRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}

@Composable
private fun OverlaidReactionBadge(
    message: ChatMessageDto,
    selectedReaction: String?,
    enabled: Boolean,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val counts = remember(message.reactions) {
        message.reactions.orEmpty().groupingBy { it.emoji }.eachCount()
    }
    if (counts.isEmpty()) return
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        counts.forEach { (emoji, count) ->
            val selected = emoji == selectedReaction
            Row(
                modifier = Modifier
                    .focusProperties { canFocus = false }
                    .selectable(
                        selected = selected,
                        enabled = enabled && emoji in chatReactionChoices,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onReact(emoji) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(emoji, fontSize = 15.sp, lineHeight = 18.sp)
                if (count > 1) {
                    Text(
                        count.toString(),
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
    maxBubble: Dp,
    onRetry: () -> Unit,
    onLongPress: (LayoutCoordinates?) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    var bubbleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Column(
        modifier = modifier.fillMaxWidth().padding(top = if (clusterTop) 8.dp else 2.dp),
        horizontalAlignment = Alignment.End
    ) {
        Surface(
            shape = bubbleShape(mine = true, clusterTop = clusterTop, clusterBottom = true),
            color = if (pending.failed) error.copy(alpha = 0.14f) else primary.copy(alpha = 0.62f),
            border = if (pending.failed) BorderStroke(1.dp, error.copy(alpha = 0.5f)) else null,
            modifier = Modifier
                .widthIn(max = maxBubble)
                .onGloballyPositioned { bubbleCoords = it }
                .clip(bubbleShape(mine = true, clusterTop = clusterTop, clusterBottom = true))
                .combinedClickable(
                    onClick = { if (pending.failed) onRetry() },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPress(bubbleCoords)
                    }
                )
        ) {
            Text(
                pending.body,
                style = MaterialTheme.typography.bodyLarge,
                color = if (pending.failed) MaterialTheme.colorScheme.onSurface else Color.White,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
            )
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
            ChatSenderAvatar(
                displayName = peer.displayName.ifBlank { peer.username },
                colorHex = peer.avatarColor,
                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, peer.avatarUrl),
                size = ChatAvatarSlot
            )
        } else {
            Spacer(Modifier.width(ChatAvatarSlot))
        }
        Spacer(Modifier.width(ChatAvatarGap))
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
