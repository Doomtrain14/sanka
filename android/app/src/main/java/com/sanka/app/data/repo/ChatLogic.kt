package com.sanka.app.data.repo

import com.sanka.app.data.model.ChatMessageDto
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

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
