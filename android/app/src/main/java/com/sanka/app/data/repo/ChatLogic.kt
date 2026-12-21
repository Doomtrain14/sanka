package com.sanka.app.data.repo

import com.sanka.app.data.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal val chatReactionChoices = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

internal fun ChatMessageDto.myReaction(userId: String?): String? =
    reactions?.firstOrNull { it.userId == userId }?.emoji

internal fun ChatMessageDto.toggleReaction(userId: String?, emoji: String): String =
    if (myReaction(userId) == emoji) "" else emoji

internal fun ChatMessageDto.groupSender(): String = senderName?.takeIf { it.isNotBlank() } ?: "Member"

internal fun ChatLocationDto.displayLabel(): String =
    label.trim().takeIf { it.isNotEmpty() }?.let { "📍 $it" } ?: "📍 Shared location"

internal fun ChatMessageDto.summaryText(): String =
    body.trim().takeIf { it.isNotEmpty() } ?: location?.displayLabel() ?: ""

internal fun ChatThreadDto.preview(myId: String?): String {
    val last = lastMessage ?: return if (isGroup) "Start the group chat" else "Say hi 👋"
    val text = last.summaryText()
    return when {
        last.senderId == myId -> "You: $text"
        isGroup -> "${last.groupSender()}: $text"
        else -> text
    }
}

internal fun InboxState.withReaction(event: ChatReactionEvent): InboxState {
    fun ChatMessageDto.updated() = if (id == event.messageId) copy(reactions = event.reactions) else this
    val conversation = conversations[event.threadId]
    return copy(
        threads = threads.map {
            if (it.id == event.threadId) it.copy(lastMessage = it.lastMessage?.updated()) else it
        },
        conversations = if (conversation == null) conversations else conversations + (
            event.threadId to conversation.copy(messages = conversation.messages.map { it.updated() })
        )
    )
}

internal fun InboxState.withMute(event: ChatMutedEvent): InboxState =
    copy(threads = threads.map { if (it.id == event.threadId) it.copy(muted = event.muted) else it })

internal fun ChatThreadDto.shouldAlert(visibleThreadId: String?): Boolean =
    !muted && unreadCount > 0 && id != visibleThreadId

internal fun InboxState.withMessage(event: ChatMessageEvent, mine: Boolean, viewing: Boolean): InboxState {
    val id = event.threadId
    val existing = thread(id)
    val groupId = event.groupId?.takeIf { it.isNotBlank() } ?: existing?.groupId
    val peer = if (groupId != null) {
        val group = existing?.peer?.takeIf { existing.isGroup } ?: ChatPeerDto(groupId, displayName = "Group chat")
        group.copy(displayName = event.groupName?.takeIf { it.isNotBlank() } ?: group.displayName)
    } else existing?.peer ?: event.sender
    val senderMatches = event.sender.userId == event.message.senderId
    val resolvedSenderName = if (groupId != null && event.message.senderName.isNullOrBlank() && senderMatches) {
        event.sender.displayName.ifBlank { event.sender.username }
    } else event.message.senderName
    val resolvedAvatarColor = event.message.senderAvatarColor?.takeIf { it.isNotBlank() }
        ?: event.sender.avatarColor.takeIf { senderMatches && it.isNotBlank() }
    val resolvedAvatarUrl = event.message.senderAvatarUrl?.takeIf { it.isNotBlank() }
        ?: event.sender.avatarUrl?.takeIf { senderMatches && it.isNotBlank() }
    val message = if (
        resolvedSenderName != event.message.senderName ||
        resolvedAvatarColor != event.message.senderAvatarColor ||
        resolvedAvatarUrl != event.message.senderAvatarUrl
    ) {
        event.message.copy(
            senderName = resolvedSenderName,
            senderAvatarColor = resolvedAvatarColor,
            senderAvatarUrl = resolvedAvatarUrl
        )
    } else event.message
    val updated = (existing ?: ChatThreadDto(id = id, peer = peer)).copy(
        peer = peer,
        groupId = groupId,
        muted = event.muted ?: existing?.muted ?: false,
        lastMessage = message,
        updatedAt = message.createdAt,
        unreadCount = when {
            mine || viewing -> 0
            existing?.lastMessage?.id == message.id -> existing.unreadCount
            else -> (existing?.unreadCount ?: 0) + 1
        }
    )
    val conversation = conversation(id)
    return copy(
        threads = listOf(updated) + threads.filterNot { it.id == id },
        conversations = conversations + (id to conversation.copy(
            messages = mergeChatMessages(conversation.messages, listOf(message)),
            pending = if (mine && message.clientId != null) {
                conversation.pending.filterNot { it.clientId == message.clientId }
            } else conversation.pending
        )),
        typingUntil = if (mine) typingUntil else typingUntil - id
    )
}

