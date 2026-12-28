import SwiftUI
import UIKit

private let chatAvatarSize: CGFloat = 28
private let chatAvatarSpacing: CGFloat = 6
private let chatBubbleTailWidth: CGFloat = 7
private let chatBubbleLeadingInset: CGFloat = chatAvatarSize + chatAvatarSpacing + chatBubbleTailWidth

/// Speech-bubble shape matching Piks: smooth curved tail on the bottom-right (`isMine`)
/// or bottom-left (`!isMine`) when `hasTail` is true, and cleanly rounded body aligned
/// to the exact same body edges for non-tail clustered bubbles.
private struct ChatBubbleShape: Shape {
    let isMine: Bool
    let hasTail: Bool
    let clusterTop: Bool
    let cornerRadius: CGFloat = 16
    let tailWidth: CGFloat = chatBubbleTailWidth

    func path(in rect: CGRect) -> Path {
        let tw = tailWidth
        if !hasTail {
            let bodyRect = isMine
                ? CGRect(x: rect.minX, y: rect.minY, width: max(0, rect.width - tw), height: rect.height)
                : CGRect(x: rect.minX + tw, y: rect.minY, width: max(0, rect.width - tw), height: rect.height)
            let big = min(cornerRadius, bodyRect.height / 2, bodyRect.width / 2)
            let inner = min(6, big)
            let sideTop = clusterTop ? big : inner
            let radii = isMine
                ? RectangleCornerRadii(topLeading: big, bottomLeading: big, bottomTrailing: inner, topTrailing: sideTop)
                : RectangleCornerRadii(topLeading: sideTop, bottomLeading: inner, bottomTrailing: big, topTrailing: big)
            return UnevenRoundedRectangle(cornerRadii: radii, style: .continuous).path(in: bodyRect)
        }

        let r = min(cornerRadius, rect.height / 2, max(0, (rect.width - tw) / 2))
        var path = Path()

        if isMine {
            let right = rect.maxX - tw
            let bottom = rect.maxY
            path.move(to: CGPoint(x: rect.minX + r, y: rect.minY))
            path.addLine(to: CGPoint(x: right - r, y: rect.minY))
            path.addArc(
                center: CGPoint(x: right - r, y: rect.minY + r),
                radius: r,
                startAngle: .degrees(-90),
                endAngle: .degrees(0),
                clockwise: false
            )
            path.addLine(to: CGPoint(x: right, y: bottom - 12))
            path.addQuadCurve(
                to: CGPoint(x: rect.maxX, y: bottom - 1),
                control: CGPoint(x: right, y: bottom - 3)
            )
            path.addQuadCurve(
                to: CGPoint(x: right - 9, y: bottom),
                control: CGPoint(x: right - 2, y: bottom + 1)
            )
            path.addLine(to: CGPoint(x: rect.minX + r, y: bottom))
            path.addArc(
                center: CGPoint(x: rect.minX + r, y: bottom - r),
                radius: r,
                startAngle: .degrees(90),
                endAngle: .degrees(180),
                clockwise: false
            )
            path.addLine(to: CGPoint(x: rect.minX, y: rect.minY + r))
            path.addArc(
                center: CGPoint(x: rect.minX + r, y: rect.minY + r),
                radius: r,
                startAngle: .degrees(180),
                endAngle: .degrees(270),
                clockwise: false
            )
        } else {
            let left = rect.minX + tw
            let bottom = rect.maxY
            path.move(to: CGPoint(x: left + r, y: rect.minY))
            path.addLine(to: CGPoint(x: rect.maxX - r, y: rect.minY))
            path.addArc(
                center: CGPoint(x: rect.maxX - r, y: rect.minY + r),
                radius: r,
                startAngle: .degrees(-90),
                endAngle: .degrees(0),
                clockwise: false
            )
            path.addLine(to: CGPoint(x: rect.maxX, y: bottom - r))
            path.addArc(
                center: CGPoint(x: rect.maxX - r, y: bottom - r),
                radius: r,
                startAngle: .degrees(0),
                endAngle: .degrees(90),
                clockwise: false
            )
            path.addLine(to: CGPoint(x: left + 9, y: bottom))
            path.addQuadCurve(
                to: CGPoint(x: rect.minX, y: bottom - 1),
                control: CGPoint(x: left + 2, y: bottom + 1)
            )
            path.addQuadCurve(
                to: CGPoint(x: left, y: bottom - 12),
                control: CGPoint(x: left, y: bottom - 3)
            )
            path.addLine(to: CGPoint(x: left, y: rect.minY + r))
            path.addArc(
                center: CGPoint(x: left + r, y: rect.minY + r),
                radius: r,
                startAngle: .degrees(180),
                endAngle: .degrees(270),
                clockwise: false
            )
        }

        path.closeSubpath()
        return path
    }
}

/// Bounds of the pressed chat bubble, keyed by message id, for positioning the actions overlay.
private struct ChatBubbleBoundsKey: PreferenceKey {
    static let defaultValue: [String: Anchor<CGRect>] = [:]
    static func reduce(value: inout [String: Anchor<CGRect>], nextValue: () -> [String: Anchor<CGRect>]) {
        value.merge(nextValue(), uniquingKeysWith: { _, latest in latest })
    }
}

/// Places the actions panel below the pressed bubble (or above it when there is no room),
/// aligned to the bubble's side and kept inside the screen.
struct ChatActionPanelLayout: Layout {
    let anchor: CGRect
    let alignTrailing: Bool

    static func origin(
        anchor: CGRect,
        panelSize: CGSize,
        in bounds: CGRect,
        alignTrailing: Bool,
        margin: CGFloat = 12,
        gap: CGFloat = 12
    ) -> CGPoint {
        let below = anchor.maxY + gap
        let above = anchor.minY - gap - panelSize.height
        let y: CGFloat
        if below + panelSize.height <= bounds.height - margin {
            y = below
        } else if above >= margin {
            y = above
        } else {
            y = max(margin, bounds.height - margin - panelSize.height)
        }
        let rawX = alignTrailing ? anchor.maxX - panelSize.width : anchor.minX
        let x = min(max(margin, rawX), max(margin, bounds.width - margin - panelSize.width))
        return CGPoint(x: bounds.minX + x, y: bounds.minY + y)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        proposal.replacingUnspecifiedDimensions()
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let panel = subviews.first else { return }
        let size = panel.sizeThatFits(.unspecified)
        let pt = Self.origin(anchor: anchor, panelSize: size, in: bounds, alignTrailing: alignTrailing)
        panel.place(at: pt, anchor: .topLeading, proposal: .unspecified)
    }
}

