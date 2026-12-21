import Foundation
import SwiftUI

/// An outgoing message shown immediately while the server confirms it.
struct PendingChatMessage: Identifiable, Equatable {
    let clientId: String
    let body: String
    let createdAt: Date
    var replyTo: ChatReplyPreviewDto? = nil
    var location: ChatLocationDto? = nil
    var failed: Bool = false
    var id: String { clientId }
}

struct ChatConversation: Equatable {
    let instance = UUID()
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
    var visibleThreads: [ChatThreadDto] { threads.filter { $0.isGroup || $0.lastMessage != nil } }

    /// Conversation on screen: its alerts are suppressed and incoming messages are marked read live.
    var visibleThreadId: String?

    /// The open conversation only counts as "being read" while the app is in front; SwiftUI keeps
    /// the chat view (and `visibleThreadId`) alive in the background.
    private var readingThreadId: String? { isAppActive ? visibleThreadId : nil }
    var isAppActive = true

    var onGroupsChanged: (() -> Void)?
    var onThreadUnavailable: ((String, String?) -> Void)?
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
    private var threadListRevision = 0
    private var removedGroupIds: Set<String> = []
    private var reacting: Set<String> = []
    private var muting: Set<String> = []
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
        threadListRevision += 1
        removedGroupIds.removeAll()
        reacting.removeAll()
        muting.removeAll()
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
        case "chat.reaction":
            if let change = decode(ev.payload, as: ChatReactionEvent.self) { applyReaction(change) }
        case "chat.muted":
            if let change = decode(ev.payload, as: ChatMuteEvent.self) { applyMute(change) }
        case "chat.read":
            guard let threadId = ev.payload["thread_id"] as? String,
                  let userId = ev.payload["user_id"] as? String else { return }
            let readAt = ev.payload["read_at"] as? String
            if userId == currentUserId() {
                updateThread(threadId) { $0.unreadCount = 0 }
                notifier.clearChat(threadId: threadId)
            } else if thread(threadId)?.isGroup == false {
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
            guard let threadId = ev.payload["thread_id"] as? String else { return }
            clearThreadLocally(threadId)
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
        case "member_joined": onGroupsChanged?()
        case "removed_from_group":
            if let groupId = n.data["group_id"] { removeGroup(groupId) }
            onGroupsChanged?()
        case "bubble_alert": onBubbleEventsChanged?()
        default: break
        }
        // Bubble alerts already raise their own alert from bubble.triggered.
        if n.type != "bubble_alert" && !n.read { postActivityAlert(n) }
    }

    private func onChatMessage(_ ev: ChatMessageEvent) {
        // A delayed socket delivery cannot restore a group after we've lost membership.
        if let groupId = ev.groupId, removedGroupIds.contains(groupId) { return }
        var msg = ev.message
        if msg.senderName?.isEmpty != false { msg.senderName = ev.sender.nameOrUsername }
        if msg.senderAvatarColor?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty != false,
           !ev.sender.avatarColor.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            msg.senderAvatarColor = ev.sender.avatarColor
        }
        if msg.senderAvatarURL?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty != false,
           let url = ev.sender.avatarURL, !url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            msg.senderAvatarURL = url
        }
        let mine = msg.senderId == currentUserId()
        let viewing = !mine && readingThreadId == ev.threadId
        let known = thread(ev.threadId) != nil
        let peer: ChatPeerDto
        if let groupId = ev.groupId {
            peer = ChatPeerDto(userId: groupId, username: "", displayName: ev.groupName ?? "Group chat",
                               avatarColor: "#448AFF", avatarURL: nil)
        } else {
            peer = ev.sender
        }
        let updated = bumpThread(ev.threadId, peer: peer, message: msg, resetUnread: mine || viewing,
                                 groupId: ev.groupId, muted: ev.muted)

        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
            updateConversation(ev.threadId) { conv in
                conv.messages = ChatLogic.merge(conv.messages, [msg])
                if mine, let cid = msg.clientId { conv.pending.removeAll { $0.clientId == cid } }
            }
        }
        if !mine { typingUntil[ev.threadId] = nil }
        if !known { Task { await refreshThreads(quiet: true) } }

        guard !mine else { return }
        if viewing {
            _ = seenMessages.insert(msg.id)
            markThreadRead(ev.threadId)
            return
        }
        postChatAlert(updated)
    }

    @discardableResult
    private func bumpThread(_ threadId: String, peer: ChatPeerDto, message: ChatMessageDto, resetUnread: Bool,
                            groupId: String? = nil, muted: Bool? = nil) -> ChatThreadDto {
        var t = thread(threadId) ?? ChatThreadDto(
            id: threadId, peer: peer, lastMessage: nil, unreadCount: 0,
            peerLastReadAt: nil, canSend: true, updatedAt: message.createdAt, groupId: groupId
        )
        threadListRevision += 1
        if let muted { t.muted = muted }
        if !resetUnread && t.lastMessage?.id != message.id { t.unreadCount += 1 }
        if resetUnread { t.unreadCount = 0 }
        t.lastMessage = message
        t.updatedAt = message.createdAt
        withAnimation(.spring(response: 0.35, dampingFraction: 0.88)) {
            threads = [t] + threads.filter { $0.id != threadId }
        }
        return t
    }

    private func updateThread(_ id: String, _ change: (inout ChatThreadDto) -> Void) {
        guard let idx = threads.firstIndex(where: { $0.id == id }) else { return }
        var t = threads[idx]
        change(&t)
        threads[idx] = t
    }

    private func updateConversation(_ id: String, _ change: (inout ChatConversation) -> Void) {
        guard thread(id) != nil else { return }
        var conv = conversations[id] ?? ChatConversation()
        change(&conv)
        conversations[id] = conv
    }

    // MARK: Local notifications

    private func postChatAlert(_ thread: ChatThreadDto) {
        // Record muted deliveries too, so unmuting won't replay them during catch-up.
        guard let message = thread.lastMessage, seenMessages.insert(message.id), !thread.muted else { return }
        notifier.postChat(threadId: thread.id, messageId: message.id, senderName: thread.peer.nameOrUsername,
                          body: ChatLogic.preview(thread, myId: currentUserId()))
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
            let chats = await self.fetchThreads()
            if Task.isCancelled { return }
            if let notes {
                self.notifications = notes.notifications
                self.unreadNotifications = notes.unreadCount
                self.loadedNotifications = true
            }
            let cutoff = Date().addingTimeInterval(-3 * 24 * 3600)
            if !primed || !postAlerts {
                notes?.notifications.forEach { _ = self.seenNotifications.insert($0.id) }
                chats?.forEach { t in if let m = t.lastMessage { _ = self.seenMessages.insert(m.id) } }
                if !primed && notes != nil && chats != nil { UserDefaults.standard.set(true, forKey: primedKey) }
            } else {
                for n in (notes?.notifications ?? []).reversed()
                where !n.read && n.type != "bubble_alert" && (ChatLogic.date(n.createdAt) ?? .distantPast) > cutoff {
                    self.postActivityAlert(n)
                }
                for t in chats ?? [] where t.unreadCount > 0 && t.id != self.readingThreadId {
                    if let last = t.lastMessage, last.senderId != userId, (ChatLogic.date(last.createdAt) ?? .distantPast) > cutoff {
                        self.postChatAlert(t)
                    }
                }
            }
            if let visible = self.readingThreadId { await self.loadNewer(visible, refreshRecent: true) }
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

    func applyThreads(_ fresh: [ChatThreadDto]) {
        let ids = Set(fresh.map(\.id))
        // The list omits empty DMs, but is authoritative even for empty group chats.
        let extras = threads.filter { !$0.isGroup && $0.lastMessage == nil && !ids.contains($0.id) }
        for old in threads where old.isGroup && !ids.contains(old.id) {
            removeThreadLocally(old.id)
        }
        removedGroupIds.subtract(fresh.compactMap(\.groupId))
        for t in fresh {
            if t.isGroup && t.lastMessage == nil && thread(t.id)?.lastMessage != nil {
                clearThreadLocally(t.id)
            }
            if t.muted, let last = t.lastMessage { _ = seenMessages.insert(last.id) }
        }
        threads = fresh + extras
        loadedThreads = true
        loadingThreads = false
    }

    private func fetchThreads() async -> [ChatThreadDto]? {
        let revision = threadListRevision
        guard !Task.isCancelled,
              let res: ChatThreadsResponse = try? await api.request("GET", path: "/api/v1/chats"),
              !Task.isCancelled, revision == threadListRevision else { return nil }
        applyThreads(res.threads)
        return res.threads
    }

    func refreshThreads(quiet: Bool = false) async {
        guard isSignedIn() else { return }
        if !quiet { loadingThreads = true }
        _ = await fetchThreads()
        loadingThreads = false
    }

    func removeGroup(_ groupId: String) {
        threadListRevision += 1
        contacts.removeAll()
        removedGroupIds.insert(groupId)
        if let t = threads.first(where: { $0.groupId == groupId }) { removeThreadLocally(t.id) }
    }

    func loadContacts() async {
        guard isSignedIn() else { return }
        if let res: ChatContactsResponse = try? await api.request("GET", path: "/api/v1/chats/contacts") {
            contacts = res.contacts
        }
    }

    /// Opens (or creates) the conversation with a group mate.
    func openThread(with userId: String) async throws -> ChatThreadDto {
        if let existing = threads.first(where: { !$0.isGroup && $0.peer.userId == userId }) { return existing }
        struct Req: Encodable { let user_id: String }
        let viewer = currentUserId()
        let t: ChatThreadDto = try await api.request("POST", path: "/api/v1/chats", body: Req(user_id: userId))
        guard viewer == currentUserId(), isSignedIn() else { throw CancellationError() }
        if !threads.contains(where: { $0.id == t.id }) { threads.append(t) }
        return t
    }

    func openGroupThread(_ groupId: String) async throws -> ChatThreadDto {
        struct Req: Encodable { let group_id: String }
        let viewer = currentUserId()
        let returning = removedGroupIds.contains(groupId)
        let t: ChatThreadDto = try await api.request("POST", path: "/api/v1/chats", body: Req(group_id: groupId))
        guard viewer == currentUserId(), isSignedIn() else { throw CancellationError() }
        guard t.groupId == groupId, returning || !removedGroupIds.contains(groupId) else {
            throw SankaAPIError.serverError(0, "Group chat is unavailable on this server.")
        }
        removedGroupIds.remove(groupId)
        threadListRevision += 1
        if thread(t.id) == nil { threads.append(t) } else { updateThread(t.id) { $0 = t } }
        return t
    }

    private func applyReaction(_ change: ChatReactionEvent) {
        if let index = conversations[change.threadId]?.messages.firstIndex(where: { $0.id == change.messageId }) {
            updateConversation(change.threadId) { $0.messages[index].reactions = change.reactions }
        }
        if thread(change.threadId)?.lastMessage?.id == change.messageId {
            updateThread(change.threadId) { $0.lastMessage?.reactions = change.reactions }
        }
    }

    func react(_ threadId: String, messageId: String, emoji: String) async {
        guard let myId = currentUserId(), ChatLogic.reactionChoices.contains(emoji),
              let message = conversations[threadId]?.messages.first(where: { $0.id == messageId }),
              reacting.insert(messageId).inserted else { return }
        defer { reacting.remove(messageId) }
        struct Req: Encodable { let emoji: String }
        do {
            let change: ChatReactionEvent = try await api.request(
                "PUT", path: "/api/v1/chats/\(threadId)/messages/\(messageId)/reaction",
                body: Req(emoji: ChatLogic.reactionValue(emoji, on: message, myId: myId))
            )
            applyReaction(change)
        } catch {
            updateConversation(threadId) { $0.error = error.localizedDescription }
        }
    }

    private func applyMute(_ change: ChatMuteEvent) {
        threadListRevision += 1
        updateThread(change.threadId) { $0.muted = change.muted }
        if change.muted {
            if let last = thread(change.threadId)?.lastMessage { _ = seenMessages.insert(last.id) }
            notifier.clearChat(threadId: change.threadId)
        }
    }

    func setMuted(_ threadId: String, muted: Bool) async {
        guard thread(threadId) != nil, muting.insert(threadId).inserted else { return }
        defer { muting.remove(threadId) }
        struct Req: Encodable { let muted: Bool }
        do {
            let change: ChatMuteEvent = try await api.request(
                "PUT", path: "/api/v1/chats/\(threadId)/mute", body: Req(muted: muted)
            )
            applyMute(change)
        } catch {
            updateConversation(threadId) { $0.error = error.localizedDescription }
        }
    }

    /// Called when a conversation comes on screen.
    func openConversation(_ threadId: String) async {
        visibleThreadId = threadId
        notifier.clearChat(threadId: threadId)
        if thread(threadId) == nil {
            do {
                let t: ChatThreadDto = try await api.request("GET", path: "/api/v1/chats/\(threadId)")
                guard !Task.isCancelled, visibleThreadId == threadId else { return }
                if let groupId = t.groupId, removedGroupIds.contains(groupId) {
                    throw SankaAPIError.serverError(403, "This group chat is no longer available.")
                }
                if thread(threadId) == nil { threads.append(t) }
            } catch {
                guard !Task.isCancelled, visibleThreadId == threadId else { return }
                visibleThreadId = nil
                onThreadUnavailable?(threadId, error.localizedDescription)
                return
            }
        }
        markThreadRead(threadId)
        updateConversation(threadId) { $0.loading = true; $0.error = nil }
        await loadNewer(threadId, refreshRecent: true)
    }

    func closeConversation(_ threadId: String) {
        if visibleThreadId == threadId { visibleThreadId = nil }
        setTyping(threadId, typing: false)
    }

    private func loadNewer(_ threadId: String, refreshRecent: Bool = false) async {
        guard let t = thread(threadId), let existing = conversations[threadId] else { return }
        let firstPage = !existing.loadedOnce
        let limit = firstPage ? 60 : 200
        var path = "/api/v1/chats/\(threadId)/messages?limit=\(limit)"
        // Reopening or reconnecting must also pick up reactions on existing messages.
        if !refreshRecent, let last = conversation(threadId).messages.last?.createdAt,
           let enc = last.addingPercentEncoding(withAllowedCharacters: .alphanumerics) {
            path += "&after=\(enc)"
        }
        let page: ChatMessagesResponse
        do {
            page = try await api.request("GET", path: path)
        } catch {
            guard !Task.isCancelled else { return }
            if t.isGroup, case SankaAPIError.serverError(let code, _) = error, code == 403 || code == 404 {
                removeThreadLocally(threadId, reason: error.localizedDescription)
            } else if conversation(threadId).loading {
                updateConversation(threadId) { $0.loading = false; $0.error = error.localizedDescription }
            }
            return
        }
        guard !Task.isCancelled, conversations[threadId]?.instance == existing.instance else { return }
        withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
            updateConversation(threadId) { conv in
                if refreshRecent {
                    // A full history or a disconnected page supersedes the old cache (including
                    // clears on another device), but not socket deliveries received during the GET.
                    let oldIds = Set(existing.messages.map(\.id))
                    if page.messages.count < limit || !page.messages.contains(where: { oldIds.contains($0.id) }) {
                        conv.messages.removeAll { oldIds.contains($0.id) }
                        conv.hasMoreOlder = page.messages.count >= limit
                    }
                }
                conv.messages = ChatLogic.merge(conv.messages, page.messages)
                if firstPage { conv.hasMoreOlder = page.messages.count >= limit }
                if !t.isGroup { conv.peerLastReadAt = page.peerLastReadAt ?? conv.peerLastReadAt }
                conv.canSend = page.canSend ?? conv.canSend
                conv.loadedOnce = true
                conv.loading = false
            }
        }
        if readingThreadId == threadId && ((thread(threadId)?.unreadCount ?? 0) > 0 ||
            (!refreshRecent && page.messages.contains(where: { $0.senderId != currentUserId() }))) {
            markThreadRead(threadId)
        }
    }

    func loadOlder(_ threadId: String) async {
        let conv = conversation(threadId)
        guard !conv.loadingOlder, conv.hasMoreOlder, let oldest = conv.messages.first?.createdAt,
              let enc = oldest.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { return }
        updateConversation(threadId) { $0.loadingOlder = true }
        let page: ChatMessagesResponse? = try? await api.request("GET", path: "/api/v1/chats/\(threadId)/messages?limit=60&before=\(enc)")
        guard conversations[threadId]?.loadingOlder == true else { return }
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

    func send(
        _ threadId: String,
        text: String,
        replyTo: ChatMessageDto? = nil,
        location: ChatLocationDto? = nil
    ) {
        let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (!body.isEmpty || location != nil), thread(threadId)?.canSend == true else { return }
        let replyPreview = replyTo.map { target in
            ChatReplyPreviewDto(
                id: target.id,
                senderId: target.senderId,
                senderName: target.senderName,
                body: target.body,
                hasLocation: target.location != nil ? true : nil
            )
        }
        let pending = PendingChatMessage(
            clientId: UUID().uuidString,
            body: body,
            createdAt: Date(),
            replyTo: replyPreview,
            location: location
        )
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
        deliver(
            threadId,
            PendingChatMessage(
                clientId: p.clientId,
                body: p.body,
                createdAt: p.createdAt,
                replyTo: p.replyTo,
                location: p.location
            )
        )
    }

    func discardPending(_ threadId: String, clientId: String) {
        updateConversation(threadId) { $0.pending.removeAll { $0.clientId == clientId } }
    }

    private func deliver(_ threadId: String, _ pending: PendingChatMessage) {
        guard let instance = conversations[threadId]?.instance else { return }
        Task {
            struct Req: Encodable {
                let body: String
                let client_id: String
                let reply_to_id: String?
                let location: ChatLocationDto?
            }
            do {
                let msg: ChatMessageDto = try await api.request(
                    "POST", path: "/api/v1/chats/\(threadId)/messages",
                    body: Req(
                        body: pending.body,
                        client_id: pending.clientId,
                        reply_to_id: pending.replyTo?.id,
                        location: pending.location
                    )
                )
                guard conversations[threadId]?.instance == instance else { return }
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
                guard conversations[threadId]?.instance == instance else { return }
                let message = error.localizedDescription
                updateConversation(threadId) { conv in
                    if let i = conv.pending.firstIndex(where: { $0.clientId == pending.clientId }) { conv.pending[i].failed = true }
                    conv.error = message
                    if message.localizedCaseInsensitiveContains("share a group") { conv.canSend = false }
                }
            }
        }
    }

    private func removeThreadLocally(_ threadId: String, reason: String? = nil) {
        threadListRevision += 1
        if let groupId = thread(threadId)?.groupId { removedGroupIds.insert(groupId) }
        if visibleThreadId == threadId { visibleThreadId = nil }
        notifier.clearChat(threadId: threadId)
        typingStopTasks.removeValue(forKey: threadId)?.cancel()
        typingSentAt[threadId] = nil
        withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) {
            threads.removeAll { $0.id == threadId }
        }
        conversations[threadId] = nil
        typingUntil[threadId] = nil
        onThreadUnavailable?(threadId, reason)
    }

    private func clearThreadLocally(_ threadId: String) {
        guard thread(threadId)?.isGroup == true else {
            removeThreadLocally(threadId)
            return
        }
        threadListRevision += 1
        notifier.clearChat(threadId: threadId)
        updateThread(threadId) { $0.lastMessage = nil; $0.unreadCount = 0 }
        conversations[threadId] = ChatConversation(loadedOnce: true, hasMoreOlder: false)
        typingUntil[threadId] = nil
    }

    /// Clearing history is personal. Group chats remain listed for as long as membership lasts.
    func clearThread(_ threadId: String) async -> String? {
        let instance = conversations[threadId]?.instance
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/chats/\(threadId)")
            if conversations[threadId]?.instance == instance { clearThreadLocally(threadId) }
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    func clearConversationError(_ threadId: String) {
        updateConversation(threadId) { $0.error = nil }
    }

    func deleteMessage(_ threadId: String, messageId: String) async -> String? {
        let before = conversation(threadId)
        withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) {
            updateConversation(threadId) { $0.messages.removeAll { $0.id == messageId } }
        }
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/chats/\(threadId)/messages/\(messageId)")
            await refreshThreads(quiet: true)
            return nil
        } catch {
            if conversations[threadId]?.instance == before.instance {
                updateConversation(threadId) { $0.messages = before.messages }
            }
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
