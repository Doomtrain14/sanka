import SwiftUI

struct InboxView: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var inbox: SankaInboxStore
    let isTablet: Bool

    @State private var showNewChat = false
    @State private var confirmClearAll = false
    @State private var removingThread: ChatThreadDto?
    @State private var freshAlertIds: Set<String> = []
    @Namespace private var segmentNS

    var body: some View {
        Group {
            if isTablet {
                HStack(spacing: 0) {
                    listPane
                        .frame(minWidth: 320, idealWidth: 380, maxWidth: 440)
                    Rectangle().fill(SankaColors.borderSubtle).frame(width: 1)
                    ZStack {
                        if let id = vm.activeChatThreadId {
                            ChatView(vm: vm, inbox: inbox, threadId: id, embedded: true)
                                .id(id)
                                .transition(.opacity)
                        } else {
                            InboxEmptyState(
                                symbol: "bubble.left.and.bubble.right",
                                title: "Pick a conversation",
                                message: "Choose a chat on the left or start a new one with someone from your groups.",
                                actionTitle: "New chat",
                                action: openNewChat
                            )
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .animation(.easeOut(duration: 0.2), value: vm.activeChatThreadId)
                }
            } else {
                listPane
                    .navigationDestination(item: $vm.activeChatThreadId) { id in
                        ChatView(vm: vm, inbox: inbox, threadId: id, embedded: false)
                    }
            }
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .sheet(isPresented: $showNewChat) {
            NewChatSheet(vm: vm, inbox: inbox) { peer in
                showNewChat = false
                Task { await vm.openChatWith(userId: peer.userId) }
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .confirmationDialog("Clear all alerts?", isPresented: $confirmClearAll, titleVisibility: .visible) {
            Button("Clear all", role: .destructive) {
                Task {
                    if let err = await inbox.clearNotifications(onlyRead: false) { vm.errorMessage = err }
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Unanswered group invites can still be answered from the Groups tab.")
        }
        .removeChatDialog(thread: $removingThread) { t in
            Task { await vm.removeChat(t.id) }
        }
        .task {
            await inbox.refreshThreads()
            await inbox.refreshNotifications()
        }
    }

    private func openNewChat() {
        Task { await inbox.loadContacts() }
        showNewChat = true
    }

    private var listPane: some View {
        List {
            Section {
                SankaRadarHeroCard(
                    title: "Inbox",
                    subtitle: "Private chats with your group mates, plus invites and alerts you might have missed",
                    symbol: "bubble.left.and.bubble.right.fill",
                    badge: inbox.badgeCount > 0 ? "\(inbox.badgeCount) new" : nil
                )
                .cardRow(top: 16)

                segmentedControl
                    .cardRow(top: 4)
            }

            if vm.inboxSegment == .chats {
                chatsSection
            } else {
                alertsSection
            }

            Color.clear.frame(height: 24).listRowBackground(Color.clear).listRowSeparator(.hidden)
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .animation(.spring(response: 0.34, dampingFraction: 0.86), value: vm.inboxSegment)
        .refreshable {
            await inbox.refreshThreads()
            await inbox.refreshNotifications()
        }
    }

    // MARK: Segmented control with unread badges

    private var segmentedControl: some View {
        HStack(spacing: 0) {
            ForEach(InboxSegment.allCases) { seg in
                let active = vm.inboxSegment == seg
                let badge = seg == .chats ? inbox.unreadChats : inbox.unreadNotifications
                Button {
                    SankaHaptics.tick()
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.82)) { vm.inboxSegment = seg }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: seg == .chats ? "bubble.left.fill" : "bell.fill")
                            .font(.system(size: 13, weight: .semibold))
                        Text(seg.rawValue).font(.sanka(14, weight: .semibold))
                        if badge > 0 {
                            CountBadge(count: badge)
                                .transition(.scale.combined(with: .opacity))
                        }
                    }
                    .foregroundStyle(active ? SankaColors.brandPrimary : SankaColors.muted)
                    .frame(maxWidth: .infinity)
                    .frame(height: 36)
                    .background {
                        if active {
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .fill(SankaColors.bgSurface)
                                .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous).stroke(SankaColors.borderStrong, lineWidth: 1))
                                .matchedGeometryEffect(id: "segment", in: segmentNS)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
    }

    // MARK: Chats

    @ViewBuilder
    private var chatsSection: some View {
        let threads = inbox.visibleThreads
        Section {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(threads.isEmpty ? "Conversations" : "Conversations (\(threads.count))")
                        .font(.sanka(16, weight: .semibold))
                    if !threads.isEmpty {
                        Text("Swipe a chat left to remove it")
                            .font(.sanka(11.5))
                            .foregroundStyle(SankaColors.muted)
                    }
                }
                Spacer()
                Button(action: openNewChat) {
                    Label("New chat", systemImage: "square.and.pencil")
                        .font(.sanka(14, weight: .semibold))
                        .padding(.horizontal, 14)
                        .frame(height: 36)
                        .foregroundStyle(.white)
                        .background(SankaColors.brandPrimary, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
                .buttonStyle(.plain)
            }
            .cardRow(top: 8)

            if threads.isEmpty {
                InboxEmptyState(
                    symbol: "bubble.left.and.bubble.right",
                    title: inbox.loadingThreads && !inbox.loadedThreads ? "Loading chats…" : "No conversations yet",
                    message: "Message anyone who shares a group with you. Chats stay private between the two of you.",
                    actionTitle: "Start a chat",
                    action: openNewChat
                )
                .padding(.vertical, 28)
                .cardRow()
            } else {
                ForEach(threads) { t in
                    Button {
                        SankaHaptics.tap()
                        vm.openChat(t.id)
                    } label: {
                        ChatThreadRow(
                            thread: t,
                            serverURL: vm.serverURL,
                            myId: vm.currentUser?.id,
                            typing: inbox.isPeerTyping(t.id),
                            selected: isTablet && vm.activeChatThreadId == t.id
                        )
                    }
                    .buttonStyle(.plain)
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        Button {
                            removingThread = t
                        } label: {
                            Label("Remove", systemImage: "trash")
                        }
                        .tint(.red)
                    }
                    .contextMenu {
                        Button(role: .destructive) {
                            removingThread = t
                        } label: {
                            Label("Remove conversation", systemImage: "trash")
                        }
                    }
                    .cardRow(top: 4)
                    .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
        }
    }

    // MARK: Alerts

    @ViewBuilder
    private var alertsSection: some View {
        Section {
            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Alerts").font(.sanka(16, weight: .semibold))
                    if !inbox.notifications.isEmpty {
                        Text("Swipe an alert left to remove it")
                            .font(.sanka(11.5))
                            .foregroundStyle(SankaColors.muted)
                    }
                }
                Spacer()
                if !inbox.notifications.isEmpty {
                    Menu {
                        Button {
                            Task {
                                if let err = await inbox.clearNotifications(onlyRead: true) { vm.errorMessage = err }
                            }
                        } label: {
                            Label("Clear read alerts", systemImage: "checkmark.circle")
                        }
                        Button(role: .destructive) {
                            confirmClearAll = true
                        } label: {
                            Label("Clear all", systemImage: "trash")
                        }
                    } label: {
                        Label("Clear", systemImage: "sparkles")
                            .font(.sanka(14, weight: .semibold))
                    }
                }
            }
            .cardRow(top: 8)
            .onAppear { scheduleMarkAlertsRead() }
            .onChange(of: inbox.unreadNotifications) { _, _ in scheduleMarkAlertsRead() }

            if inbox.notifications.isEmpty {
                InboxEmptyState(
                    symbol: "bell.slash",
                    title: inbox.loadedNotifications ? "You're all caught up" : "Loading alerts…",
                    message: "Group invites, new members and bubble alerts show up here, even if you were offline."
                )
                .padding(.vertical, 28)
                .cardRow()
            } else {
                ForEach(inbox.notifications) { n in
                    NotificationRow(
                        notification: n,
                        serverURL: vm.serverURL,
                        highlighted: freshAlertIds.contains(n.id),
                        onAccept: { if let id = n.data["invite_id"] { Task { await vm.respondInviteFromInbox(inviteId: id, accept: true) } } },
                        onDecline: { if let id = n.data["invite_id"] { Task { await vm.respondInviteFromInbox(inviteId: id, accept: false) } } },
                        onMessage: messageAction(for: n)
                    )
                    .contentShape(Rectangle())
                    .onTapGesture {
                        Task { await inbox.markNotificationRead(n.id) }
                        switch n.type {
                        case "member_joined", "removed_from_group": vm.activeTab = .groups
                        case "bubble_alert": vm.activeTab = .bubbles
                        default: break
                        }
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button(role: .destructive) {
                            Task { if let err = await inbox.deleteNotification(n.id) { vm.errorMessage = err } }
                        } label: {
                            Label("Delete", systemImage: "trash")
                        }
                    }
                    .contextMenu {
                        Button(role: .destructive) {
                            Task { if let err = await inbox.deleteNotification(n.id) { vm.errorMessage = err } }
                        } label: {
                            Label("Delete", systemImage: "trash")
                        }
                    }
                    .cardRow(top: 4)
                }
            }
        }
    }

    private func messageAction(for n: NotificationDto) -> (() -> Void)? {
        guard n.type == "member_joined", let actor = n.actor else { return nil }
        return {
            Task { await vm.openChatWith(userId: actor.userId) }
        }
    }

    /// Alerts unread when the list opened stay highlighted after they're marked read.
    private func scheduleMarkAlertsRead() {
        freshAlertIds.formUnion(inbox.notifications.filter { !$0.read }.map(\.id))
        guard inbox.unreadNotifications > 0 else { return }
        Task {
            try? await Task.sleep(nanoseconds: 1_400_000_000)
            if vm.inboxSegment == .alerts && vm.activeTab == .inbox {
                await inbox.markAllNotificationsRead()
            }
        }
    }
}

// MARK: - Rows

private extension View {
    /// Card-like list row: no separators or system background, consistent horizontal insets.
    func cardRow(top: CGFloat = 0) -> some View {
        self
            .listRowInsets(EdgeInsets(top: top, leading: 16, bottom: 4, trailing: 16))
            .listRowSeparator(.hidden)
            .listRowBackground(Color.clear)
    }
}

extension View {
    /// Confirms removing a conversation from this user's inbox only.
    func removeChatDialog(thread: Binding<ChatThreadDto?>, onConfirm: @escaping (ChatThreadDto) -> Void) -> some View {
        let name = thread.wrappedValue?.peer.nameOrUsername ?? "this person"
        return confirmationDialog(
            "Remove conversation?",
            isPresented: Binding(get: { thread.wrappedValue != nil }, set: { if !$0 { thread.wrappedValue = nil } }),
            titleVisibility: .visible,
            presenting: thread.wrappedValue
        ) { t in
            Button("Remove", role: .destructive) {
                SankaHaptics.tap()
                onConfirm(t)
            }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("This removes your chat with \(name) from your inbox only. \(name) keeps their copy, and new messages will start a fresh conversation.")
        }
    }
}

struct CountBadge: View {
    let count: Int
    var color: Color = SankaColors.photoPinRed

    var body: some View {
        Text(count > 99 ? "99+" : "\(count)")
            .font(.system(size: 11, weight: .bold))
            .foregroundStyle(.white)
            .padding(.horizontal, 6)
            .frame(minWidth: 18, minHeight: 18)
            .background(color, in: Capsule())
    }
}

private struct ChatThreadRow: View {
    let thread: ChatThreadDto
    let serverURL: String
    let myId: String?
    let typing: Bool
    let selected: Bool

    var body: some View {
        let unread = thread.unreadCount > 0
        let last = thread.lastMessage
        let preview: String = {
            if typing { return "typing…" }
            guard let last else { return "Say hi 👋" }
            return last.senderId == myId ? "You: \(last.body)" : last.body
        }()
        HStack(spacing: 12) {
            ZStack(alignment: .topTrailing) {
                MemberAvatarView(
                    displayName: thread.peer.nameOrUsername,
                    colorHex: thread.peer.avatarColor,
                    avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: thread.peer.avatarURL),
                    size: 46
                )
                if unread {
                    Circle()
                        .fill(SankaColors.photoPinRed)
                        .frame(width: 12, height: 12)
                        .overlay(Circle().stroke(SankaColors.bgSurface, lineWidth: 2))
                        .offset(x: -3, y: 3)
                }
            }
            VStack(alignment: .leading, spacing: 3) {
                HStack {
                    Text(thread.peer.nameOrUsername)
                        .font(.sanka(15.5, weight: unread ? .bold : .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                    Spacer(minLength: 6)
                    Text(ChatLogic.listTimestamp(last?.createdAt ?? thread.updatedAt))
                        .font(.sanka(11.5, weight: unread ? .semibold : .regular))
                        .foregroundStyle(unread ? SankaColors.brandPrimary : SankaColors.muted)
                }
                HStack {
                    Text(preview)
                        .font(.sanka(13.5, weight: unread && !typing ? .medium : .regular))
                        .foregroundStyle(typing ? SankaColors.brandPrimary : (unread ? SankaColors.ink : SankaColors.muted))
                        .lineLimit(1)
                    Spacer(minLength: 6)
                    if unread {
                        CountBadge(count: thread.unreadCount, color: SankaColors.brandPrimary)
                    } else if !thread.canSend {
                        Image(systemName: "lock.fill").font(.system(size: 11)).foregroundStyle(SankaColors.muted)
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(selected ? SankaColors.brandPrimary.opacity(0.10) : SankaColors.bgSurface)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(selected ? SankaColors.brandPrimary.opacity(0.45) : SankaColors.borderSubtle, lineWidth: 1)
        )
        .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

private struct NotificationRow: View {
    let notification: NotificationDto
    let serverURL: String
    let highlighted: Bool
    let onAccept: () -> Void
    let onDecline: () -> Void
    let onMessage: (() -> Void)?

    private var visual: (symbol: String, color: Color) {
        switch notification.type {
        case "group_invite":
            let hex = notification.data["group_color"] ?? ""
            return ("person.badge.plus", hex.isEmpty ? SankaColors.brandPrimary : Color(hex: hex))
        case "member_joined": return ("person.fill.badge.plus", SankaColors.activityWalking)
        case "removed_from_group": return ("person.fill.badge.minus", SankaColors.photoPinRed)
        case "bubble_alert":
            return (notification.data["event_type"] == "exit" ? "figure.walk.departure" : "dot.radiowaves.left.and.right", SankaColors.activityCycling)
        default: return ("bell.fill", SankaColors.brandPrimary)
        }
    }

    var body: some View {
        let v = visual
        let status = notification.data["status"] ?? "pending"
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 12) {
                ZStack(alignment: .bottomTrailing) {
                    if let actor = notification.actor {
                        MemberAvatarView(
                            displayName: actor.displayName,
                            colorHex: actor.avatarColor,
                            avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: actor.avatarURL),
                            size: 40
                        )
                    } else {
                        Image(systemName: v.symbol)
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(v.color)
                            .frame(width: 48, height: 48)
                            .background(v.color.opacity(0.14), in: Circle())
                    }
                    Image(systemName: v.symbol)
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 20, height: 20)
                        .background(v.color, in: Circle())
                        .overlay(Circle().stroke(SankaColors.bgSurface, lineWidth: 2))
                }
                VStack(alignment: .leading, spacing: 2) {
                    HStack {
                        Text(notification.title)
                            .font(.sanka(15, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                            .lineLimit(1)
                        Spacer(minLength: 6)
                        Text(ChatLogic.listTimestamp(notification.createdAt))
                            .font(.sanka(11.5))
                            .foregroundStyle(SankaColors.muted)
                        if !notification.read {
                            Circle().fill(SankaColors.photoPinRed).frame(width: 8, height: 8)
                        }
                    }
                    Text(notification.body)
                        .font(.sanka(13.5))
                        .foregroundStyle(SankaColors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            if notification.type == "group_invite" {
                if status == "pending" {
                    HStack(spacing: 8) {
                        Button("Decline", action: onDecline)
                            .buttonStyle(SankaSecondaryButtonStyle())
                        Button(action: onAccept) {
                            Label("Accept & Share", systemImage: "checkmark")
                        }
                        .buttonStyle(SankaPrimaryButtonStyle())
                    }
                } else {
                    let color = status == "accepted" ? SankaColors.activityWalking : SankaColors.muted
                    Text(status == "accepted" ? "Joined" : (status == "declined" ? "Declined" : "No longer available"))
                        .font(.sanka(11.5, weight: .semibold))
                        .foregroundStyle(color)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 6, style: .continuous).stroke(color.opacity(0.28), lineWidth: 1))
                }
            } else if let onMessage {
                Button(action: onMessage) {
                    Label("Say hi", systemImage: "bubble.left")
                        .font(.sanka(13.5, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(SankaColors.bgSurface)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(highlighted ? SankaColors.brandPrimary.opacity(0.06) : .clear)
                )
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(highlighted ? SankaColors.brandPrimary.opacity(0.30) : SankaColors.borderSubtle, lineWidth: 1)
        )
    }
}

/// Friendly empty state with a gently floating symbol.
struct InboxEmptyState: View {
    let symbol: String
    let title: String
    let message: String
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil

    @State private var float = false

    var body: some View {
        VStack(spacing: 10) {
            ZStack {
                Circle().fill(SankaColors.brandPrimary.opacity(0.10)).frame(width: 72, height: 72)
                Circle().fill(SankaColors.brandPrimary.opacity(0.16)).frame(width: 52, height: 52)
                Image(systemName: symbol)
                    .font(.system(size: 22, weight: .semibold))
                    .foregroundStyle(SankaColors.brandPrimary)
            }
            .offset(y: float ? -4 : 4)
            .animation(.easeInOut(duration: 1.8).repeatForever(autoreverses: true), value: float)
            .onAppear { float = true }

            Text(title)
                .font(.sanka(16, weight: .semibold))
                .foregroundStyle(SankaColors.ink)
                .multilineTextAlignment(.center)
            Text(message)
                .font(.sanka(13.5))
                .foregroundStyle(SankaColors.muted)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            if let actionTitle, let action {
                Button(action: action) {
                    Label(actionTitle, systemImage: "square.and.pencil")
                }
                .buttonStyle(SankaPrimaryButtonStyle())
                .frame(maxWidth: 220)
                .padding(.top, 4)
            }
        }
        .padding(.horizontal, 28)
        .frame(maxWidth: .infinity)
    }
}

private struct NewChatSheet: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var inbox: SankaInboxStore
    let onPick: (ChatPeerDto) -> Void
    @State private var query = ""

    private var filtered: [ChatPeerDto] {
        let q = query.trimmingCharacters(in: .whitespaces).lowercased()
        guard !q.isEmpty else { return inbox.contacts }
        return inbox.contacts.filter { $0.displayName.lowercased().contains(q) || $0.username.lowercased().contains(q) }
    }

    var body: some View {
        NavigationStack {
            Group {
                if inbox.contacts.isEmpty {
                    InboxEmptyState(
                        symbol: "person.3",
                        title: "No group mates yet",
                        message: "Create or join a group first, then you can message its members here."
                    )
                    .frame(maxHeight: .infinity)
                } else {
                    List(filtered) { peer in
                        Button {
                            SankaHaptics.tap()
                            onPick(peer)
                        } label: {
                            HStack(spacing: 12) {
                                MemberAvatarView(
                                    displayName: peer.nameOrUsername,
                                    colorHex: peer.avatarColor,
                                    avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: peer.avatarURL),
                                    size: 40
                                )
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(peer.nameOrUsername).font(.sanka(15, weight: .semibold)).foregroundStyle(SankaColors.ink)
                                    Text("@\(peer.username)").font(.sanka(12)).foregroundStyle(SankaColors.muted)
                                }
                                Spacer()
                                Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(SankaColors.muted)
                            }
                        }
                        .listRowBackground(SankaColors.bgSurface)
                    }
                    .listStyle(.plain)
                    .searchable(text: $query, prompt: "Search name or @username")
                }
            }
            .navigationTitle("New chat")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}
