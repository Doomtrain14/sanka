package com.sanka.app.ui.inbox

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ChatLocationDto
import com.sanka.app.data.model.ChatMessageDto
import com.sanka.app.data.model.ChatPeerDto
import com.sanka.app.data.model.ChatReplyPreviewDto
import com.sanka.app.data.model.ChatThreadDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.data.repo.InboxState
import com.sanka.app.data.repo.PendingChatMessage
import com.sanka.app.data.repo.chatClockTime
import com.sanka.app.data.repo.chatDayLabel
import com.sanka.app.data.repo.chatReactionChoices
import com.sanka.app.data.repo.displayLabel
import com.sanka.app.data.repo.groupSender
import com.sanka.app.data.repo.isSameChatCluster
import com.sanka.app.data.repo.isSeenByPeer
import com.sanka.app.data.repo.myReaction
import com.sanka.app.data.repo.needsDaySeparator
import com.sanka.app.data.repo.parseServerInstant
import com.sanka.app.data.repo.toggleReaction
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.SankaLoaderStyle
import com.sanka.app.ui.components.SankaStagedLoader
import com.sanka.app.ui.components.StagedConnectionSubtitle
import com.sanka.app.ui.history.TravelTime
import com.sanka.app.ui.maphub.PlaceNameCache
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private const val CHAT_DIM_ALPHA = 0.6f
private const val CHAT_ITEM_FADE = 0.78f
private const val CHAT_ENTRANCE_SCALE = 0.62f
private const val CHAT_ENTRANCE_STAGGER_MS = 30L
private const val CHAT_ENTRANCE_STAGGER_LIMIT = 14
private const val CHAT_ENTRANCE_SETTLE_MS = 1_000L

private val ChatAvatarSlot = 28.dp
private val ChatAvatarGap = 6.dp
private val ChatTailWidth = 7.dp
private val ChatLeadingIndent = ChatAvatarSlot + ChatAvatarGap + ChatTailWidth
private val GoogleMapsGreen = Color(0xFF34A853)
private val WazeBlue = Color(0xFF33CCFF)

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
    val rowKey: String
    val mine: Boolean
    val bounds: Rect

    data class Message(
        val row: ChatRow.Message,
        override val bounds: Rect
    ) : ActiveChatAction {
        override val rowKey: String get() = row.key
        override val mine: Boolean get() = row.mine
    }

    data class Pending(
        val pending: PendingChatMessage,
        val clusterTop: Boolean,
        override val bounds: Rect
    ) : ActiveChatAction {
        override val rowKey: String get() = "pending-" + pending.clientId
        override val mine: Boolean get() = true
    }
}

/**
 * Computes the screen-clamped offset for the press-and-hold reaction bar + action card panel:
 * placed directly below [anchor] with [gapPx] clearance, flipping above when [bottomInsetPx]
 * (open IME / navigation bar) or the screen edge leaves no room below.
 */
internal fun computeChatActionPanelOffset(
    anchor: Rect,
    containerSize: IntSize,
    panelSize: IntSize,
    alignEnd: Boolean,
    marginPx: Int,
    gapPx: Int,
    topInsetPx: Int = 0,
    bottomInsetPx: Int = 0
): IntOffset {
    val w = containerSize.width
    val h = containerSize.height
    val topEdge = topInsetPx + marginPx
    val bottomEdge = (h - bottomInsetPx - marginPx).coerceAtLeast(topEdge)

    val below = anchor.bottom.roundToInt() + gapPx
    val above = anchor.top.roundToInt() - gapPx - panelSize.height
    val y = when {
        below + panelSize.height <= bottomEdge -> below.coerceAtLeast(topEdge)
        above >= topEdge -> above.coerceAtMost((bottomEdge - panelSize.height).coerceAtLeast(topEdge))
        else -> (bottomEdge - panelSize.height).coerceAtLeast(topEdge)
    }
    val rawX = if (alignEnd) anchor.right.roundToInt() - panelSize.width else anchor.left.roundToInt()
    val maxX = w - marginPx - panelSize.width
    val x = if (maxX < marginPx) ((w - panelSize.width) / 2).coerceAtLeast(0) else rawX.coerceIn(marginPx, maxX)
    return IntOffset(x, y)
}

/**
 * Speech-bubble shape with a smooth curved tail on the bottom-right (`isMine`)
 * or bottom-left (`!isMine`).
 */
@Composable
private fun rememberChatBubbleShape(isMine: Boolean): Shape {
    val density = LocalDensity.current
    val rPx = with(density) { 16.dp.toPx() }
    val tailPx = with(density) { ChatTailWidth.toPx() }
    val tailCurveY = with(density) { 12.dp.toPx() }
    val tailInsetX = with(density) { 9.dp.toPx() }
    val tailCtrlY = with(density) { 3.dp.toPx() }
    val tailCtrlX = with(density) { 2.dp.toPx() }

    return remember(isMine, rPx, tailPx) {
        GenericShape { size, _ ->
            val w = size.width
            val h = size.height
            val r = minOf(rPx, h / 2f, (w - tailPx) / 2f).coerceAtLeast(2f)

            if (isMine) {
                val right = w - tailPx
                moveTo(r, 0f)
                lineTo(right - r, 0f)
                arcTo(Rect(right - 2 * r, 0f, right, 2 * r), -90f, 90f, false)
                lineTo(right, (h - tailCurveY).coerceAtLeast(r))
                quadraticTo(right, h - tailCtrlY, w, h - 1f)
                quadraticTo(right - tailCtrlX, h + 1f, (right - tailInsetX).coerceAtLeast(r), h)
                lineTo(r, h)
                arcTo(Rect(0f, h - 2 * r, 2 * r, h), 90f, 90f, false)
                lineTo(0f, r)
                arcTo(Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false)
            } else {
                val left = tailPx
                moveTo(left + r, 0f)
                lineTo(w - r, 0f)
                arcTo(Rect(w - 2 * r, 0f, w, 2 * r), -90f, 90f, false)
                lineTo(w, h - r)
                arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 0f, 90f, false)
                lineTo((left + tailInsetX).coerceAtMost(w - r), h)
                quadraticTo(left + tailCtrlX, h + 1f, 0f, h - 1f)
                quadraticTo(left, h - tailCtrlY, left, (h - tailCurveY).coerceAtLeast(r))
                lineTo(left, r)
                arcTo(Rect(left, 0f, left + 2 * r, 2 * r), 180f, 90f, false)
            }
            close()
        }
    }
}

