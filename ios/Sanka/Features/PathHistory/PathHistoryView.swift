import SwiftUI
import UIKit

enum MemberSheetScrollAction: Equatable {
    case none
    case expand
    case collapseToMid
}

/// Tracks positive-downward scroll offset (`contentOffset.y + contentInsets.top`) inside a member
/// sheet so scrolling down through details or journeys expands the sheet to full height without
/// fighting manual drags back down, and pulling down past the top collapses back to half height.
struct MemberSheetScrollAutoExpander {
    private(set) var anchorScrollY: CGFloat?
    let expandThreshold: CGFloat
    let collapseOverscrollThreshold: CGFloat

    init(expandThreshold: CGFloat = 14, collapseOverscrollThreshold: CGFloat = -48) {
        self.expandThreshold = expandThreshold
        self.collapseOverscrollThreshold = collapseOverscrollThreshold
    }

    mutating func reset() {
        anchorScrollY = nil
    }

    mutating func update(
        oldScrollY: CGFloat,
        newScrollY: CGFloat,
        isExpanded: Bool,
        isDraggingSheet: Bool,
        isUserInteracting: Bool,
        allowExpand: Bool = true
    ) -> MemberSheetScrollAction {
        if isDraggingSheet {
            anchorScrollY = nil
            return .none
        }
        if isExpanded {
            anchorScrollY = nil
            if isUserInteracting && newScrollY <= collapseOverscrollThreshold && newScrollY < oldScrollY {
                return .collapseToMid
            }
            return .none
        }
        guard allowExpand else {
            anchorScrollY = newScrollY
            return .none
        }
        let anchor = anchorScrollY ?? oldScrollY
        if newScrollY < anchor {
            anchorScrollY = newScrollY
            return .none
        }
        anchorScrollY = anchor
        if newScrollY - anchor >= expandThreshold && newScrollY > 6 {
            anchorScrollY = nil
            return .expand
        }
        return .none
    }
}

/// Non-observed reference bridge between MapHubView's draggable sheet and MemberPageView so
/// changing `detent` or `dragTranslation` never forces SwiftUI to re-evaluate MemberPageView.body.
@MainActor
final class MemberSheetBridge {
    var isExpanded: Bool = true
    var isDraggingSheet: Bool = false
    var onExpand: (() -> Void)?
    var onCollapseToMid: (() -> Void)?
    var onHeaderDragChanged: ((DragGesture.Value) -> Void)?
    var onHeaderDragEnded: ((DragGesture.Value) -> Void)?

    nonisolated init() {}
}

/// Observes a SwiftUI ScrollView's vertical scroll offset reliably across iOS 17 and iOS 18+/26+:
/// uses native `onScrollGeometryChange` + `onScrollPhaseChange` on iOS 18+ and a `UIScrollView`
/// KVO observer on iOS 17.
struct MemberScrollAutoExpandModifier: ViewModifier {
    let sheetBridge: MemberSheetBridge?
    let isReplayPlaying: Bool

    @State private var expander = MemberSheetScrollAutoExpander()

    init(sheetBridge: MemberSheetBridge?, isReplayPlaying: Bool = false) {
        self.sheetBridge = sheetBridge
        self.isReplayPlaying = isReplayPlaying
    }

    @MainActor
    init(
        isExpanded: Bool,
        isDraggingSheet: Bool,
        isReplayPlaying: Bool,
        onExpand: (() -> Void)?,
        onCollapseToMid: (() -> Void)?
    ) {
        let bridge = MemberSheetBridge()
        bridge.isExpanded = isExpanded
        bridge.isDraggingSheet = isDraggingSheet
        bridge.onExpand = onExpand
        bridge.onCollapseToMid = onCollapseToMid
        self.sheetBridge = bridge
        self.isReplayPlaying = isReplayPlaying
    }

    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 18.0, *), let sheetBridge {
            content
                .scrollBounceBehavior(.always)
                .modifier(MemberScrollObserver18(
                    sheetBridge: sheetBridge,
                    isReplayPlaying: isReplayPlaying,
                    expander: $expander
                ))
        } else {
            content
                .scrollBounceBehavior(.always)
        }
    }
}

@available(iOS 18.0, *)
private struct MemberScrollObserver18: ViewModifier {
    let sheetBridge: MemberSheetBridge
    let isReplayPlaying: Bool
    @Binding var expander: MemberSheetScrollAutoExpander

    @State private var scrollPhase: ScrollPhase = .idle
    @State private var lastKnownExpanded: Bool = false

    func body(content: Content) -> some View {
        content
            .onScrollPhaseChange { _, newPhase in
                scrollPhase = newPhase
            }
            .onScrollGeometryChange(for: CGFloat.self) { geo in
                geo.contentOffset.y + geo.contentInsets.top
            } action: { oldY, newY in
                let isExpanded = sheetBridge.isExpanded
                if isExpanded != lastKnownExpanded {
                    lastKnownExpanded = isExpanded
                    expander.reset()
                }
                let userScrolling = scrollPhase == .interacting || scrollPhase == .decelerating || scrollPhase == .tracking
                let allowExpand = scrollPhase != .animating && (!isReplayPlaying || userScrolling)
                switch expander.update(
                    oldScrollY: oldY,
                    newScrollY: newY,
                    isExpanded: isExpanded,
                    isDraggingSheet: sheetBridge.isDraggingSheet,
                    isUserInteracting: scrollPhase == .interacting,
                    allowExpand: allowExpand
                ) {
                case .expand:
                    sheetBridge.onExpand?()
                case .collapseToMid:
                    sheetBridge.onCollapseToMid?()
                case .none:
                    break
                }
            }
    }
}

