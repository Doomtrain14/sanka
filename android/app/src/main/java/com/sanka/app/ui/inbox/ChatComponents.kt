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

@Composable
internal fun DaySeparator(label: String, modifier: Modifier = Modifier) {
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

internal data class SenderAvatarInfo(
    val displayName: String,
    val colorHex: String,
    val avatarFullUrl: String?
)

internal fun resolveSenderAvatar(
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
internal fun ChatSenderAvatar(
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
internal fun QuotedReplyStripe(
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
internal fun InlineLocationCard(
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
internal fun MessageBubbleRow(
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
internal fun ChatMessageActionsOverlay(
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
internal fun ChatActionPanelLayout(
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
internal fun ReactionPopButton(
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
internal fun ChatActionMenuRow(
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
internal fun OverlaidReactionBadge(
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
internal fun PendingBubbleRow(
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
internal fun TypingBubble(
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
internal fun ChatLocationDialog(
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
internal fun ChatLocationActionButton(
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
internal fun ChatComposer(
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