/** Server lists omit unused DMs but always include active groups, even those with no history. */
internal fun InboxState.withThreads(fetched: List<ChatThreadDto>): InboxState {
    val fetchedIds = fetched.mapTo(mutableSetOf()) { it.id }
    val extras = threads.filter { !it.isGroup && it.lastMessage == null && it.id !in fetchedIds }
    val removed = threads.filter { it.isGroup && it.id !in fetchedIds }.map { it.id }
    return copy(
        threads = fetched + extras,
        conversations = conversations - removed,
        typingUntil = typingUntil - removed,
        loadingThreads = false,
        loadedThreads = true
    )
}

internal fun InboxState.withoutHistory(threadId: String, keepGroup: Boolean): InboxState = copy(
    threads = threads.mapNotNull {
        when {
            it.id != threadId -> it
            it.isGroup && keepGroup -> it.copy(lastMessage = null, unreadCount = 0)
            else -> null
        }
    },
    conversations = conversations - threadId,
    typingUntil = typingUntil - threadId
)

/** Parses server RFC 3339 timestamps (variable fraction digits, `Z` or numeric offsets). */
fun parseServerInstant(iso: String?): Instant? {
    if (iso.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()
        ?: runCatching { Instant.parse(iso) }.getOrNull()
}

private fun ChatMessageDto.sortKey(): Instant = parseServerInstant(createdAt) ?: Instant.EPOCH

/**
 * Merges message pages and live events: one entry per id (newer copies win) in chronological order.
 * String timestamps can't be compared lexically because the server trims trailing fraction zeros.
 */
fun mergeChatMessages(existing: List<ChatMessageDto>, incoming: List<ChatMessageDto>): List<ChatMessageDto> {
    if (incoming.isEmpty()) return existing
    val byId = LinkedHashMap<String, ChatMessageDto>(existing.size + incoming.size)
    existing.forEach { byId[it.id] = it }
    incoming.forEach { byId[it.id] = it }
    return byId.values.sortedWith(compareBy<ChatMessageDto> { it.sortKey() }.thenBy { it.id })
}

/** Day separator label for the conversation timeline. */
fun chatDayLabel(instant: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val day = instant.atZone(zone).toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    return when (ChronoUnit.DAYS.between(day, today)) {
        0L -> "Today"
        1L -> "Yesterday"
        in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()))
        else -> if (day.year == today.year) {
            day.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
        } else {
            day.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))
        }
    }
}

/** True when a day separator belongs before [current] given the message shown above it. */
fun needsDaySeparator(previous: ChatMessageDto?, current: ChatMessageDto, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    val cur = parseServerInstant(current.createdAt) ?: return previous == null
    val prev = previous?.let { parseServerInstant(it.createdAt) } ?: return true
    val a: LocalDate = prev.atZone(zone).toLocalDate()
    val b: LocalDate = cur.atZone(zone).toLocalDate()
    return a != b
}

/** Messages within this window from the same sender are visually grouped (no repeated avatar/time). */
fun isSameChatCluster(previous: ChatMessageDto?, current: ChatMessageDto, windowSeconds: Long = 300): Boolean {
    if (previous == null || previous.senderId != current.senderId) return false
    val a = parseServerInstant(previous.createdAt) ?: return false
    val b = parseServerInstant(current.createdAt) ?: return false
    return ChronoUnit.SECONDS.between(a, b) in 0..windowSeconds
}

/** Whether the peer's read watermark covers this message ("Seen" receipt). */
fun isSeenByPeer(message: ChatMessageDto, peerLastReadAt: String?): Boolean {
    val read = parseServerInstant(peerLastReadAt) ?: return false
    val sent = parseServerInstant(message.createdAt) ?: return false
    return !read.isBefore(sent)
}

/** Short clock time for a bubble, e.g. "9:41 PM". */
fun chatClockTime(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String {
    val instant = parseServerInstant(iso) ?: return ""
    return instant.atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
}

/** Compact timestamp for chat and notification lists: time today, weekday this week, else date. */
fun chatListTimestamp(iso: String?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val instant = parseServerInstant(iso) ?: return ""
    val day = instant.atZone(zone).toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    return when (ChronoUnit.DAYS.between(day, today)) {
        0L -> chatClockTime(iso, zone)
        1L -> "Yesterday"
        in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault()))
        else -> day.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
    }
}