/// iOS 17 fallback placed inside ScrollView content to observe the backing `UIScrollView.contentOffset`.
struct LegacyScrollOffsetObserver: UIViewRepresentable {
    let onOffsetChange: (_ oldY: CGFloat, _ newY: CGFloat, _ isDragging: Bool) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onOffsetChange: onOffsetChange) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView(frame: .zero)
        view.isUserInteractionEnabled = false
        view.backgroundColor = .clear
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.onOffsetChange = onOffsetChange
        DispatchQueue.main.async {
            context.coordinator.attachIfNeeded(from: uiView)
        }
    }

    @MainActor
    final class Coordinator {
        var onOffsetChange: (_ oldY: CGFloat, _ newY: CGFloat, _ isDragging: Bool) -> Void
        private var observation: NSKeyValueObservation?
        private weak var observedScrollView: UIScrollView?
        private var lastY: CGFloat = 0

        init(onOffsetChange: @escaping (_ oldY: CGFloat, _ newY: CGFloat, _ isDragging: Bool) -> Void) {
            self.onOffsetChange = onOffsetChange
        }

        func attachIfNeeded(from view: UIView) {
            var cursor: UIView? = view.superview
            while let candidate = cursor {
                if let scrollView = candidate as? UIScrollView {
                    if observedScrollView !== scrollView {
                        observation?.invalidate()
                        observedScrollView = scrollView
                        lastY = scrollView.contentOffset.y + scrollView.adjustedContentInset.top
                        observation = scrollView.observe(\.contentOffset, options: [.new]) { [weak self, weak scrollView] _, _ in
                            Task { @MainActor [weak self, weak scrollView] in
                                guard let self, let scrollView else { return }
                                let newY = scrollView.contentOffset.y + scrollView.adjustedContentInset.top
                                let oldY = self.lastY
                                guard abs(newY - oldY) > 0.5 else { return }
                                self.lastY = newY
                                let dragging = scrollView.isDragging || scrollView.isTracking
                                self.onOffsetChange(oldY, newY, dragging)
                            }
                        }
                    }
                    return
                }
                cursor = candidate.superview
            }
        }
    }
}

/// A member's page in the people sheet: who they are and what they're doing at the top, their phone
/// and their numbers below, and their journeys further down (scroll, or pull the sheet higher).
/// Picking a journey narrows the page to it, with a replay.
struct MemberPageView: View {
    let member: GroupMemberLiveDto
    @ObservedObject var vm: SankaViewModel
    var sheetBridge: MemberSheetBridge? = nil
    var bottomClearance: CGFloat = 28

