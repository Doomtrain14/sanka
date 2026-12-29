import SwiftUI

struct InboxView: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var inbox: SankaInboxStore
    let isTablet: Bool

    @State private var showNewChat = false
    @State private var messageUserId: String?
    @State private var confirmClearAll = false
    @State private var confirmClearRead = false
    @State private var deletingAlert: NotificationDto?
    @State private var removingThread: ChatThreadDto?
    @State private var freshAlertIds: Set<String> = []
    @Namespace private var segmentNS

    var body: some View {
        Group {
            if isTablet {
                GeometryReader { geo in
                    if geo.size.width >= 660 {
                        splitPane
                    } else {
                        singlePane
                    }
                }
            } else {
                singlePane
            }
        }
        .background { SankaScreenBackground() }
        .sheet(isPresented: $showNewChat, onDismiss: {
            if let id = messageUserId {
                messageUserId = nil
                Task { await vm.openChatWith(userId: id) }
            }
        }) {
            NewChatSheet(vm: vm, inbox: inbox) { peer in
                messageUserId = peer.userId
                showNewChat = false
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
            Text("Clears your alert history. Pending group invites stay at the top of your Inbox until you respond.")
        }
        .confirmationDialog("Clear read alerts?", isPresented: $confirmClearRead, titleVisibility: .visible) {
            Button("Clear read alerts", role: .destructive) {
                Task {
                    if let err = await inbox.clearNotifications(onlyRead: true) { vm.errorMessage = err }
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Alerts you've already seen will be removed from your inbox. Unread ones stay.")
        }
        .confirmationDialog(
            "Delete this alert?",
            isPresented: Binding(get: { deletingAlert != nil }, set: { if !$0 { deletingAlert = nil } }),
            titleVisibility: .visible,
            presenting: deletingAlert
        ) { n in
            Button("Delete", role: .destructive) {
                SankaHaptics.tap()
                Task { if let err = await inbox.deleteNotification(n.id) { vm.errorMessage = err } }
            }
            Button("Cancel", role: .cancel) {}
        } message: { n in
            Text("\"\(n.body.isEmpty ? n.title : n.body)\" will be removed from your inbox.")
        }
        .removeChatDialog(thread: $removingThread) { t in
            Task { await vm.removeChat(t.id) }
        }
        .task {
            await inbox.refreshThreads()
            await inbox.refreshNotifications()
            await vm.loadIncomingGroupInvites()
        }
    }

    private var singlePane: some View {
        NavigationStack(path: Binding<[String]>(
            get: { vm.activeChatThreadId.map { [$0] } ?? [] },
            set: { vm.activeChatThreadId = $0.last }
        )) {
            listPane
                .toolbar(isTablet ? .visible : .hidden, for: .navigationBar)
                .toolbar(.visible, for: .tabBar)
                .navigationDestination(for: String.self) { id in
                    ChatView(vm: vm, inbox: inbox, threadId: id, embedded: false)
                        .id(id)
                }
        }
    }

    private var splitPane: some View {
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
    }

    private func openNewChat() {
        Task { await inbox.loadContacts() }
        showNewChat = true
    }

    private var listPane: some View {
        let totalNew = inbox.badgeCount + vm.incomingGroupInvites.count
        return List {
            Section {
                SankaRadarHeroCard(
                    title: "Inbox",
                    subtitle: "Group chats, direct messages, invites and alerts",
                    symbol: "bubble.left.and.bubble.right.fill",
                    badge: totalNew > 0 ? "\(totalNew) new" : nil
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
            await vm.loadIncomingGroupInvites()
        }
    }

    // MARK: Segmented control with unread badges

    private var segmentedControl: some View {
        HStack(spacing: 0) {
            ForEach(InboxSegment.allCases) { seg in
                let active = vm.inboxSegment == seg
                let badge = seg == .chats ? inbox.unreadChats : (inbox.unreadNotifications + vm.incomingGroupInvites.count)
                Button {
                    SankaHaptics.tick()
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.82)) { vm.inboxSegment = seg }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: seg == .chats ? "bubble.left.fill" : "bell.fill")
                            .font(.footnote.weight(.semibold))
                        Text(seg.rawValue).font(.sanka(.subheadline, weight: .semibold))
                        if badge > 0 {
                            CountBadge(count: badge, color: active ? Color.white.opacity(0.28) : SankaColors.photoPinRed)
                                .transition(.scale.combined(with: .opacity))
                        }
                    }
                    .foregroundStyle(active ? .white : SankaColors.muted)
                    .frame(maxWidth: .infinity)
                    .frame(height: 36)
                    .background {
                        if active {
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .fill(
                                    LinearGradient(
                                        colors: [SankaColors.brandPrimary, SankaColors.brandPrimary.opacity(0.86)],
                                        startPoint: .topLeading,
                                        endPoint: .bottomTrailing
                                    )
                                )
                                .shadow(color: SankaColors.brandPrimary.opacity(0.28), radius: 5, y: 2)
                                .matchedGeometryEffect(id: "segment", in: segmentNS)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(SankaColors.brandPrimary.opacity(0.08), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.brandPrimary.opacity(0.18), lineWidth: 1))
    }

    // MARK: Chats

    @ViewBuilder
    private var chatsSection: some View {
        let threads = inbox.visibleThreads
        Section {
            if !vm.incomingGroupInvites.isEmpty {
                pendingInvitesCards
            }

            HStack {
                Text(threads.isEmpty ? "Conversations" : "Conversations (\(threads.count))")
                    .font(.sanka(16, weight: .semibold))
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
                    message: "Join a group to chat with everyone or send direct messages to individual members.",
                    actionTitle: "Start a chat",
                    action: openNewChat
                )
                .padding(.vertical, 28)
                .cardRow()
            } else {
                ForEach(threads) { t in
                    ChatThreadRow(
                        thread: t,
                        serverURL: vm.serverURL,
                        myId: vm.currentUser?.id,
                        typing: inbox.isPeerTyping(t.id),
                        selected: isTablet && vm.activeChatThreadId == t.id,
                        onOpen: {
                            SankaHaptics.tap()
                            vm.openChat(t.id)
                        },
                        onToggleMute: {
                            SankaHaptics.tap()
                            Task { await inbox.setMuted(t.id, muted: !t.muted) }
                        },
                        onRemove: {
                            SankaHaptics.tap()
                            removingThread = t
                        }
                    )
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        Button {
                            removingThread = t
                        } label: {
                            Label(t.isGroup ? "Clear" : "Remove", systemImage: "trash")
                        }
                        .tint(.red)
                    }
                    .contextMenu {
                        Button {
                            Task { await inbox.setMuted(t.id, muted: !t.muted) }
                        } label: {
                            Label(t.muted ? "Unmute notifications" : "Mute notifications", systemImage: t.muted ? "bell" : "bell.slash")
                        }
                        Button(role: .destructive) {
                            removingThread = t
                        } label: {
                            Label(t.isGroup ? "Clear history" : "Remove conversation", systemImage: "trash")
                        }
                    }
                    .accessibilityAction(named: t.muted ? "Unmute notifications" : "Mute notifications") {
                        Task { await inbox.setMuted(t.id, muted: !t.muted) }
                    }
                    .accessibilityAction(named: t.isGroup ? "Clear history" : "Remove conversation") {
                        removingThread = t
                    }
                    .cardRow(top: 4)
                    .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
        }
    }

    @ViewBuilder
    private var pendingInvitesCards: some View {
        Text("Pending Group Invites (\(vm.incomingGroupInvites.count))")
            .font(.sanka(14, weight: .semibold))
            .foregroundStyle(SankaColors.brandPrimary)
            .cardRow(top: 6)
        ForEach(vm.incomingGroupInvites) { inv in
            SankaCard(padding: 12) {
                HStack(spacing: 10) {
                    let accent = Color(hex: inv.groupAccentColor ?? "#0D9488")
                    Image(systemName: SankaIconCatalog.groupSymbol(inv.groupIcon ?? "people"))
                        .font(.body.weight(.semibold))
                        .foregroundStyle(accent)
                        .frame(width: 38, height: 38)
                        .background(accent.opacity(0.14), in: Circle())
                    VStack(alignment: .leading, spacing: 2) {
                        Text(inv.groupName ?? "Private Group")
                            .font(.sanka(15, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                        Text("Invited by \(inv.invitedByName ?? "a member")")
                            .font(.sanka(12.5))
                            .foregroundStyle(SankaColors.muted)
                    }
                    Spacer()
                }
                HStack(spacing: 8) {
                    Button("Decline") {
                        SankaHaptics.tap()
                        Task { await vm.respondInviteFromInbox(inviteId: inv.id, accept: false) }
                    }
                    .buttonStyle(SankaSecondaryButtonStyle())
                    Button {
                        SankaHaptics.tap()
                        Task { await vm.respondInviteFromInbox(inviteId: inv.id, accept: true) }
                    } label: {
                        Label("Accept & Share", systemImage: "checkmark")
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                }
            }
            .accessibilityAction(named: "Accept and share") {
                Task { await vm.respondInviteFromInbox(inviteId: inv.id, accept: true) }
            }
            .accessibilityAction(named: "Decline invite") {
                Task { await vm.respondInviteFromInbox(inviteId: inv.id, accept: false) }
            }
            .cardRow(top: 2)
        }
    }

    // MARK: Alerts

    @ViewBuilder
    private var alertsSection: some View {
        let pendingIds = Set(vm.incomingGroupInvites.map(\.id))
        let visibleAlerts = inbox.notifications.filter { n in
            guard n.type == "group_invite", (n.data["status"] ?? "pending") == "pending",
                  let invId = n.data["invite_id"] else { return true }
            return !pendingIds.contains(invId)
        }
        Section {
            if !vm.incomingGroupInvites.isEmpty {
                pendingInvitesCards
            }

            HStack(alignment: .firstTextBaseline) {
                Text("Alerts").font(.sanka(16, weight: .semibold))
                Spacer()
                if !inbox.notifications.isEmpty {
                    Menu {
                        Button {
                            confirmClearRead = true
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

            if visibleAlerts.isEmpty && vm.incomingGroupInvites.isEmpty {
                InboxEmptyState(
                    symbol: "bell.slash",
                    title: inbox.loadedNotifications ? "You're all caught up" : "Loading alerts…",
                    message: "Group invites, new members and place alerts show up here, even if you were offline."
                )
                .padding(.vertical, 28)
                .cardRow()
            } else {
                // A vertical timeline: one section per day, newest first
                ForEach(AlertDay.group(visibleAlerts)) { day in
                    Text(day.title)
                        .font(.sanka(13, weight: .semibold))
                        .foregroundStyle(SankaColors.muted)
                        .cardRow(top: 12)
                    ForEach(Array(day.items.enumerated()), id: \.element.id) { idx, n in
                        let onMap = mapAction(for: n)
                        let onMsg = messageAction(for: n)
                        NotificationRow(
                            notification: n,
                            serverURL: vm.serverURL,
                            highlighted: freshAlertIds.contains(n.id),
                            lastInDay: idx == day.items.count - 1,
                            onShowOnMap: onMap,
                            onAccept: { if let id = n.data["invite_id"] { Task { await vm.respondInviteFromInbox(inviteId: id, accept: true) } } },
                            onDecline: { if let id = n.data["invite_id"] { Task { await vm.respondInviteFromInbox(inviteId: id, accept: false) } } },
                            onMessage: onMsg,
                            onMarkRead: !n.read ? { Task { await inbox.markNotificationRead(n.id) } } : nil,
                            onDelete: {
                                SankaHaptics.tap()
                                deletingAlert = n
                            }
                        )
                        .contentShape(Rectangle())
                        .onTapGesture {
                            Task { await inbox.markNotificationRead(n.id) }
                            switch n.type {
                            case "member_joined", "removed_from_group": vm.activeTab = .groups
                            case "bubble_alert", "sos_alert", "speed_alert", "battery_alert", "inactivity_alert":
                                if let onMap { onMap() } else if let lat = Double(n.data["latitude"] ?? ""), let lng = Double(n.data["longitude"] ?? "") {
                                    vm.focusOnCoordinate(latitude: lat, longitude: lng)
                                } else {
                                    vm.activeTab = .map
                                }
                            default: break
                            }
                        }
                        // Ask first: a destructive swipe would remove the row before you confirm.
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            Button {
                                deletingAlert = n
                            } label: {
                                Label("Delete", systemImage: "trash")
                            }
                            .tint(.red)
                        }
                        .contextMenu {
                            if !n.read {
                                Button {
                                    Task { await inbox.markNotificationRead(n.id) }
                                } label: {
                                    Label("Mark as read", systemImage: "checkmark.circle")
                                }
                            }
                            if let onMap {
                                Button(action: onMap) {
                                    Label("Show on map", systemImage: "map")
                                }
                            }
                            if let onMsg {
                                Button(action: onMsg) {
                                    Label("Say hi", systemImage: "bubble.left")
                                }
                            }
                            Button(role: .destructive) {
                                deletingAlert = n
                            } label: {
                                Label("Delete", systemImage: "trash")
                            }
                        }
                        .accessibilityAction(named: "Delete alert") {
                            deletingAlert = n
                        }
                        // No vertical insets so the timeline rail runs unbroken from row to row.
                        .listRowInsets(EdgeInsets(top: 0, leading: 8, bottom: 0, trailing: 16))
                        .listRowSeparator(.hidden)
                        .listRowBackground(Color.clear)
                    }
                }
            }
        }
    }

    /// Bubble alerts carry where it happened: jump to that spot on the map.
    private func mapAction(for n: NotificationDto) -> (() -> Void)? {
        guard n.type == "bubble_alert",
              let lat = n.data["latitude"].flatMap(Double.init),
              let lng = n.data["longitude"].flatMap(Double.init) else { return nil }
        return {
            Task { await inbox.markNotificationRead(n.id) }
            vm.activeTab = .map
            vm.showBubblesOnMap = true
            vm.cameraTarget = CameraTarget(latitude: lat, longitude: lng, zoom: 16)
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
        let group = thread.wrappedValue?.isGroup == true
        return confirmationDialog(
            group ? "Clear your group chat history?" : "Remove conversation?",
            isPresented: Binding(get: { thread.wrappedValue != nil }, set: { if !$0 { thread.wrappedValue = nil } }),
            titleVisibility: .visible,
            presenting: thread.wrappedValue
        ) { t in
            Button(group ? "Clear history" : "Remove", role: .destructive) {
                SankaHaptics.tap()
                onConfirm(t)
            }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text(group
                 ? "This clears the history in \(name) only for you. Other members keep their messages, and the group chat stays in your inbox."
                 : "This removes your chat with \(name) from your inbox only. \(name) keeps their copy, and new messages will start a fresh conversation.")
        }
    }
}

struct CountBadge: View {
    let count: Int
    var color: Color = SankaColors.photoPinRed

    var body: some View {
        Text(count > 99 ? "99+" : "\(count)")
            .font(.sanka(.caption2, weight: .bold))
            .foregroundStyle(.white)
            .padding(.horizontal, 6)
            .frame(minWidth: 18, minHeight: 18)
            .background(color, in: Capsule())
    }
}

struct ChatAvatar: View {
    let thread: ChatThreadDto
    let serverURL: String
    let size: CGFloat

    var body: some View {
        if thread.isGroup {
            Image(systemName: "person.3.fill")
                .font(.sanka(size * 0.45, weight: .semibold))
                .foregroundStyle(SankaColors.brandPrimary)
                .frame(width: size, height: size)
                .background(SankaColors.brandPrimary.opacity(0.14), in: Circle())
                .accessibilityLabel("Group chat")
        } else {
            MemberAvatarView(
                displayName: thread.peer.nameOrUsername,
                colorHex: thread.peer.avatarColor,
                avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: thread.peer.avatarURL),
                size: size
            )
        }
    }
}

private struct ChatThreadRow: View {
    let thread: ChatThreadDto
    let serverURL: String
    let myId: String?
    let typing: Bool
    let selected: Bool
    let onOpen: () -> Void
    let onToggleMute: () -> Void
    let onRemove: () -> Void

    var body: some View {
        let unread = thread.unreadCount > 0
        let last = thread.lastMessage
        let preview = typing ? "typing…" : ChatLogic.preview(thread, myId: myId)
        HStack(spacing: 8) {
            Button(action: onOpen) {
                HStack(spacing: 12) {
                    ZStack(alignment: .topTrailing) {
                        ChatAvatar(thread: thread, serverURL: serverURL, size: 46)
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
                                .font(.sanka(.headline, weight: unread ? .bold : .semibold))
                                .foregroundStyle(SankaColors.ink)
                                .lineLimit(1)
                            if thread.muted {
                                Image(systemName: "bell.slash.fill")
                                    .font(.caption)
                                    .foregroundStyle(SankaColors.muted)
                                    .accessibilityLabel("Muted")
                            }
                            Spacer(minLength: 6)
                            Text(ChatLogic.listTimestamp(last?.createdAt ?? thread.updatedAt))
                                .font(.sanka(.caption, weight: unread ? .semibold : .regular))
                                .foregroundStyle(unread ? SankaColors.brandPrimary : SankaColors.muted)
                        }
                        HStack {
                            Text(preview)
                                .font(.sanka(.subheadline, weight: unread && !typing ? .medium : .regular))
                                .foregroundStyle(typing ? SankaColors.brandPrimary : (unread ? SankaColors.ink : SankaColors.muted))
                                .lineLimit(1)
                            Spacer(minLength: 6)
                            if unread {
                                CountBadge(count: thread.unreadCount, color: SankaColors.brandPrimary)
                            } else if !thread.canSend {
                                Image(systemName: "lock.fill").font(.caption2).foregroundStyle(SankaColors.muted)
                                    .accessibilityLabel("Read only")
                            }
                        }
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Menu {
                Button(action: onToggleMute) {
                    Label(thread.muted ? "Unmute notifications" : "Mute notifications", systemImage: thread.muted ? "bell" : "bell.slash")
                }
                Button(role: .destructive, action: onRemove) {
                    Label(thread.isGroup ? "Clear history" : "Remove conversation", systemImage: "trash")
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(SankaColors.muted)
                    .frame(width: 32, height: 32)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("More actions for \(thread.peer.nameOrUsername)")
        }
        .padding(.leading, 12)
        .padding(.trailing, 6)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(selected ? SankaColors.brandPrimary.opacity(0.12) : (unread ? SankaColors.brandPrimary.opacity(0.055) : SankaColors.bgSurface))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(selected ? SankaColors.brandPrimary.opacity(0.50) : (unread ? SankaColors.brandPrimary.opacity(0.28) : SankaColors.borderSubtle), lineWidth: 1)
        )
        .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

/// Alerts of one calendar day, for the timeline's day headers.
struct AlertDay: Identifiable {
    let id: String
    let title: String
    let items: [NotificationDto]

    private static let weekday: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "EEEE"
        return f
    }()

    private static let monthDay: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "EEE, MMM d"
        return f
    }()

    static func group(_ notifications: [NotificationDto], now: Date = Date()) -> [AlertDay] {
        let cal = Calendar.current
        var out: [AlertDay] = []
        for n in notifications {
            let day = cal.startOfDay(for: SankaFormatting.parseISO(n.createdAt) ?? now)
            let id = "day-\(Int(day.timeIntervalSince1970))"
            if let last = out.last, last.id == id {
                out[out.count - 1] = AlertDay(id: id, title: last.title, items: last.items + [n])
            } else {
                out.append(AlertDay(id: id, title: title(for: day, now: now), items: [n]))
            }
        }
        return out
    }

    static func title(for day: Date, now: Date = Date()) -> String {
        let cal = Calendar.current
        if cal.isDate(day, inSameDayAs: now) { return "Today" }
        if let y = cal.date(byAdding: .day, value: -1, to: now), cal.isDate(day, inSameDayAs: y) { return "Yesterday" }
        if let days = cal.dateComponents([.day], from: day, to: cal.startOfDay(for: now)).day, days < 7 { return weekday.string(from: day) }
        return monthDay.string(from: day)
    }
}

/// One alert on the timeline: time, a rail node in the alert's color, and a card with the details.
private struct NotificationRow: View {
    let notification: NotificationDto
    let serverURL: String
    let highlighted: Bool
    let lastInDay: Bool
    let onShowOnMap: (() -> Void)?
    let onAccept: () -> Void
    let onDecline: () -> Void
    let onMessage: (() -> Void)?
    let onMarkRead: (() -> Void)?
    let onDelete: () -> Void

    private var isExit: Bool { notification.data["event_type"] == "exit" }

    private func hexColor(_ key: String, _ fallback: Color) -> Color {
        let hex = notification.data[key] ?? ""
        return hex.isEmpty ? fallback : Color(hex: hex)
    }

    private var visual: (symbol: String, color: Color) {
        switch notification.type {
        case "group_invite": return ("person.badge.plus", hexColor("group_color", SankaColors.brandPrimary))
        case "member_joined": return ("person.fill.badge.plus", SankaColors.activityWalking)
        case "removed_from_group": return ("person.fill.badge.minus", SankaColors.photoPinRed)
        case "bubble_alert":
            return (isExit ? "rectangle.portrait.and.arrow.right" : "dot.radiowaves.left.and.right", hexColor("bubble_color", SankaColors.activityDriving))
        case "sos_alert":
            return ("sos.circle.fill", Color(hex: "#EA4335"))
        case "battery_alert":
            return ("battery.25percent", SankaColors.batteryMedium)
        case "inactivity_alert":
            return ("moon.zzz.fill", SankaColors.ghostViolet)
        case "speed_alert":
            return ("gauge.with.needle.fill", Color(hex: "#EA580C"))
        default: return ("bell.fill", SankaColors.brandPrimary)
        }
    }

    private var typeLabel: String {
        switch notification.type {
        case "group_invite": return "Group invite"
        case "member_joined": return "New member"
        case "removed_from_group": return "Removed from group"
        case "bubble_alert": return isExit ? "Left a place" : "Arrived at a place"
        case "sos_alert": return notification.data["priority"] == "true" ? "Priority SOS" : "Emergency SOS"
        case "battery_alert": return "Low battery"
        case "inactivity_alert": return "Inactivity alert"
        case "speed_alert": return "High speed alert"
        default: return notification.title.isEmpty ? "Alert" : notification.title
        }
    }

    /// Which group or place alert, and what happened.
    private var chips: [(symbol: String, text: String, color: Color)] {
        var out: [(symbol: String, text: String, color: Color)] = []
        if let group = notification.data["group_name"], !group.isEmpty {
            out.append((SankaIconCatalog.groupSymbol(notification.data["group_icon"] ?? ""), group, hexColor("group_color", SankaColors.brandPrimary)))
        }
        if notification.type == "bubble_alert" {
            out.append(isExit
                       ? ("rectangle.portrait.and.arrow.right", "Left", SankaColors.batteryMedium)
                       : ("arrow.right.to.line", "Arrived", SankaColors.activityWalking))
            let name = notification.data["bubble_name"] ?? notification.title
            if !name.isEmpty {
                out.append((SankaIconCatalog.bubbleSymbol(notification.data["bubble_icon"] ?? "pin"), name, hexColor("bubble_color", SankaColors.brandPrimary)))
            }
            if notification.data["bubble_scope"] == "personal" {
                out.append(("lock.fill", "Personal alert", SankaColors.muted))
            }
        }
        return out
    }

    var body: some View {
        let v = visual
        HStack(alignment: .top, spacing: 0) {
            Text(SankaFormatting.shortTimeString(notification.createdAt))
                .font(.sanka(.caption, weight: .medium))
                .foregroundStyle(SankaColors.muted)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .frame(width: 52, alignment: .trailing)
                .padding(.top, 17)
                .padding(.trailing, 4)

            // Rail: a line through the day with this alert's node
            ZStack(alignment: .top) {
                VStack(spacing: 0) {
                    Rectangle().fill(SankaColors.borderStrong).frame(width: 2, height: 30)
                    Rectangle().fill(lastInDay ? Color.clear : SankaColors.borderStrong).frame(width: 2)
                }
                Image(systemName: v.symbol)
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(width: 22, height: 22)
                    .background(v.color, in: Circle())
                    .padding(2)
                    .background(SankaColors.bgCanvas, in: Circle())
                    .padding(.top, 13)
            }
            .frame(width: 32)
            .frame(maxHeight: .infinity, alignment: .top)

            card(v)
                .padding(.vertical, 5)
                .padding(.leading, 4)
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private func card(_ v: (symbol: String, color: Color)) -> some View {
        let status = notification.data["status"] ?? "pending"
        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .center, spacing: 10) {
                if let actor = notification.actor {
                    MemberAvatarView(
                        displayName: actor.displayName,
                        colorHex: actor.avatarColor,
                        avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: actor.avatarURL),
                        size: 36
                    )
                }
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 6) {
                        Text(typeLabel)
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(v.color)
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        Text(SankaFormatting.relativeTime(notification.createdAt))
                            .font(.sanka(.caption))
                            .foregroundStyle(SankaColors.muted)
                            .lineLimit(1)
                        if !notification.read {
                            Circle().fill(SankaColors.photoPinRed).frame(width: 8, height: 8)
                        }
                        Menu {
                            if let onMarkRead {
                                Button(action: onMarkRead) {
                                    Label("Mark as read", systemImage: "checkmark.circle")
                                }
                            }
                            if notification.type == "group_invite" && status == "pending" {
                                Button(action: onAccept) {
                                    Label("Accept & Share", systemImage: "checkmark")
                                }
                                Button(action: onDecline) {
                                    Label("Decline", systemImage: "xmark")
                                }
                            }
                            if let onShowOnMap {
                                Button(action: onShowOnMap) {
                                    Label("Show on map", systemImage: "map")
                                }
                            }
                            if let onMessage {
                                Button(action: onMessage) {
                                    Label("Say hi", systemImage: "bubble.left")
                                }
                            }
                            Button(role: .destructive, action: onDelete) {
                                Label("Delete alert", systemImage: "trash")
                            }
                        } label: {
                            Image(systemName: "ellipsis")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(SankaColors.muted)
                                .frame(width: 26, height: 24)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("More actions for alert")
                    }
                    Text(notification.body.isEmpty ? notification.title : notification.body)
                        .font(.sanka(.subheadline, weight: .medium))
                        .foregroundStyle(SankaColors.ink)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }

            let details = chips
            if !details.isEmpty {
                HStack(spacing: 6) {
                    ForEach(Array(details.enumerated()), id: \.offset) { _, chip in
                        HStack(spacing: 4) {
                            Image(systemName: chip.symbol).font(.caption2.weight(.bold))
                            Text(chip.text).font(.sanka(.caption, weight: .semibold)).lineLimit(1)
                        }
                        .foregroundStyle(chip.color)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(chip.color.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }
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
                        .font(.sanka(.caption, weight: .semibold))
                        .foregroundStyle(color)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 6, style: .continuous).stroke(color.opacity(0.28), lineWidth: 1))
                }
            } else if onShowOnMap != nil || onMessage != nil {
                HStack(spacing: 8) {
                    if let onShowOnMap { actionPill("map", "Show on map", onShowOnMap) }
                    if let onMessage { actionPill("bubble.left", "Say hi", onMessage) }
                }
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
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

    private func actionPill(_ symbol: String, _ title: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: symbol)
                .font(.sanka(.footnote, weight: .semibold))
                .foregroundStyle(SankaColors.brandPrimary)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous).stroke(SankaColors.brandPrimary.opacity(0.28), lineWidth: 1))
        }
        .buttonStyle(.plain)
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
                    .font(.title2.weight(.semibold))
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
                                Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(SankaColors.muted)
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