/// Caps the width offered to a chat bubble column without making it greedy, so short
/// messages still hug their text while long ones wrap cleanly on iPad.
private struct ChatBubbleWidthCap: Layout {
    let maxWidth: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let child = subviews.first else { return .zero }
        let width = proposal.width.map { min($0, maxWidth) } ?? maxWidth
        return child.sizeThatFits(ProposedViewSize(width: width, height: proposal.height))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(
            at: bounds.origin,
            anchor: .topLeading,
            proposal: ProposedViewSize(width: bounds.width, height: bounds.height)
        )
    }
}

/// Emoji that springs in shortly after the reaction bar appears (staggered by position).
private struct ReactionPopButton: View {
    let emoji: String
    let index: Int
    let selected: Bool
    let action: () -> Void
    @State private var shown = false

    var body: some View {
        Button(action: action) {
            Text(emoji)
                .font(.title2)
                .frame(width: 42, height: 42)
                .background(
                    Circle().fill(selected ? SankaColors.brandPrimary.opacity(0.18) : Color.clear)
                )
        }
        .buttonStyle(.plain)
        .scaleEffect(shown ? 1 : 0.2)
        .opacity(shown ? 1 : 0)
        .accessibilityLabel(selected ? "Remove \(emoji) reaction" : "React with \(emoji)")
        .onAppear {
            withAnimation(.spring(response: 0.32, dampingFraction: 0.55).delay(0.04 + Double(index) * 0.035)) {
                shown = true
            }
        }
    }
}

/// Reaction bar + action menu anchored to the pressed bubble (chat dims everything else).
private struct ChatActionsOverlay: View {
    let rect: CGRect
    let container: CGSize
    let isMine: Bool
    let canSend: Bool
    let emojis: [String]
    let myReactions: Set<String>
    let onReact: (String) -> Void
    let onReply: (() -> Void)?
    let onCopy: (() -> Void)?
    let onDelete: (() -> Void)?
    let onDismiss: () -> Void
    @State private var shown = false

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture(perform: onDismiss)

            ChatActionPanelLayout(anchor: rect, alignTrailing: isMine) {
                panel
                    .scaleEffect(shown ? 1 : 0.7, anchor: isMine ? .topTrailing : .topLeading)
                    .opacity(shown ? 1 : 0)
            }
            .frame(width: container.width, height: container.height)
        }
        .frame(width: container.width, height: container.height)
        .onAppear {
            withAnimation(.spring(response: 0.32, dampingFraction: 0.72)) { shown = true }
        }
    }

    private var hasMenuRows: Bool {
        onReply != nil || onCopy != nil || onDelete != nil
    }

    private var panel: some View {
        VStack(alignment: isMine ? .trailing : .leading, spacing: 8) {
            if canSend {
                HStack(spacing: 2) {
                    ForEach(Array(emojis.enumerated()), id: \.offset) { index, emoji in
                        ReactionPopButton(
                            emoji: emoji,
                            index: index,
                            selected: myReactions.contains(emoji),
                            action: { onReact(emoji) }
                        )
                    }
                }
                .padding(.horizontal, 6)
                .padding(.vertical, 5)
                .background(Capsule().fill(SankaColors.bgSurface))
                .overlay(Capsule().stroke(SankaColors.borderSubtle, lineWidth: 1))
                .shadow(color: Color.black.opacity(0.18), radius: 10, y: 4)
            }

            if hasMenuRows {
                VStack(spacing: 0) {
                    if let onReply {
                        menuRow("Reply", systemImage: "arrowshape.turn.up.left", tint: SankaColors.ink, action: onReply)
                    }
                    if let onCopy {
                        if onReply != nil { Divider() }
                        menuRow("Copy", systemImage: "doc.on.doc", tint: SankaColors.ink, action: onCopy)
                    }
                    if let onDelete {
                        if onReply != nil || onCopy != nil { Divider() }
                        menuRow("Delete", systemImage: "trash", tint: SankaColors.photoPinRed, action: onDelete)
                    }
                }
                .frame(width: 230)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(SankaColors.bgSurface))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .shadow(color: Color.black.opacity(0.2), radius: 14, y: 6)
            }
        }
    }

    private func menuRow(_ title: String, systemImage: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                Text(title)
                    .font(.sanka(16, weight: .medium))
                Spacer()
                Image(systemName: systemImage)
                    .font(.body)
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private enum ChatEntrancePhase: Equatable {
    case waiting
    case revealing
    case settled
}

/// Wave bubble-grow entrance (0.62 -> 1 spring, 30ms stagger newest-first up to 14 rows).
private struct ChatEntranceModifier: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let phase: ChatEntrancePhase
    let order: Int
    let anchor: UnitPoint
    @State private var shown: Bool

    init(phase: ChatEntrancePhase, order: Int, anchor: UnitPoint) {
        self.phase = phase
        self.order = order
        self.anchor = anchor
        self._shown = State(initialValue: phase == .settled)
    }

    func body(content: Content) -> some View {
        content
            .scaleEffect(shown ? 1 : 0.62, anchor: anchor)
            .opacity(shown ? 1 : 0)
            .task(id: phase) {
                guard phase != .waiting, !shown else { return }
                if reduceMotion || phase == .settled || order >= 14 {
                    shown = true
                    return
                }
                if order > 0 {
                    try? await Task.sleep(nanoseconds: UInt64(order) * 30_000_000)
                }
                guard !Task.isCancelled else { return }
                withAnimation(.spring(response: 0.38, dampingFraction: 0.64)) {
                    shown = true
                }
            }
    }
}