private fun bubbleClusterBodyShape(mine: Boolean, clusterTop: Boolean): RoundedCornerShape {
    val big = 16.dp
    val small = 6.dp
    val sideTop = if (clusterTop) big else small
    return if (mine) {
        RoundedCornerShape(topStart = big, topEnd = sideTop, bottomEnd = small, bottomStart = big)
    } else {
        RoundedCornerShape(topStart = sideTop, topEnd = big, bottomEnd = big, bottomStart = small)
    }
}

@Composable
private fun rememberSystemAnimationsDisabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

@Composable
private fun Modifier.chatEntrance(
    key: Any,
    order: Int,
    started: Boolean,
    settled: Boolean,
    origin: TransformOrigin
): Modifier {
    if (rememberSystemAnimationsDisabled()) return this
    val scale = remember(key) { Animatable(if (settled) 1f else CHAT_ENTRANCE_SCALE) }
    val alpha = remember(key) { Animatable(if (settled) 1f else 0f) }
    LaunchedEffect(key, started) {
        if (!started || alpha.value >= 1f) return@LaunchedEffect
        if (order >= CHAT_ENTRANCE_STAGGER_LIMIT) {
            scale.snapTo(1f)
            alpha.snapTo(1f)
            return@LaunchedEffect
        }
        if (order > 0) delay(order * CHAT_ENTRANCE_STAGGER_MS)
        launch { alpha.animateTo(1f, tween(durationMillis = 220)) }
        scale.animateTo(1f, spring(dampingRatio = 0.64f, stiffness = 340f))
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
        this.alpha = alpha.value
        transformOrigin = origin
    }
}

@Composable
private fun ChatBubblePopBox(
    isMine: Boolean,
    animate: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val disabled = rememberSystemAnimationsDisabled()
    val shouldAnimate = animate && !disabled
    val density = LocalDensity.current
    val slideX = with(density) { (if (isMine) 32.dp else (-32).dp).toPx() }
    val slideY = with(density) { 14.dp.toPx() }
    val progress = remember { Animatable(if (shouldAnimate) 0f else 1f) }

    LaunchedEffect(shouldAnimate) {
        if (shouldAnimate && progress.value < 1f) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val p = progress.value
    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = p.coerceIn(0f, 1f)
                val s = 0.84f + 0.16f * p
                scaleX = s
                scaleY = s
                translationX = slideX * (1f - p)
                translationY = slideY * (1f - p)
                transformOrigin = TransformOrigin(if (isMine) 1f else 0f, 1f)
            }
    ) {
        content()
    }
}

