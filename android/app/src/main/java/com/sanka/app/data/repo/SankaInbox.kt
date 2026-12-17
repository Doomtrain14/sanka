package com.sanka.app.data.repo

import android.content.Context
import com.sanka.app.data.api.RealtimeEvent
import com.sanka.app.data.api.SankaWebSocket
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.*
import com.sanka.app.service.SankaNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.util.UUID

/** An outgoing message shown immediately while the server confirms it. */
data class PendingChatMessage(
    val clientId: String,
    val body: String,
    val createdAt: String,
    val failed: Boolean = false
)

data class ChatConversationState(
    val messages: List<ChatMessageDto> = emptyList(),
    val pending: List<PendingChatMessage> = emptyList(),
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val loadingOlder: Boolean = false,
    val hasMoreOlder: Boolean = true,
    val peerLastReadAt: String? = null,
    val canSend: Boolean = true,
    val error: String? = null
)

data class InboxState(
    val notifications: List<NotificationDto> = emptyList(),
    val unreadNotifications: Int = 0,
    val threads: List<ChatThreadDto> = emptyList(),
    val contacts: List<ChatPeerDto> = emptyList(),
    val loadingNotifications: Boolean = false,
    val loadingThreads: Boolean = false,
    val loadedNotifications: Boolean = false,
    val loadedThreads: Boolean = false,
    val conversations: Map<String, ChatConversationState> = emptyMap(),
    /** threadId -> epoch millis until which the peer counts as typing. */
    val typingUntil: Map<String, Long> = emptyMap(),
    val connected: Boolean = false
) {
    val unreadChats: Int get() = threads.sumOf { it.unreadCount }
    val badgeCount: Int get() = unreadChats + unreadNotifications

    fun thread(id: String): ChatThreadDto? = threads.firstOrNull { it.id == id }
    fun conversation(id: String): ChatConversationState = conversations[id] ?: ChatConversationState()
    fun isPeerTyping(threadId: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        (typingUntil[threadId] ?: 0L) > nowMs
}

/** Signals for the rest of the app when inbox events imply other data changed. */
enum class InboxSignal { GROUPS_CHANGED, GROUP_INVITES_CHANGED, BUBBLE_EVENTS_CHANGED }

/**
 * App-scoped owner of the notification inbox and member chat. It lives as long as the process
 * (kept alive by the location service while sharing), so system notifications still arrive
 * when no screen is open.
 */
class SankaInbox(
    context: Context,
    private val repo: SankaRepository
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val prefs = appContext.getSharedPreferences("sanka_inbox_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(InboxState())
    val state: StateFlow<InboxState> = _state.asStateFlow()

    private val _signals = MutableSharedFlow<InboxSignal>(extraBufferCapacity = 16)
    val signals: SharedFlow<InboxSignal> = _signals

    /** Bubble alert text for in-app banners while a screen is visible. */
    private val _banners = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val banners: SharedFlow<String> = _banners

    private val _foreground = MutableStateFlow(false)
    /** True while a Sanka screen is visible. */
    val foreground: StateFlow<Boolean> = _foreground

    val appInForeground: Boolean get() = _foreground.value

    /** The conversation currently on screen (suppresses its notifications and marks it read live). */
    @Volatile var visibleThreadId: String? = null

    private val seenNotifications = BoundedIdSet(prefs, "seen_notifications", 300)
    private val seenMessages = BoundedIdSet(prefs, "seen_chat_messages", 400)
    private val typingSentAt = HashMap<String, Long>()
    private val typingStopJobs = HashMap<String, Job>()
    private var catchUpJob: Job? = null
    @Volatile private var lastBackgroundPollMs = 0L

    private val me: String? get() = repo.store.loadUser()?.id
    private fun signedIn() = repo.store.serverUrl.isNotBlank() && !repo.store.accessToken.isNullOrBlank()

    fun start() {
        scope.launch { repo.realtimeEvents.collect { handleEvent(it) } }
        scope.launch { repo.webSocket.connected.collect { c -> _state.update { it.copy(connected = c) } } }
        // Both loops only run while a screen is visible, so they never wake a phone in a pocket.
        scope.launch {
            while (true) {
                _foreground.first { it }
                delay(2_000)
                val now = System.currentTimeMillis()
                val typing = _state.value.typingUntil
                if (typing.values.any { it <= now }) {
                    _state.update { s -> s.copy(typingUntil = s.typingUntil.filterValues { it > now }) }
                }
            }
        }
        // Fallback while the app is open: if the realtime socket is down (flaky network or a proxy
        // dropping WebSockets) keep chats and alerts fresh by polling instead of waiting.
        scope.launch {
            var tick = 0
            while (true) {
                _foreground.first { it }
                delay(4_000)
                tick++
                if (!appInForeground || !signedIn() || _state.value.connected) continue
                visibleThreadId?.let { loadNewer(it) }
                if (tick % 5 == 0) catchUp(postAlerts = false)
            }
        }
    }

    /**
     * Called on every background location fix. If the socket isn't connected, poll for new
     * chats/alerts (at most once a minute) so system notifications still show up.
     */
    fun backgroundPollIfDue() {
        if (appInForeground || !signedIn() || _state.value.connected) return
        val now = System.currentTimeMillis()
        if (now - lastBackgroundPollMs < 60_000) return
        lastBackgroundPollMs = now
        repo.connectRealtimeIfAuthenticated()
        repo.webSocket.reconnectNow()
        catchUp(postAlerts = true)
    }

    fun onAppForegroundChanged(foreground: Boolean) {
        _foreground.value = foreground
        repo.webSocket.setBackground(!foreground)
        if (foreground && signedIn()) {
            repo.connectRealtimeIfAuthenticated()
            repo.webSocket.reconnectNow()
            catchUp(postAlerts = false)
        }
    }

    /** Clears all inbox state and alerts (sign-out). */
    fun reset() {
        catchUpJob?.cancel()
        visibleThreadId = null
        _state.value = InboxState()
        SankaNotifications.cancelInboxAlerts(appContext)
    }

    private fun api() = repo.apiFor()

    // ---------------------------------------------------------------- realtime

    private suspend fun handleEvent(ev: RealtimeEvent) {
        if (!signedIn()) return
        when (ev.type) {
            SankaWebSocket.EVENT_CONNECTED -> catchUp(postAlerts = !appInForeground)
            "notification.new" -> runCatching { json.decodeFromString<NotificationDto>(ev.rawPayload) }
                .getOrNull()?.let { onNotification(it) }
            "notification.state" -> {
                val unread = runCatching {
                    json.parseToJsonElement(ev.rawPayload).jsonObject["unread_count"]?.jsonPrimitive?.intOrNull
                }.getOrNull()
                if (unread != null) {
                    _state.update { s ->
                        s.copy(
                            unreadNotifications = unread,
                            notifications = if (unread == 0) s.notifications.map { it.copy(read = true) } else s.notifications
                        )
                    }
                    if (unread == 0) refreshNotificationsQuietly()
                }
            }
            "chat.message" -> runCatching { json.decodeFromString<ChatMessageEvent>(ev.rawPayload) }
                .getOrNull()?.let { onChatMessage(it) }
            "chat.read" -> runCatching { json.decodeFromString<ChatReadEvent>(ev.rawPayload) }
                .getOrNull()?.let { onChatRead(it) }
            "chat.typing" -> runCatching { json.decodeFromString<ChatTypingEvent>(ev.rawPayload) }
                .getOrNull()?.let { t ->
                    if (t.userId == me) return@let
                    _state.update { s ->
                        val map = s.typingUntil.toMutableMap()
                        if (t.typing) map[t.threadId] = System.currentTimeMillis() + 7_000 else map.remove(t.threadId)
                        s.copy(typingUntil = map)
                    }
                }
            "chat.deleted" -> runCatching { json.decodeFromString<ChatDeletedEvent>(ev.rawPayload) }
                .getOrNull()?.let { d ->
                    updateConversation(d.threadId) { c -> c.copy(messages = c.messages.filterNot { it.id == d.messageId }) }
                    refreshThreadsQuietly()
                }
            "chat.cleared" -> runCatching {
                json.parseToJsonElement(ev.rawPayload).jsonObject["thread_id"]?.jsonPrimitive?.content
            }.getOrNull()?.let { removeThreadLocally(it) }
            "bubble.triggered" -> onBubbleTriggered(ev.rawPayload)
        }
    }

    private fun onNotification(n: NotificationDto) {
        _state.update { s ->
            val exists = s.notifications.any { it.id == n.id }
            s.copy(
                notifications = if (exists) s.notifications else listOf(n) + s.notifications,
                unreadNotifications = if (!exists && !n.read) s.unreadNotifications + 1 else s.unreadNotifications
            )
        }
        when (n.type) {
            "group_invite" -> _signals.tryEmit(InboxSignal.GROUP_INVITES_CHANGED)
            "member_joined", "removed_from_group" -> _signals.tryEmit(InboxSignal.GROUPS_CHANGED)
            "bubble_alert" -> _signals.tryEmit(InboxSignal.BUBBLE_EVENTS_CHANGED)
        }
        // Bubble alerts already raise their own system notification from bubble.triggered.
        if (n.type != "bubble_alert" && !n.read) postActivityAlert(n)
    }

    private fun onBubbleTriggered(raw: String) {
        runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val bubbleName = obj["bubble_name"]?.jsonPrimitive?.content ?: "Bubble"
            val subject = obj["subject_name"]?.jsonPrimitive?.content ?: "Friend"
            val eventType = obj["event_type"]?.jsonPrimitive?.content ?: "enter"
            val verb = if (eventType == "exit") "left" else "arrived at"
            val msg = "$subject $verb $bubbleName"
            SankaNotifications.showBubbleAlert(appContext, "Sanka • $bubbleName", msg, System.currentTimeMillis().toInt())
            _banners.tryEmit(msg)
        }
        _signals.tryEmit(InboxSignal.BUBBLE_EVENTS_CHANGED)
    }

    private fun onChatMessage(ev: ChatMessageEvent) {
        val msg = ev.message
        val mine = msg.senderId == me
        val viewing = !mine && visibleThreadId == ev.threadId && appInForeground
        val known = _state.value.threads.any { it.id == ev.threadId }

        updateConversation(ev.threadId) { c ->
            c.copy(
                messages = mergeChatMessages(c.messages, listOf(msg)),
                pending = if (mine && msg.clientId != null) c.pending.filterNot { it.clientId == msg.clientId } else c.pending
            )
        }
        _state.update { s ->
            val map = s.typingUntil.toMutableMap()
            if (!mine) map.remove(ev.threadId)
            s.copy(threads = bumpThread(s.threads, ev, mine, viewing), typingUntil = map)
        }
        if (!known) refreshThreadsQuietly()

        if (mine) return
        if (viewing) {
            markThreadRead(ev.threadId)
            seenMessages.add(msg.id)
            return
        }
        postChatAlert(ev.threadId, ev.sender, msg)
    }

    private fun bumpThread(threads: List<ChatThreadDto>, ev: ChatMessageEvent, mine: Boolean, viewing: Boolean): List<ChatThreadDto> {
        val existing = threads.firstOrNull { it.id == ev.threadId }
        val updated = (existing ?: ChatThreadDto(id = ev.threadId, peer = ev.sender)).copy(
            lastMessage = ev.message,
            updatedAt = ev.message.createdAt,
            unreadCount = when {
                mine || viewing -> 0
                else -> (existing?.unreadCount ?: 0) + 1
            }
        )
        return listOf(updated) + threads.filterNot { it.id == ev.threadId }
    }

    private fun onChatRead(ev: ChatReadEvent) {
        if (ev.userId == me) {
            _state.update { s -> s.copy(threads = s.threads.map { if (it.id == ev.threadId) it.copy(unreadCount = 0) else it }) }
            SankaNotifications.cancelChat(appContext, ev.threadId)
        } else {
            _state.update { s -> s.copy(threads = s.threads.map { if (it.id == ev.threadId) it.copy(peerLastReadAt = ev.readAt) else it }) }
            updateConversation(ev.threadId) { it.copy(peerLastReadAt = ev.readAt) }
        }
    }

    // ---------------------------------------------------------------- system notifications

    private fun avatarFor(url: String?) = AvatarImageCache.resolveFullUrl(repo.store.serverUrl, url)

    private fun postChatAlert(threadId: String, sender: ChatPeerDto, msg: ChatMessageDto) {
        if (!seenMessages.add(msg.id)) return
        scope.launch {
            val avatar = AvatarImageCache.load(avatarFor(sender.avatarUrl))
            val sentAt = parseServerInstant(msg.createdAt)?.toEpochMilli() ?: System.currentTimeMillis()
            SankaNotifications.showChatMessage(
                appContext, threadId, sender.userId, sender.displayName.ifBlank { sender.username }, msg.body, sentAt, avatar
            )
        }
    }

    private fun postActivityAlert(n: NotificationDto) {
        if (!seenNotifications.add(n.id)) return
        scope.launch {
            val avatar = AvatarImageCache.load(avatarFor(n.actor?.avatarUrl))
            SankaNotifications.showActivity(appContext, n.id, n.title.ifBlank { "Sanka" }, n.body, avatar)
        }
    }

    /**
     * Reloads inbox + chat lists after (re)connecting. Unread items that were never alerted are
     * posted as system notifications; the very first sync for an account only primes the seen set.
     */
    fun catchUp(postAlerts: Boolean) {
        if (!signedIn()) return
        catchUpJob?.cancel()
        catchUpJob = scope.launch {
            val userId = me ?: return@launch
            val primedKey = "primed_$userId"
            val primed = prefs.getBoolean(primedKey, false)
            val notes = runCatching { api().listNotifications() }.getOrNull()
            val chats = runCatching { api().listChats() }.getOrNull()
            if (notes != null) {
                _state.update { it.copy(notifications = notes.notifications, unreadNotifications = notes.unreadCount, loadedNotifications = true) }
            }
            if (chats != null) applyThreads(chats.threads)
            val recentCutoff = Instant.now().minusSeconds(3 * 24 * 3600)
            if (!primed || !postAlerts) {
                // Already visible in the app (or first sync): remember them without alerting.
                notes?.notifications?.forEach { seenNotifications.add(it.id) }
                chats?.threads?.forEach { t -> t.lastMessage?.let { seenMessages.add(it.id) } }
                if (!primed && notes != null && chats != null) prefs.edit().putBoolean(primedKey, true).apply()
            } else {
                notes?.notifications
                    ?.filter { !it.read && it.type != "bubble_alert" && (parseServerInstant(it.createdAt) ?: Instant.EPOCH).isAfter(recentCutoff) }
                    ?.reversed()
                    ?.forEach { postActivityAlert(it) }
                chats?.threads
                    ?.filter { it.unreadCount > 0 && it.id != visibleThreadId }
                    ?.forEach { t ->
                        val last = t.lastMessage ?: return@forEach
                        if (last.senderId != userId && (parseServerInstant(last.createdAt) ?: Instant.EPOCH).isAfter(recentCutoff)) {
                            postChatAlert(t.id, t.peer, last)
                        }
                    }
            }
            visibleThreadId?.let { loadNewer(it) }
        }
    }

    // ---------------------------------------------------------------- notifications API

    fun refreshNotifications() {
        if (!signedIn()) return
        scope.launch {
            _state.update { it.copy(loadingNotifications = true) }
            val res = runCatching { api().listNotifications() }
            _state.update { s ->
                res.getOrNull()?.let {
                    s.copy(notifications = it.notifications, unreadNotifications = it.unreadCount, loadingNotifications = false, loadedNotifications = true)
                } ?: s.copy(loadingNotifications = false)
            }
        }
    }

    private fun refreshNotificationsQuietly() {
        scope.launch {
            runCatching { api().listNotifications() }.getOrNull()?.let { res ->
                _state.update { it.copy(notifications = res.notifications, unreadNotifications = res.unreadCount) }
            }
        }
    }

    fun markAllNotificationsRead() {
        if (_state.value.unreadNotifications == 0 && _state.value.notifications.none { !it.read }) return
        _state.update { s -> s.copy(unreadNotifications = 0, notifications = s.notifications.map { it.copy(read = true) }) }
        scope.launch {
            runCatching { api().markNotificationsRead(MarkNotificationsReadRequest()) }
                .getOrNull()?.let { r -> _state.update { it.copy(unreadNotifications = r.unreadCount) } }
        }
    }

    fun markNotificationRead(id: String) {
        val target = _state.value.notifications.firstOrNull { it.id == id } ?: return
        SankaNotifications.cancelActivity(appContext, id)
        if (target.read) return
        _state.update { s ->
            s.copy(
                notifications = s.notifications.map { if (it.id == id) it.copy(read = true) else it },
                unreadNotifications = (s.unreadNotifications - 1).coerceAtLeast(0)
            )
        }
        scope.launch {
            runCatching { api().markNotificationsRead(MarkNotificationsReadRequest(listOf(id))) }
                .getOrNull()?.let { r -> _state.update { it.copy(unreadNotifications = r.unreadCount) } }
        }
    }

    /** Locally records the outcome of an answered group invite so its card stops offering actions. */
    fun resolveInviteNotification(inviteId: String, status: String) {
        _state.update { s ->
            s.copy(notifications = s.notifications.map {
                if (it.type == "group_invite" && it.data["invite_id"] == inviteId) it.copy(read = true, data = it.data + ("status" to status)) else it
            })
        }
        refreshNotificationsQuietly()
    }

    fun deleteNotification(id: String, onError: (String) -> Unit = {}) {
        val before = _state.value
        val target = before.notifications.firstOrNull { it.id == id } ?: return
        SankaNotifications.cancelActivity(appContext, id)
        _state.update { s ->
            s.copy(
                notifications = s.notifications.filterNot { it.id == id },
                unreadNotifications = if (!target.read) (s.unreadNotifications - 1).coerceAtLeast(0) else s.unreadNotifications
            )
        }
        scope.launch {
            runCatching { api().deleteNotification(id) }
                .onSuccess { r -> _state.update { it.copy(unreadNotifications = r.unreadCount) } }
                .onFailure { err ->
                    _state.update { it.copy(notifications = before.notifications, unreadNotifications = before.unreadNotifications) }
                    onError(err.apiMessage("Couldn't delete notification"))
                }
        }
    }

    fun clearNotifications(onlyRead: Boolean, onError: (String) -> Unit = {}) {
        val before = _state.value
        _state.update { s ->
            if (onlyRead) s.copy(notifications = s.notifications.filterNot { it.read })
            else s.copy(notifications = emptyList(), unreadNotifications = 0)
        }
        if (!onlyRead) SankaNotifications.cancelInboxAlerts(appContext)
        scope.launch {
            runCatching { api().clearNotifications(if (onlyRead) "read" else "all") }
                .onSuccess { r -> _state.update { it.copy(unreadNotifications = r.unreadCount) } }
                .onFailure { err ->
                    _state.update { it.copy(notifications = before.notifications, unreadNotifications = before.unreadNotifications) }
                    onError(err.apiMessage("Couldn't clear notifications"))
                }
        }
    }

    // ---------------------------------------------------------------- chat API

    private fun applyThreads(threads: List<ChatThreadDto>) {
        _state.update { s ->
            // Keep freshly opened conversations that have no messages yet.
            val extras = s.threads.filter { t -> t.lastMessage == null && threads.none { it.id == t.id } }
            s.copy(threads = threads + extras, loadingThreads = false, loadedThreads = true)
        }
    }

    fun refreshThreads() {
        if (!signedIn()) return
        scope.launch {
            _state.update { it.copy(loadingThreads = true) }
            runCatching { api().listChats() }
                .onSuccess { applyThreads(it.threads) }
                .onFailure { _state.update { it.copy(loadingThreads = false) } }
        }
    }

    private fun refreshThreadsQuietly() {
        scope.launch { runCatching { api().listChats() }.getOrNull()?.let { applyThreads(it.threads) } }
    }

    fun loadContacts() {
        if (!signedIn()) return
        scope.launch {
            runCatching { api().listChatContacts() }.getOrNull()?.let { r -> _state.update { it.copy(contacts = r.contacts) } }
        }
    }

    /** Opens (or creates) the conversation with [userId] and returns its thread id. */
    suspend fun openThreadWith(userId: String): Result<ChatThreadDto> = runCatching {
        val existing = _state.value.threads.firstOrNull { it.peer.userId == userId }
        existing ?: api().openChat(OpenChatRequest(userId)).also { t ->
            _state.update { s -> if (s.threads.any { it.id == t.id }) s else s.copy(threads = s.threads + t) }
        }
    }

    private fun updateConversation(threadId: String, transform: (ChatConversationState) -> ChatConversationState) {
        _state.update { s ->
            val cur = s.conversations[threadId] ?: ChatConversationState()
            s.copy(conversations = s.conversations + (threadId to transform(cur)))
        }
    }

    /** Loads the latest page for a conversation that just came on screen and marks it read. */
    fun openConversation(threadId: String) {
        visibleThreadId = threadId
        SankaNotifications.cancelChat(appContext, threadId)
        if (_state.value.thread(threadId) == null) {
            scope.launch {
                runCatching { api().getChat(threadId) }.getOrNull()?.let { t ->
                    _state.update { s -> if (s.threads.any { it.id == t.id }) s else s.copy(threads = s.threads + t) }
                }
            }
        }
        val conv = _state.value.conversation(threadId)
        if (conv.loadedOnce) {
            loadNewer(threadId)
        } else {
            updateConversation(threadId) { it.copy(loading = true, error = null) }
            scope.launch {
                runCatching { api().listChatMessages(threadId, limit = 60) }
                    .onSuccess { page ->
                        updateConversation(threadId) { c ->
                            c.copy(
                                messages = mergeChatMessages(c.messages, page.messages),
                                loading = false,
                                loadedOnce = true,
                                hasMoreOlder = page.messages.size >= 60,
                                peerLastReadAt = page.peerLastReadAt ?: c.peerLastReadAt,
                                canSend = page.canSend
                            )
                        }
                    }
                    .onFailure { err ->
                        updateConversation(threadId) { it.copy(loading = false, error = err.apiMessage("Couldn't load messages")) }
                    }
            }
        }
        markThreadRead(threadId)
    }

    fun closeConversation(threadId: String) {
        if (visibleThreadId == threadId) visibleThreadId = null
        setTyping(threadId, false)
    }

    private fun loadNewer(threadId: String) {
        scope.launch {
            val last = _state.value.conversation(threadId).messages.lastOrNull()?.createdAt
            runCatching { api().listChatMessages(threadId, limit = 200, after = last) }
                .getOrNull()?.let { page ->
                    updateConversation(threadId) { c ->
                        c.copy(
                            messages = mergeChatMessages(c.messages, page.messages),
                            peerLastReadAt = page.peerLastReadAt ?: c.peerLastReadAt,
                            canSend = page.canSend,
                            loadedOnce = true,
                            loading = false
                        )
                    }
                    if (page.messages.any { it.senderId != me } && visibleThreadId == threadId) markThreadRead(threadId)
                }
        }
    }

    fun loadOlder(threadId: String) {
        val conv = _state.value.conversation(threadId)
        if (conv.loadingOlder || !conv.hasMoreOlder || conv.messages.isEmpty()) return
        updateConversation(threadId) { it.copy(loadingOlder = true) }
        scope.launch {
            val oldest = conv.messages.first().createdAt
            runCatching { api().listChatMessages(threadId, limit = 60, before = oldest) }
                .onSuccess { page ->
                    updateConversation(threadId) { c ->
                        c.copy(messages = mergeChatMessages(c.messages, page.messages), loadingOlder = false, hasMoreOlder = page.messages.size >= 60)
                    }
                }
                .onFailure { updateConversation(threadId) { it.copy(loadingOlder = false) } }
        }
    }

    fun markThreadRead(threadId: String) {
        _state.update { s -> s.copy(threads = s.threads.map { if (it.id == threadId) it.copy(unreadCount = 0) else it }) }
        SankaNotifications.cancelChat(appContext, threadId)
        scope.launch { runCatching { api().markChatRead(threadId) } }
    }

    fun send(threadId: String, rawBody: String) {
        val body = rawBody.trim()
        if (body.isEmpty()) return
        val pending = PendingChatMessage(
            clientId = UUID.randomUUID().toString(),
            body = body,
            createdAt = Instant.now().toString()
        )
        updateConversation(threadId) { it.copy(pending = it.pending + pending) }
        setTyping(threadId, false)
        deliver(threadId, pending)
    }

    fun retry(threadId: String, clientId: String) {
        val p = _state.value.conversation(threadId).pending.firstOrNull { it.clientId == clientId } ?: return
        updateConversation(threadId) { c -> c.copy(pending = c.pending.map { if (it.clientId == clientId) it.copy(failed = false) else it }) }
        deliver(threadId, p.copy(failed = false))
    }

    fun discardPending(threadId: String, clientId: String) {
        updateConversation(threadId) { c -> c.copy(pending = c.pending.filterNot { it.clientId == clientId }) }
    }

    private fun deliver(threadId: String, pending: PendingChatMessage) {
        scope.launch {
            runCatching { api().sendChatMessage(threadId, SendChatMessageRequest(pending.body, pending.clientId)) }
                .onSuccess { msg ->
                    updateConversation(threadId) { c ->
                        c.copy(
                            messages = mergeChatMessages(c.messages, listOf(msg)),
                            pending = c.pending.filterNot { it.clientId == pending.clientId }
                        )
                    }
                    val peer = _state.value.thread(threadId)?.peer
                    if (peer != null) {
                        _state.update { s ->
                            s.copy(threads = bumpThread(s.threads, ChatMessageEvent(threadId, msg, peer), mine = true, viewing = true))
                        }
                    }
                }
                .onFailure { err ->
                    val message = err.apiMessage("Message not sent")
                    updateConversation(threadId) { c ->
                        c.copy(
                            pending = c.pending.map { if (it.clientId == pending.clientId) it.copy(failed = true) else it },
                            error = message,
                            canSend = if (message.contains("share a group", ignoreCase = true)) false else c.canSend
                        )
                    }
                }
        }
    }

    fun clearConversationError(threadId: String) = updateConversation(threadId) { it.copy(error = null) }

    private fun removeThreadLocally(threadId: String) {
        SankaNotifications.cancelChat(appContext, threadId)
        _state.update { s ->
            s.copy(
                threads = s.threads.filterNot { it.id == threadId },
                conversations = s.conversations - threadId,
                typingUntil = s.typingUntil - threadId
            )
        }
    }

    /** Removes a conversation from this user's inbox only; the other person keeps their copy. */
    fun clearThread(threadId: String, onError: (String) -> Unit = {}) {
        val before = _state.value
        if (visibleThreadId == threadId) visibleThreadId = null
        removeThreadLocally(threadId)
        scope.launch {
            runCatching { api().clearChat(threadId) }
                .onFailure { err ->
                    _state.update { it.copy(threads = before.threads, conversations = before.conversations) }
                    onError(err.apiMessage("Couldn't remove conversation"))
                }
        }
    }

    fun deleteMessage(threadId: String, messageId: String, onError: (String) -> Unit = {}) {
        val before = _state.value.conversation(threadId).messages
        updateConversation(threadId) { c -> c.copy(messages = c.messages.filterNot { it.id == messageId }) }
        scope.launch {
            runCatching { api().deleteChatMessage(threadId, messageId) }
                .onSuccess { refreshThreadsQuietly() }
                .onFailure { err ->
                    updateConversation(threadId) { it.copy(messages = before) }
                    onError(err.apiMessage("Couldn't delete message"))
                }
        }
    }

    /** Throttled typing indicator: at most one "typing" ping every 4s, and one "stopped" when done. */
    @Synchronized
    fun setTyping(threadId: String, typing: Boolean) {
        if (!signedIn()) return
        val now = System.currentTimeMillis()
        typingStopJobs.remove(threadId)?.cancel()
        if (typing) {
            val last = typingSentAt[threadId] ?: 0L
            if (now - last > 4_000) {
                typingSentAt[threadId] = now
                scope.launch { runCatching { api().sendChatTyping(threadId, ChatTypingRequest(true)) } }
            }
            typingStopJobs[threadId] = scope.launch {
                delay(5_000)
                setTyping(threadId, false)
            }
        } else if (typingSentAt.remove(threadId) != null) {
            scope.launch { runCatching { api().sendChatTyping(threadId, ChatTypingRequest(false)) } }
        }
    }
}

/** Insertion-ordered set of recent ids persisted in SharedPreferences, capped at [capacity]. */
private class BoundedIdSet(
    private val prefs: android.content.SharedPreferences,
    private val key: String,
    private val capacity: Int
) {
    private val ids: LinkedHashSet<String> = LinkedHashSet(
        prefs.getString(key, "").orEmpty().split(',').filter { it.isNotBlank() }
    )

    /** Returns true when the id was not seen before. */
    @Synchronized
    fun add(id: String): Boolean {
        if (!ids.add(id)) return false
        while (ids.size > capacity) ids.remove(ids.first())
        prefs.edit().putString(key, ids.joinToString(",")).apply()
        return true
    }
}