/// Directional spring pop for newly arriving or sent messages.
private struct ChatBubblePopModifier: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let isMine: Bool
    let animate: Bool
    @State private var shown: Bool

    init(isMine: Bool, animate: Bool) {
        self.isMine = isMine
        self.animate = animate
        self._shown = State(initialValue: !animate)
    }

    func body(content: Content) -> some View {
        content
            .opacity(shown ? 1 : 0)
            .scaleEffect(shown ? 1 : 0.84, anchor: isMine ? .bottomTrailing : .bottomLeading)
            .offset(x: shown ? 0 : (isMine ? 28 : -28), y: shown ? 0 : 12)
            .onAppear {
                guard animate && !shown else { return }
                if reduceMotion {
                    shown = true
                    return
                }
                withAnimation(.spring(response: 0.36, dampingFraction: 0.72)) {
                    shown = true
                }
            }
    }
}

private struct ResolvedReplyQuote: Equatable {
    let targetId: String
    let author: String
    let snippet: String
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
    @ObservedObject private var placeCache = PlaceNameCache.shared
    @Environment(\.openURL) private var openURL
    let threadId: String
    let embedded: Bool

    @State private var draft = ""
    @FocusState private var composerFocused: Bool
    @State private var removingThread: ChatThreadDto?
    @State private var deletingMessage: ChatMessageDto?
    @State private var actionTarget: ChatMessageDto?
    @State private var replyingTo: ChatMessageDto?
    @State private var attachedLocation: ChatLocationDto?
    @State private var attachedLocationFallbackLabel: String?
    @State private var selectedLocation: ChatLocationDto?
    @State private var scrollToMessageId: String?
    @State private var highlightedMessageId: String?
    @State private var sendPulse = false
    @State private var entrancePhase: ChatEntrancePhase = .waiting
    @State private var knownMessageIds: Set<String> = []
    @State private var animatedMessageIds: Set<String> = []
    @State private var seededKnownIds = false

    private static let dimAlpha: Double = 0.6
    private static let dimmedRowOpacity: Double = 0.22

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
        let dimmed = actionTarget != nil
        let messagesById = Dictionary(conv.messages.map { ($0.id, $0) }, uniquingKeysWith: { _, latest in latest })

