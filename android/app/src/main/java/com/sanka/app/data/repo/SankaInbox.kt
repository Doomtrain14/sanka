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
import kotlinx.coroutines.ensureActive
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
import retrofit2.HttpException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** An outgoing message shown immediately while the server confirms it. */
data class PendingChatMessage(
    val clientId: String,
    val body: String,
    val createdAt: String,
    val failed: Boolean = false,
    val replyTo: ChatReplyPreviewDto? = null,
    val location: ChatLocationDto? = null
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

    private val _unavailableChats = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val unavailableChats: SharedFlow<String> = _unavailableChats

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
    private val threadRevision = AtomicLong()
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
        threadRevision.incrementAndGet()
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
            "chat.reaction" -> runCatching { json.decodeFromString<ChatReactionEvent>(ev.rawPayload) }
                .getOrNull()?.let { event -> _state.update { it.withReaction(event) } }
            "chat.muted" -> runCatching { json.decodeFromString<ChatMutedEvent>(ev.rawPayload) }
                .getOrNull()?.let { onChatMuted(it) }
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
                    updateLoadedConversation(d.threadId) { c -> c.copy(messages = c.messages.filterNot { it.id == d.messageId }) }
                    refreshThreadsQuietly()
                }
            "chat.cleared" -> runCatching {
                json.parseToJsonElement(ev.rawPayload).jsonObject["thread_id"]?.jsonPrimitive?.content
            }.getOrNull()?.let { clearHistoryLocally(it) }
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
            "member_joined", "removed_from_group" -> {
                if (n.type == "removed_from_group") n.data["group_id"]?.let { dropGroupChat(it) }
                refreshThreadsQuietly()
                _signals.tryEmit(InboxSignal.GROUPS_CHANGED)
            }
            "bubble_alert" -> _signals.tryEmit(InboxSignal.BUBBLE_EVENTS_CHANGED)
        }
        // Bubble alerts already raise their own system notification from bubble.triggered.
        if (n.type != "bubble_alert" && !n.read) postActivityAlert(n)
    }

    private fun onBubbleTriggered(raw: String) {
        runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val bubbleName = obj["bubble_name"]?.jsonPrimitive?.content ?: "Place alert"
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

        _state.update { it.withMessage(ev, mine, viewing) }
        if (!known) refreshThreadsQuietly()

        if (mine) return
        if (viewing) {
            markThreadRead(ev.threadId)
            seenMessages.add(msg.id)
            return
        }
        postChatAlert(ev.threadId, ev.sender, msg, ev.muted == true)
    }

    private fun onChatMuted(event: ChatMutedEvent) {
        threadRevision.incrementAndGet()
        _state.update { it.withMute(event) }
        if (event.muted) {
            _state.value.thread(event.threadId)?.lastMessage?.let { seenMessages.add(it.id) }
            SankaNotifications.cancelChat(appContext, event.threadId)
        }
        if (_state.value.thread(event.threadId) == null) refreshThreadsQuietly()
    }

    private fun onChatRead(ev: ChatReadEvent) {
        if (ev.userId == me) {
            _state.update { s -> s.copy(threads = s.threads.map { if (it.id == ev.threadId) it.copy(unreadCount = 0) else it }) }
            SankaNotifications.cancelChat(appContext, ev.threadId)
        } else if (_state.value.thread(ev.threadId)?.isGroup == false) {
            _state.update { s -> s.copy(threads = s.threads.map { if (it.id == ev.threadId) it.copy(peerLastReadAt = ev.readAt) else it }) }
            updateConversation(ev.threadId) { it.copy(peerLastReadAt = ev.readAt) }
        }
    }

    // ---------------------------------------------------------------- system notifications

    private fun avatarFor(url: String?) = AvatarImageCache.resolveFullUrl(repo.store.serverUrl, url)

    private fun postChatAlert(threadId: String, sender: ChatPeerDto, msg: ChatMessageDto, muted: Boolean) {
        // Record even suppressed messages so unmuting doesn't replay them at the next catch-up.
        if (!seenMessages.add(msg.id) || muted || _state.value.thread(threadId)?.muted != false) return
        scope.launch {
            val avatarPath = sender.avatarUrl.takeIf { sender.userId == msg.senderId && !it.isNullOrBlank() }
                ?: msg.senderAvatarUrl?.takeIf { it.isNotBlank() }
            val avatar = AvatarImageCache.load(avatarFor(avatarPath))
            val thread = _state.value.thread(threadId) ?: return@launch
            if (!thread.shouldAlert(visibleThreadId)) return@launch
            val senderName = if (sender.userId == msg.senderId) sender.displayName.ifBlank { sender.username } else msg.groupSender()
            val sentAt = parseServerInstant(msg.createdAt)?.toEpochMilli() ?: System.currentTimeMillis()
            SankaNotifications.showChatMessage(
                appContext, threadId, msg.senderId, senderName, msg.summaryText(), sentAt, avatar,
                groupName = thread.peer.displayName.takeIf { thread.isGroup }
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
            val chats = fetchThreads()
            ensureActive()
            if (notes != null) {
                _state.update { it.copy(notifications = notes.notifications, unreadNotifications = notes.unreadCount, loadedNotifications = true) }
            }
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
                            postChatAlert(t.id, t.peer, last, t.muted)
                        }
                    }
            }
            visibleThreadId?.let { loadNewer(it, refreshRecent = true) }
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

    private suspend fun fetchThreads(): ChatThreadsResponse? {
        // A late refresh must not resurrect a departed group or undo a newer mute.
        val revision = threadRevision.incrementAndGet()
        val chats = runCatching { api().listChats() }.getOrNull() ?: return null
        if (revision != threadRevision.get()) return null
        val before = _state.value
        _state.update { if (revision == threadRevision.get()) it.withThreads(chats.threads) else it }
        if (revision != threadRevision.get()) return null
        before.threads.filter { it.isGroup && _state.value.thread(it.id) == null }.forEach { unavailable(it.id) }
        chats.threads.filter { it.muted && before.thread(it.id)?.muted != true }.forEach {
            SankaNotifications.cancelChat(appContext, it.id)
        }
        return chats
    }

    fun refreshThreads() {
        if (!signedIn()) return
        scope.launch {
            _state.update { it.copy(loadingThreads = true) }
            if (fetchThreads() == null) _state.update { it.copy(loadingThreads = false) }
        }
    }

    private fun refreshThreadsQuietly() {
        scope.launch { fetchThreads() }
    }

    fun loadContacts() {
        if (!signedIn()) return
        scope.launch {
            runCatching { api().listChatContacts() }.getOrNull()?.let { r -> _state.update { it.copy(contacts = r.contacts) } }
        }
    }

    suspend fun openThread(request: OpenChatRequest): ChatThreadDto {
        val direct = request.userId
        if (direct != null) {
            _state.value.threads.firstOrNull { !it.isGroup && it.peer.userId == direct }?.let { return it }
        }
        val t = api().openChat(request)
        check(if (direct != null) !t.isGroup && t.peer.userId == direct else t.isGroup && t.groupId == request.groupId) {
            "The server didn't return the requested conversation."
        }
        _state.update { s -> s.copy(threads = s.threads.filterNot { it.id == t.id } + t) }
        return t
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
            updateConversation(threadId) { it.copy(loading = true, error = null) }
            scope.launch {
                runCatching { api().getChat(threadId) }
                    .onSuccess { t ->
                        if (visibleThreadId != threadId) return@onSuccess
                        _state.update { s -> if (s.threads.any { it.id == t.id }) s else s.copy(threads = s.threads + t) }
                        loadConversation(threadId)
                    }
                    .onFailure { onLoadError(threadId, it) }
            }
            return
        }
        loadConversation(threadId)
    }

    private fun loadConversation(threadId: String) {
        val conv = _state.value.conversation(threadId)
        if (conv.loadedOnce) {
            loadNewer(threadId, refreshRecent = true)
        } else {
            updateConversation(threadId) { it.copy(loading = true, error = null) }
            scope.launch {
                runCatching { api().listChatMessages(threadId, limit = 60) }
                    .onSuccess { page ->
                        updateLoadedConversation(threadId) { c ->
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
                    .onFailure { onLoadError(threadId, it) }
            }
        }
        markThreadRead(threadId)
    }

    fun closeConversation(threadId: String) {
        if (visibleThreadId == threadId) visibleThreadId = null
        setTyping(threadId, false)
    }

    private fun updateLoadedConversation(threadId: String, transform: (ChatConversationState) -> ChatConversationState) {
        _state.update { s ->
            val cur = s.conversations[threadId] ?: return@update s
            s.copy(conversations = s.conversations + (threadId to transform(cur)))
        }
    }

    private fun onLoadError(threadId: String, err: Throwable) {
        if (err is HttpException && (err.code() == 403 || err.code() == 404)) {
            dropThread(threadId)
        } else {
            updateLoadedConversation(threadId) { it.copy(loading = false, error = err.apiMessage("Couldn't load messages")) }
        }
    }

    private fun loadNewer(threadId: String, refreshRecent: Boolean = false) {
        scope.launch {
            // Re-fetch a small overlap when reopening/reconnecting to pick up reactions missed offline.
            val messages = _state.value.conversations[threadId]?.messages ?: return@launch
            val last = messages.getOrNull(messages.lastIndex - if (refreshRecent) 60 else 0)?.createdAt
            runCatching { api().listChatMessages(threadId, limit = 200, after = last) }
                .onSuccess { page ->
                    updateLoadedConversation(threadId) { c ->
                        c.copy(
                            messages = mergeChatMessages(c.messages, page.messages),
                            peerLastReadAt = page.peerLastReadAt ?: c.peerLastReadAt,
                            canSend = page.canSend,
                            loadedOnce = true,
                            loading = false,
                            error = null
                        )
                    }
                    if (page.messages.lastOrNull()?.id != messages.lastOrNull()?.id &&
                        page.messages.any { it.senderId != me } && visibleThreadId == threadId
                    ) markThreadRead(threadId)
                }
                .onFailure { if (it is HttpException) onLoadError(threadId, it) }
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
                    updateLoadedConversation(threadId) { c ->
                        c.copy(messages = mergeChatMessages(c.messages, page.messages), loadingOlder = false, hasMoreOlder = page.messages.size >= 60)
                    }
                }
                .onFailure { updateLoadedConversation(threadId) { it.copy(loadingOlder = false) } }
        }
    }

    fun markThreadRead(threadId: String) {
        _state.update { s -> s.copy(threads = s.threads.map { if (it.id == threadId) it.copy(unreadCount = 0) else it }) }
        SankaNotifications.cancelChat(appContext, threadId)
        scope.launch { runCatching { api().markChatRead(threadId) } }
    }

    fun send(
        threadId: String,
        rawBody: String,
        replyTo: ChatReplyPreviewDto? = null,
        location: ChatLocationDto? = null
    ) {
        val body = rawBody.trim()
        if ((body.isEmpty() && location == null) || _state.value.thread(threadId)?.canSend != true) return
        val pending = PendingChatMessage(
            clientId = UUID.randomUUID().toString(),
            body = body,
            createdAt = Instant.now().toString(),
            replyTo = replyTo,
            location = location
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
            runCatching {
                api().sendChatMessage(
                    threadId,
                    SendChatMessageRequest(
                        body = pending.body,
                        clientId = pending.clientId,
                        replyToId = pending.replyTo?.id,
                        location = pending.location
                    )
                )
            }
                .onSuccess { msg ->
                    _state.update { s ->
                        val thread = s.thread(threadId) ?: return@update s
                        if (s.conversation(threadId).pending.none { it.clientId == pending.clientId }) return@update s
                        val resolved = msg.copy(
                            clientId = pending.clientId,
                            replyToId = msg.replyToId ?: pending.replyTo?.id,
                            replyTo = msg.replyTo ?: pending.replyTo,
                            location = msg.location ?: pending.location
                        )
                        val event = ChatMessageEvent(threadId, resolved, thread.peer)
                        s.withMessage(event, mine = true, viewing = true)
                    }
                }
                .onFailure { err ->
                    if (err is HttpException && (err.code() == 403 || err.code() == 404) && _state.value.thread(threadId)?.isGroup == true) {
                        dropThread(threadId)
                        return@onFailure
                    }
                    val message = err.apiMessage("Message not sent")
                    updateLoadedConversation(threadId) { c ->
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

    private fun unavailable(threadId: String) {
        if (visibleThreadId == threadId) visibleThreadId = null
        SankaNotifications.cancelChat(appContext, threadId)
        _unavailableChats.tryEmit(threadId)
    }

    private fun dropThread(threadId: String) {
        threadRevision.incrementAndGet()
        _state.update { it.withoutHistory(threadId, keepGroup = false) }
        unavailable(threadId)
    }

    fun dropGroupChat(groupId: String) {
        _state.value.threads.firstOrNull { it.groupId == groupId }?.let { dropThread(it.id) }
    }

    private fun clearHistoryLocally(threadId: String) {
        threadRevision.incrementAndGet()
        _state.update { it.withoutHistory(threadId, keepGroup = true) }
        SankaNotifications.cancelChat(appContext, threadId)
        if (_state.value.thread(threadId) == null) unavailable(threadId)
    }

    fun clearThread(threadId: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        scope.launch {
            runCatching { api().clearChat(threadId) }
                .onSuccess {
                    clearHistoryLocally(threadId)
                    onSuccess()
                }
                .onFailure { onError(it.apiMessage("Couldn't clear conversation")) }
        }
    }

    fun setReaction(threadId: String, messageId: String, emoji: String, onError: (String) -> Unit) {
        scope.launch {
            runCatching { api().reactToChatMessage(threadId, messageId, ChatReactionRequest(emoji)) }
                .onSuccess { event -> _state.update { it.withReaction(event) } }
                .onFailure { onError(it.apiMessage("Couldn't update reaction")) }
        }
    }

    fun setMuted(threadId: String, muted: Boolean, onError: (String) -> Unit) {
        scope.launch {
            runCatching { api().muteChat(threadId, ChatMuteRequest(muted)) }
                .onSuccess { onChatMuted(it) }
                .onFailure { onError(it.apiMessage("Couldn't change chat notifications")) }
        }
    }

    fun deleteMessage(threadId: String, messageId: String, onError: (String) -> Unit = {}) {
        val before = _state.value.conversation(threadId).messages
        updateConversation(threadId) { c -> c.copy(messages = c.messages.filterNot { it.id == messageId }) }
        scope.launch {
            runCatching { api().deleteChatMessage(threadId, messageId) }
                .onSuccess { refreshThreadsQuietly() }
                .onFailure { err ->
                    updateLoadedConversation(threadId) { it.copy(messages = before) }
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
