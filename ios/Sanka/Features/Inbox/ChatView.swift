import SwiftUI
import UIKit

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
                    messagesList(rows: rows, thread: thread, loadingOlder: conv.loadingOlder)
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
        .task(id: threadId) {
            await inbox.openConversation(threadId)
        }
        .onDisappear {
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

    private func messagesList(rows: [ChatRowItem], thread: ChatThreadDto?, loadingOlder: Bool) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    if loadingOlder {
                        ProgressView().padding(8)
                    }
                    ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                        rowView(row, thread: thread)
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

    @ViewBuilder
    private func rowView(_ row: ChatRowItem, thread: ChatThreadDto?) -> some View {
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
            MessageBubbleRow(
                message: msg,
                mine: mine,
                clusterTop: clusterTop,
                clusterBottom: clusterBottom,
                receipt: receipt,
                peer: thread?.peer,
                isGroup: thread?.isGroup == true,
                myId: myId,
                serverURL: vm.serverURL,
                onReact: { emoji in
                    SankaHaptics.tap()
                    Task { await inbox.react(threadId, messageId: msg.id, emoji: emoji) }
                },
                onDelete: { deletingMessage = msg }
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
            HStack(alignment: .bottom, spacing: 4) {
                if let thread {
                    ChatAvatar(thread: thread, serverURL: vm.serverURL, size: 24)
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

private struct MessageBubbleRow: View {
    let message: ChatMessageDto
    let mine: Bool
    let clusterTop: Bool
    let clusterBottom: Bool
    let receipt: String?
    let peer: ChatPeerDto?
    let isGroup: Bool
    let myId: String?
    let serverURL: String
    let onReact: (String) -> Void
    let onDelete: () -> Void

    var body: some View {
        let shape = bubbleShape(mine: mine, top: clusterTop, bottom: clusterBottom)
        let chips = ChatLogic.reactionChips(message.reactions, myId: myId)
        VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
            if !mine && isGroup && clusterTop {
                Text(ChatLogic.senderLabel(message))
                    .font(.sanka(12, weight: .semibold))
                    .foregroundStyle(SankaColors.brandPrimary)
                    .lineLimit(1)
                    .padding(.leading, 32)
            }
            HStack(alignment: .bottom, spacing: 4) {
                if mine { Spacer(minLength: 48) }
                if !mine {
                    if clusterBottom && isGroup {
                        MemberAvatarView(displayName: ChatLogic.senderLabel(message), colorHex: "#448AFF", size: 24)
                    } else if clusterBottom, let peer {
                        MemberAvatarView(
                            displayName: peer.nameOrUsername,
                            colorHex: peer.avatarColor,
                            avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: peer.avatarURL),
                            size: 24
                        )
                    } else {
                        Color.clear.frame(width: 24, height: 1)
                    }
                }
                Text(message.body)
                    .font(.sanka(15.5))
                    .foregroundStyle(mine ? .white : SankaColors.ink)
                    .padding(.horizontal, 13)
                    .padding(.vertical, 8)
                    .background(shape.fill(mine ? SankaColors.brandPrimary : SankaColors.bgSurface))
                    .overlay(shape.stroke(mine ? .clear : SankaColors.borderSubtle, lineWidth: 1))
                    .contentShape(.contextMenuPreview, shape)
                    .contextMenu {
                        Section("React") {
                            ForEach(ChatLogic.reactionChoices, id: \.self) { emoji in
                                let selected = chips.contains { $0.emoji == emoji && $0.selected }
                                Button(selected ? "Remove \(emoji)" : emoji) { onReact(emoji) }
                            }
                        }
                        Button {
                            UIPasteboard.general.string = message.body
                        } label: {
                            Label("Copy", systemImage: "doc.on.doc")
                        }
                        if mine {
                            Button(role: .destructive, action: onDelete) {
                                Label("Delete", systemImage: "trash")
                            }
                        }
                    }
                if !mine { Spacer(minLength: 48) }
            }
            if !chips.isEmpty {
                ViewThatFits(in: .horizontal) {
                    reactionRow(chips)
                    VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
                        reactionRow(Array(chips.prefix(3)))
                        reactionRow(Array(chips.dropFirst(3)))
                    }
                }
                .padding(.leading, mine ? 0 : 28)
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
                .padding(.leading, mine ? 0 : 36)
                .padding(.trailing, 4)
                .animation(.easeInOut(duration: 0.25), value: receipt)
            }
        }
        .padding(.top, clusterTop ? 8 : 2)
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
    }

    private func reactionRow(_ chips: [ChatLogic.ReactionChip]) -> some View {
        HStack(spacing: 4) {
            ForEach(chips) { chip in
                Button {
                    onReact(chip.emoji)
                } label: {
                    HStack(spacing: 4) {
                        Text(chip.emoji)
                        Text("\(chip.count)").font(.sanka(12, weight: .semibold))
                    }
                    .foregroundStyle(chip.selected ? SankaColors.brandPrimary : SankaColors.ink)
                    .padding(.horizontal, 8)
                    .frame(minHeight: 30)
                    .background(chip.selected ? SankaColors.brandPrimary.opacity(0.14) : SankaColors.bgSurface, in: Capsule())
                    .overlay(Capsule().stroke(chip.selected ? SankaColors.brandPrimary : SankaColors.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(chip.selected ? .isSelected : [])
                .accessibilityHint(chip.selected ? "Remove your reaction" : "React with \(chip.emoji)")
            }
        }
        .fixedSize()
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
