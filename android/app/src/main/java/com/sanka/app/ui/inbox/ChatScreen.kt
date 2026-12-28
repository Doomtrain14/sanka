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

internal const val CHAT_DIM_ALPHA = 0.6f
internal const val CHAT_ITEM_FADE = 0.78f
internal const val CHAT_ENTRANCE_SCALE = 0.62f
internal const val CHAT_ENTRANCE_STAGGER_MS = 30L
internal const val CHAT_ENTRANCE_STAGGER_LIMIT = 14
internal const val CHAT_ENTRANCE_SETTLE_MS = 1_000L

internal val ChatAvatarSlot = 28.dp
internal val ChatAvatarGap = 6.dp
internal val ChatTailWidth = 7.dp
internal val ChatLeadingIndent = ChatAvatarSlot + ChatAvatarGap + ChatTailWidth
internal val GoogleMapsGreen = Color(0xFF34A853)
internal val WazeBlue = Color(0xFF33CCFF)

internal sealed interface ChatRow {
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

internal fun buildChatRows(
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

internal sealed interface ActiveChatAction {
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
internal fun rememberChatBubbleShape(isMine: Boolean): Shape {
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

internal fun bubbleClusterBodyShape(mine: Boolean, clusterTop: Boolean): RoundedCornerShape {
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
internal fun rememberSystemAnimationsDisabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

@Composable
internal fun Modifier.chatEntrance(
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
internal fun ChatBubblePopBox(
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

internal fun formatCoords(lat: Double, lng: Double): String =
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
                                        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                                            SankaStagedLoader(
                                                label = "Loading older messages…",
                                                stillTryingLabel = "Still trying…",
                                                timeoutReason = "Couldn't load earlier messages.",
                                                style = SankaLoaderStyle.INLINE,
                                                retryKey = "$threadId-${conv.messages.size}",
                                                onRetry = { vm.inbox.loadOlder(threadId) }
                                            )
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
internal fun ChatHeader(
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

