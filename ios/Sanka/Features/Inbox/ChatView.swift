import SwiftUI
import UIKit

private let chatAvatarSize: CGFloat = 28
private let chatAvatarSpacing: CGFloat = 6
private let chatBubbleLeadingInset: CGFloat = chatAvatarSize + chatAvatarSpacing

private struct SelectedMessageOverlay: Equatable {
    let message: ChatMessageDto
    let mine: Bool
    let clusterTop: Bool
    let clusterBottom: Bool
}

private enum ChatRowItem: Identifiable {
    case day(label: String, key: String)
    case message(ChatMessageDto, mine: Bool, clusterTop: Bool, clusterBottom: Bool, receipt: String?)
    case pending(PendingChatMessage, clusterTop: Bool)
    case typing

    var id: String {
        switch self {
        case .day(_, let key): return key
        case .message(let m, _, _, _, _): return m.id
        case .pending(let p, _): return "pending-\(p.clientId)"
        case .typing: return "typing"
        }
    }
}

/// `embedded` is the iPad two-pane layout (own header, no nav bar).
struct ChatView: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var inbox: SankaInboxStore
    let threadId: String
    let embedded: Bool

    @State private var draft = ""
    @FocusState private var composerFocused: Bool
    @State private var removingThread: ChatThreadDto?
    @State private var deletingMessage: ChatMessageDto?
    @State private var selectedOverlay: SelectedMessageOverlay?

    private var myId: String? { vm.currentUser?.id }

    var body: some View {
        let thread = inbox.thread(threadId)
        let conv = inbox.conversation(threadId)
        let peer = thread?.peer
        let isGroup = thread?.isGroup == true
        let typing = inbox.isPeerTyping(threadId)
        let readAt = isGroup ? nil : (conv.peerLastReadAt ?? thread?.peerLastReadAt)
        let rows = buildRows(conv: conv, peerLastReadAt: readAt, typing: typing)
        let canSend = conv.canSend && thread?.canSend == true

        VStack(spacing: 0) {
            if embedded {
                HStack(spacing: 10) {
                    headerTitle(thread: thread, typing: typing)
                    Spacer()
                    Image(systemName: "lock.fill").font(.system(size: 13)).foregroundStyle(SankaColors.muted)
                    optionsMenu(thread)
                }
                .padding(.horizontal, 14)
                .frame(height: 58)
                .background(SankaColors.bgSurface)
                .overlay(alignment: .bottom) { Rectangle().fill(SankaColors.borderSubtle).frame(height: 1) }
            }

            if let err = conv.error {
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.circle.fill").foregroundStyle(SankaColors.photoPinRed)
                    Text(err).font(.sanka(13)).foregroundStyle(SankaColors.photoPinRed)
                    Spacer()
                    Button {
                        inbox.clearConversationError(threadId)
                    } label: {
                        Image(systemName: "xmark").font(.system(size: 12, weight: .bold)).foregroundStyle(SankaColors.muted)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(SankaColors.photoPinRed.opacity(0.10))
                .transition(.move(edge: .top).combined(with: .opacity))
            }

            ZStack {
                if conv.messages.isEmpty && conv.pending.isEmpty {
                    if thread == nil || (conv.loading && !conv.loadedOnce) {
                        ProgressView()
                    } else {
                        InboxEmptyState(
                            symbol: "hand.wave",
                            title: "Say hi to \(peer?.nameOrUsername ?? "your group mate")",
                            message: isGroup ? "Everyone in this group can read messages here." : "Messages are private between the two of you."
                        )
                    }
                } else {
                    messagesList(rows: rows, thread: thread, canSend: canSend, loadingOlder: conv.loadingOlder)
                }

                if let sel = selectedOverlay {
                    reactionPickerOverlay(sel, conv: conv, canSend: canSend)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            if canSend {
                composer
            } else if thread != nil {
                HStack(spacing: 10) {
                    Image(systemName: "lock.fill").foregroundStyle(SankaColors.muted)
                    Text(isGroup ? "You can no longer send messages to this group."
                         : "You can't reply because you no longer share a group with \(peer?.nameOrUsername ?? "this person").")
                        .font(.sanka(13.5))
                        .foregroundStyle(SankaColors.muted)
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(SankaColors.bgElevated)
                .overlay(alignment: .top) { Rectangle().fill(SankaColors.borderSubtle).frame(height: 1) }
            }
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .animation(.spring(response: 0.3, dampingFraction: 0.88), value: conv.error)
        .modifier(ChatChrome(embedded: embedded, title: { headerTitle(thread: thread, typing: typing) }, trailing: { optionsMenu(thread) }))
        .removeChatDialog(thread: $removingThread) { t in
            Task { await vm.removeChat(t.id) }
        }
        .confirmationDialog(
            "Delete message?",
            isPresented: Binding(get: { deletingMessage != nil }, set: { if !$0 { deletingMessage = nil } }),
            titleVisibility: .visible,
            presenting: deletingMessage
        ) { msg in
            Button("Delete", role: .destructive) {
                SankaHaptics.tap()
                Task {
                    if let err = await inbox.deleteMessage(threadId, messageId: msg.id) { vm.errorMessage = err }
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text(isGroup ? "It will be removed for everyone in this group." : "It will be removed for both of you.")
        }
        .onChange(of: threadId) { _, _ in
            selectedOverlay = nil
        }
        .onChange(of: conv.messages.map(\.id)) { _, ids in
            if let sel = selectedOverlay, !ids.contains(sel.message.id) {
                selectedOverlay = nil
            }
        }
        .task(id: threadId) {
            await inbox.openConversation(threadId)
        }
        .onDisappear {
            selectedOverlay = nil
            inbox.closeConversation(threadId)
        }
    }

    // MARK: Header

    @ViewBuilder
    private func headerTitle(thread: ChatThreadDto?, typing: Bool) -> some View {
        HStack(spacing: 6) {
            if let thread {
                ChatAvatar(thread: thread, serverURL: vm.serverURL, size: 30)
            }
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 4) {
                    Text(thread?.peer.nameOrUsername ?? "Chat")
                        .font(.sanka(15.5, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                    if thread?.muted == true {
                        Image(systemName: "bell.slash.fill")
                            .font(.system(size: 11))
                            .foregroundStyle(SankaColors.muted)
                            .accessibilityLabel("Muted")
                    }
                }
                Group {
                    if typing {
                        HStack(spacing: 5) {
                            TypingDots(color: SankaColors.brandPrimary, size: 4.5)
                            Text("typing…").foregroundStyle(SankaColors.brandPrimary)
                        }
                    } else if !inbox.connected {
                        Text("Connecting…").foregroundStyle(SankaColors.muted)
                    } else if let thread {
                        Text(thread.isGroup ? "Group chat" : "@\(thread.peer.username)").foregroundStyle(SankaColors.muted)
                    }
                }
                .font(.sanka(11.5))
                .transition(.opacity)
            }
            .animation(.easeInOut(duration: 0.2), value: typing)
        }
    }

    // MARK: Messages

    private func buildRows(conv: ChatConversation, peerLastReadAt: String?, typing: Bool) -> [ChatRowItem] {
        var rows: [ChatRowItem] = []
        let msgs = conv.messages
        let myNewest = msgs.last(where: { $0.senderId == myId })
        for (i, cur) in msgs.enumerated() {
            let prev = i > 0 ? msgs[i - 1] : nil
            let next = i + 1 < msgs.count ? msgs[i + 1] : nil
            let daySep = ChatLogic.needsDaySeparator(prev, cur)
            if daySep, let d = ChatLogic.date(cur.createdAt) {
                rows.append(.day(label: ChatLogic.dayLabel(d), key: "day-\(cur.id)"))
            }
            let mine = cur.senderId == myId
            let clusterTop = daySep || !ChatLogic.sameCluster(prev, cur)
            var clusterBottom = next == nil
            if let next { clusterBottom = ChatLogic.needsDaySeparator(cur, next) || !ChatLogic.sameCluster(cur, next) }
            var receipt: String?
            if mine && cur.id == myNewest?.id && conv.pending.isEmpty {
                receipt = ChatLogic.isSeen(cur, peerLastReadAt: peerLastReadAt) ? "Seen" : "Sent"
            }
            rows.append(.message(cur, mine: mine, clusterTop: clusterTop, clusterBottom: clusterBottom || receipt != nil, receipt: receipt))
        }
        let lastMine = msgs.last?.senderId == myId
        for (i, p) in conv.pending.enumerated() {
            rows.append(.pending(p, clusterTop: i == 0 && !lastMine))
        }
        if typing { rows.append(.typing) }
        return rows
    }

    private func messagesList(rows: [ChatRowItem], thread: ChatThreadDto?, canSend: Bool, loadingOlder: Bool) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    if loadingOlder {
                        ProgressView().padding(8)
                    }
                    ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                        rowView(row, thread: thread, canSend: canSend)
                            .id(row.id)
                            .onAppear {
                                if index == 0, rows.count > 12 { loadOlder(anchor: row.id, proxy: proxy) }
                            }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 12)
            }
            .defaultScrollAnchor(.bottom)
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: rows.last?.id) { _, newLast in
                guard let newLast else { return }
                withAnimation(.spring(response: 0.32, dampingFraction: 0.88)) {
                    proxy.scrollTo(newLast, anchor: .bottom)
                }
            }
            .onChange(of: composerFocused) { _, focused in
                guard focused, let last = rows.last?.id else { return }
                Task {
                    try? await Task.sleep(nanoseconds: 250_000_000)
                    withAnimation { proxy.scrollTo(last, anchor: .bottom) }
                }
            }
        }
    }

    private func loadOlder(anchor: String, proxy: ScrollViewProxy) {
        Task {
            let before = inbox.conversation(threadId).messages.count
            await inbox.loadOlder(threadId)
            if inbox.conversation(threadId).messages.count > before {
                proxy.scrollTo(anchor, anchor: .top)
            }
        }
    }

    private func nonEmpty(_ value: String?) -> String? {
        guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
        return trimmed
    }

    private func resolvedSenderAvatar(for message: ChatMessageDto, thread: ChatThreadDto?) -> (name: String, colorHex: String, avatarURL: URL?) {
        if thread?.isGroup != true, let peer = thread?.peer {
            let rawURL = nonEmpty(message.senderAvatarURL) ?? nonEmpty(peer.avatarURL)
            let rawColor = nonEmpty(message.senderAvatarColor) ?? nonEmpty(peer.avatarColor) ?? "#448AFF"
            return (
                name: peer.nameOrUsername,
                colorHex: rawColor,
                avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: rawURL)
            )
        }
        let liveMember = vm.displayMembers.first(where: { $0.userId == message.senderId })
        let contact = inbox.contacts.first(where: { $0.userId == message.senderId })
        let rawURL = nonEmpty(message.senderAvatarURL)
            ?? nonEmpty(liveMember?.avatarURL)
            ?? nonEmpty(contact?.avatarURL)
        let rawColor = nonEmpty(message.senderAvatarColor)
            ?? nonEmpty(liveMember?.avatarColor)
            ?? nonEmpty(contact?.avatarColor)
            ?? "#448AFF"
        let name = nonEmpty(message.senderName)
            ?? nonEmpty(liveMember?.displayName)
            ?? nonEmpty(contact?.nameOrUsername)
            ?? ChatLogic.senderLabel(message)
        return (
            name: name,
            colorHex: rawColor,
            avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: rawURL)
        )
    }

    private func presentOverlay(for message: ChatMessageDto, mine: Bool, clusterTop: Bool, clusterBottom: Bool) {
        SankaHaptics.medium()
        withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
            selectedOverlay = SelectedMessageOverlay(
                message: message,
                mine: mine,
                clusterTop: clusterTop,
                clusterBottom: clusterBottom
            )
        }
    }

    private func dismissOverlay() {
        withAnimation(.spring(response: 0.24, dampingFraction: 0.88)) {
            selectedOverlay = nil
        }
    }

    @ViewBuilder
    private func reactionPickerOverlay(_ sel: SelectedMessageOverlay, conv: ChatConversation, canSend: Bool) -> some View {
        let currentMessage = conv.messages.first(where: { $0.id == sel.message.id }) ?? sel.message
        let shape = bubbleShape(mine: sel.mine, top: sel.clusterTop, bottom: sel.clusterBottom)
        let alignment: HorizontalAlignment = sel.mine ? .trailing : .leading
        let frameAlignment: Alignment = sel.mine ? .trailing : .leading

        ZStack {
            ZStack {
                Rectangle()
                    .fill(.ultraThinMaterial)
                    .opacity(0.85)
                Color.black.opacity(0.26)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Rectangle())
            .onTapGesture { dismissOverlay() }
            .transition(.opacity)

            VStack(alignment: alignment, spacing: 8) {
                if canSend {
                    HStack(spacing: 4) {
                        ForEach(ChatLogic.reactionChoices, id: \.self) { emoji in
                            let selected = currentMessage.reactions?.contains { $0.userId == myId && $0.emoji == emoji } == true
                            Button {
                                SankaHaptics.tap()
                                dismissOverlay()
                                Task { await inbox.react(threadId, messageId: currentMessage.id, emoji: emoji) }
                            } label: {
                                Text(emoji)
                                    .font(.system(size: 24))
                                    .frame(width: 40, height: 40)
                                    .background(
                                        selected ? SankaColors.brandPrimary.opacity(0.22) : Color.clear,
                                        in: Circle()
                                    )
                                    .overlay(
                                        Circle().stroke(selected ? SankaColors.brandPrimary : Color.clear, lineWidth: 1.5)
                                    )
                                    .contentShape(Circle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(selected ? "Remove \(emoji) reaction" : "React with \(emoji)")
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 6)
                    .sankaGlass(Capsule(), interactive: true)
                }

                Text(currentMessage.body)
                    .font(.sanka(15.5))
                    .foregroundStyle(sel.mine ? .white : SankaColors.ink)
                    .lineLimit(composerFocused ? 3 : 6)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 13)
                    .padding(.vertical, 8)
                    .background(shape.fill(sel.mine ? SankaColors.brandPrimary : SankaColors.bgSurface))
                    .overlay(shape.stroke(sel.mine ? .clear : SankaColors.borderSubtle, lineWidth: 1))
                    .shadow(color: .black.opacity(0.18), radius: 12, y: 4)
                    .padding(sel.mine ? .leading : .trailing, 40)

                VStack(spacing: 0) {
                    Button {
                        SankaHaptics.tap()
                        UIPasteboard.general.string = currentMessage.body
                        dismissOverlay()
                    } label: {
                        HStack {
                            Text("Copy")
                                .font(.sanka(15, weight: .medium))
                            Spacer()
                            Image(systemName: "doc.on.doc")
                                .font(.system(size: 15, weight: .medium))
                        }
                        .foregroundStyle(SankaColors.ink)
                        .padding(.horizontal, 16)
                        .frame(height: 42)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    if sel.mine {
                        Divider()
                        Button(role: .destructive) {
                            SankaHaptics.tap()
                            dismissOverlay()
                            deletingMessage = currentMessage
                        } label: {
                            HStack {
                                Text("Delete")
                                    .font(.sanka(15, weight: .medium))
                                Spacer()
                                Image(systemName: "trash")
                                    .font(.system(size: 15, weight: .medium))
                            }
                            .foregroundStyle(SankaColors.photoPinRed)
                            .padding(.horizontal, 16)
                            .frame(height: 42)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .frame(width: 196)
                .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                .shadow(color: .black.opacity(0.16), radius: 12, y: 4)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: frameAlignment)
            .transition(.scale(scale: 0.9, anchor: sel.mine ? .trailing : .leading).combined(with: .opacity))
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .zIndex(20)
    }

    @ViewBuilder
    private func rowView(_ row: ChatRowItem, thread: ChatThreadDto?, canSend: Bool) -> some View {
        switch row {
        case .day(let label, _):
            Text(label)
                .font(.sanka(11.5, weight: .medium))
                .foregroundStyle(SankaColors.muted)
                .padding(.horizontal, 10)
                .padding(.vertical, 3)
                .background(SankaColors.bgElevated, in: Capsule())
                .overlay(Capsule().stroke(SankaColors.borderSubtle, lineWidth: 1))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
        case .message(let msg, let mine, let clusterTop, let clusterBottom, let receipt):
            let senderAvatar = resolvedSenderAvatar(for: msg, thread: thread)
            MessageBubbleRow(
                message: msg,
                mine: mine,
                clusterTop: clusterTop,
                clusterBottom: clusterBottom,
                receipt: receipt,
                isGroup: thread?.isGroup == true,
                canSend: canSend,
                myId: myId,
                senderAvatarName: senderAvatar.name,
                senderAvatarColor: senderAvatar.colorHex,
                senderAvatarURL: senderAvatar.avatarURL,
                onReact: { emoji in
                    SankaHaptics.tap()
                    Task { await inbox.react(threadId, messageId: msg.id, emoji: emoji) }
                },
                onLongPress: {
                    presentOverlay(for: msg, mine: mine, clusterTop: clusterTop, clusterBottom: clusterBottom)
                }
            )
            .transition(.asymmetric(
                insertion: .scale(scale: 0.86, anchor: mine ? .bottomTrailing : .bottomLeading).combined(with: .opacity),
                removal: .opacity
            ))
        case .pending(let p, let clusterTop):
            PendingBubbleRow(
                pending: p,
                clusterTop: clusterTop,
                onRetry: { inbox.retry(threadId, clientId: p.clientId) },
                onDiscard: { inbox.discardPending(threadId, clientId: p.clientId) }
            )
            .transition(.scale(scale: 0.86, anchor: .bottomTrailing).combined(with: .opacity))
        case .typing:
            HStack(alignment: .bottom, spacing: chatAvatarSpacing) {
                if let thread {
                    if thread.isGroup {
                        Image(systemName: "person.3.fill")
                            .font(.system(size: chatAvatarSize * 0.45, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .frame(width: chatAvatarSize, height: chatAvatarSize)
                            .background(SankaColors.brandPrimary.opacity(0.14), in: Circle())
                    } else {
                        CompactChatAvatar(
                            displayName: thread.peer.nameOrUsername,
                            colorHex: thread.peer.avatarColor,
                            avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: thread.peer.avatarURL),
                            size: chatAvatarSize
                        )
                    }
                } else {
                    Color.clear.frame(width: chatAvatarSize, height: 1)
                }
                TypingDots(color: SankaColors.muted)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                    .background(bubbleShape(mine: false, top: true, bottom: true).fill(SankaColors.bgSurface))
                    .overlay(bubbleShape(mine: false, top: true, bottom: true).stroke(SankaColors.borderSubtle, lineWidth: 1))
                Spacer()
            }
            .padding(.top, 8)
            .transition(.opacity.combined(with: .scale(scale: 0.9, anchor: .bottomLeading)))
        }
    }

    // MARK: Composer

    @ViewBuilder
    private func optionsMenu(_ thread: ChatThreadDto?) -> some View {
        if let thread {
            Menu {
                Button {
                    Task { await inbox.setMuted(threadId, muted: !thread.muted) }
                } label: {
                    Label(thread.muted ? "Unmute chat" : "Mute chat", systemImage: thread.muted ? "bell" : "bell.slash")
                }
                Button(role: .destructive) {
                    removingThread = thread
                } label: {
                    Label(thread.isGroup ? "Clear history" : "Remove conversation", systemImage: "trash")
                }
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                    .frame(width: 34, height: 34)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("Chat options")
        }
    }

    private var composer: some View {
        let canSend = !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return HStack(alignment: .bottom, spacing: 8) {
            TextField("Message", text: $draft, axis: .vertical)
                .lineLimit(1...5)
                .font(.sanka(15.5))
                .focused($composerFocused)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 21, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 21, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                .onChange(of: draft) { _, value in
                    if value.count > 2000 { draft = String(value.prefix(2000)) }
                    inbox.setTyping(threadId, typing: !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            Button {
                SankaHaptics.tap()
                let text = draft
                draft = ""
                inbox.send(threadId, text: text)
            } label: {
                Image(systemName: "arrow.up")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(canSend ? .white : SankaColors.muted)
                    .frame(width: 40, height: 40)
                    .background(canSend ? SankaColors.brandPrimary : SankaColors.bgElevated, in: Circle())
                    .overlay(Circle().stroke(canSend ? .clear : SankaColors.borderSubtle, lineWidth: 1))
            }
            .disabled(!canSend)
            .scaleEffect(canSend ? 1 : 0.9)
            .animation(.spring(response: 0.28, dampingFraction: 0.7), value: canSend)
            .accessibilityLabel("Send")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(SankaColors.bgSurface)
        .overlay(alignment: .top) { Rectangle().fill(SankaColors.borderSubtle).frame(height: 1) }
    }
}

/// Pushed (iPhone) chats use the navigation bar and hide the tab bar; embedded (iPad) ones don't.
private struct ChatChrome<Title: View, Trailing: View>: ViewModifier {
    let embedded: Bool
    @ViewBuilder let title: () -> Title
    @ViewBuilder let trailing: () -> Trailing

    @ViewBuilder
    func body(content: Content) -> some View {
        if embedded {
            content
        } else {
            content
                .toolbar(.visible, for: .navigationBar)
                .toolbar(.hidden, for: .tabBar)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .principal) { title() }
                    ToolbarItem(placement: .topBarTrailing) { trailing() }
                }
        }
    }
}

private func bubbleShape(mine: Bool, top: Bool, bottom: Bool) -> UnevenRoundedRectangle {
    let big: CGFloat = 18
    let small: CGFloat = 5
    let sideTop = top ? big : small
    // The newest bubble of a cluster gets the tightest corner, like a speech-bubble tail.
    let sideBottom: CGFloat = bottom ? 4 : small
    if mine {
        return UnevenRoundedRectangle(topLeadingRadius: big, bottomLeadingRadius: big, bottomTrailingRadius: sideBottom, topTrailingRadius: sideTop, style: .continuous)
    }
    return UnevenRoundedRectangle(topLeadingRadius: sideTop, bottomLeadingRadius: sideBottom, bottomTrailingRadius: big, topTrailingRadius: big, style: .continuous)
}

/// Fixed-size circular avatar for chat rows (no extra pulse frame padding so consecutive bubbles align).
private struct CompactChatAvatar: View {
    let displayName: String
    let colorHex: String
    var avatarURL: URL? = nil
    var size: CGFloat = chatAvatarSize

    @State private var loadedImage: UIImage?

    private var initials: String {
        let parts = displayName.split(separator: " ").prefix(2)
        let res = parts.compactMap { $0.first.map { String($0).uppercased() } }.joined()
        return res.isEmpty ? "?" : res
    }

    var body: some View {
        let resolvedHex = colorHex.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "#448AFF" : colorHex
        Group {
            if let uiImage = loadedImage ?? AvatarImageCache.shared.cachedImage(for: avatarURL) {
                Image(uiImage: uiImage)
                    .resizable()
                    .scaledToFill()
            } else {
                ZStack {
                    Circle().fill(Color(hex: resolvedHex))
                    Text(initials)
                        .font(.system(size: size * 0.38, weight: .bold))
                        .foregroundStyle(.white)
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .overlay(Circle().stroke(SankaColors.borderSubtle, lineWidth: 0.75))
        .task(id: avatarURL?.absoluteString) {
            guard let avatarURL else {
                loadedImage = nil
                return
            }
            loadedImage = AvatarImageCache.shared.cachedImage(for: avatarURL)
            if loadedImage == nil {
                loadedImage = await AvatarImageCache.shared.loadImage(from: avatarURL)
            }
        }
    }
}

/// Positions a single horizontal reaction capsule on the bubble's outer bottom corner without clipping
/// or overflowing past the avatar slot / screen edge on very short messages.
private struct BubbleWithReactionLayout: Layout {
    let mine: Bool
    let overhangX: CGFloat = 6
    let overhangY: CGFloat = 12
    let bottomClearance: CGFloat = 14

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let bubble = subviews.first else { return .zero }
        let bubbleSize = bubble.sizeThatFits(proposal)
        guard subviews.count >= 2 else { return bubbleSize }
        let badgeSize = subviews[1].sizeThatFits(.unspecified)
        let maxWidth = proposal.width ?? .infinity
        let width = min(maxWidth, max(bubbleSize.width, badgeSize.width))
        return CGSize(width: width, height: bubbleSize.height + bottomClearance)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let bubble = subviews.first else { return }
        let bubbleSize = bubble.sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
        if mine {
            bubble.place(
                at: CGPoint(x: bounds.maxX, y: bounds.minY),
                anchor: .topTrailing,
                proposal: ProposedViewSize(width: bubbleSize.width, height: bubbleSize.height)
            )
        } else {
            bubble.place(
                at: CGPoint(x: bounds.minX, y: bounds.minY),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: bubbleSize.width, height: bubbleSize.height)
            )
        }
        guard subviews.count >= 2 else { return }
        let badge = subviews[1]
        let badgeIdeal = badge.sizeThatFits(.unspecified)
        let badgeWidth = min(badgeIdeal.width, bounds.width)
        let badgeY = bounds.minY + bubbleSize.height + overhangY
        let badgeX: CGFloat
        if mine {
            let idealX = bounds.maxX - bubbleSize.width - overhangX
            badgeX = min(bounds.maxX - badgeWidth, idealX)
        } else {
            let idealX = bounds.minX + bubbleSize.width + overhangX - badgeWidth
            badgeX = max(bounds.minX, idealX)
        }
        badge.place(
            at: CGPoint(x: badgeX, y: badgeY),
            anchor: .bottomLeading,
            proposal: ProposedViewSize(width: badgeWidth, height: badgeIdeal.height)
        )
    }
}

private struct MessageBubbleRow: View {
    let message: ChatMessageDto
    let mine: Bool
    let clusterTop: Bool
    let clusterBottom: Bool
    let receipt: String?
    let isGroup: Bool
    let canSend: Bool
    let myId: String?
    let senderAvatarName: String
    let senderAvatarColor: String
    let senderAvatarURL: URL?
    let onReact: (String) -> Void
    let onLongPress: () -> Void

    var body: some View {
        let shape = bubbleShape(mine: mine, top: clusterTop, bottom: clusterBottom)
        let chips = ChatLogic.reactionChips(message.reactions, myId: myId)
        VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
            if !mine && isGroup && clusterTop {
                Text(ChatLogic.senderLabel(message))
                    .font(.sanka(12, weight: .semibold))
                    .foregroundStyle(SankaColors.brandPrimary)
                    .lineLimit(1)
                    .padding(.leading, chatBubbleLeadingInset)
            }
            HStack(alignment: .bottom, spacing: chatAvatarSpacing) {
                if mine { Spacer(minLength: 48) }
                if !mine {
                    Group {
                        if clusterBottom {
                            CompactChatAvatar(
                                displayName: senderAvatarName,
                                colorHex: senderAvatarColor,
                                avatarURL: senderAvatarURL,
                                size: chatAvatarSize
                            )
                        } else {
                            Color.clear.frame(width: chatAvatarSize, height: 1)
                        }
                    }
                    .padding(.bottom, chips.isEmpty ? 0 : 14)
                }
                BubbleWithReactionLayout(mine: mine) {
                    Text(message.body)
                        .font(.sanka(15.5))
                        .foregroundStyle(mine ? .white : SankaColors.ink)
                        .padding(.horizontal, 13)
                        .padding(.vertical, 8)
                        .background(shape.fill(mine ? SankaColors.brandPrimary : SankaColors.bgSurface))
                        .overlay(shape.stroke(mine ? .clear : SankaColors.borderSubtle, lineWidth: 1))
                        .contentShape(shape)
                        .onTapGesture {}
                        .onLongPressGesture(minimumDuration: 0.32) {
                            onLongPress()
                        }
                        .accessibilityAction(named: "Message actions") {
                            onLongPress()
                        }
                    if !chips.isEmpty {
                        reactionBadge(chips)
                    }
                }
                if !mine { Spacer(minLength: 48) }
            }
            if clusterBottom {
                HStack(spacing: 3) {
                    Text(ChatLogic.clockTime(message.createdAt))
                    if let receipt {
                        Text("·")
                        Image(systemName: receipt == "Seen" ? "checkmark.circle.fill" : "checkmark")
                            .font(.system(size: 10, weight: .semibold))
                        Text(receipt)
                    }
                }
                .font(.sanka(11))
                .foregroundStyle(receipt == "Seen" ? SankaColors.brandPrimary : SankaColors.muted)
                .padding(.leading, mine ? 0 : chatBubbleLeadingInset)
                .padding(.trailing, mine ? 4 : 0)
                .animation(.easeInOut(duration: 0.25), value: receipt)
            }
        }
        .padding(.top, clusterTop ? 8 : 2)
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
    }

    private func reactionBadge(_ chips: [ChatLogic.ReactionChip]) -> some View {
        HStack(spacing: 4) {
            ForEach(chips) { chip in
                Button {
                    onReact(chip.emoji)
                } label: {
                    HStack(spacing: 2) {
                        Text(chip.emoji)
                            .font(.system(size: 13))
                        if chip.count > 1 {
                            Text("\(chip.count)")
                                .font(.sanka(11, weight: .semibold))
                                .foregroundStyle(chip.selected ? SankaColors.brandPrimary : SankaColors.muted)
                        }
                    }
                    .padding(.horizontal, chip.selected ? 5 : 2)
                    .padding(.vertical, 2)
                    .background(
                        chip.selected ? SankaColors.brandPrimary.opacity(0.16) : Color.clear,
                        in: Capsule()
                    )
                }
                .buttonStyle(.plain)
                .disabled(!canSend)
                .accessibilityLabel("\(chip.emoji), \(chip.count)")
                .accessibilityAddTraits(chip.selected ? .isSelected : [])
                .accessibilityHint(chip.selected ? "Remove your reaction" : "React with \(chip.emoji)")
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 3)
        .background(SankaColors.bgSurface, in: Capsule())
        .overlay(Capsule().stroke(SankaColors.bgCanvas, lineWidth: 1.5))
        .shadow(color: .black.opacity(0.14), radius: 4, y: 1.5)
    }
}

private struct PendingBubbleRow: View {
    let pending: PendingChatMessage
    let clusterTop: Bool
    let onRetry: () -> Void
    let onDiscard: () -> Void

    var body: some View {
        let shape = bubbleShape(mine: true, top: clusterTop, bottom: true)
        VStack(alignment: .trailing, spacing: 3) {
            HStack {
                Spacer(minLength: 48)
                Text(pending.body)
                    .font(.sanka(15.5))
                    .foregroundStyle(pending.failed ? SankaColors.ink : .white)
                    .padding(.horizontal, 13)
                    .padding(.vertical, 8)
                    .background(shape.fill(pending.failed ? SankaColors.photoPinRed.opacity(0.14) : SankaColors.brandPrimary.opacity(0.62)))
                    .overlay(shape.stroke(pending.failed ? SankaColors.photoPinRed.opacity(0.5) : .clear, lineWidth: 1))
                    .onTapGesture { if pending.failed { onRetry() } }
                    .contextMenu {
                        Button(action: onRetry) { Label("Retry", systemImage: "arrow.clockwise") }
                        Button(role: .destructive, action: onDiscard) { Label("Discard", systemImage: "xmark") }
                    }
            }
            HStack(spacing: 4) {
                Image(systemName: pending.failed ? "exclamationmark.circle.fill" : "clock")
                    .font(.system(size: 10, weight: .semibold))
                Text(pending.failed ? "Not sent · Tap to retry" : "Sending…")
            }
            .font(.sanka(11))
            .foregroundStyle(pending.failed ? SankaColors.photoPinRed : SankaColors.muted)
            .padding(.trailing, 4)
        }
        .padding(.top, clusterTop ? 8 : 2)
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
}

/// Three bouncing dots.
struct TypingDots: View {
    var color: Color
    var size: CGFloat = 7

    var body: some View {
        TimelineView(.animation) { context in
            let t = context.date.timeIntervalSinceReferenceDate
            HStack(spacing: size * 0.55) {
                ForEach(0..<3, id: \.self) { i in
                    let phase = (t * 1.1 - Double(i) * 0.16).truncatingRemainder(dividingBy: 1.0)
                    let lift = phase < 0.5 ? phase * 2 : (1 - phase) * 2
                    Circle()
                        .fill(color)
                        .frame(width: size, height: size)
                        .offset(y: -lift * size * 0.6)
                        .opacity(0.45 + 0.55 * lift)
                }
            }
        }
    }
}