private fun formatCoords(lat: Double, lng: Double): String =
    String.format(Locale.US, "%.5f, %.5f", lat, lng)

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
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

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
    val messagesById = remember(conv.messages) { conv.messages.associateBy { it.id } }
    val membersById = remember(state.displayMembers) { state.displayMembers.associateBy { it.userId } }
    val contactsById = remember(inbox.contacts) { inbox.contacts.associateBy { it.userId } }

    // Initial messages grow in via the wave entrance; newly arriving/sent messages pop in directionally.
    val initialIds = remember(threadId, conv.loadedOnce) { conv.messages.map { it.id }.toHashSet() }
    val initialPendingIds = remember(threadId) { conv.pending.map { it.clientId }.toHashSet() }
    val seenPendingClientIds = remember(threadId) { mutableSetOf<String>() }
    conv.pending.forEach { seenPendingClientIds.add(it.clientId) }

    var entranceStarted by remember(threadId) { mutableStateOf(false) }
    var entranceSettled by remember(threadId) { mutableStateOf(false) }
    LaunchedEffect(threadId, conv.loadedOnce, conv.messages.isNotEmpty(), conv.pending.isNotEmpty()) {
        if (!entranceStarted && (conv.loadedOnce || conv.messages.isNotEmpty() || conv.pending.isNotEmpty())) {
            entranceStarted = true
        }
    }
    LaunchedEffect(threadId, entranceStarted) {
        if (entranceStarted && !entranceSettled) {
            delay(CHAT_ENTRANCE_SETTLE_MS)
            entranceSettled = true
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val composerFocus = remember { FocusRequester() }
    val rootCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }

    var confirmRemove by remember { mutableStateOf(false) }
    var confirmDeleteMessage by remember { mutableStateOf<String?>(null) }
    var activeAction by remember(threadId) { mutableStateOf<ActiveChatAction?>(null) }
    var lastActionKey by remember(threadId) { mutableStateOf<String?>(null) }
    var replyingTo by remember(threadId) { mutableStateOf<ChatMessageDto?>(null) }
    var attachedLocation by remember(threadId) { mutableStateOf<ChatLocationDto?>(null) }
    var inspectedLocation by remember(threadId) { mutableStateOf<ChatLocationDto?>(null) }

    val myBubbleShape = rememberChatBubbleShape(isMine = true)
    val otherBubbleShape = rememberChatBubbleShape(isMine = false)

    fun bubbleBoundsInRoot(bubble: LayoutCoordinates?): Rect {
        val area = rootCoords[0]
        if (area != null && bubble != null && area.isAttached && bubble.isAttached) {
            return area.localBoundingBoxOf(bubble, clipBounds = false)
        }
        val w = area?.size?.width?.toFloat() ?: 360f
        val h = area?.size?.height?.toFloat() ?: 640f
        return Rect(w / 2f - 80f, h / 2f - 24f, w / 2f + 80f, h / 2f + 24f)
    }

    fun resolveSenderName(senderId: String, explicitName: String?): String {
        if (senderId == myId) return "You"
        return explicitName?.takeIf { it.isNotBlank() }
            ?: membersById[senderId]?.displayName?.takeIf { it.isNotBlank() }
            ?: contactsById[senderId]?.displayName?.takeIf { it.isNotBlank() }
            ?: contactsById[senderId]?.username?.takeIf { it.isNotBlank() }
            ?: if (!isGroup && peer?.userId == senderId) peer.displayName.ifBlank { peer.username }.ifBlank { "Member" } else "Member"
    }

    fun resolveReplyPreview(msg: ChatMessageDto): ChatReplyPreviewDto? {
        msg.replyTo?.let { return it }
        val rid = msg.replyToId ?: return null
        val parent = messagesById[rid] ?: return null
        return ChatReplyPreviewDto(
            id = parent.id,
            senderId = parent.senderId,
            senderName = resolveSenderName(parent.senderId, parent.senderName),
            body = parent.body,
            hasLocation = parent.location != null
        )
    }

    val currentAction = when (val a = activeAction) {
        is ActiveChatAction.Message -> rows.filterIsInstance<ChatRow.Message>()
            .firstOrNull { it.msg.id == a.row.msg.id }
            ?.let { ActiveChatAction.Message(it, a.bounds) }
        is ActiveChatAction.Pending -> conv.pending
            .firstOrNull { it.clientId == a.pending.clientId }
            ?.let { ActiveChatAction.Pending(it, a.clusterTop, a.bounds) }
        null -> null
    }
    LaunchedEffect(currentAction) {
        if (activeAction != null && currentAction == null) activeAction = null
    }
    LaunchedEffect(conv.messages) {
        val target = replyingTo ?: return@LaunchedEffect
        if (conv.messages.none { it.id == target.id }) replyingTo = null
    }

    val dimProgress by animateFloatAsState(
        targetValue = if (currentAction != null) 1f else 0f,
        animationSpec = tween(180),
        label = "chatDim"
    )
    val dimOverlay = Modifier.drawWithContent {
        drawContent()
        if (dimProgress > 0f) drawRect(Color.Black.copy(alpha = CHAT_DIM_ALPHA * dimProgress))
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
    inspectedLocation?.let { loc ->
        ChatLocationDialog(
            location = loc,
            onShowOnSankaMap = {
                inspectedLocation = null
                vm.focusOnCoordinate(loc.latitude, loc.longitude, 16.0)
                vm.closeChat()
                vm.selectTab(SankaTab.MAP)
            },
            onOpenGoogleMaps = {
                inspectedLocation = null
                runCatching { uriHandler.openUri(TravelTime.googleMapsUrl(loc.latitude, loc.longitude, walking = false)) }
            },
            onOpenWaze = {
                inspectedLocation = null
                runCatching { uriHandler.openUri(TravelTime.wazeUrl(loc.latitude, loc.longitude)) }
            },
            onDismiss = { inspectedLocation = null }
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootCoords[0] = it }
    ) {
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
                onRetryConnect = {
                    vm.reconnectRealtime()
                    vm.inbox.openConversation(threadId)
                },
                onBack = onBack,
                standalone = onBack != null,
                onMute = { muted -> vm.inbox.setMuted(threadId, muted, vm::showError) },
                onRemove = { confirmRemove = true },
                modifier = dimOverlay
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
                        SankaStagedLoader(
                            label = "Loading conversation…",
                            stillTryingLabel = "Still trying…",
                            timeoutReason = "Couldn't open this chat. Check your connection and try again.",
                            style = SankaLoaderStyle.CENTERED,
                            retryKey = threadId,
                            onRetry = {
                                vm.reconnectRealtime()
                                vm.inbox.openConversation(threadId)
                            }
                        )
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
                ) {
                    // Dims the chat canvas under the bubbles while a message is focused.
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer { alpha = dimProgress }
                            .background(Color.Black.copy(alpha = CHAT_DIM_ALPHA))
                    )
                    if (conv.messages.isEmpty() && conv.pending.isEmpty()) {
                        Crossfade(targetState = conv.loading && !conv.loadedOnce, label = "chatEmpty") { loading ->
                            if (loading) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    SankaStagedLoader(
                                        label = "Loading messages…",
                                        stillTryingLabel = "Still trying…",
                                        timeoutReason = "Couldn't load messages. Check your connection and try again.",
                                        explicitError = conv.error,
                                        style = SankaLoaderStyle.CENTERED,
                                        retryKey = threadId,
                                        onRetry = {
                                            vm.reconnectRealtime()
                                            vm.inbox.openConversation(threadId)
                                        }
                                    )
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
                                itemsIndexed(displayRows, key = { _, r -> r.key }) { index, row ->
                                    val rowFocusAlpha = if (row.key == lastActionKey) 1f else 1f - CHAT_ITEM_FADE * dimProgress
                                    when (row) {
                                        is ChatRow.Day -> DaySeparator(
                                            label = row.label,
                                            modifier = Modifier
                                                .animateItem()
                                                .chatEntrance(
                                                    key = row.key,
                                                    order = index,
                                                    started = entranceStarted,
                                                    settled = entranceSettled,
                                                    origin = TransformOrigin.Center
                                                )
                                                .graphicsLayer { alpha = rowFocusAlpha }
                                        )
                                        is ChatRow.Message -> {
                                            val isNewArrival = row.msg.id !in initialIds &&
                                                (row.msg.clientId == null || row.msg.clientId !in seenPendingClientIds)
                                            val isPressed = currentAction?.rowKey == row.key
                                            val replyPreview = resolveReplyPreview(row.msg)
                                            ChatBubblePopBox(
                                                isMine = row.mine,
                                                animate = isNewArrival,
                                                modifier = Modifier
                                                    .animateItem(fadeInSpec = null)
                                                    .chatEntrance(
                                                        key = row.key,
                                                        order = index,
                                                        started = entranceStarted,
                                                        settled = entranceSettled || isNewArrival,
                                                        origin = TransformOrigin(if (row.mine) 1f else 0f, 1f)
                                                    )
                                                    .graphicsLayer { alpha = rowFocusAlpha }
                                            ) {
                                                MessageBubbleRow(
                                                    row = row,
                                                    thread = thread,
                                                    myId = myId,
                                                    canReact = canSend,
                                                    isPressed = isPressed,
                                                    tailShape = if (row.mine) myBubbleShape else otherBubbleShape,
                                                    replyPreview = replyPreview,
                                                    replyAuthorName = replyPreview?.let { resolveSenderName(it.senderId, it.senderName) },
                                                    senderAvatar = if (row.mine) null else resolveSenderAvatar(
                                                        msg = row.msg,
                                                        thread = thread,
                                                        membersById = membersById,
                                                        contactsById = contactsById,
                                                        serverUrl = state.serverUrl
                                                    ),
                                                    maxBubble = maxBubble,
                                                    onReplyClick = { targetId ->
                                                        val idx = displayRows.indexOfFirst { it is ChatRow.Message && it.msg.id == targetId }
                                                        if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
                                                    },
                                                    onLocationClick = { loc -> inspectedLocation = loc },
                                                    onLongPress = { coords ->
                                                        lastActionKey = row.key
                                                        activeAction = ActiveChatAction.Message(row, bubbleBoundsInRoot(coords))
                                                    },
                                                    onReact = { emoji ->
                                                        vm.inbox.setReaction(threadId, row.msg.id, row.msg.toggleReaction(myId, emoji), vm::showError)
                                                    }
                                                )
                                            }
                                        }
                                        is ChatRow.Pending -> {
                                            val isNewPending = row.pending.clientId !in initialPendingIds
                                            val isPressed = currentAction?.rowKey == row.key
                                            ChatBubblePopBox(
                                                isMine = true,
                                                animate = isNewPending,
                                                modifier = Modifier
                                                    .animateItem(fadeInSpec = null)
                                                    .chatEntrance(
                                                        key = row.key,
                                                        order = index,
                                                        started = entranceStarted,
                                                        settled = entranceSettled || isNewPending,
                                                        origin = TransformOrigin(1f, 1f)
                                                    )
                                                    .graphicsLayer { alpha = rowFocusAlpha }
                                            ) {
                                                PendingBubbleRow(
                                                    pending = row.pending,
                                                    clusterTop = row.clusterTop,
                                                    isPressed = isPressed,
                                                    tailShape = myBubbleShape,
                                                    replyAuthorName = row.pending.replyTo?.let { resolveSenderName(it.senderId, it.senderName) },
                                                    maxBubble = maxBubble,
                                                    onRetry = { vm.inbox.retry(threadId, row.pending.clientId) },
                                                    onLocationClick = { loc -> inspectedLocation = loc },
                                                    onLongPress = { coords ->
                                                        lastActionKey = row.key
                                                        activeAction = ActiveChatAction.Pending(
                                                            row.pending,
                                                            row.clusterTop,
                                                            bubbleBoundsInRoot(coords)
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                        ChatRow.Typing -> TypingBubble(
                                            peer = peer.takeUnless { isGroup },
                                            serverUrl = state.serverUrl,
                                            tailShape = otherBubbleShape,
                                            modifier = Modifier
                                                .animateItem(fadeInSpec = null)
                                                .chatEntrance(
                                                    key = row.key,
                                                    order = index,
                                                    started = entranceStarted,
                                                    settled = entranceSettled,
                                                    origin = TransformOrigin(0f, 1f)
                                                )
                                                .graphicsLayer { alpha = rowFocusAlpha }
                                        )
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

                if (canSend) {
                    ChatComposer(
                        focusRequester = composerFocus,
                        replyingTo = replyingTo,
                        replyAuthorName = replyingTo?.let { resolveSenderName(it.senderId, it.senderName) },
                        attachedLocation = attachedLocation,
                        onClearReply = { replyingTo = null },
                        onClearLocation = { attachedLocation = null },
                        onPickLocation = {
                            val liveLoc = state.effectiveOwnLocation
                                ?: state.displayMembers.firstOrNull { it.userId == myId }?.location
                            if (liveLoc == null) {
                                vm.fetchOwnLocationOnce(centerCamera = false, uploadToServer = false)
                                vm.showError("Waiting for your current location…")
                            } else {
                                val lat = liveLoc.latitude
                                val lng = liveLoc.longitude
                                val serverPlace = liveLoc.place?.let { p ->
                                    p.name?.takeIf { it.isNotBlank() }
                                        ?: p.area?.takeIf { it.isNotBlank() }
                                        ?: p.city?.takeIf { it.isNotBlank() }
                                }
                                val cachedPlace = PlaceNameCache.cached(lat, lng)
                                val initialLabel = serverPlace ?: cachedPlace ?: formatCoords(lat, lng)
                                attachedLocation = ChatLocationDto(lat, lng, initialLabel)
                                if (serverPlace == null && cachedPlace == null) {
                                    scope.launch {
                                        val lookedUp = PlaceNameCache.lookup(context, lat, lng)
                                        if (!lookedUp.isNullOrBlank()) {
                                            val cur = attachedLocation
                                            if (cur != null && cur.latitude == lat && cur.longitude == lng) {
                                                attachedLocation = cur.copy(label = lookedUp)
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        onTyping = { typing -> vm.inbox.setTyping(threadId, typing) },
                        onSend = { text ->
                            val replyPreview = replyingTo?.let { target ->
                                ChatReplyPreviewDto(
                                    id = target.id,
                                    senderId = target.senderId,
                                    senderName = resolveSenderName(target.senderId, target.senderName),
                                    body = target.body,
                                    hasLocation = target.location != null
                                )
                            }
                            vm.inbox.send(
                                threadId = threadId,
                                rawBody = text,
                                replyTo = replyPreview,
                                location = attachedLocation
                            )
                            replyingTo = null
                            attachedLocation = null
                            scope.launch { listState.animateScrollToItem(0) }
                        },
                        modifier = dimOverlay
                    )
                } else {
                    Column(modifier = dimOverlay) {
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

        // In-tree press-and-hold reaction bar + action card inside the root Box (same Activity
        // window — zero Dialog/Popup and zero keyboard hide so the open keyboard stays up).
        var shownAction by remember(threadId) { mutableStateOf<ActiveChatAction?>(null) }
        if (currentAction != null) shownAction = currentAction
        AnimatedVisibility(
            visible = currentAction != null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(130)),
            modifier = Modifier.fillMaxSize()
        ) {
            val displayed = shownAction ?: return@AnimatedVisibility
            ChatMessageActionsOverlay(
                action = displayed,
                myId = myId,
                canSend = canSend,
                onReact = { msg, emoji ->
                    activeAction = null
                    vm.inbox.setReaction(threadId, msg.id, msg.toggleReaction(myId, emoji), vm::showError)
                },
                onReply = { msg ->
                    activeAction = null
                    replyingTo = msg
                    runCatching { composerFocus.requestFocus() }
                },
                onCopy = { body ->
                    activeAction = null
                    clipboard.setText(AnnotatedString(body))
                },
                onDelete = { msgId ->
                    activeAction = null
                    confirmDeleteMessage = msgId
                },
                onRetry = { clientId ->
                    activeAction = null
                    vm.inbox.retry(threadId, clientId)
                },
                onDiscard = { clientId ->
                    activeAction = null
                    vm.inbox.discardPending(threadId, clientId)
                },
                onDismiss = { activeAction = null }
            )
        }
    }
}

@Composable
private fun ChatHeader(
    thread: ChatThreadDto?,
    serverUrl: String,
    typing: Boolean,
    connected: Boolean,
    onRetryConnect: () -> Unit,
    onBack: (() -> Unit)?,
    standalone: Boolean,
    onMute: (Boolean) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val peer = thread?.peer
    val isGroup = thread?.isGroup == true
    val muted = thread?.muted == true
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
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
                            1 -> StagedConnectionSubtitle(onRetry = onRetryConnect)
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
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuotedReplyStripe(
    author: String,
    snippet: String,
    mine: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val innerCardBg = if (mine) Color.White.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(innerCardBg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (mine) Color.White.copy(alpha = 0.85f) else primary)
        )
        Column {
            Text(
                text = author,
                style = MaterialTheme.typography.labelSmall,
                color = if (mine) Color.White else primary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = snippet,
                style = MaterialTheme.typography.bodySmall,
                color = if (mine) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InlineLocationCard(
    location: ChatLocationDto,
    mine: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val innerCardBg = if (mine) Color.White.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant
    val innerCardBorder = if (mine) Color.White.copy(alpha = 0.24f) else MaterialTheme.colorScheme.outline
    val titleColor = if (mine) Color.White else MaterialTheme.colorScheme.onSurface
    val subtitleColor = if (mine) Color.White.copy(alpha = 0.84f) else MaterialTheme.colorScheme.onSurfaceVariant
    val title = location.label.trim().takeIf { it.isNotEmpty() } ?: "Shared location"
    val coords = formatCoords(location.latitude, location.longitude)

    Row(
        modifier = Modifier
            .widthIn(min = 210.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(innerCardBg)
            .border(1.dp, innerCardBorder, RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        com.sanka.app.ui.history.LocationMapPreview(
            latitude = location.latitude,
            longitude = location.longitude,
            modifier = Modifier
                .size(68.dp)
                .background(if (mine) Color.White.copy(alpha = 0.18f) else primary.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                .border(1.dp, innerCardBorder, RoundedCornerShape(12.dp))
        )
        Column(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = titleColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = coords,
                style = MaterialTheme.typography.labelSmall,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Tap to view",
                style = MaterialTheme.typography.labelSmall,
                color = if (mine) Color.White.copy(alpha = 0.92f) else primary,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = subtitleColor,
            modifier = Modifier.size(16.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubbleRow(
    row: ChatRow.Message,
    thread: ChatThreadDto,
    myId: String?,
    canReact: Boolean,
    isPressed: Boolean,
    tailShape: Shape,
    replyPreview: ChatReplyPreviewDto?,
    replyAuthorName: String?,
    senderAvatar: SenderAvatarInfo?,
    maxBubble: Dp,
    onReplyClick: (String) -> Unit,
    onLocationClick: (ChatLocationDto) -> Unit,
    onLongPress: (LayoutCoordinates?) -> Unit,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val selectedReaction = row.msg.myReaction(myId)
    val hasReactions = !row.msg.reactions.isNullOrEmpty()
    val indent = if (row.mine) 0.dp else ChatLeadingIndent
    val shape = if (row.clusterBottom) tailShape else bubbleClusterBodyShape(row.mine, row.clusterTop)
    var bubbleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "bubblePress"
    )

    fun triggerLongPress() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onLongPress(bubbleCoords)
    }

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
            Box(
                modifier = Modifier
                    .padding(
                        start = if (!row.mine && !row.clusterBottom) ChatTailWidth else 0.dp,
                        end = if (row.mine && !row.clusterBottom) ChatTailWidth else 0.dp
                    )
                    .graphicsLayer {
                        scaleX = pressScale
                        scaleY = pressScale
                        transformOrigin = TransformOrigin(if (row.mine) 1f else 0f, 0.5f)
                    }
            ) {
                val padStart = when {
                    row.clusterBottom && !row.mine -> 12.dp + ChatTailWidth
                    else -> 12.dp
                }
                val padEnd = when {
                    row.clusterBottom && row.mine -> 12.dp + ChatTailWidth
                    else -> 12.dp
                }
                Column(
                    modifier = Modifier
                        .align(if (row.mine) Alignment.TopEnd else Alignment.TopStart)
                        .widthIn(max = maxBubble)
                        .onGloballyPositioned { bubbleCoords = it }
                        .clip(shape)
                        .background(if (row.mine) primary else MaterialTheme.colorScheme.surface)
                        .then(
                            if (row.mine) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape)
                        )
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { triggerLongPress() }
                        )
                        .padding(start = padStart, end = padEnd, top = 8.dp, bottom = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (replyPreview != null) {
                        val snippet = replyPreview.body.trim().takeIf { it.isNotEmpty() }
                            ?: if (replyPreview.hasLocation) "📍 Shared location" else "Message"
                        QuotedReplyStripe(
                            author = replyAuthorName ?: "Member",
                            snippet = snippet,
                            mine = row.mine,
                            onClick = { onReplyClick(replyPreview.id) },
                            onLongClick = { triggerLongPress() }
                        )
                    }
                    row.msg.location?.let { loc ->
                        InlineLocationCard(
                            location = loc,
                            mine = row.mine,
                            onClick = { onLocationClick(loc) },
                            onLongClick = { triggerLongPress() }
                        )
                    }
                    if (row.msg.body.isNotBlank()) {
                        Text(
                            row.msg.body,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (row.mine) Color.White else MaterialTheme.colorScheme.onSurface
                        )
                    }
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
        if (hasReactions) {
            Spacer(Modifier.height(14.dp))
        }
        if (row.clusterBottom) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(
                    top = 3.dp,
                    start = indent,
                    end = if (row.mine) ChatTailWidth + 4.dp else 4.dp
                )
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

/**
 * In-tree Piks press-and-hold overlay: staggered spring-pop 6-emoji reaction pill with a
 * 220dp action card (Reply / Copy / Delete or Retry / Discard) anchored below the pressed
 * bubble (or flipping above when near the open keyboard or bottom edge).
 */
@Composable
private fun ChatMessageActionsOverlay(
    action: ActiveChatAction,
    myId: String?,
    canSend: Boolean,
    onReact: (ChatMessageDto, String) -> Unit,
    onReply: (ChatMessageDto) -> Unit,
    onCopy: (String) -> Unit,
    onDelete: (String) -> Unit,
    onRetry: (String) -> Unit,
    onDiscard: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val ink = MaterialTheme.colorScheme.onSurface
    val divider = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val surfaceRaised = MaterialTheme.colorScheme.surface
    val haptics = LocalHapticFeedback.current

    val appear = remember(action.rowKey) { Animatable(0f) }
    LaunchedEffect(action.rowKey) {
        appear.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 420f))
    }

    // Dimming is drawn by the chat behind us; this transparent layer catches outside taps without stealing focus.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusProperties { canFocus = false }
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
    ) {
        ChatActionPanelLayout(anchor = action.bounds, alignEnd = action.mine) {
            Column(
                modifier = Modifier
                    .focusProperties { canFocus = false }
                    .graphicsLayer {
                        val p = appear.value
                        alpha = p.coerceIn(0f, 1f)
                        val s = 0.7f + 0.3f * p
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(if (action.mine) 1f else 0f, 0f)
                    },
                horizontalAlignment = if (action.mine) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (action is ActiveChatAction.Message && canSend) {
                    val selectedReaction = action.row.msg.myReaction(myId)
                    Row(
                        modifier = Modifier
                            .shadow(10.dp, CircleShape)
                            .clip(CircleShape)
                            .background(surfaceRaised)
                            .border(1.dp, divider, CircleShape)
                            .focusProperties { canFocus = false }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        chatReactionChoices.forEachIndexed { index, emoji ->
                            ReactionPopButton(
                                emoji = emoji,
                                index = index,
                                selected = selectedReaction == emoji,
                                accentColor = primary,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onReact(action.row.msg, emoji)
                                }
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .width(220.dp)
                        .shadow(12.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .background(surfaceRaised)
                        .border(1.dp, divider, RoundedCornerShape(14.dp))
                        .focusProperties { canFocus = false }
                ) {
                    when (action) {
                        is ActiveChatAction.Message -> {
                            val row = action.row
                            var hasAbove = false
                            if (canSend) {
                                ChatActionMenuRow(
                                    label = "Reply",
                                    icon = Icons.AutoMirrored.Rounded.Reply,
                                    tint = ink,
                                    onClick = { onReply(row.msg) }
                                )
                                hasAbove = true
                            }
                            if (row.msg.body.isNotBlank()) {
                                if (hasAbove) HorizontalDivider(color = divider)
                                ChatActionMenuRow(
                                    label = "Copy",
                                    icon = Icons.Rounded.ContentCopy,
                                    tint = ink,
                                    onClick = { onCopy(row.msg.body) }
                                )
                                hasAbove = true
                            }
                            if (row.mine) {
                                if (hasAbove) HorizontalDivider(color = divider)
                                ChatActionMenuRow(
                                    label = "Delete",
                                    icon = Icons.Rounded.DeleteOutline,
                                    tint = error,
                                    onClick = { onDelete(row.msg.id) }
                                )
                            }
                        }
                        is ActiveChatAction.Pending -> {
                            ChatActionMenuRow(
                                label = "Retry",
                                icon = Icons.Rounded.Refresh,
                                tint = ink,
                                onClick = { onRetry(action.pending.clientId) }
                            )
                            HorizontalDivider(color = divider)
                            ChatActionMenuRow(
                                label = "Discard",
                                icon = Icons.Rounded.Close,
                                tint = error,
                                onClick = { onDiscard(action.pending.clientId) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatActionPanelLayout(
    anchor: Rect,
    alignEnd: Boolean,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val topInsetPx = WindowInsets.statusBars.getTop(density)
    val bottomInsetPx = WindowInsets.ime.union(WindowInsets.navigationBars).getBottom(density)
    Layout(content = content, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
        val panel = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val margin = 12.dp.roundToPx()
        val gap = 12.dp.roundToPx()
        val offset = computeChatActionPanelOffset(
            anchor = anchor,
            containerSize = IntSize(constraints.maxWidth, constraints.maxHeight),
            panelSize = IntSize(panel.width, panel.height),
            alignEnd = alignEnd,
            marginPx = margin,
            gapPx = gap,
            topInsetPx = topInsetPx,
            bottomInsetPx = bottomInsetPx
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            panel.place(offset.x, offset.y)
        }
    }
}

@Composable
private fun ReactionPopButton(
    emoji: String,
    index: Int,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val pop = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(40L + index * 35L)
        pop.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }
    Box(
        modifier = Modifier
            .size(42.dp)
            .graphicsLayer {
                val p = pop.value
                scaleX = p
                scaleY = p
                alpha = p.coerceIn(0f, 1f)
            }
            .clip(CircleShape)
            .background(if (selected) accentColor.copy(alpha = 0.18f) else Color.Transparent)
            .focusProperties { canFocus = false }
            .selectable(selected = selected, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(emoji, fontSize = 24.sp)
    }
}

@Composable
private fun ChatActionMenuRow(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint, modifier = Modifier.weight(1f))
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * Borderless, backgroundless corner reaction overlay: placed at bottom-right of incoming
 * bubbles and bottom-left of outgoing bubbles with no pill fill or border stroke.
 */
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
    isPressed: Boolean,
    tailShape: Shape,
    replyAuthorName: String?,
    maxBubble: Dp,
    onRetry: () -> Unit,
    onLocationClick: (ChatLocationDto) -> Unit,
    onLongPress: (LayoutCoordinates?) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    var bubbleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pendingBubblePress"
    )

    fun triggerLongPress() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onLongPress(bubbleCoords)
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(top = if (clusterTop) 8.dp else 2.dp),
        horizontalAlignment = Alignment.End
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxBubble)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                    transformOrigin = TransformOrigin(1f, 0.5f)
                }
                .onGloballyPositioned { bubbleCoords = it }
                .clip(tailShape)
                .background(if (pending.failed) error.copy(alpha = 0.14f) else primary.copy(alpha = 0.65f))
                .then(
                    if (pending.failed) Modifier.border(1.dp, error.copy(alpha = 0.5f), tailShape) else Modifier
                )
                .combinedClickable(
                    onClick = { if (pending.failed) onRetry() },
                    onLongClick = { triggerLongPress() }
                )
                .padding(start = 12.dp, end = 12.dp + ChatTailWidth, top = 8.dp, bottom = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            pending.replyTo?.let { rp ->
                val snippet = rp.body.trim().takeIf { it.isNotEmpty() }
                    ?: if (rp.hasLocation) "📍 Shared location" else "Message"
                QuotedReplyStripe(
                    author = replyAuthorName ?: "Member",
                    snippet = snippet,
                    mine = !pending.failed,
                    onClick = {},
                    onLongClick = { triggerLongPress() }
                )
            }
            pending.location?.let { loc ->
                InlineLocationCard(
                    location = loc,
                    mine = !pending.failed,
                    onClick = { onLocationClick(loc) },
                    onLongClick = { triggerLongPress() }
                )
            }
            if (pending.body.isNotBlank()) {
                Text(
                    pending.body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (pending.failed) MaterialTheme.colorScheme.onSurface else Color.White
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 3.dp, end = ChatTailWidth + 4.dp)
        ) {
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
private fun TypingBubble(
    peer: ChatPeerDto?,
    serverUrl: String,
    tailShape: Shape,
    modifier: Modifier = Modifier
) {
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
        Box(
            modifier = Modifier
                .clip(tailShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, tailShape)
                .padding(start = 14.dp + ChatTailWidth, end = 14.dp, top = 12.dp, bottom = 12.dp)
        ) {
            TypingDots(color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Three bouncing dots. */
@Composable
fun TypingDots(color: Color, dotSize: Dp = 7.dp) {
    val transition = rememberInfiniteTransition(label = "typingDots")
    Row(horizontalArrangement = Arrangement.spacedBy(dotSize * 0.55f), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val phase by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 900, delayMillis = 0, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                    initialStartOffset = StartOffset(i * 150)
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
private fun ChatLocationDialog(
    location: ChatLocationDto,
    onShowOnSankaMap: () -> Unit,
    onOpenGoogleMaps: () -> Unit,
    onOpenWaze: () -> Unit,
    onDismiss: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val title = location.label.trim().takeIf { it.isNotEmpty() } ?: "Shared location"
    val coords = formatCoords(location.latitude, location.longitude)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                com.sanka.app.ui.history.LocationMapPreview(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .background(primary.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                )
                Text(coords, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChatLocationActionButton(
                    icon = Icons.Rounded.MyLocation,
                    tint = primary,
                    title = "Show on Sanka Map",
                    subtitle = "Jump directly to this pin",
                    onClick = onShowOnSankaMap
                )
                ChatLocationActionButton(
                    icon = Icons.Rounded.Map,
                    tint = GoogleMapsGreen,
                    title = "Google Maps",
                    subtitle = "Open directions with live traffic",
                    onClick = onOpenGoogleMaps
                )
                ChatLocationActionButton(
                    icon = Icons.Rounded.Navigation,
                    tint = WazeBlue,
                    title = "Waze",
                    subtitle = "Start driving there now",
                    onClick = onOpenWaze
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ChatLocationActionButton(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(34.dp).background(tint, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ChatComposer(
    focusRequester: FocusRequester,
    replyingTo: ChatMessageDto?,
    replyAuthorName: String?,
    attachedLocation: ChatLocationDto?,
    onClearReply: () -> Unit,
    onClearLocation: () -> Unit,
    onPickLocation: () -> Unit,
    onTyping: (Boolean) -> Unit,
    onSend: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var text by rememberSaveable { mutableStateOf("") }
    var sendPulse by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val canSend = text.isNotBlank() || attachedLocation != null
    val primary = MaterialTheme.colorScheme.primary
    val sendScale by animateFloatAsState(
        targetValue = if (sendPulse) 0.82f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "sendBtnScale"
    )
    val sendColor by animateColorAsState(
        targetValue = if (canSend) primary else MaterialTheme.colorScheme.surfaceVariant,
        label = "sendColor"
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
            Column(
                // One bottom inset: the keyboard when it's open, otherwise the navigation bar.
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(
                    visible = replyingTo != null,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    replyingTo?.let { target ->
                        val snippet = target.body.trim().takeIf { it.isNotEmpty() }
                            ?: target.location?.displayLabel()
                            ?: "Message"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(primary.copy(alpha = 0.10f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Reply,
                                contentDescription = null,
                                tint = primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Replying to ${replyAuthorName ?: "Member"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = primary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = onClearReply, modifier = Modifier.size(24.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel reply",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = attachedLocation != null,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    attachedLocation?.let { loc ->
                        val label = loc.label.trim().takeIf { it.isNotEmpty() } ?: "Current location"
                        val coords = formatCoords(loc.latitude, loc.longitude)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            com.sanka.app.ui.history.LocationMapPreview(
                                latitude = loc.latitude,
                                longitude = loc.longitude,
                                modifier = Modifier
                                    .size(68.dp)
                                    .background(primary.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (label == coords) "Ready to share" else coords,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = onClearLocation, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove location",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom
                ) {
                    IconButton(
                        onClick = onPickLocation,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (attachedLocation != null) primary.copy(alpha = 0.14f) else Color.Transparent
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddLocationAlt,
                            contentDescription = "Share current location",
                            tint = if (attachedLocation != null) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                    ) {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) {
                                Text(
                                    text = when {
                                        replyingTo != null -> "Write a reply…"
                                        attachedLocation != null -> "Add a caption…"
                                        else -> "Message"
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = {
                            if (canSend) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                sendPulse = true
                                scope.launch {
                                    delay(140L)
                                    sendPulse = false
                                }
                                onSend(text)
                                text = ""
                            }
                        },
                        enabled = canSend,
                        shape = CircleShape,
                        color = sendColor,
                        modifier = Modifier
                            .size(44.dp)
                            .graphicsLayer {
                                scaleX = sendScale
                                scaleY = sendScale
                            }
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
}
