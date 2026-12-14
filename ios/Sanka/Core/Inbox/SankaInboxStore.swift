import Foundation
import SwiftUI

/// An outgoing message shown immediately while the server confirms it.
struct PendingChatMessage: Identifiable, Equatable {
    let clientId: String
    let body: String
    let createdAt: Date
    var failed: Bool = false
    var id: String { clientId }
}

struct ChatConversation: Equatable {
    var messages: [ChatMessageDto] = []
    var pending: [PendingChatMessage] = []
    var loading = false
    var loadedOnce = false
    var loadingOlder = false
    var hasMoreOlder = true
    var peerLastReadAt: String?
    var canSend = true
    var error: String?
}

/// Owns the notification inbox and member chat: REST loading, realtime events, catch-up after
/// reconnects, de-duplicated local notifications, and optimistic sends.
@MainActor
final class SankaInboxStore: ObservableObject {
    @Published private(set) var notifications: [NotificationDto] = []
    @Published private(set) var unreadNotifications = 0
    @Published private(set) var threads: [ChatThreadDto] = []
    @Published private(set) var contacts: [ChatPeerDto] = []
    @Published private(set) var conversations: [String: ChatConversation] = [:]
    @Published private(set) var typingUntil: [String: Date] = [:]
    @Published private(set) var loadedNotifications = false
    @Published private(set) var loadedThreads = false
    @Published private(set) var loadingThreads = false
    @Published var connected = false

    var unreadChats: Int { threads.reduce(0) { $0 + $1.unreadCount } }
    var badgeCount: Int { unreadChats + unreadNotifications }
    var visibleThreads: [ChatThreadDto] { threads.filter { $0.lastMessage != nil } }

    /// Conversation on screen: its alerts are suppressed and incoming messages are marked read live.
    var visibleThreadId: String?

    /// The open conversation only counts as "being read" while the app is in front; SwiftUI keeps
    /// the chat view (and `visibleThreadId`) alive in the background.
    private var readingThreadId: String? { isAppActive ? visibleThreadId : nil }
    var isAppActive = true

    var onGroupsChanged: (() -> Void)?
    var onGroupInvitesChanged: (() -> Void)?
    var onBubbleEventsChanged: (() -> Void)?

    private let api: SankaAPIClient
    private let currentUserId: () -> String?
    private let isSignedIn: () -> Bool
    private var seenNotifications = BoundedIdSet(key: "sanka.inbox.seenNotifications", capacity: 300)
    private var seenMessages = BoundedIdSet(key: "sanka.inbox.seenMessages", capacity: 400)
    private var typingSentAt: [String: Date] = [:]
    private var typingStopTasks: [String: Task<Void, Never>] = [:]
    private var lastBackgroundPoll = Date.distantPast
    private var catchUpTask: Task<Void, Never>?
    private let notifier = SankaNotificationManager.shared