        VStack(spacing: 0) {
            if embedded {
                HStack(spacing: 10) {
                    headerTitle(thread: thread, typing: typing)
                    Spacer()
                    Image(systemName: "lock.fill").font(.footnote).foregroundStyle(SankaColors.muted)
                    optionsMenu(thread)
                }
                .padding(.horizontal, 14)
                .frame(height: 58)
                .background(SankaColors.bgSurface)
                .overlay(alignment: .bottom) { Rectangle().fill(SankaColors.borderSubtle).frame(height: 1) }
                .overlay { Color.black.opacity(dimmed ? Self.dimAlpha : 0).allowsHitTesting(false) }
            }

            if let err = conv.error {
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.circle.fill").foregroundStyle(SankaColors.photoPinRed)
                    Text(err).font(.sanka(13)).foregroundStyle(SankaColors.photoPinRed)
                    Spacer()
                    Button {
                        inbox.clearConversationError(threadId)
                    } label: {
                        Image(systemName: "xmark").font(.caption.weight(.bold)).foregroundStyle(SankaColors.muted)
                    }
                    .accessibilityLabel("Dismiss error")
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(SankaColors.photoPinRed.opacity(0.10))
                .transition(.move(edge: .top).combined(with: .opacity))
            }

            Group {
                if conv.messages.isEmpty && conv.pending.isEmpty {
                    Group {
                        if thread == nil || (conv.loading && !conv.loadedOnce) {
                            SankaStagedLoader(
                                label: "Loading messages…",
                                stillTryingLabel: "Still trying…",
                                timeoutReason: "Couldn't load messages. Check your connection and try again.",
                                explicitError: conv.error,
                                style: .centered,
                                retryKey: threadId,
                                onRetry: {
                                    vm.resumeRealtime()
                                    Task { await inbox.openConversation(threadId) }
                                }
                            )
                        } else {
                            InboxEmptyState(
                                symbol: "hand.wave",
                                title: "Say hi to \(peer?.nameOrUsername ?? "your group mate")",
                                message: isGroup ? "Everyone in this group can read messages here." : "Messages are private between the two of you."
                            )
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
                    .onTapGesture { composerFocused = false }
                } else {
                    messagesList(
                        rows: rows,
                        messagesById: messagesById,
                        thread: thread,
                        canSend: canSend,
                        loadingOlder: conv.loadingOlder,
                        dimmed: dimmed
                    )
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            if canSend {
                composer(thread: thread)
                    .overlay { Color.black.opacity(dimmed ? Self.dimAlpha : 0).allowsHitTesting(false) }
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
                .overlay { Color.black.opacity(dimmed ? Self.dimAlpha : 0).allowsHitTesting(false) }
            }
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .overlayPreferenceValue(ChatBubbleBoundsKey.self) { anchors in
            GeometryReader { proxy in
                if let target = actionTarget, let anchor = anchors[target.id] {
                    let current = conv.messages.first(where: { $0.id == target.id }) ?? target
                    actionsOverlay(for: current, rect: proxy[anchor], container: proxy.size, canSend: canSend)
                        .transition(.opacity)
                }
            }
        }
        .animation(.easeOut(duration: 0.18), value: dimmed)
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
        .confirmationDialog(
            locationDialogTitle(selectedLocation),
            isPresented: Binding(get: { selectedLocation != nil }, set: { if !$0 { selectedLocation = nil } }),
            titleVisibility: .visible,
            presenting: selectedLocation
        ) { loc in
            Button("Show on Sanka Map") {
                SankaHaptics.tap()
                composerFocused = false
                vm.focusOnCoordinate(latitude: loc.latitude, longitude: loc.longitude, zoom: 16.0)
            }
            Button("Apple Maps") {
                SankaHaptics.tap()
                openInAppleMaps(loc)
            }
            Button("Google Maps") {
                SankaHaptics.tap()
                openURL(TravelTime.googleMapsURL(lat: loc.latitude, lng: loc.longitude, walking: false))
            }
            Button("Waze") {
                SankaHaptics.tap()
                openURL(TravelTime.wazeURL(lat: loc.latitude, lng: loc.longitude))
            }
            Button("Cancel", role: .cancel) {}
        } message: { loc in
            Text(ChatLogic.coordinateLabel(latitude: loc.latitude, longitude: loc.longitude))
        }
        .onChange(of: threadId) { _, _ in
            actionTarget = nil
            replyingTo = nil
            attachedLocation = nil
            attachedLocationFallbackLabel = nil
            selectedLocation = nil
            entrancePhase = .waiting
            knownMessageIds = []
            animatedMessageIds = []
            seededKnownIds = false
        }
        .onChange(of: conv.messages.map(\.id)) { _, ids in
            if let target = actionTarget, !ids.contains(target.id) {
                actionTarget = nil
            }
            if seededKnownIds {
                let fresh = ids.filter { !knownMessageIds.contains($0) }
                if !fresh.isEmpty {
                    animatedMessageIds.formUnion(fresh)
                }
                knownMessageIds.formUnion(ids)
            } else if !ids.isEmpty || conv.loadedOnce {
                knownMessageIds = Set(ids)
                seededKnownIds = true
            }
            startEntranceIfReady(conv: conv)
        }
        .onChange(of: conv.loadedOnce) { _, loaded in
            if loaded && !seededKnownIds {
                knownMessageIds = Set(conv.messages.map(\.id))
                seededKnownIds = true
            }
            startEntranceIfReady(conv: conv)
        }
        .onChange(of: placeCache.names) { _, _ in
            refreshAttachedLocationLabelIfNeeded()
        }
        .task(id: threadId) {
            let initial = inbox.conversation(threadId)
            if !initial.messages.isEmpty {
                knownMessageIds = Set(initial.messages.map(\.id))
                seededKnownIds = true
                startEntranceIfReady(conv: initial)
            }
            await inbox.openConversation(threadId)
            let after = inbox.conversation(threadId)
            if !seededKnownIds {
                knownMessageIds = Set(after.messages.map(\.id))
                seededKnownIds = true
            }
            startEntranceIfReady(conv: after)
        }
        .onDisappear {
            actionTarget = nil
            inbox.closeConversation(threadId)
        }
    }

    private func startEntranceIfReady(conv: ChatConversation) {
        guard entrancePhase == .waiting, conv.loadedOnce || !conv.messages.isEmpty else { return }
        entrancePhase = .revealing
        Task {
            try? await Task.sleep(nanoseconds: 900_000_000)
            entrancePhase = .settled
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
                            .font(.caption2)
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
                        StagedConnectionSubtitle {
                            vm.resumeRealtime()
                            Task { await inbox.openConversation(threadId) }
                        }
                    } else if let thread {
                        Text(thread.isGroup ? "Group chat" : "@\(thread.peer.username)").foregroundStyle(SankaColors.muted)
                    }
                }
                .font(.sanka(.caption))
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

    private func messagesList(
        rows: [ChatRowItem],
        messagesById: [String: ChatMessageDto],
        thread: ChatThreadDto?,
        canSend: Bool,
        loadingOlder: Bool,
        dimmed: Bool
    ) -> some View {
        let total = rows.count
        return ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    if loadingOlder {
                        SankaStagedLoader(
                            label: "Loading older messages…",
                            stillTryingLabel: "Still trying…",
                            timeoutReason: "Couldn't load earlier messages.",
                            style: .inline,
                            retryKey: "\(threadId)-\(rows.count)",
                            onRetry: {
                                if let firstId = rows.first?.id {
                                    loadOlder(anchor: firstId, proxy: proxy)
                                }
                            }
                        )
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                    }
                    ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                        let order = max(0, total - 1 - index)
                        rowView(
                            row,
                            order: order,
                            messagesById: messagesById,
                            thread: thread,
                            canSend: canSend,
                            dimmed: dimmed
                        )
                        .id(row.id)
                        .onAppear {
                            if index == 0, rows.count > 12 { loadOlder(anchor: row.id, proxy: proxy) }
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 12)
            }
            .background(Color.black.opacity(dimmed ? Self.dimAlpha : 0))
            .defaultScrollAnchor(.bottom)
            .scrollDismissesKeyboard(.interactively)
            .scrollDisabled(dimmed)
            .simultaneousGesture(
                DragGesture(minimumDistance: 6).onChanged { _ in
                    if actionTarget != nil { dismissActions() }
                }
            )
            .onChange(of: rows.last?.id) { _, newLast in
                guard let newLast else { return }
                withAnimation(.spring(response: 0.34, dampingFraction: 0.8)) {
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
            .onChange(of: scrollToMessageId) { _, targetId in
                guard let targetId else { return }
                scrollToMessageId = nil
                guard messagesById[targetId] != nil else { return }
                withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                    proxy.scrollTo(targetId, anchor: .center)
                }
                highlightedMessageId = targetId
                Task {
                    try? await Task.sleep(nanoseconds: 900_000_000)
                    if highlightedMessageId == targetId {
                        withAnimation(.easeOut(duration: 0.25)) {
                            highlightedMessageId = nil
                        }
                    }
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

    private func displayNameForSender(userId: String, senderName: String?, thread: ChatThreadDto?) -> String {
        if userId == myId { return "You" }
        if let name = nonEmpty(senderName) { return name }
        if thread?.isGroup != true, let peer = thread?.peer, peer.userId == userId {
            return peer.nameOrUsername
        }
        if let member = vm.displayMembers.first(where: { $0.userId == userId }) {
            return member.displayName
        }
        if let contact = inbox.contacts.first(where: { $0.userId == userId }) {
            return contact.nameOrUsername
        }
        return "Member"
    }

    private func resolveReplyQuote(
        replyTo: ChatReplyPreviewDto?,
        replyToId: String?,
        messagesById: [String: ChatMessageDto],
        thread: ChatThreadDto?
    ) -> ResolvedReplyQuote? {
        if let preview = replyTo {
            let fallbackMsg = messagesById[preview.id]
            let author = displayNameForSender(
                userId: preview.senderId,
                senderName: nonEmpty(preview.senderName) ?? fallbackMsg?.senderName,
                thread: thread
            )
            let summary = ChatLogic.replyPreviewSummary(preview)
            let fallbackSummary = fallbackMsg.map { ChatLogic.messageSummary($0) } ?? ""
            let snippet = !summary.isEmpty ? summary : (!fallbackSummary.isEmpty ? fallbackSummary : "Original message")
            return ResolvedReplyQuote(targetId: preview.id, author: author, snippet: snippet)
        }
        if let targetId = replyToId, let orig = messagesById[targetId] {
            let author = displayNameForSender(userId: orig.senderId, senderName: orig.senderName, thread: thread)
            let summary = ChatLogic.messageSummary(orig)
            return ResolvedReplyQuote(targetId: orig.id, author: author, snippet: summary.isEmpty ? "Original message" : summary)
        }
        return nil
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

    private func presentActions(for message: ChatMessageDto, canSend: Bool) {
        let isMine = message.senderId == myId
        let hasText = !message.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        guard canSend || hasText || isMine else { return }
        SankaHaptics.tap()
        withAnimation(.spring(response: 0.32, dampingFraction: 0.82)) {
            actionTarget = message
        }
    }

    private func dismissActions() {
        withAnimation(.easeOut(duration: 0.16)) {
            actionTarget = nil
        }
    }

    private func actionsOverlay(
        for message: ChatMessageDto,
        rect: CGRect,
        container: CGSize,
        canSend: Bool
    ) -> some View {
        let isMine = message.senderId == myId
        let trimmedText = message.body.trimmingCharacters(in: .whitespacesAndNewlines)
        let replyAction: (() -> Void)? = canSend ? {
            SankaHaptics.tap()
            dismissActions()
            withAnimation(.easeOut(duration: 0.16)) { replyingTo = message }
            composerFocused = true
        } : nil
        let copyAction: (() -> Void)? = !trimmedText.isEmpty ? {
            SankaHaptics.tap()
            UIPasteboard.general.string = message.body
            dismissActions()
            vm.bannerMessage = "Message copied"
        } : nil
        let deleteAction: (() -> Void)? = isMine ? {
            SankaHaptics.tap()
            dismissActions()
            deletingMessage = message
        } : nil
        let myReactions = Set(
            (message.reactions ?? [])
                .filter { $0.userId == myId }
                .map(\.emoji)
        )

        return ChatActionsOverlay(
            rect: rect,
            container: container,
            isMine: isMine,
            canSend: canSend,
            emojis: ChatLogic.reactionChoices,
            myReactions: myReactions,
            onReact: { emoji in
                SankaHaptics.tick()
                dismissActions()
                Task { await inbox.react(threadId, messageId: message.id, emoji: emoji) }
            },
            onReply: replyAction,
            onCopy: copyAction,
            onDelete: deleteAction,
            onDismiss: { dismissActions() }
        )
    }

    @ViewBuilder
    private func rowView(
        _ row: ChatRowItem,
        order: Int,
        messagesById: [String: ChatMessageDto],
        thread: ChatThreadDto?,
        canSend: Bool,
        dimmed: Bool
    ) -> some View {
        switch row {
        case .day(let label, _):
            Text(label)
                .font(.sanka(.caption, weight: .medium))
                .foregroundStyle(SankaColors.muted)
                .padding(.horizontal, 10)
                .padding(.vertical, 3)
                .background(SankaColors.bgElevated, in: Capsule())
                .overlay(Capsule().stroke(SankaColors.borderSubtle, lineWidth: 1))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .modifier(ChatEntranceModifier(phase: entrancePhase, order: order, anchor: .center))
                .opacity(dimmed ? Self.dimmedRowOpacity : 1)
        case .message(let msg, let mine, let clusterTop, let clusterBottom, let receipt):
            let senderAvatar = resolvedSenderAvatar(for: msg, thread: thread)
            let replyQuote = resolveReplyQuote(
                replyTo: msg.replyTo,
                replyToId: msg.replyToId,
                messagesById: messagesById,
                thread: thread
            )
            let isPressed = actionTarget?.id == msg.id
            MessageBubbleRow(
                message: msg,
                mine: mine,
                clusterTop: clusterTop,
                clusterBottom: clusterBottom,
                receipt: receipt,
                isGroup: thread?.isGroup == true,
                canSend: canSend,
                myId: myId,
                isPressed: isPressed,
                isHighlighted: highlightedMessageId == msg.id,
                replyQuote: replyQuote,
                senderAvatarName: senderAvatar.name,
                senderAvatarColor: senderAvatar.colorHex,
                senderAvatarURL: senderAvatar.avatarURL,
                onReact: { emoji in
                    SankaHaptics.tap()
                    Task { await inbox.react(threadId, messageId: msg.id, emoji: emoji) }
                },
                onLongPress: {
                    presentActions(for: msg, canSend: canSend)
                },
                onTapReply: { targetId in
                    guard messagesById[targetId] != nil else { return }
                    SankaHaptics.tick()
                    scrollToMessageId = targetId
                },
                onTapLocation: { loc in
                    SankaHaptics.tap()
                    selectedLocation = loc
                }
            )
            .modifier(
                ChatEntranceModifier(
                    phase: entrancePhase,
                    order: order,
                    anchor: mine ? .bottomTrailing : .bottomLeading
                )
            )
            .modifier(
                ChatBubblePopModifier(
                    isMine: mine,
                    animate: animatedMessageIds.contains(msg.id)
                )
            )
            .opacity(dimmed && !isPressed ? Self.dimmedRowOpacity : 1)
            .transition(
                .asymmetric(
                    insertion: .identity,
                    removal: .scale(scale: 0.6, anchor: mine ? .trailing : .leading)
                        .combined(with: .opacity)
                )
            )
        case .pending(let p, let clusterTop):
            let replyQuote = resolveReplyQuote(
                replyTo: p.replyTo,
                replyToId: p.replyTo?.id,
                messagesById: messagesById,
                thread: thread
            )
            PendingBubbleRow(
                pending: p,
                clusterTop: clusterTop,
                replyQuote: replyQuote,
                onRetry: { inbox.retry(threadId, clientId: p.clientId) },
                onDiscard: { inbox.discardPending(threadId, clientId: p.clientId) }
            )
            .modifier(ChatBubblePopModifier(isMine: true, animate: true))
            .opacity(dimmed ? Self.dimmedRowOpacity : 1)
        case .typing:
            let shape = ChatBubbleShape(isMine: false, hasTail: true, clusterTop: true)
            HStack(alignment: .bottom, spacing: chatAvatarSpacing) {
                if let thread {
                    if thread.isGroup {
                        Image(systemName: "person.3.fill")
                            .font(.sanka(chatAvatarSize * 0.45, weight: .semibold))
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
                    .padding(.leading, 19)
                    .padding(.trailing, 14)
                    .padding(.vertical, 12)
                    .background(shape.fill(SankaColors.bgSurface))
                    .overlay(shape.stroke(SankaColors.borderSubtle, lineWidth: 1))
                Spacer()
            }
            .padding(.top, 8)
            .modifier(ChatEntranceModifier(phase: entrancePhase, order: 0, anchor: .bottomLeading))
            .opacity(dimmed ? Self.dimmedRowOpacity : 1)
            .transition(.opacity.combined(with: .scale(scale: 0.85, anchor: .bottomLeading)))
        }
    }

    // MARK: Location Attachment & Map Links

    private func attachCurrentLocation() {
        SankaHaptics.tap()
        let current = vm.effectiveOwnLocation ?? vm.displayMembers.first(where: { $0.userId == vm.currentUser?.id })?.location
        guard let loc = current else {
            vm.locationTracker.requestOneShotFix()
            vm.bannerMessage = "Getting your current location… tap again in a moment."
            return
        }
        let bubbleName = MemberPresence.bubbleContaining(latitude: loc.latitude, longitude: loc.longitude, bubbles: vm.bubbles)?.name
        let serverPlace = nonEmpty(loc.place?.name) ?? nonEmpty(loc.place?.area) ?? nonEmpty(loc.place?.city)
        let cachedPlace = placeCache.name(latitude: loc.latitude, longitude: loc.longitude)
        let coords = ChatLogic.coordinateLabel(latitude: loc.latitude, longitude: loc.longitude)
        let friendly = bubbleName ?? serverPlace ?? cachedPlace
        attachedLocationFallbackLabel = friendly == nil ? coords : nil
        withAnimation(.easeOut(duration: 0.16)) {
            attachedLocation = ChatLocationDto(
                latitude: loc.latitude,
                longitude: loc.longitude,
                label: friendly ?? coords
            )
        }
    }

    private func refreshAttachedLocationLabelIfNeeded() {
        guard let current = attachedLocation,
              let fallback = attachedLocationFallbackLabel,
              current.label == fallback,
              let resolved = placeCache.name(latitude: current.latitude, longitude: current.longitude),
              !resolved.isEmpty else { return }
        attachedLocationFallbackLabel = nil
        attachedLocation = ChatLocationDto(
            latitude: current.latitude,
            longitude: current.longitude,
            label: resolved
        )
    }

    private func locationDialogTitle(_ loc: ChatLocationDto?) -> String {
        guard let loc else { return "Shared location" }
        return nonEmpty(loc.label) ?? "Shared location"
    }

    private func openInAppleMaps(_ loc: ChatLocationDto) {
        let coords = TravelTime.coords(loc.latitude, loc.longitude)
        let title = nonEmpty(loc.label) ?? "Shared location"
        let encoded = title.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "Shared%20location"
        if let url = URL(string: "maps://?ll=\(coords)&q=\(encoded)") {
            openURL(url)
        } else if let web = URL(string: "https://maps.apple.com/?ll=\(coords)&q=\(encoded)") {
            openURL(web)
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
                    .font(.headline)
                    .foregroundStyle(SankaColors.ink)
                    .frame(width: 34, height: 34)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("Chat options")
        }
    }

    private func composer(thread: ChatThreadDto?) -> some View {
        let canSendNow = !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || attachedLocation != nil
        let placeholder: String
        if replyingTo != nil {
            placeholder = "Write a reply…"
        } else if attachedLocation != nil {
            placeholder = "Add a note (optional)…"
        } else {
            placeholder = "Message"
        }

        return VStack(spacing: 8) {
            Rectangle().fill(SankaColors.borderSubtle).frame(height: 1)

            if let target = replyingTo {
                let author = displayNameForSender(userId: target.senderId, senderName: target.senderName, thread: thread)
                let snippet = ChatLogic.messageSummary(target)
                HStack(spacing: 8) {
                    Image(systemName: "arrowshape.turn.up.left.fill")
                        .font(.caption2)
                        .foregroundStyle(SankaColors.brandPrimary)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Replying to \(author)")
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                        if !snippet.isEmpty {
                            Text(snippet)
                                .font(.sanka(.caption))
                                .foregroundStyle(SankaColors.muted)
                                .lineLimit(1)
                        }
                    }
                    Spacer()
                    Button {
                        withAnimation(.easeOut(duration: 0.15)) { replyingTo = nil }
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(SankaColors.muted)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Cancel reply")
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(SankaColors.brandPrimary.opacity(0.10))
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                .padding(.horizontal, 12)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            if let loc = attachedLocation {
                let label = nonEmpty(loc.label) ?? "Current location"
                let coords = ChatLogic.coordinateLabel(latitude: loc.latitude, longitude: loc.longitude)
                HStack(spacing: 10) {
                    LocationMapPreview(latitude: loc.latitude, longitude: loc.longitude)
                        .frame(width: 68, height: 68)
                        .background(SankaColors.brandPrimary.opacity(0.10), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(label)
                            .font(.sanka(.subheadline, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                            .lineLimit(1)
                        Text(label == coords ? "Ready to share" : coords)
                            .font(.sanka(.caption))
                            .foregroundStyle(SankaColors.muted)
                            .lineLimit(1)
                    }
                    Spacer()
                    Button {
                        withAnimation(.easeOut(duration: 0.15)) {
                            attachedLocation = nil
                            attachedLocationFallbackLabel = nil
                        }
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.title3)
                            .foregroundStyle(SankaColors.muted)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Remove location")
                }
                .padding(8)
                .background(SankaColors.bgElevated)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                .padding(.horizontal, 12)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            HStack(alignment: .bottom, spacing: 8) {
                Button(action: attachCurrentLocation) {
                    Image(systemName: "mappin.and.ellipse")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(attachedLocation != nil ? .white : SankaColors.brandPrimary)
                        .frame(width: 38, height: 38)
                        .background(
                            attachedLocation != nil ? SankaColors.brandPrimary : SankaColors.bgElevated,
                            in: Circle()
                        )
                        .overlay(
                            Circle().stroke(
                                attachedLocation != nil ? Color.clear : SankaColors.borderSubtle,
                                lineWidth: 1
                            )
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Share current location")

                TextField(placeholder, text: $draft, axis: .vertical)
                    .lineLimit(1...5)
                    .font(.sanka(15.5))
                    .focused($composerFocused)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                    .onChange(of: draft) { _, value in
                        if value.count > 2000 { draft = String(value.prefix(2000)) }
                        inbox.setTyping(threadId, typing: !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }

                Button {
                    SankaHaptics.tap()
                    withAnimation(.spring(response: 0.22, dampingFraction: 0.5)) {
                        sendPulse = true
                    }
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
                        withAnimation(.spring(response: 0.24, dampingFraction: 0.7)) {
                            sendPulse = false
                        }
                    }
                    let text = draft
                    let replyTarget = replyingTo
                    let loc = attachedLocation
                    draft = ""
                    replyingTo = nil
                    attachedLocation = nil
                    attachedLocationFallbackLabel = nil
                    inbox.send(threadId, text: text, replyTo: replyTarget, location: loc)
                } label: {
                    Image(systemName: "arrow.up")
                        .font(.body.weight(.bold))
                        .foregroundStyle(canSendNow ? .white : SankaColors.muted)
                        .frame(width: 38, height: 38)
                        .background(canSendNow ? SankaColors.brandPrimary : SankaColors.bgElevated, in: Circle())
                        .overlay(Circle().stroke(canSendNow ? .clear : SankaColors.borderSubtle, lineWidth: 1))
                        .scaleEffect(sendPulse ? 0.84 : 1.0)
                }
                .buttonStyle(.plain)
                .disabled(!canSendNow)
                .scaleEffect(canSendNow ? 1 : 0.92)
                .animation(.spring(response: 0.28, dampingFraction: 0.7), value: canSendNow)
                .accessibilityLabel("Send")
            }
            .padding(.horizontal, 10)
            .padding(.bottom, 8)
        }
        .background(SankaColors.bgSurface)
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
                        .font(.sanka(size * 0.38, weight: .bold))
                        .minimumScaleFactor(0.6)
                        .lineLimit(1)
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

/// Positions horizontal overlaid reaction emoji(s) on the bubble's outer bottom corner without
/// clipping or overflowing past the avatar slot / screen edge on very short messages.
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

/// Quoted reply stripe rendered inside a bubble.
private struct ChatReplyQuoteView: View {
    let quote: ResolvedReplyQuote
    let mine: Bool
    var onTap: (() -> Void)? = nil

    var body: some View {
        let innerBg: Color = mine ? Color.white.opacity(0.16) : SankaColors.bgElevated
        let content = HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 1.5)
                .fill(mine ? Color.white.opacity(0.85) : SankaColors.brandPrimary)
                .frame(width: 3)
            VStack(alignment: .leading, spacing: 1) {
                Text(quote.author)
                    .font(.sanka(.caption, weight: .semibold))
                    .foregroundStyle(mine ? .white : SankaColors.brandPrimary)
                    .lineLimit(1)
                Text(quote.snippet)
                    .font(.sanka(.caption))
                    .foregroundStyle(mine ? Color.white.opacity(0.85) : SankaColors.muted)
                    .lineLimit(2)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.horizontal, 8)
        .padding(.vertical, 5)
        .background(innerBg)
        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

        if let onTap {
            Button(action: onTap) { content }
                .buttonStyle(.plain)
        } else {
            content
        }
    }
}

/// Inline tappable location card rendered inside a bubble (styled like Piks's inline attachment card).
private struct ChatLocationCardView: View {
    let location: ChatLocationDto
    let mine: Bool
    var onTap: (() -> Void)? = nil

    var body: some View {
        let title = (location.label?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 } ?? "Shared location"
        let coords = ChatLogic.coordinateLabel(latitude: location.latitude, longitude: location.longitude)
        let primaryText: Color = mine ? .white : SankaColors.ink
        let secondaryText: Color = mine ? Color.white.opacity(0.8) : SankaColors.muted
        let innerBg: Color = mine ? Color.white.opacity(0.16) : SankaColors.bgElevated
        let innerBorder: Color = mine ? Color.white.opacity(0.22) : SankaColors.borderSubtle

        let card = HStack(spacing: 10) {
            LocationMapPreview(latitude: location.latitude, longitude: location.longitude)
                .frame(width: 68, height: 68)
                .background(
                    (mine ? Color.white.opacity(0.18) : SankaColors.brandPrimary.opacity(0.10)),
                    in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                )
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(innerBorder, lineWidth: 1))
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.sanka(.subheadline, weight: .semibold))
                    .foregroundStyle(primaryText)
                    .lineLimit(2)
                Text(coords)
                    .font(.sanka(.caption))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
                Text("Tap to view")
                    .font(.sanka(.caption, weight: .medium))
                    .foregroundStyle(mine ? Color.white.opacity(0.9) : SankaColors.brandPrimary)
                    .lineLimit(1)
            }
            Spacer(minLength: 4)
            Image(systemName: "chevron.right")
                .font(.caption2.weight(.semibold))
                .foregroundStyle(secondaryText)
        }
        .padding(7)
        .background(innerBg)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(innerBorder, lineWidth: 1))

        if let onTap {
            Button(action: onTap) { card }
                .buttonStyle(.plain)
        } else {
            card
        }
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
    let isPressed: Bool
    let isHighlighted: Bool
    let replyQuote: ResolvedReplyQuote?
    let senderAvatarName: String
    let senderAvatarColor: String
    let senderAvatarURL: URL?
    let onReact: (String) -> Void
    let onLongPress: () -> Void
    let onTapReply: (String) -> Void
    let onTapLocation: (ChatLocationDto) -> Void

    var body: some View {
        let shape = ChatBubbleShape(isMine: mine, hasTail: clusterBottom, clusterTop: clusterTop)
        let chips = ChatLogic.reactionChips(message.reactions, myId: myId)
        let trimmedBody = message.body.trimmingCharacters(in: .whitespacesAndNewlines)

        VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
            if !mine && isGroup && clusterTop {
                Text(ChatLogic.senderLabel(message))
                    .font(.sanka(12, weight: .semibold))
                    .foregroundStyle(SankaColors.brandPrimary)
                    .lineLimit(1)
                    .padding(.leading, chatBubbleLeadingInset)
            }
            HStack(alignment: .bottom, spacing: chatAvatarSpacing) {
                if mine { Spacer(minLength: 44) }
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
                    .padding(.bottom, chips.isEmpty ? 2 : 16)
                }
                ChatBubbleWidthCap(maxWidth: 560) {
                    BubbleWithReactionLayout(mine: mine) {
                        VStack(alignment: .leading, spacing: 6) {
                            if let quote = replyQuote {
                                ChatReplyQuoteView(quote: quote, mine: mine) {
                                    onTapReply(quote.targetId)
                                }
                            }
                            if let loc = message.location {
                                ChatLocationCardView(location: loc, mine: mine) {
                                    onTapLocation(loc)
                                }
                            }
                            if !trimmedBody.isEmpty {
                                Text(message.body)
                                    .font(.sanka(15))
                                    .foregroundStyle(mine ? .white : SankaColors.ink)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .padding(.top, 9)
                        .padding(.bottom, 9)
                        .padding(.leading, mine ? 12 : 19)
                        .padding(.trailing, mine ? 19 : 12)
                        .background(shape.fill(mine ? SankaColors.brandPrimary : SankaColors.bgSurface))
                        .overlay(
                            shape.stroke(
                                isHighlighted ? SankaColors.brandPrimary : (mine ? Color.clear : SankaColors.borderSubtle),
                                lineWidth: isHighlighted ? 2 : 1
                            )
                        )
                        .shadow(color: Color.black.opacity(mine ? 0.10 : 0.04), radius: 3, y: 1)
                        .contentShape(shape)
                        .scaleEffect(isPressed ? 1.04 : 1, anchor: mine ? .trailing : .leading)
                        .animation(.spring(response: 0.3, dampingFraction: 0.6), value: isPressed)
                        .anchorPreference(key: ChatBubbleBoundsKey.self, value: .bounds) { anchor in
                            isPressed ? [message.id: anchor] : [:]
                        }
                        .simultaneousGesture(
                            LongPressGesture(minimumDuration: 0.35, maximumDistance: 10).onEnded { _ in
                                onLongPress()
                            }
                        )
                        .accessibilityAction(named: "Message actions") {
                            onLongPress()
                        }

                        if !chips.isEmpty {
                            reactionBadge(chips)
                        }
                    }
                }
                if !mine { Spacer(minLength: 44) }
            }
            if clusterBottom {
                HStack(spacing: 3) {
                    Text(ChatLogic.clockTime(message.createdAt))
                    if let receipt {
                        Text("·")
                        Image(systemName: receipt == "Seen" ? "checkmark.circle.fill" : "checkmark")
                            .font(.caption2.weight(.semibold))
                        Text(receipt)
                    }
                }
                .font(.sanka(.caption))
                .foregroundStyle(receipt == "Seen" ? SankaColors.brandPrimary : SankaColors.muted)
                .padding(.leading, mine ? 0 : chatBubbleLeadingInset)
                .padding(.trailing, mine ? (chatBubbleTailWidth + 4) : 0)
                .animation(.easeInOut(duration: 0.25), value: receipt)
            }
        }
        .padding(.top, clusterTop ? 8 : 2)
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
    }

    private func reactionBadge(_ chips: [ChatLogic.ReactionChip]) -> some View {
        HStack(spacing: 2) {
            ForEach(chips) { chip in
                Button {
                    onReact(chip.emoji)
                } label: {
                    HStack(spacing: 1) {
                        Text(chip.emoji)
                            .font(.subheadline)
                        if chip.count > 1 {
                            Text("\(chip.count)")
                                .font(.sanka(.caption2, weight: .bold))
                                .foregroundStyle(chip.selected ? SankaColors.brandPrimary : SankaColors.muted)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!canSend)
                .accessibilityLabel("\(chip.emoji), \(chip.count)")
                .accessibilityAddTraits(chip.selected ? .isSelected : [])
                .accessibilityHint(chip.selected ? "Remove your reaction" : "React with \(chip.emoji)")
            }
        }
    }
}

private struct PendingBubbleRow: View {
    let pending: PendingChatMessage
    let clusterTop: Bool
    let replyQuote: ResolvedReplyQuote?
    let onRetry: () -> Void
    let onDiscard: () -> Void

    var body: some View {
        let shape = ChatBubbleShape(isMine: true, hasTail: true, clusterTop: clusterTop)
        let trimmedBody = pending.body.trimmingCharacters(in: .whitespacesAndNewlines)

        VStack(alignment: .trailing, spacing: 3) {
            HStack {
                Spacer(minLength: 44)
                ChatBubbleWidthCap(maxWidth: 560) {
                    VStack(alignment: .leading, spacing: 6) {
                        if let quote = replyQuote {
                            ChatReplyQuoteView(quote: quote, mine: !pending.failed)
                        }
                        if let loc = pending.location {
                            ChatLocationCardView(location: loc, mine: !pending.failed)
                        }
                        if !trimmedBody.isEmpty {
                            Text(pending.body)
                                .font(.sanka(15))
                                .foregroundStyle(pending.failed ? SankaColors.ink : .white)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .padding(.top, 9)
                    .padding(.bottom, 9)
                    .padding(.leading, 12)
                    .padding(.trailing, 19)
                    .background(shape.fill(pending.failed ? SankaColors.photoPinRed.opacity(0.14) : SankaColors.brandPrimary.opacity(0.62)))
                    .overlay(shape.stroke(pending.failed ? SankaColors.photoPinRed.opacity(0.5) : Color.clear, lineWidth: 1))
                    .contentShape(shape)
                    .onTapGesture { if pending.failed { onRetry() } }
                    .contextMenu {
                        Button(action: onRetry) { Label("Retry", systemImage: "arrow.clockwise") }
                        Button(role: .destructive, action: onDiscard) { Label("Discard", systemImage: "xmark") }
                    }
                }
            }
            HStack(spacing: 4) {
                Image(systemName: pending.failed ? "exclamationmark.circle.fill" : "clock")
                    .font(.caption2.weight(.semibold))
                Text(pending.failed ? "Not sent · Tap to retry" : "Sending…")
            }
            .font(.sanka(.caption))
            .foregroundStyle(pending.failed ? SankaColors.photoPinRed : SankaColors.muted)
            .padding(.trailing, chatBubbleTailWidth + 4)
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