    @State private var showDirections = false
    @State private var legacyExpander = MemberSheetScrollAutoExpander()
    @State private var legacyLastExpanded = false
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var journey: TimelineEntryDto? { vm.selectedJourney }
    private var isSelf: Bool { member.userId == vm.currentUser?.id }
    private var historyTierBanner: AnyView? {
        guard vm.isBillingEnforced else { return nil }
        let isSelf = member.userId == vm.currentUser?.id
        if vm.hasFamilyPro { return nil }
        let tier: SankaPaidTier = vm.hasPlusOrHigher ? .pro : .plus
        let headline: String
        let detail: String
        if !vm.hasPlusOrHigher {
            headline = isSelf ? "Showing last 2 days of your history" : "Showing last 24 hours of \(firstName)'s history"
            detail = "Upgrade to Sanka Plus (30 days) or Sanka Pro (90 days)."
        } else {
            headline = "Showing last 30 days of history"
            detail = "Upgrade to Sanka Pro for 90-day history & Family coverage."
        }
        return AnyView(
            Button {
                SankaHaptics.tap()
                vm.presentPaywall(for: "\(headline). \(detail)", preferred: tier)
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "clock.arrow.circlepath")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(tier.tint)
                        .frame(width: 30, height: 30)
                        .background(tier.tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text(headline)
                                .font(.sanka(.caption, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            SankaPaidBadge(tier: tier, compact: true)
                        }
                        Text(detail)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 4)
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(tier.tint)
                }
                .padding(10)
                .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(tier.tint.opacity(0.28), lineWidth: 1))
            }
            .buttonStyle(.plain)
        )
    }

    @ViewBuilder
    private var drivingReportCard: some View {
        if !vm.canUseDrivingReports {
            Button {
                SankaHaptics.tap()
                vm.presentPaywall(
                    for: "Driving Reports, safety scores, and High-Speed alerts are included with Sanka Pro.",
                    preferred: .pro
                )
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: "car.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SankaPaidTier.pro.tint)
                        .frame(width: 34, height: 34)
                        .background(SankaPaidTier.pro.tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text("Driving Report & Safety Score")
                                .font(.sanka(.subheadline, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            SankaPaidBadge(tier: .pro, compact: true)
                        }
                        Text("See top speed, harsh braking, and speeding alerts for \(firstName).")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 4)
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SankaPaidTier.pro.tint)
                }
                .padding(11)
                .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaPaidTier.pro.tint.opacity(0.28), lineWidth: 1))
            }
            .buttonStyle(.plain)
        } else if let rep = vm.drivingSummary, rep.tripCount > 0 {
            let scoreTint: Color = rep.score >= 85 ? SankaColors.activityWalking : (rep.score >= 70 ? SankaColors.batteryMedium : Color(hex: "#EA4335"))
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "car.fill")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(scoreTint)
                    Text("Driving Report (\(rep.days)d)")
                        .font(.sanka(.subheadline, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                    Spacer()
                    Text("Score \(rep.score)/100")
                        .font(.sanka(.caption, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(scoreTint, in: Capsule())
                }
                HStack(spacing: 8) {
                    drivingMetricTile(label: "Drives", value: "\(rep.tripCount)")
                    drivingMetricTile(label: "Top Speed", value: "\(Int(rep.topSpeedKMH.rounded())) km/h")
                    drivingMetricTile(label: "Distance", value: SankaFormatting.distance(rep.totalDistanceM))
                }
                if rep.highSpeedEvents > 0 || rep.hardBrakeEvents > 0 || rep.hardAccelEvents > 0 {
                    Text("\(rep.highSpeedEvents) speeding • \(rep.hardBrakeEvents) hard brakes • \(rep.hardAccelEvents) rapid accels")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                } else {
                    Text("Smooth driving — no speeding or harsh braking detected.")
                        .font(.caption2)
                        .foregroundStyle(SankaColors.activityWalking)
                }
            }
            .padding(11)
            .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
        }
    }

    private func drivingMetricTile(label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.sanka(.footnote, weight: .bold)).foregroundStyle(SankaColors.ink)
            Text(label).font(.caption2).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }

    private var firstName: String { member.displayName.split(separator: " ").first.map(String.init) ?? member.displayName }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            header
                .contentShape(Rectangle())
                .simultaneousGesture(
                    DragGesture(minimumDistance: 8, coordinateSpace: .global)
                        .onChanged { sheetBridge?.onHeaderDragChanged?($0) }
                        .onEnded { sheetBridge?.onHeaderDragEnded?($0) }
                )
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if let journey, let hist = vm.historyResponse {
                            journeyStats(journey)
                            if vm.replay.track != nil {
                                let isSelf = member.userId == vm.currentUser?.id
                                let allowed = vm.canReplayJourney(isSelf: isSelf, startedAtISO: journey.startedAt)
                                let lockMsg: String = {
                                    if !isSelf && !vm.hasPlusOrHigher {
                                        return "Replay friends' journeys with Sanka Plus or Pro"
                                    }
                                    return "Replay covers the last \(vm.entitlements?.effectiveReplayDays ?? 30) days"
                                }()
                                JourneyReplayCard(
                                    replay: vm.replay,
                                    lockedTier: allowed ? nil : (!isSelf && !vm.hasPlusOrHigher ? .plus : nil),
                                    disabledNotice: allowed ? nil : lockMsg,
                                    onUpgrade: (!isSelf && !vm.hasPlusOrHigher) ? {
                                        vm.presentPaywall(
                                            for: "Unlock 30-day Route Replay for both you and your friends with Sanka Plus or Pro.",
                                            preferred: .plus
                                        )
                                    } : nil
                                )
                                    .transition(.opacity.combined(with: .scale(scale: 0.97)))
                            }
                            timeline(hist, proxy: proxy)
                        } else {
                            overview
                            drivingReportCard
                            if let histBanner = historyTierBanner {
                                histBanner
                            }
                            journeysSection(proxy)
                        }
                    }
                    .padding(.bottom, bottomClearance)
                    .background {
                        if #unavailable(iOS 18.0), let sheetBridge {
                            LegacyScrollOffsetObserver { oldY, newY, isDragging in
                                let isExpanded = sheetBridge.isExpanded
                                if isExpanded != legacyLastExpanded {
                                    legacyLastExpanded = isExpanded
                                    legacyExpander.reset()
                                }
                                let allowExpand = !vm.replay.playing || isDragging
                                switch legacyExpander.update(
                                    oldScrollY: oldY,
                                    newScrollY: newY,
                                    isExpanded: isExpanded,
                                    isDraggingSheet: sheetBridge.isDraggingSheet,
                                    isUserInteracting: isDragging,
                                    allowExpand: allowExpand
                                ) {
                                case .expand:
                                    sheetBridge.onExpand?()
                                case .collapseToMid:
                                    sheetBridge.onCollapseToMid?()
                                case .none:
                                    break
                                }
                            }
                        }
                    }
                }
                .modifier(MemberScrollAutoExpandModifier(
                    sheetBridge: sheetBridge,
                    isReplayPlaying: vm.replay.playing
                ))
                // A fresh scroll position per mode: picking a journey far down the list used to
                // leave the view scrolled past its now single card, so it looked empty.
                .id(journey.map { "journey-\($0.startedAt)" } ?? "page-\(member.userId)")
            }
        }
        .padding(.horizontal, 14)
        .padding(.top, 2)
        .animation(.spring(response: 0.36, dampingFraction: 0.86), value: vm.selectedJourneyId)
        .onChange(of: member.userId) { _, _ in legacyExpander.reset() }
        .onChange(of: vm.selectedJourneyId) { _, _ in legacyExpander.reset() }
        // Travel time follows both of you (about every 100 m moved).
        .task(id: etaKey) {
            if !isSelf { vm.refreshMemberEta(member) }
        }
        .confirmationDialog("Directions to \(firstName)", isPresented: $showDirections, titleVisibility: .visible) {
            if let l = member.location {
                Button("Google Maps") {
                    openURL(TravelTime.googleMapsURL(lat: l.latitude, lng: l.longitude, walking: currentEta?.walking == true))
                }
                Button("Waze") {
                    openURL(TravelTime.wazeURL(lat: l.latitude, lng: l.longitude))
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(directionsSummary)
        }
    }

    private var myLocation: LiveLocationDto? {
        vm.ownLocation ?? vm.displayMembers.first(where: { $0.userId == vm.currentUser?.id })?.location
    }

    private var currentEta: MemberEta? {
        vm.memberEta.flatMap { $0.userId == member.userId ? $0 : nil }
    }

    private var etaKey: String {
        let round = { (l: LiveLocationDto?) in l.map { String(format: "%.3f,%.3f", $0.latitude, $0.longitude) } ?? "-" }
        return "\(member.userId)|\(round(myLocation))|\(round(member.location))"
    }

    private var directionsSummary: String {
        var parts: [String] = []
        if let me = myLocation, let l = member.location {
            parts.append("\(SankaFormatting.distance(MemberPresence.distanceMeters(me.latitude, me.longitude, l.latitude, l.longitude))) away")
        }
        if let eta = currentEta {
            parts.append("about \(TravelTime.label(eta.seconds))\(eta.walking ? " walk" : " drive")")
        }
        return parts.joined(separator: " · ")
    }

    // MARK: - Header

    private var header: some View {
        let moving = member.location.map { $0.displayActivity != "stationary" && $0.displayActivity != "unknown" } ?? false
        return HStack(spacing: 12) {
            ZStack {
                if journey != nil {
                    // In a journey: the avatar becomes a back button to the whole page.
                    Button(action: backToPage) {
                        Image(systemName: "chevron.backward")
                            .font(.body.weight(.bold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .frame(width: 46, height: 46)
                            .background(SankaColors.brandPrimary.opacity(0.12), in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Back to \(member.displayName)")
                    .transition(.scale(scale: 0.7).combined(with: .opacity))
                } else {
                    Button {
                        SankaHaptics.tap()
                        vm.focusOnMember(member)
                    } label: {
                        MemberAvatarView(
                            displayName: member.displayName,
                            colorHex: member.avatarColor,
                            avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                            isMoving: moving,
                            size: 46
                        )
                    }
                    .buttonStyle(.plain)
                    .transition(.scale(scale: 0.7).combined(with: .opacity))
                }
            }
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(isSelf ? "\(member.displayName) (You)" : member.displayName)
                        .font(.sanka(.headline, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                    AppVersionBadgeView(rawVersion: member.resolvedAppVersion)
                }
                if journey != nil {
                    Text("Journey · back to \(isSelf ? "your page" : firstName)")
                        .font(.sanka(.caption, weight: .medium))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .lineLimit(1)
                } else {
                    MemberActivityPlace(
                        member: member,
                        bubbles: vm.bubbles,
                        isSelf: isSelf,
                        selfTrackingEnabled: vm.trackingEnabled,
                        selfPermissionDenied: vm.locationAccessDenied,
                        selfGloballyPaused: SharingStatusHelper.resolve(
                            user: vm.currentUser,
                            trackingEnabled: vm.trackingEnabled,
                            groups: vm.groups
                        ).isGloballyPaused
                    )
                    // Third line: how fast they are going, or how long they have been where they are.
                    if member.sharingVisible, let l = member.location, let line = motionLine(l, moving: moving) {
                        HStack(spacing: 4) {
                            Image(systemName: moving ? "gauge.with.dots.needle.67percent" : "clock")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SankaColors.activityColor(l.activityType))
                            Text(line)
                                .font(.sanka(.caption))
                                .foregroundStyle(SankaColors.muted)
                                .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
                        }
                    }
                    if member.sharingVisible && (vm.checkingMembers[member.userId] != nil || vm.timedOutMemberChecks.contains(member.userId)) {
                        let timedOut = vm.timedOutMemberChecks.contains(member.userId)
                        SankaStagedLoader(
                            label: "Checking for an update…",
                            stillTryingLabel: "Still trying…",
                            timeoutReason: SankaLoadingCopy.memberNoCheckInReason(
                                displayName: member.displayName,
                                lastRecordedISO: member.location?.recordedAt
                            ),
                            explicitError: timedOut ? SankaLoadingCopy.memberNoCheckInReason(
                                displayName: member.displayName,
                                lastRecordedISO: member.location?.recordedAt
                            ) : nil,
                            style: .inline,
                            retryKey: "\(member.userId)-\(timedOut)",
                            onRetry: { vm.retryMemberCheck(member) }
                        )
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .onTapGesture {
                if journey != nil { backToPage() } else { vm.focusOnMember(member) }
            }
            Button {
                SankaHaptics.tap()
                withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
                    vm.closeMemberHistory()
                }
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.title2)
                    .foregroundStyle(SankaColors.muted)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Close \(member.displayName)")
        }
    }

    private func motionLine(_ l: LiveLocationDto, moving: Bool) -> String? {
        if l.activityType == "unknown" { return nil }
        if l.displayActivity == "unknown" {
            return "Last: \(SankaColors.activityLabel(l.activityType)) · \(SankaFormatting.relativeTime(l.activityRecordedAt ?? l.recordedAt))"
        }
        if moving { return PinClustering.movingSpeedKmh(l).map { "\($0) km/h" } }
        return MemberPageMath.stillSince(vm.historyResponse, now: Date()).map {
            MemberPageMath.sinceLabel($0, now: Date(), calendar: .current)
        }
    }

    private func backToPage() {
        SankaHaptics.tap()
        withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
            vm.clearSelectedJourney()
        }
    }

    // MARK: - Overview

    private struct StatCell: Identifiable {
        let symbol: String
        let value: String
        let caption: String
        let tint: Color
        var valueLines = 1
        var captionSymbol: String? = nil
        var action: (() -> Void)? = nil
        var id: String { symbol + caption }
    }

    private static let wifiBlue = Color(hex: "#3B82F6")
    private static let cellTeal = Color(hex: "#14B8A6")
    private static let phoneViolet = Color(hex: "#8B5CF6")
    private static let accuracyCyan = Color(hex: "#06B6D4")

    /// Battery, connection, phone, last update and distance from you (or accuracy, on your own page).
    private var statCells: [StatCell] {
        var cells: [StatCell] = []
        if let d = member.device {
            if d.batteryLevel >= 0 {
                let symbol = d.isCharging ? "battery.100.bolt"
                    : d.batteryLevel >= 75 ? "battery.100"
                    : d.batteryLevel >= 40 ? "battery.75"
                    : d.batteryLevel >= 20 ? "battery.50" : "battery.25"
                let caption = !isSelf && d.batteryIsStale ? "Last · \(d.batteryAge)" : d.isCharging ? "Charging" : d.lowPowerMode ? "Low Power" : "Battery"
                cells.append(StatCell(symbol: symbol, value: "\(d.batteryLevel)%", caption: caption,
                                      tint: !isSelf && d.batteryIsStale ? SankaColors.muted : d.isCharging ? SankaColors.chargingBlue : SankaColors.batteryColor(d.batteryLevel)))
            } else if !isSelf {
                cells.append(StatCell(symbol: "battery.0", value: "-", caption: "Battery", tint: SankaColors.muted))
            }
            if let net = MemberPresence.network(d.networkType) {
                let type = d.networkType.lowercased()
                let tint = type == "wifi" ? Self.wifiBlue : type.hasPrefix("cellular") ? Self.cellTeal : SankaColors.activityStationary
                cells.append(StatCell(symbol: net.symbol, value: net.label, caption: type.hasPrefix("cellular") ? "Mobile" : "Network", tint: tint))
            }
            let model = SankaFormatting.shortDeviceModel(d.deviceModel)
            if !model.isEmpty {
                let major = d.osVersion.split(separator: ".").first.map(String.init) ?? ""
                let os = [d.osName, major].filter { !$0.isEmpty }.joined(separator: " ")
                let android = d.osName.lowercased().contains("android")
                cells.append(StatCell(symbol: android ? "candybarphone" : "iphone", value: model, caption: os.isEmpty ? "Phone" : os,
                                      tint: Self.phoneViolet, valueLines: 2))
            }
        }
        let updatedISO = member.location?.recordedAt
        if let at = SankaFormatting.parseISO(updatedISO) {
            let age = max(0, Date().timeIntervalSince(at))
            let tint = age < 5 * 60 ? SankaColors.batteryHigh : age < 3600 ? SankaColors.batteryMedium : SankaColors.batteryLow
            let value = SankaFormatting.relativeTime(updatedISO)
            cells.append(StatCell(symbol: "clock.arrow.circlepath", value: value, caption: "Updated", tint: tint))
        }
        if let l = member.location {
            if !isSelf, let me = myLocation {
                let meters = MemberPresence.distanceMeters(me.latitude, me.longitude, l.latitude, l.longitude)
                // Tapping it offers directions there.
                let eta = currentEta
                cells.append(StatCell(symbol: "arrow.triangle.turn.up.right.diamond.fill", value: SankaFormatting.distance(meters),
                                      caption: eta?.short ?? "From you", tint: SankaColors.activityDriving,
                                      captionSymbol: eta.map { $0.walking ? "figure.walk" : "car.fill" },
                                      action: { showDirections = true }))
            } else if l.accuracyM > 0 {
                cells.append(StatCell(symbol: "scope", value: "±\(Int(l.accuracyM.rounded())) m", caption: "Accuracy", tint: Self.accuracyCyan))
            }
        }
        return cells
    }

    @ViewBuilder
    private var overview: some View {
        if !member.sharingVisible {
            notice(isSelf ? "You have paused location sharing." : "\(firstName) has paused location sharing.",
                   symbol: "eye.slash.fill", tint: SankaColors.ghostViolet)
        } else {
            let cells = statCells
            if !cells.isEmpty {
                if dynamicTypeSize.isAccessibilitySize {
                    LazyVGrid(
                        columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)],
                        spacing: 8
                    ) {
                        ForEach(cells) { cellView($0) }
                    }
                } else {
                    HStack(alignment: .top, spacing: 6) {
                        ForEach(cells) { cellView($0) }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        if let hist = vm.historyResponse {
            periodStats(hist)
        }
        if !isSelf, member.sharingVisible, let stats = vm.encounters {
            encountersCard(stats)
        }
    }

    @ViewBuilder
    private func cellView(_ cell: StatCell) -> some View {
        if let action = cell.action {
            Button {
                SankaHaptics.tap()
                action()
            } label: {
                cellContent(cell)
            }
            .buttonStyle(.plain)
        } else {
            cellContent(cell)
        }
    }

    private func cellContent(_ cell: StatCell) -> some View {
        let wrap = dynamicTypeSize.isAccessibilitySize
        return VStack(spacing: 4) {
            Image(systemName: cell.symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(cell.tint)
                .frame(minHeight: 18)
            Text(cell.value)
                .font(.sanka(cell.valueLines > 1 ? 12 : 13, weight: .semibold))
                .foregroundStyle(SankaColors.ink)
                .multilineTextAlignment(.center)
                .lineLimit(wrap ? 3 : cell.valueLines)
                .minimumScaleFactor(0.85)
                .frame(maxHeight: .infinity)
            HStack(spacing: 2) {
                if let symbol = cell.captionSymbol {
                    Image(systemName: symbol).font(.caption2.weight(.semibold))
                }
                Text(cell.caption)
                    .font(.sanka(.caption2, weight: .medium))
                    .lineLimit(wrap ? 2 : 1)
                    .minimumScaleFactor(0.8)
            }
            .foregroundStyle(cell.tint)
        }
        .padding(.horizontal, wrap ? 8 : 4)
        .padding(.vertical, 9)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(cell.tint.opacity(0.11), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(cell.tint.opacity(0.22), lineWidth: 1))
    }

    private struct StatsColumn: Identifiable {
        let symbol: String
        let label: String
        let tint: Color
        var id: String { label }
    }

    private struct StatsRow: Identifiable {
        let index: Int
        let label: String
        let totals: MemberPageMath.DayTotals
        var id: Int { index }
        var values: [String] {
            [SankaFormatting.distance(totals.onFootM), SankaFormatting.distance(totals.drivingM), "\(totals.stops)"]
        }
    }

    private static let statsColumns = [
        StatsColumn(symbol: "figure.walk", label: "On foot", tint: SankaColors.activityWalking),
        StatsColumn(symbol: "car.fill", label: "Driving", tint: SankaColors.activityDriving),
        StatsColumn(symbol: "mappin", label: "Stops", tint: SankaColors.activityRunning)
    ]

    private final class CachedDayTotals {
        let totals: MemberPageMath.DayTotals
        init(_ totals: MemberPageMath.DayTotals) { self.totals = totals }
    }

    private static let dayTotalsCache: NSCache<NSString, CachedDayTotals> = {
        let c = NSCache<NSString, CachedDayTotals>()
        c.countLimit = 64
        return c
    }()

    private static func cachedTodayTotals(_ hist: MemberHistoryResponse) -> MemberPageMath.DayTotals {
        let cal = Calendar.current
        let dayKey = Int(cal.startOfDay(for: Date()).timeIntervalSince1970)
        let key = "\(hist.userId)|\(hist.segments.count)|\(hist.segments.last?.endedAt ?? "")|\(dayKey)" as NSString
        if let hit = dayTotalsCache.object(forKey: key) {
            return hit.totals
        }
        let computed = MemberPageMath.dayTotals(hist.segments, day: Date(), calendar: cal)
        dayTotalsCache.setObject(CachedDayTotals(computed), forKey: key)
        return computed
    }

    /// Today's and the whole period's distances and stops, as one small table.
    private func periodStats(_ hist: MemberHistoryResponse) -> some View {
        let today = Self.cachedTodayTotals(hist)
        let s = hist.summary
        var rows = [StatsRow(index: 0, label: "Today", totals: today)]
        if hist.coveredDays > 1 {
            rows.append(StatsRow(
                index: 1,
                label: "Last \(MemberHistoryResponse.daysLabel(hist.coveredDays))",
                totals: MemberPageMath.DayTotals(onFootM: s.walkingDistanceM + s.runningDistanceM,
                                                 drivingM: s.drivingDistanceM + s.cyclingDistanceM + s.transitDistanceM,
                                                 stops: s.stopCount)
            ))
        }
        return Grid(alignment: .leading, horizontalSpacing: 6, verticalSpacing: 8) {
            GridRow {
                Color.clear.gridCellUnsizedAxes([.horizontal, .vertical])
                ForEach(Self.statsColumns) { col in
                    HStack(spacing: 4) {
                        Image(systemName: col.symbol)
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(col.tint)
                            .frame(width: 20, height: 20)
                            .background(col.tint.opacity(0.16), in: Circle())
                        Text(col.label)
                            .font(.sanka(.caption2, weight: .semibold))
                            .foregroundStyle(col.tint)
                            .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
                            .minimumScaleFactor(0.8)
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            ForEach(rows) { row in
                if row.index > 0 { Divider().opacity(0.6) }
                GridRow {
                    Text(row.label)
                        .font(.sanka(.caption, weight: .semibold))
                        .foregroundStyle(SankaColors.muted)
                        .lineLimit(1)
                    ForEach(Array(row.values.enumerated()), id: \.offset) { _, value in
                        Text(value)
                            .font(.sanka(.subheadline, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                            .frame(maxWidth: .infinity)
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(
            ZStack {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(SankaColors.bgElevated.opacity(0.55))
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(SankaColors.brandPrimary.opacity(0.06))
            }
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SankaColors.brandPrimary.opacity(0.20), lineWidth: 1)
        )
    }

    // MARK: - You & them

    private static let hangoutPink = Color(hex: "#EC4899")
    private static let nearMissAmber = Color(hex: "#F59E0B")

    /// How often you and they were together, and how often you nearly were.
    private func encountersCard(_ stats: EncounterStatsDto) -> some View {
        let together = stats.togetherCount ?? 0
        let misses = stats.nearMissCount ?? 0
        let now = Date()
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("You & \(firstName)")
                    .font(.sanka(.body, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                    .lineLimit(1)
                Spacer(minLength: 6)
                if let days = stats.days, days > 0 {
                    Text("last \(MemberHistoryResponse.daysLabel(days))")
                        .font(.sanka(.caption))
                        .foregroundStyle(SankaColors.muted)
                }
            }
            HStack(spacing: 8) {
                encounterTile(symbol: "person.2.fill", tint: Self.hangoutPink, count: together,
                              label: together == 1 ? "Hangout" : "Hangouts",
                              detail: (stats.togetherSec ?? 0) > 0 ? "\(SankaFormatting.duration(stats.togetherSec ?? 0)) together" : "None yet")
                encounterTile(symbol: "scope", tint: Self.nearMissAmber, count: misses,
                              label: misses == 1 ? "Near miss" : "Near misses",
                              detail: stats.lastNearMiss.map { "last \(MemberPageMath.encounterWhen($0.startedAt, now: now, calendar: .current))" } ?? "None yet")
            }
            .fixedSize(horizontal: false, vertical: true)
            if let e = stats.lastTogether {
                encounterLine(symbol: "person.2.fill", tint: Self.hangoutPink, label: "Last hangout",
                              text: [MemberPageMath.encounterPlaceName(e.place), MemberPageMath.encounterWhen(e.startedAt, now: now, calendar: .current),
                                     SankaFormatting.duration(e.durationSec ?? 0)].compactMap { $0 }.joined(separator: " · "))
            }
            if let e = stats.lastNearMiss {
                encounterLine(symbol: "scope", tint: Self.nearMissAmber, label: "Last near miss",
                              text: MemberPageMath.nearMissText(e) + " · " + MemberPageMath.encounterWhen(e.startedAt, now: now, calendar: .current))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(SankaColors.bgElevated.opacity(0.6), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func encounterTile(symbol: String, tint: Color, count: Int, label: String, detail: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(tint)
                .frame(width: 34, height: 34)
                .background(tint.opacity(0.18), in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                HStack(alignment: .firstTextBaseline, spacing: 5) {
                    Text("\(count)")
                        .font(.sanka(.title2, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                    Text(label)
                        .font(.sanka(.caption, weight: .semibold))
                        .foregroundStyle(tint)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                Text(detail)
                    .font(.sanka(.caption))
                    .foregroundStyle(SankaColors.muted)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }
            Spacer(minLength: 0)
        }
        .padding(10)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(tint.opacity(0.11), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(tint.opacity(0.22), lineWidth: 1))
    }

    private func encounterLine(symbol: String, tint: Color, label: String, text: String) -> some View {
        HStack(spacing: 6) {
            Image(systemName: symbol)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(tint)
            (Text(label).fontWeight(.semibold) + Text("  " + text))
                .font(.sanka(.caption))
                .foregroundStyle(SankaColors.muted)
                .lineLimit(1)
                .truncationMode(.tail)
        }
    }

    // MARK: - Journeys

    @ViewBuilder
    private func journeysSection(_ proxy: ScrollViewProxy) -> some View {
        if let hist = vm.historyResponse {
            journeysTitle(hist)
            if (hist.timeline ?? []).isEmpty {
                notice(hist.coveredDays > 0 ? "Nothing recorded in the last \(MemberHistoryResponse.daysLabel(hist.coveredDays))." : "Nothing recorded yet.")
            } else {
                timeline(hist, proxy: proxy)
            }
        } else if let error = vm.historyError {
            SankaStagedLoader(
                explicitError: error,
                style: .inline,
                onRetry: member.sharingVisible ? { Task { await vm.openMemberHistory(member) } } : nil
            )
            .padding(.vertical, 6)
        } else {
            SankaStagedLoader(
                label: "Loading journeys…",
                stillTryingLabel: "Still trying…",
                timeoutReason: "Couldn't load \(firstName)'s journeys right now.",
                style: .inline,
                retryKey: member.userId,
                onRetry: { Task { await vm.openMemberHistory(member) } }
            )
            .padding(.vertical, 6)
        }
    }

    private func journeysTitle(_ hist: MemberHistoryResponse) -> some View {
        let timeline = hist.timeline ?? []
        let journeys = timeline.filter(\.isJourney).count
        let stays = timeline.count - journeys
        return VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 6) {
                Text("Journeys")
                    .font(.sanka(.body, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                Spacer(minLength: 4)
                if hist.placesPending == true {
                    SankaStagedLoader(
                        label: "Finding places…",
                        stillTryingLabel: "Still looking up places…",
                        timeoutReason: "Couldn't load place names yet.",
                        style: .inline,
                        retryKey: "\(member.userId)-places",
                        onRetry: { Task { await vm.openMemberHistory(member) } }
                    )
                }
            }
            if hist.timeline == nil && !hist.segments.isEmpty {
                Text("Your Sanka server needs updating to group these into journeys with place names.")
                    .font(.sanka(.caption))
                    .foregroundStyle(SankaColors.batteryMedium)
            } else if !timeline.isEmpty {
                Text("\(journeys) \(journeys == 1 ? "journey" : "journeys") · \(stays) \(stays == 1 ? "place" : "places")"
                     + (hist.coveredDays > 0 ? " · last \(MemberHistoryResponse.daysLabel(hist.coveredDays))" : ""))
                    .font(.sanka(.caption))
                    .foregroundStyle(SankaColors.muted)
            }
        }
        .padding(.top, 4)
    }

    private func timeline(_ hist: MemberHistoryResponse, proxy: ScrollViewProxy) -> some View {
        JourneyTimelineView(
            history: hist,
            bubbles: vm.bubbles,
            selectedJourneyId: journey?.startedAt,
            replaySegments: vm.replay.segments,
            scrollProxy: proxy,
            onFocusEntry: { entry in
                withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) {
                    if entry.isJourney && entry.startedAt != vm.selectedJourneyId { vm.selectJourney(entry) } else { vm.focusTimelineEntry(entry) }
                }
            },
            onFocusSegment: { seg in
                vm.cameraTarget = CameraTarget(latitude: seg.centerLat, longitude: seg.centerLng, zoom: 15.5)
            }
        )
    }

    private func journeyStats(_ journey: TimelineEntryDto) -> some View {
        let segs = vm.selectedJourneySegments
        let dist = segs.reduce(0.0) { $0 + $1.distanceM }
        return HStack(spacing: 6) {
            compactStatChip(symbol: SankaColors.activitySymbol(journey.primaryActivity), value: SankaFormatting.distance(dist > 0 ? dist : journey.distanceM), color: SankaColors.activityColor(journey.primaryActivity))
            compactStatChip(symbol: "clock", value: SankaFormatting.duration(journey.durationSec), color: SankaColors.activityStationary)
            compactStatChip(symbol: "gauge.with.dots.needle.67percent", value: "max \(Self.maxKmh(segs)) km/h", color: SankaColors.activityRunning)
        }
    }

    // MARK: - Pieces

    private func notice(_ text: String, symbol: String = "info.circle.fill", tint: Color = SankaColors.muted) -> some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(tint)
            Text(text)
                .font(.sanka(.footnote))
                .foregroundStyle(SankaColors.muted)
                .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .padding(12)
        .background(SankaColors.bgElevated.opacity(0.6), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    /// Top speed across a journey's moving segments, in whole km/h.
    static func maxKmh(_ segments: [ActivitySegmentDto]) -> Int {
        let top = segments.filter { !$0.isStop }.map { max($0.maxSpeedMPS, $0.points.map(\.speedMPS).max() ?? 0) }.max() ?? 0
        return Int((top * 3.6).rounded())
    }

    private func compactStatChip(symbol: String, value: String, color: Color) -> some View {
        HStack(spacing: 5) {
            Image(systemName: symbol).font(.caption2.weight(.semibold)).foregroundStyle(color)
            Text(value).font(.sanka(.caption, weight: .semibold)).foregroundStyle(color).lineLimit(1)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 6)
        .padding(.horizontal, 6)
        .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(color.opacity(0.24), lineWidth: 1))
    }
}

/// Numbers for the member page, free of SwiftUI so they can be unit tested.
enum MemberPageMath {
    struct DayTotals: Equatable {
        var onFootM = 0.0
        var drivingM = 0.0
        var stops = 0
    }

    /// Distances and stops for one day (each segment counts on the day it started).
    static func dayTotals(_ segments: [ActivitySegmentDto], day: Date, calendar: Calendar) -> DayTotals {
        var t = DayTotals()
        for s in segments {
            guard let start = SankaFormatting.parseISO(s.startedAt), calendar.isDate(start, inSameDayAs: day) else { continue }
            if s.isStop {
                t.stops += 1
            } else {
                switch SankaColors.activityBucket(s.activityType) {
                case "driving": t.drivingM += s.distanceM
                case "walking", "running": t.onFootM += s.distanceM
                default: break
                }
            }
        }
        return t
    }

    /// When they arrived where they are now, if the history ends at a place they are still at.
    static func stillSince(_ history: MemberHistoryResponse?, now: Date) -> String? {
        guard let last = history?.timeline?.last, !last.isJourney,
              let end = SankaFormatting.parseISO(last.endedAt) else { return nil }
        return last.isOngoing || now.timeIntervalSince(end) < 20 * 60 ? last.startedAt : nil
    }

    /// What a near miss was: "180 m apart near Jollibee" or "Missed by 12 min at SM Aura".
    static func nearMissText(_ e: EncounterDto) -> String {
        let place = encounterPlaceName(e.place)
        if let apart = e.minutesApart, apart > 0 {
            return "Missed by \(apart) min" + (place.map { " at \($0)" } ?? "")
        }
        return "\(e.distanceM ?? 0) m apart" + (place.map { " near \($0)" } ?? "")
    }

    static func encounterPlaceName(_ place: PlaceDto?) -> String? {
        [place?.name, place?.area, place?.city].compactMap { $0 }.first { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
    }

    /// "today 3:10 PM", "yesterday", "Sat", then "Dec 3".
    static func encounterWhen(_ iso: String, now: Date, calendar: Calendar) -> String {
        guard let at = SankaFormatting.parseISO(iso) else { return "" }
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = calendar.timeZone
        if calendar.isDate(at, inSameDayAs: now) {
            f.dateFormat = "h:mm a"
            return "today \(f.string(from: at))"
        }
        let startOfToday = calendar.startOfDay(for: now)
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: startOfToday), at >= yesterday { return "yesterday" }
        if let week = calendar.date(byAdding: .day, value: -6, to: startOfToday), at >= week {
            f.dateFormat = "EEE"
            return f.string(from: at)
        }
        f.dateFormat = "MMM d"
        return f.string(from: at)
    }

    /// "Since 2:58 PM" today; "Since yesterday 2:58 PM", "Since Mon 2:58 PM", then "Since Dec 3".
    static func sinceLabel(_ iso: String, now: Date, calendar: Calendar) -> String {
        guard let at = SankaFormatting.parseISO(iso) else { return "Here now" }
        func format(_ pattern: String) -> String {
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_US_POSIX")
            f.timeZone = calendar.timeZone
            f.dateFormat = pattern
            return f.string(from: at)
        }
        let clock = format("h:mm a")
        if calendar.isDate(at, inSameDayAs: now) { return "Since \(clock)" }
        let startOfToday = calendar.startOfDay(for: now)
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: startOfToday), at >= yesterday {
            return "Since yesterday \(clock)"
        }
        if let week = calendar.date(byAdding: .day, value: -6, to: startOfToday), at >= week {
            return "Since \(format("EEE")) \(clock)"
        }
        return "Since \(format("MMM d"))"
    }
}/// Time-lapse replay controls for the selected journey. Only this view observes the replay clock,
/// so playback never re-renders the rest of the screen.
struct JourneyReplayCard: View {
    @ObservedObject var replay: JourneyReplayController
    var lockedTier: SankaPaidTier? = nil
    var disabledNotice: String? = nil
    var onUpgrade: (() -> Void)? = nil

    private static let clock: DateFormatter = {
        let f = DateFormatter()
        f.timeStyle = .short
        f.dateStyle = .none
        return f
    }()

    var body: some View {
        if let notice = disabledNotice {
            Button {
                SankaHaptics.tap()
                onUpgrade?()
            } label: {
                HStack(spacing: 10) {
                    Image(systemName: lockedTier != nil ? "lock.fill" : "clock")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background((lockedTier?.tint ?? SankaColors.muted), in: Circle())
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text("Route Replay")
                                .font(.sanka(.subheadline, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            if let tier = lockedTier {
                                SankaPaidBadge(tier: tier, compact: true)
                            }
                        }
                        Text(notice)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 4)
                    if onUpgrade != nil {
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(lockedTier?.tint ?? SankaColors.brandPrimary)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke((lockedTier?.tint ?? SankaColors.borderSubtle).opacity(0.35), lineWidth: 1))
            }
            .buttonStyle(.plain)
            .disabled(onUpgrade == nil)
        } else {
        let frame = replay.active ? replay.track?.frame(at: replay.progress, withTrail: false) : nil
        let done = !replay.playing && replay.progress >= 1
        let red = Color(hex: PhotoPinRenderer.pinCoralRedHex)
        HStack(spacing: 10) {
            Button {
                SankaHaptics.tap()
                replay.togglePlay()
            } label: {
                Image(systemName: replay.playing ? "pause.fill" : (done ? "arrow.counterclockwise" : "play.fill"))
                    .font(.headline.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(width: 42, height: 42)
                    .background(red, in: Circle())
                    .shadow(color: red.opacity(0.35), radius: 6, y: 2)
                    .contentTransition(.symbolEffect(.replace))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(replay.playing ? "Pause replay" : "Play replay")

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    if let frame {
                        ActivityStatusBadge(activityType: frame.activity, size: 18)
                        let kmh = Int((frame.speedMPS * 3.6).rounded())
                        Text(Self.clock.string(from: Date(timeIntervalSince1970: Double(frame.timeMs) / 1000)) + (kmh >= 2 ? " · \(kmh) km/h" : ""))
                            .font(.sanka(12.5, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                            .monospacedDigit()
                            .lineLimit(1)
                    } else {
                        Text("Replay this journey")
                            .font(.sanka(12.5, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                    }
                }
                Slider(value: Binding(get: { replay.progress }, set: { replay.seek($0) }), in: 0...1)
                    .tint(red)
                    .controlSize(.mini)
            }

            // Appears whenever manual zoom/scroll cancelled auto-follow; pressing it re-centers at 200 m radius and resumes following.
            if replay.active && !replay.follow {
                Button {
                    SankaHaptics.tick()
                    replay.enableFollow()
                } label: {
                    Image(systemName: "scope")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 34, height: 30)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Activate auto-follow")
                .transition(.scale.combined(with: .opacity))
            }

            Button {
                SankaHaptics.tick()
                replay.cycleSpeed()
            } label: {
                Text("\(Int(replay.speed))×")
                    .font(.sanka(12.5, weight: .bold))
                    .foregroundStyle(SankaColors.ink)
                    .frame(width: 38, height: 30)
                    .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Replay speed \(Int(replay.speed)) times")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 7)
        .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
        .animation(.spring(response: 0.3, dampingFraction: 0.85), value: replay.follow)
        }
    }
}

/// The history sheet while a replay plays: just the journey's name and the replay controls, so
/// the map has room to follow the dot. Pull it up (or tap Activities) for the full list.
/// Where the replay dot is ("At Home", "Near Jollibee · Katipunan Avenue"); slides to the next
/// place as the dot moves on.
private struct ReplayLocationLine: View {
    @ObservedObject var replay: JourneyReplayController
    let places: [JourneyPlace]
    let bubbles: [BubbleDto]
    let fallback: String

    private var location: String? {
        guard replay.active, let f = replay.track?.frame(at: replay.progress, withTrail: false) else { return nil }
        let place = TimelineLabels.journeyPlace(at: places, lat: f.lat, lng: f.lng, timeMs: f.timeMs)
        return TimelineLabels.replayLocation(place, latitude: f.lat, longitude: f.lng, bubbles: bubbles)
    }

    var body: some View {
        let label = location
        ZStack(alignment: .leading) {
            HStack(spacing: 3) {
                if label != nil {
                    Image(systemName: "mappin.circle.fill")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(Color(hex: PhotoPinRenderer.pinCoralRedHex))
                }
                Text(label ?? fallback)
                    .font(.sanka(12, weight: label == nil ? .regular : .medium))
                    .foregroundStyle(label == nil ? SankaColors.muted : SankaColors.ink)
                    .lineLimit(1)
            }
            .id(label ?? fallback)
            .transition(.asymmetric(insertion: .move(edge: .bottom).combined(with: .opacity),
                                    removal: .move(edge: .top).combined(with: .opacity)))
        }
        .clipped()
        .animation(.easeInOut(duration: 0.25), value: label)
    }
}

struct ReplayMiniPlayerView: View {
    let member: GroupMemberLiveDto
    @ObservedObject var vm: SankaViewModel
    let onExpand: () -> Void
    let onEnd: () -> Void

    private var title: String {
        guard let j = vm.selectedJourney else { return "Journey" }
        let start = TimelineLabels.placeLabel(j.startPlace, latitude: j.startLat, longitude: j.startLng, bubbles: vm.bubbles)
        let end = TimelineLabels.placeLabel(j.endPlace, latitude: j.endLat, longitude: j.endLng, bubbles: vm.bubbles)
        return TimelineLabels.journeyTitle(start: start, end: end, ongoing: j.isOngoing)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                MemberAvatarView(
                    displayName: member.displayName,
                    colorHex: member.avatarColor,
                    avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                    size: 32
                )
                VStack(alignment: .leading, spacing: 1) {
                    Text(title)
                        .font(.sanka(14.5, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                    ReplayLocationLine(
                        replay: vm.replay,
                        places: vm.journeyPlaces,
                        bubbles: vm.bubbles,
                        fallback: "Replaying \(member.displayName.split(separator: " ").first.map(String.init) ?? member.displayName)'s journey"
                    )
                }
                Spacer(minLength: 6)
                Button {
                    SankaHaptics.tap()
                    onExpand()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "chevron.up").font(.caption2.weight(.bold))
                        Text("Activities").font(.sanka(.footnote, weight: .semibold))
                    }
                    .foregroundStyle(SankaColors.brandPrimary)
                    .padding(.horizontal, 10)
                    .frame(height: 30)
                    .background(SankaColors.brandPrimary.opacity(0.12), in: Capsule())
                }
                .buttonStyle(.plain)
                Button {
                    SankaHaptics.tap()
                    onEnd()
                } label: {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SankaColors.muted)
                        .frame(width: 30, height: 30)
                        .background(SankaColors.bgElevated, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("End replay")
            }
            JourneyReplayCard(replay: vm.replay)
        }
        .padding(.horizontal, 14)
        .padding(.top, 2)
    }
}