    init(api: SankaAPIClient, currentUserId: @escaping () -> String?, isSignedIn: @escaping () -> Bool) {
        self.api = api
        self.currentUserId = currentUserId
        self.isSignedIn = isSignedIn
        Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 2_000_000_000)
                guard let self else { return }
                let now = Date()
                if self.typingUntil.values.contains(where: { $0 <= now }) {
                    self.typingUntil = self.typingUntil.filter { $0.value > now }
                }
            }
        }
        // While the app is open but the socket is down (network change, proxy hiccup), poll so
        // chats and alerts still arrive within seconds instead of waiting for the reconnect.
        Task { [weak self] in
            var ticks = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 4_000_000_000)
                guard let self else { return }
                guard self.isAppActive, !self.connected, self.isSignedIn() else { ticks = 0; continue }
                ticks += 1
                if ticks % 5 == 0 {
                    self.catchUp(postAlerts: true)
                } else if let visible = self.readingThreadId {
                    await self.loadNewer(visible)
                }
            }
        }
    }

    func thread(_ id: String) -> ChatThreadDto? { threads.first { $0.id == id } }
    func conversation(_ id: String) -> ChatConversation { conversations[id] ?? ChatConversation() }
    func isPeerTyping(_ threadId: String) -> Bool { (typingUntil[threadId] ?? .distantPast) > Date() }

    func reset() {
        catchUpTask?.cancel()
        visibleThreadId = nil
        notifications = []
        unreadNotifications = 0
        threads = []
        contacts = []
        conversations = [:]
        typingUntil = [:]
        loadedNotifications = false
        loadedThreads = false
        connected = false
        notifier.clearAllInboxAlerts()
    }

    private func decode<T: Decodable>(_ payload: [String: Any], as type: T.Type) -> T? {
        guard JSONSerialization.isValidJSONObject(payload),
              let data = try? JSONSerialization.data(withJSONObject: payload) else { return nil }
        return try? JSONDecoder().decode(T.self, from: data)
    }

    // MARK: Realtime

    func handle(_ ev: SankaRealtimeEvent) {
        guard isSignedIn() else { return }
        switch ev.type {
        case SankaWebSocketClient.connectedEventType:
            catchUp(postAlerts: !isAppActive)
        case "notification.new":
            if let n = decode(ev.payload, as: NotificationDto.self) { onNotification(n) }
        case "notification.state":
            if let unread = ev.payload["unread_count"] as? Int {
                unreadNotifications = unread
                if unread == 0 {
                    notifications = notifications.map { var n = $0; n.read = true; return n }
                }
            }
        case "chat.message":
            if let m = decode(ev.payload, as: ChatMessageEvent.self) { onChatMessage(m) }
        case "chat.read":
            guard let threadId = ev.payload["thread_id"] as? String,
                  let userId = ev.payload["user_id"] as? String else { return }
            let readAt = ev.payload["read_at"] as? String
            if userId == currentUserId() {
                updateThread(threadId) { $0.unreadCount = 0 }
                notifier.clearChat(threadId: threadId)
            } else {
                updateThread(threadId) { $0.peerLastReadAt = readAt }
                updateConversation(threadId) { $0.peerLastReadAt = readAt }
            }
        case "chat.typing":
            guard let threadId = ev.payload["thread_id"] as? String,
                  let userId = ev.payload["user_id"] as? String,
                  userId != currentUserId() else { return }
            let typing = ev.payload["typing"] as? Bool ?? true
            typingUntil[threadId] = typing ? Date().addingTimeInterval(7) : nil
        case "chat.cleared":
            // This user removed the conversation on another device.
            guard let threadId = ev.payload["thread_id"] as? String else { return }
            removeThreadLocally(threadId)
        case "chat.deleted":
            guard let threadId = ev.payload["thread_id"] as? String,
                  let messageId = ev.payload["message_id"] as? String else { return }
            updateConversation(threadId) { $0.messages.removeAll { $0.id == messageId } }
            Task { await refreshThreads(quiet: true) }
        default:
            break
        }
    }

    private func onNotification(_ n: NotificationDto) {
        if !notifications.contains(where: { $0.id == n.id }) {
            withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) {
                notifications.insert(n, at: 0)
            }
            if !n.read { unreadNotifications += 1 }
        }
        switch n.type {
        case "group_invite": onGroupInvitesChanged?()
        case "member_joined", "removed_from_group": onGroupsChanged?()
        case "bubble_alert": onBubbleEventsChanged?()
        default: break
        }
        // Bubble alerts already raise their own alert from bubble.triggered.
        if n.type != "bubble_alert" && !n.read { postActivityAlert(n) }
    }

    private func onChatMessage(_ ev: ChatMessageEvent) {
        let msg = ev.message
        let mine = msg.senderId == currentUserId()
        let viewing = !mine && visibleThreadId == ev.threadId && isAppActive
        let known = thread(ev.threadId) != nil

        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
            updateConversation(ev.threadId) { conv in
                conv.messages = ChatLogic.merge(conv.messages, [msg])
                if mine, let cid = msg.clientId { conv.pending.removeAll { $0.clientId == cid } }
            }
        }
        if !mine { typingUntil[ev.threadId] = nil }
        bumpThread(ev.threadId, peer: ev.sender, message: msg, resetUnread: mine || viewing)
        if !known { Task { await refreshThreads(quiet: true) } }

        guard !mine else { return }
        if viewing {
            _ = seenMessages.insert(msg.id)
            markThreadRead(ev.threadId)
            return
        }
        postChatAlert(threadId: ev.threadId, sender: ev.sender, message: msg)
    }

    private func bumpThread(_ threadId: String, peer: ChatPeerDto, message: ChatMessageDto, resetUnread: Bool) {
        var t = thread(threadId) ?? ChatThreadDto(
            id: threadId, peer: peer, lastMessage: nil, unreadCount: 0,
            peerLastReadAt: nil, canSend: true, updatedAt: message.createdAt
        )
        t.lastMessage = message
        t.updatedAt = message.createdAt
        t.unreadCount = resetUnread ? 0 : t.unreadCount + 1
        withAnimation(.spring(response: 0.35, dampingFraction: 0.88)) {
            threads = [t] + threads.filter { $0.id != threadId }
        }
    }

    private func updateThread(_ id: String, _ change: (inout ChatThreadDto) -> Void) {
        guard let idx = threads.firstIndex(where: { $0.id == id }) else { return }
        var t = threads[idx]
        change(&t)
        threads[idx] = t
    }

    private func updateConversation(_ id: String, _ change: (inout ChatConversation) -> Void) {
        var conv = conversations[id] ?? ChatConversation()
        change(&conv)
        conversations[id] = conv
    }

    // MARK: Local notifications

    private func postChatAlert(threadId: String, sender: ChatPeerDto, message: ChatMessageDto) {
        guard seenMessages.insert(message.id) else { return }
        notifier.postChat(threadId: threadId, messageId: message.id, senderName: sender.nameOrUsername, body: message.body)
    }

    private func postActivityAlert(_ n: NotificationDto) {
        guard seenNotifications.insert(n.id) else { return }
        notifier.postActivity(id: n.id, title: n.title.isEmpty ? "Sanka" : n.title, body: n.body)
    }

    /// Location updates keep the app briefly awake in the background; use them to check for new
    /// messages without holding a socket open (a live socket can stall sideloaded installs).
    func backgroundPollIfDue() {
        guard isSignedIn(), Date().timeIntervalSince(lastBackgroundPoll) > 45 else { return }
        lastBackgroundPoll = Date()
        catchUp(postAlerts: true)
    }

    /// Reloads inbox and chats after (re)connecting. Unread items never alerted before become local
    /// notifications when the app isn't in front; the first sync for an account only primes the seen set.
    func catchUp(postAlerts: Bool) {
        guard isSignedIn(), let userId = currentUserId() else { return }
        catchUpTask?.cancel()
        catchUpTask = Task { [weak self] in
            guard let self else { return }
            let primedKey = "sanka.inbox.primed.\(userId)"
            let primed = UserDefaults.standard.bool(forKey: primedKey)
            let notes: NotificationsListResponse? = try? await self.api.request("GET", path: "/api/v1/notifications?limit=60")
            let chats: ChatThreadsResponse? = try? await self.api.request("GET", path: "/api/v1/chats")
            if Task.isCancelled { return }
            if let notes {
                self.notifications = notes.notifications
                self.unreadNotifications = notes.unreadCount
                self.loadedNotifications = true
            }
            if let chats { self.applyThreads(chats.threads) }
            let cutoff = Date().addingTimeInterval(-3 * 24 * 3600)
            if !primed || !postAlerts {
                notes?.notifications.forEach { _ = self.seenNotifications.insert($0.id) }
                chats?.threads.forEach { t in if let m = t.lastMessage { _ = self.seenMessages.insert(m.id) } }
                if !primed && notes != nil && chats != nil { UserDefaults.standard.set(true, forKey: primedKey) }
            } else {
                for n in (notes?.notifications ?? []).reversed()
                where !n.read && n.type != "bubble_alert" && (ChatLogic.date(n.createdAt) ?? .distantPast) > cutoff {
                    self.postActivityAlert(n)
                }
                for t in chats?.threads ?? [] where t.unreadCount > 0 && t.id != self.readingThreadId {
                    if let last = t.lastMessage, last.senderId != userId, (ChatLogic.date(last.createdAt) ?? .distantPast) > cutoff {
                        self.postChatAlert(threadId: t.id, sender: t.peer, message: last)
                    }
                }
            }
            if let visible = self.readingThreadId { await self.loadNewer(visible) }
        }
    }

    // MARK: Notifications API

    func refreshNotifications() async {
        guard isSignedIn() else { return }
        if let res: NotificationsListResponse = try? await api.request("GET", path: "/api/v1/notifications?limit=60") {
            notifications = res.notifications
            unreadNotifications = res.unreadCount
        }
        loadedNotifications = true
    }

    func markAllNotificationsRead() async {
        guard unreadNotifications > 0 || notifications.contains(where: { !$0.read }) else { return }
        unreadNotifications = 0
        notifications = notifications.map { var n = $0; n.read = true; return n }
        struct Req: Encodable { let ids: [String] }
        if let res: UnreadCountResponse = try? await api.request("POST", path: "/api/v1/notifications/read", body: Req(ids: [])) {
            unreadNotifications = res.unreadCount
        }
    }

    func markNotificationRead(_ id: String) async {
        notifier.clearActivity(id: id)
        guard let idx = notifications.firstIndex(where: { $0.id == id }), !notifications[idx].read else { return }
        notifications[idx].read = true
        unreadNotifications = max(0, unreadNotifications - 1)
        struct Req: Encodable { let ids: [String] }
        if let res: UnreadCountResponse = try? await api.request("POST", path: "/api/v1/notifications/read", body: Req(ids: [id])) {
            unreadNotifications = res.unreadCount
        }
    }

    /// Records the outcome of an answered group invite so its card stops offering actions.
    func resolveInviteNotification(inviteId: String, status: String) {
        notifications = notifications.map { n in
            guard n.type == "group_invite", n.data["invite_id"] == inviteId else { return n }
            var copy = n
            copy.read = true
            copy.data["status"] = status
            return copy
        }
    }

    func deleteNotification(_ id: String) async -> String? {
        guard let target = notifications.first(where: { $0.id == id }) else { return nil }
        let before = (notifications, unreadNotifications)
        notifier.clearActivity(id: id)
        withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) {
            notifications.removeAll { $0.id == id }
        }
        if !target.read { unreadNotifications = max(0, unreadNotifications - 1) }
        do {
            let res: UnreadCountResponse = try await api.request("DELETE", path: "/api/v1/notifications/\(id)")
            unreadNotifications = res.unreadCount
            return nil
        } catch {
            (notifications, unreadNotifications) = before
            return error.localizedDescription
        }
    }

    func clearNotifications(onlyRead: Bool) async -> String? {
        let before = (notifications, unreadNotifications)
        withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) {
            if onlyRead {
                notifications.removeAll { $0.read }
            } else {
                notifications = []
                unreadNotifications = 0
            }
        }
        if !onlyRead { notifier.clearAllInboxAlerts() }
        do {
            let res: UnreadCountResponse = try await api.request("DELETE", path: "/api/v1/notifications?scope=\(onlyRead ? "read" : "all")")
            unreadNotifications = res.unreadCount
            return nil
        } catch {
            (notifications, unreadNotifications) = before
            return error.localizedDescription
        }
    }

    // MARK: Chat API

    private func applyThreads(_ fresh: [ChatThreadDto]) {
        // Keep freshly opened conversations that don't have messages yet.
        let extras = threads.filter { t in t.lastMessage == nil && !fresh.contains(where: { $0.id == t.id }) }
        threads = fresh + extras
        loadedThreads = true
        loadingThreads = false
    }

    func refreshThreads(quiet: Bool = false) async {
        guard isSignedIn() else { return }
        if !quiet { loadingThreads = true }
        if let res: ChatThreadsResponse = try? await api.request("GET", path: "/api/v1/chats") {
            applyThreads(res.threads)
        }
        loadingThreads = false
    }

    func loadContacts() async {
        guard isSignedIn() else { return }
        if let res: ChatContactsResponse = try? await api.request("GET", path: "/api/v1/chats/contacts") {
            contacts = res.contacts
        }
    }

    /// Opens (or creates) the conversation with a group mate.
    func openThread(with userId: String) async throws -> ChatThreadDto {
        if let existing = threads.first(where: { $0.peer.userId == userId }) { return existing }
        struct Req: Encodable { let user_id: String }
        let t: ChatThreadDto = try await api.request("POST", path: "/api/v1/chats", body: Req(user_id: userId))
        if !threads.contains(where: { $0.id == t.id }) { threads.append(t) }
        return t
    }

    /// Called when a conversation comes on screen.
    func openConversation(_ threadId: String) async {
        visibleThreadId = threadId
        notifier.clearChat(threadId: threadId)
        if thread(threadId) == nil, let t: ChatThreadDto = try? await api.request("GET", path: "/api/v1/chats/\(threadId)") {
            if !threads.contains(where: { $0.id == t.id }) { threads.append(t) }
        }
        markThreadRead(threadId)
        if conversation(threadId).loadedOnce {
            await loadNewer(threadId)
            return
        }
        updateConversation(threadId) { $0.loading = true; $0.error = nil }
        do {
            let page: ChatMessagesResponse = try await api.request("GET", path: "/api/v1/chats/\(threadId)/messages?limit=60")
            updateConversation(threadId) { conv in
                conv.messages = ChatLogic.merge(conv.messages, page.messages)
                conv.loading = false
                conv.loadedOnce = true
                conv.hasMoreOlder = page.messages.count >= 60
                conv.peerLastReadAt = page.peerLastReadAt ?? conv.peerLastReadAt
                conv.canSend = page.canSend ?? true
            }
        } catch {
            updateConversation(threadId) { $0.loading = false; $0.error = error.localizedDescription }
        }
    }

    func closeConversation(_ threadId: String) {
        if visibleThreadId == threadId { visibleThreadId = nil }
        setTyping(threadId, typing: false)
    }

    private func loadNewer(_ threadId: String) async {
        var path = "/api/v1/chats/\(threadId)/messages?limit=200"
        if let last = conversation(threadId).messages.last?.createdAt,
           let enc = last.addingPercentEncoding(withAllowedCharacters: .alphanumerics) {
            path += "&after=\(enc)"
        }
        guard let page: ChatMessagesResponse = try? await api.request("GET", path: path) else { return }
        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
            updateConversation(threadId) { conv in
                conv.messages = ChatLogic.merge(conv.messages, page.messages)
                conv.peerLastReadAt = page.peerLastReadAt ?? conv.peerLastReadAt
                conv.canSend = page.canSend ?? conv.canSend
                conv.loadedOnce = true
                conv.loading = false
            }
        }
        if page.messages.contains(where: { $0.senderId != currentUserId() }) && readingThreadId == threadId {
            markThreadRead(threadId)
        }
    }

    func loadOlder(_ threadId: String) async {
        let conv = conversation(threadId)
        guard !conv.loadingOlder, conv.hasMoreOlder, let oldest = conv.messages.first?.createdAt,
              let enc = oldest.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { return }
        updateConversation(threadId) { $0.loadingOlder = true }
        let page: ChatMessagesResponse? = try? await api.request("GET", path: "/api/v1/chats/\(threadId)/messages?limit=60&before=\(enc)")
        updateConversation(threadId) { c in
            if let page {
                c.messages = ChatLogic.merge(c.messages, page.messages)
                c.hasMoreOlder = page.messages.count >= 60
            }
            c.loadingOlder = false
        }
    }

    func markThreadRead(_ threadId: String) {
        updateThread(threadId) { $0.unreadCount = 0 }
        notifier.clearChat(threadId: threadId)
        Task {
            struct ReadResponse: Decodable { let read_at: String? }
            let _: ReadResponse? = try? await api.request("POST", path: "/api/v1/chats/\(threadId)/read")
        }
    }

    func send(_ threadId: String, text: String) {
        let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !body.isEmpty else { return }
        let pending = PendingChatMessage(clientId: UUID().uuidString, body: body, createdAt: Date())
        withAnimation(.spring(response: 0.32, dampingFraction: 0.82)) {
            updateConversation(threadId) { $0.pending.append(pending) }
        }
        setTyping(threadId, typing: false)
        deliver(threadId, pending)
    }

    func retry(_ threadId: String, clientId: String) {
        guard let p = conversation(threadId).pending.first(where: { $0.clientId == clientId }) else { return }
        updateConversation(threadId) { conv in
            if let i = conv.pending.firstIndex(where: { $0.clientId == clientId }) { conv.pending[i].failed = false }
        }
        deliver(threadId, PendingChatMessage(clientId: p.clientId, body: p.body, createdAt: p.createdAt))
    }

    func discardPending(_ threadId: String, clientId: String) {
        updateConversation(threadId) { $0.pending.removeAll { $0.clientId == clientId } }
    }

    private func deliver(_ threadId: String, _ pending: PendingChatMessage) {
        Task {
            struct Req: Encodable { let body: String; let client_id: String }
            do {
                let msg: ChatMessageDto = try await api.request(
                    "POST", path: "/api/v1/chats/\(threadId)/messages",
                    body: Req(body: pending.body, client_id: pending.clientId)
                )
                withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                    updateConversation(threadId) { conv in
                        conv.messages = ChatLogic.merge(conv.messages, [msg])
                        conv.pending.removeAll { $0.clientId == pending.clientId }
                    }
                }
                if let peer = thread(threadId)?.peer {
                    bumpThread(threadId, peer: peer, message: msg, resetUnread: true)
                }
            } catch {
                let message = error.localizedDescription
                updateConversation(threadId) { conv in
                    if let i = conv.pending.firstIndex(where: { $0.clientId == pending.clientId }) { conv.pending[i].failed = true }
                    conv.error = message
                    if message.localizedCaseInsensitiveContains("share a group") { conv.canSend = false }
                }
            }
        }
    }

    private func removeThreadLocally(_ threadId: String) {
        if visibleThreadId == threadId { visibleThreadId = nil }
        notifier.clearChat(threadId: threadId)
        withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) {
            threads.removeAll { $0.id == threadId }
        }
        conversations[threadId] = nil
        typingUntil[threadId] = nil
    }

    /// Removes a conversation from this user's inbox only; the other person keeps their copy and a
    /// new message starts it fresh.
    func clearThread(_ threadId: String) async -> String? {
        let before = (threads, conversations)
        removeThreadLocally(threadId)
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/chats/\(threadId)")
            return nil
        } catch {
            (threads, conversations) = before
            return error.localizedDescription
        }
    }

    func clearConversationError(_ threadId: String) {
        updateConversation(threadId) { $0.error = nil }
    }

    func deleteMessage(_ threadId: String, messageId: String) async -> String? {
        let before = conversation(threadId).messages
        withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) {
            updateConversation(threadId) { $0.messages.removeAll { $0.id == messageId } }
        }
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/chats/\(threadId)/messages/\(messageId)")
            await refreshThreads(quiet: true)
            return nil
        } catch {
            updateConversation(threadId) { $0.messages = before }
            return error.localizedDescription
        }
    }

    /// Throttled typing indicator: at most one "typing" ping every 4s and one "stopped" when done.
    func setTyping(_ threadId: String, typing: Bool) {
        guard isSignedIn() else { return }
        typingStopTasks[threadId]?.cancel()
        typingStopTasks[threadId] = nil
        struct Req: Encodable { let typing: Bool }
        if typing {
            let last = typingSentAt[threadId] ?? .distantPast
            if Date().timeIntervalSince(last) > 4 {
                typingSentAt[threadId] = Date()
                Task { try? await api.requestVoid("POST", path: "/api/v1/chats/\(threadId)/typing", body: Req(typing: true)) }
            }
            typingStopTasks[threadId] = Task { [weak self] in
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                guard !Task.isCancelled else { return }
                self?.setTyping(threadId, typing: false)
            }
        } else if typingSentAt.removeValue(forKey: threadId) != nil {
            Task { try? await api.requestVoid("POST", path: "/api/v1/chats/\(threadId)/typing", body: Req(typing: false)) }
        }
    }
}
