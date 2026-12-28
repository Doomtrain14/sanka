import Combine
import SwiftUI

/// Map-first hub: the map fills the screen, controls float on glass, and people live in a draggable sheet
/// (peek avatar strip → list → path history). On iPad the people panel floats beside the map instead.
struct MapHubView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @State private var mapCenter: (Double, Double) = (14.5995, 120.9842)
    @State private var detent: SheetDetent = .peek
    @State private var dragTranslation: CGFloat = 0
    @State private var dragIsVertical: Bool?
    @State private var sheetBridge = MemberSheetBridge()
    /// A replay is playing: the sheet shrinks to a compact player so the map gets the screen.
    @State private var replayFocus = false
    @State private var openingMessage = false
    /// The tool rail folds while the map is moved by hand.
    @State private var railFolded = false
    /// Screen frames of the floating buttons, so off-screen indicators stay clear of them.
    @State private var railFrame: CGRect?
    @State private var locateFrame: CGRect?
    @State private var adminLongPress: MapPressAnchor?

    private struct MapPressAnchor: Equatable {
        let latitude: Double
        let longitude: Double
        /// Press coordinates in the full-screen MapLibre view space.
        let mapPoint: CGPoint
    }

    /// Computes a popup card center anchored near `anchor`, preferring above the finger and flipping
    /// below when near the top edge, clamped cleanly inside `containerSize`.
    static func clampedPopupCenter(
        anchor: CGPoint,
        containerSize: CGSize,
        menuSize: CGSize,
        topClearance: CGFloat = 68,
        bottomClearance: CGFloat = 110
    ) -> CGPoint {
        let margin: CGFloat = 14
        let halfW = menuSize.width / 2
        let halfH = menuSize.height / 2
        let gap: CGFloat = 22
        let minX = min(containerSize.width / 2, halfW + margin)
        let maxX = max(containerSize.width / 2, containerSize.width - halfW - margin)
        let x = min(max(anchor.x, minX), maxX)
        let minY = topClearance + halfH
        let maxY = max(minY, containerSize.height - bottomClearance - halfH)
        let preferredAbove = anchor.y - halfH - gap
        let preferredBelow = anchor.y + halfH + gap
        let y = preferredAbove >= minY ? min(preferredAbove, maxY) : min(max(preferredBelow, minY), maxY)
        return CGPoint(x: x, y: y)
    }

    private enum SheetDetent { case peek, mid, full }

    private struct SheetHeights {
        let peek: CGFloat
        let mid: CGFloat
        let full: CGFloat

        func value(for detent: SheetDetent) -> CGFloat {
            switch detent {
            case .peek: return peek
            case .mid: return mid
            case .full: return full
            }
        }
    }

    private let peekHeight: CGFloat = 172
    private let playerHeight: CGFloat = 142
    private let sheetSpring = Animation.spring(response: 0.34, dampingFraction: 0.92)


    private var selectedGroup: GroupDto? {
        vm.groups.first { $0.id == vm.selectedGroupId }
    }

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .topLeading) {
                if isTablet {
                    tabletLayout(geo)
                } else {
                    phoneLayout(geo)
                }
                if let press = adminLongPress {
                    adminMapPressPopup(press, geo: geo)
                        .transition(.opacity.combined(with: .scale(scale: 0.92)))
                        .zIndex(50)
                }
            }
            .animation(.spring(response: 0.24, dampingFraction: 0.86), value: adminLongPress)
        }
        .onChange(of: vm.historyMember?.userId) { _, newValue in
            let target: SheetDetent = newValue != nil ? .mid : .peek
            guard detent != target || replayFocus || dragTranslation != 0 else { return }
            withAnimation(sheetSpring) {
                replayFocus = false
                detent = target
                dragTranslation = 0
            }
        }
        .onChange(of: vm.selectedJourneyId) { _, id in
            if id == nil && replayFocus {
                withAnimation(sheetSpring) { replayFocus = false }
            }
            // Picking a journey with the sheet pulled up brings it down so the route shows on the map.
            if id != nil && !replayFocus && detent == .full {
                withAnimation(sheetSpring) {
                    detent = .mid
                    dragTranslation = 0
                }
            }
        }
        .onChange(of: replayFocus) { _, on in
            vm.mapImmersive = on
        }
        .onChange(of: vm.mapUserMoving) { _, moving in
            if moving {
                withAnimation(sheetSpring) { railFolded = true }
            } else if railFolded {
                // Bring the tools back once the map has settled for a moment.
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
                    guard !vm.mapUserMoving else { return }
                    withAnimation(sheetSpring) { railFolded = false }
                }
            }
        }
        .onReceive(vm.replay.$playing.removeDuplicates()) { playing in
            guard !isTablet else { return }
            if playing {
                guard vm.selectedJourneyId != nil, !replayFocus else { return }
                withAnimation(sheetSpring) {
                    replayFocus = true
                    detent = .peek
                    dragTranslation = 0
                }
            } else if replayFocus && vm.replay.progress >= 1 {
                // Finished: bring the journey's activities back after a beat.
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.9) {
                    guard replayFocus, !vm.replay.playing else { return }
                    exitReplayFocus()
                    reframeJourney()
                }
            }
        }
        .onAppear {
            vm.promptWhenInUseOnMapIfNeeded()
        }
        .onDisappear {
            vm.mapImmersive = false
            adminLongPress = nil
        }
    }

    @ViewBuilder
    private func adminMapPressPopup(_ press: MapPressAnchor, geo: GeometryProxy) -> some View {
        let safe = geo.safeAreaInsets
        let anchor = CGPoint(
            x: press.mapPoint.x - safe.leading,
            y: press.mapPoint.y - safe.top
        )
        let menuSize = CGSize(width: 242, height: 108)
        let center = Self.clampedPopupCenter(
            anchor: anchor,
            containerSize: geo.size,
            menuSize: menuSize,
            topClearance: 68,
            bottomClearance: isTablet ? 24 : 112
        )
        ZStack(alignment: .topLeading) {
            Color.black.opacity(0.08)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture { adminLongPress = nil }

            // Glowing pin beacon exactly under the user's press point
            ZStack {
                Circle()
                    .fill(SankaColors.brandPrimary.opacity(0.24))
                    .frame(width: 34, height: 34)
                Circle()
                    .fill(SankaColors.brandPrimary)
                    .frame(width: 14, height: 14)
                    .overlay(Circle().stroke(.white, lineWidth: 2.5))
                    .shadow(color: .black.opacity(0.28), radius: 4, y: 2)
            }
            .position(anchor)
            .allowsHitTesting(false)

            // Floating Liquid Glass action menu anchored at the press spot
            VStack(spacing: 0) {
                Button {
                    SankaHaptics.tap()
                    let lat = press.latitude
                    let lng = press.longitude
                    adminLongPress = nil
                    vm.startBubbleStudio(
                        lat: lat,
                        lng: lng,
                        scope: vm.selectedGroupId != nil ? "group" : "personal",
                        groupId: vm.selectedGroupId
                    )
                } label: {
                    HStack(spacing: 11) {
                        Image(systemName: "dot.radiowaves.left.and.right")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .frame(width: 24)
                        Text("Create Place Alert Here")
                            .font(.sanka(.subheadline, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 14)
                    .frame(height: 48)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                Divider().padding(.leading, 46)

                Button {
                    SankaHaptics.tap()
                    let lat = press.latitude
                    let lng = press.longitude
                    adminLongPress = nil
                    vm.startFakeLocationPicker(lat: lat, lng: lng)
                } label: {
                    HStack(spacing: 11) {
                        Image(systemName: "mappin.and.ellipse")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .frame(width: 24)
                        Text("Set Fake Location Here")
                            .font(.sanka(.subheadline, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 14)
                    .frame(height: 48)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            .frame(width: menuSize.width)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(Color.primary.opacity(colorScheme == .dark ? 0.22 : 0.14), lineWidth: 1)
            )
            .shadow(color: .black.opacity(colorScheme == .dark ? 0.45 : 0.20), radius: 16, y: 8)
            .position(center)
        }
    }

    private func exitReplayFocus() {
        withAnimation(sheetSpring) {
            replayFocus = false
            detent = .mid
            dragTranslation = 0
        }
    }

    /** After a replay the camera is wherever the dot ended; frame the whole journey again. */
    private func reframeJourney() {
        if let journey = vm.selectedJourney { vm.focusTimelineEntry(journey) }
    }

    // MARK: - Phone

    private func heights(_ size: CGSize) -> SheetHeights {
        let peek = replayFocus ? playerHeight : peekHeight
        let full = max(peek + 2, size.height - 70)
        // A member's page opens half way: the map still shows them, their info fills the sheet.
        let ratio: CGFloat = vm.historyMember != nil ? 0.50 : 0.46
        let mid = min(max(size.height * ratio, peek + 1), full - 1)
        return SheetHeights(peek: peek, mid: mid, full: full)
    }

    private func phoneLayout(_ geo: GeometryProxy) -> some View {
        let safe = geo.safeAreaInsets
        let hts = heights(geo.size)
        let height = min(max(hts.value(for: detent) - dragTranslation, hts.peek), hts.full)
        let sheetTopOffset = hts.full - height
        let expanded = height > hts.peek + 56
        // Pulled up past half way, the sheet nears the top bar: the buttons riding on it step aside.
        let sheetHigh = height > hts.mid + 40
        let inHistory = vm.historyMember != nil
        let narrowRail = !sheetHigh && messageMember != nil && geo.size.height - height < 326

        // The map not covered by floating UI, in the map's full-screen coordinates.
        let mapTop = safe.top + 60
        let mapBottom = geo.size.height + safe.top - height
        let visible = CGRect(x: 0, y: mapTop, width: geo.size.width + safe.leading + safe.trailing, height: max(0, mapBottom - mapTop))
        let replayCompact = replayFocus || vm.replay.isInIntro
        // Cap map insets at .mid so expanding .mid -> .full doesn't trigger MapLibreView.updateUIView mid-animation.
        let targetSheetBottom = replayCompact ? playerHeight : min(hts.value(for: detent), hts.mid)
        let targetSafeBottom = replayCompact ? min(safe.bottom, 36) : safe.bottom
        let settledBottomInset = max(0, hts.full - hts.value(for: detent))
        // Keep the last journey/member row comfortably clear of the floating Liquid Glass tab bar.
        let tabBarClearance = max(safe.bottom, 88) + 24

        return ZStack(alignment: .top) {
            mapLayer(insets: UIEdgeInsets(top: safe.top + 64, left: 0, bottom: targetSheetBottom + targetSafeBottom, right: 0), topInset: safe.top)
                .ignoresSafeArea()

            if !inHistory {
                offscreenIndicators(visible: visible)
            }

            VStack(spacing: 10) {
                HStack(spacing: 8) {
                    groupSwitcher(elevated: true)
                    Spacer(minLength: 0)
                    statusPill
                }
                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                HStack {
                    Spacer()
                    controlRail
                        .padding(.trailing, narrowRail ? 58 : 0)
                        .animation(sheetSpring, value: narrowRail)
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 6)

            // Sheet and floating actions translate together as a fixed-height GPU layer:
            // UIScrollView bounds and sheet shadows never resize during expand/collapse/drag.
            VStack(spacing: 10) {
                HStack(alignment: .bottom) {
                    if inHistory && vm.selectedJourney != nil {
                        activityLegend
                            .opacity(sheetHigh ? 0 : 1)
                            .offset(y: sheetHigh ? 8 : 0)
                            .allowsHitTesting(!sheetHigh)
                            .transition(.opacity.combined(with: .move(edge: .bottom)))
                    }
                    Spacer()
                    mapActions
                        .opacity(sheetHigh ? 0 : 1)
                        .scaleEffect(sheetHigh ? 0.85 : 1)
                        .allowsHitTesting(!sheetHigh)
                }
                .padding(.horizontal, 12)
                .zIndex(1)
                .animation(sheetSpring, value: sheetHigh)
                .animation(sheetSpring, value: inHistory)

                peopleSheet(expanded: expanded, hts: hts, listBottomInset: settledBottomInset + tabBarClearance, memberBottomClearance: tabBarClearance)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .offset(y: sheetTopOffset)
        }
    }

    private func peopleSheet(expanded: Bool, hts: SheetHeights, listBottomInset: CGFloat, memberBottomClearance: CGFloat) -> some View {
        // Keep the non-observed sheet bridge in sync without changing any MemberPageView stored properties.
        sheetBridge.isExpanded = detent == .full
        sheetBridge.isDraggingSheet = abs(dragTranslation) > 1
        sheetBridge.onExpand = {
            guard detent != .full else { return }
            withAnimation(sheetSpring) {
                detent = .full
                dragTranslation = 0
            }
            SankaHaptics.tick()
        }
        sheetBridge.onCollapseToMid = {
            guard detent == .full else { return }
            withAnimation(sheetSpring) {
                detent = .mid
                dragTranslation = 0
            }
            SankaHaptics.tick()
        }
        sheetBridge.onHeaderDragChanged = { value in handleSheetDragChanged(value) }
        sheetBridge.onHeaderDragEnded = { value in handleSheetDragEnded(value, hts: hts) }

        return VStack(spacing: 0) {
            VStack(spacing: 0) {
                sheetHandle(hts: hts)
                if vm.historyMember == nil {
                    sheetHeader(expanded: expanded, collapsible: true)
                    if !expanded {
                        if vm.groups.isEmpty {
                            emptyGroupsCTA
                        } else {
                            memberStrip
                                .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                        }
                    }
                }
            }
            .contentShape(Rectangle())
            .simultaneousGesture(sheetDrag(hts: hts))

            if let member = vm.historyMember {
                if replayFocus {
                    ReplayMiniPlayerView(member: member, vm: vm, onExpand: exitReplayFocus, onEnd: {
                        vm.replay.stop()
                        exitReplayFocus()
                        reframeJourney()
                    })
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
                } else {
                    MemberPageView(
                        member: vm.displayMembers.first { $0.userId == member.userId } ?? member,
                        vm: vm,
                        sheetBridge: sheetBridge,
                        bottomClearance: memberBottomClearance
                    )
                    .transition(.opacity)
                }
            } else if expanded && !vm.groups.isEmpty {
                memberList(bottomInset: listBottomInset)
                    .transition(.opacity)
            }
            Spacer(minLength: 0)
        }
        .frame(height: hts.full, alignment: .top)
        .frame(maxWidth: .infinity)
        // Clipping alone doesn't keep the member page's hit area off the floating actions.
        .contentShape(Rectangle())
        .clipped()
        .background(
            UnevenRoundedRectangle(topLeadingRadius: 26, topTrailingRadius: 26, style: .continuous)
                .fill(SankaColors.bgSurface)
                .overlay(
                    UnevenRoundedRectangle(topLeadingRadius: 26, topTrailingRadius: 26, style: .continuous)
                        .fill(
                            LinearGradient(
                                colors: [SankaColors.brandPrimary.opacity(colorScheme == .dark ? 0.12 : 0.05), .clear],
                                startPoint: .top,
                                endPoint: UnitPoint(x: 0.5, y: 0.12)
                            )
                        )
                )
                .overlay(
                    UnevenRoundedRectangle(topLeadingRadius: 26, topTrailingRadius: 26, style: .continuous)
                        .stroke(
                            LinearGradient(
                                colors: [SankaColors.brandPrimary.opacity(colorScheme == .dark ? 0.36 : 0.24), SankaColors.borderSubtle],
                                startPoint: .top,
                                endPoint: UnitPoint(x: 0.5, y: 0.20)
                            ),
                            lineWidth: 1
                        )
                )
                .shadow(color: .black.opacity(colorScheme == .dark ? 0.40 : 0.14), radius: 18, y: -2)
                .ignoresSafeArea(edges: .bottom)
        )
    }

    private func sheetHandle(hts: SheetHeights) -> some View {
        Capsule()
            .fill(SankaColors.brandPrimary.opacity(0.38))
            .frame(width: 40, height: 5)
            .padding(.top, 9)
            .padding(.bottom, 8)
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
            .onTapGesture { toggleSheet() }
    }

    private func handleSheetDragChanged(_ value: DragGesture.Value) {
        if dragIsVertical == nil {
            dragIsVertical = abs(value.translation.height) > abs(value.translation.width)
        }
        guard dragIsVertical == true else { return }
        dragTranslation = value.translation.height
    }

    private func handleSheetDragEnded(_ value: DragGesture.Value, hts: SheetHeights) {
        defer { dragIsVertical = nil }
        guard dragIsVertical == true else { return }
        let projected = hts.value(for: detent) - value.predictedEndTranslation.height
        let options: [(SheetDetent, CGFloat)] = [(.peek, hts.peek), (.mid, hts.mid), (.full, hts.full)]
        let next = options.min { abs($0.1 - projected) < abs($1.1 - projected) }?.0 ?? .peek
        withAnimation(sheetSpring) {
            // Pulling the compact player up shows the activities again (the replay keeps going).
            if replayFocus && next != .peek { replayFocus = false }
            detent = next
            dragTranslation = 0
        }
        SankaHaptics.tick()
    }

    private func sheetDrag(hts: SheetHeights) -> some Gesture {
        DragGesture(minimumDistance: 5, coordinateSpace: .global)
            .onChanged { handleSheetDragChanged($0) }
            .onEnded { handleSheetDragEnded($0, hts: hts) }
    }

    private func toggleSheet() {
        SankaHaptics.tap()
        if replayFocus {
            exitReplayFocus()
            return
        }
        withAnimation(sheetSpring) {
            detent = detent == .peek ? .mid : .peek
            dragTranslation = 0
        }
    }

    /// Tapping someone (avatar, pin or edge chip) opens their page and takes the map to them.
    private func focus(_ member: GroupMemberLiveDto) {
        SankaHaptics.tap()
        if member.location != nil {
            vm.focusOnMember(member)
        }
        withAnimation(sheetSpring) {
            replayFocus = false
            detent = .mid
            dragTranslation = 0
            vm.historyMember = member
        }
        Task { await vm.openMemberHistory(member, moveCamera: false) }
    }

    // MARK: - Tablet

    private func tabletLayout(_ geo: GeometryProxy) -> some View {
        let panelWidth: CGFloat = vm.historyMember != nil ? 420 : 372
        let safe = geo.safeAreaInsets
        let visible = CGRect(x: panelWidth + 32, y: safe.top + 8,
                             width: max(0, geo.size.width + safe.leading + safe.trailing - panelWidth - 32),
                             height: max(0, geo.size.height - 16))
        return ZStack(alignment: .topLeading) {
            mapLayer(insets: UIEdgeInsets(top: 24, left: panelWidth + 32, bottom: 24, right: 72), topInset: 0)
                .ignoresSafeArea()

            if vm.historyMember == nil {
                offscreenIndicators(visible: visible)
            }

            VStack(spacing: 0) {
                if let member = vm.historyMember {
                    MemberPageView(member: vm.displayMembers.first { $0.userId == member.userId } ?? member, vm: vm)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                } else {
                    groupSwitcher(elevated: false)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 12)
                        .padding(.top, 12)
                    sheetHeader(expanded: true, collapsible: false)
                    if vm.groups.isEmpty {
                        emptyGroupsCTA
                    } else {
                        memberList(bottomInset: 0)
                    }
                    Spacer(minLength: 0)
                }
            }
            .frame(width: panelWidth)
            .frame(maxHeight: .infinity, alignment: .top)
            .background(
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .fill(SankaColors.bgSurface)
                    .shadow(color: .black.opacity(colorScheme == .dark ? 0.40 : 0.14), radius: 18, y: 4)
            )
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
            .padding(16)

            VStack(alignment: .trailing, spacing: 10) {
                statusPill
                controlRail
                Spacer()
                if vm.historyMember != nil && vm.selectedJourney != nil {
                    activityLegend
                }
                mapActions
            }
            .frame(maxWidth: .infinity, alignment: .trailing)
            .padding(16)
        }
        .animation(sheetSpring, value: vm.historyMember?.userId)
    }

    // MARK: - Map

    private func mapLayer(insets: UIEdgeInsets, topInset: CGFloat) -> some View {
        MapLibreView(
            serverURL: vm.serverURL,
            currentUserId: vm.currentUser?.id,
            members: vm.displayMembers,
            bubbles: vm.bubbles,
            showBubbles: vm.showBubblesOnMap,
            historySegments: vm.historyResponse?.segments ?? [],
            bubbleDraft: nil,
            cameraTarget: vm.cameraTarget,
            isDark: colorScheme == .dark,
            onCameraIdleCenter: { lat, lng in mapCenter = (lat, lng) },
            cameraInsets: insets,
            attributionMargins: CGPoint(x: 14, y: isTablet ? 16 : 62),
            onMemberTap: { uid in
                if let member = vm.displayMembers.first(where: { $0.userId == uid }) {
                    focus(member)
                }
            },
            onMapLongPressAt: { lat, lng, screenPt in
                guard vm.historyMember == nil else { return }
                SankaHaptics.medium()
                if vm.currentUser?.role == "admin" {
                    adminLongPress = MapPressAnchor(latitude: lat, longitude: lng, mapPoint: screenPt)
                } else {
                    vm.startBubbleStudio(
                        lat: lat,
                        lng: lng,
                        scope: vm.selectedGroupId != nil ? "group" : "personal",
                        groupId: vm.selectedGroupId
                    )
                }
            },
            showBubbleRadius: vm.showBubbleRadius,
            // Routes show only for a picked journey; a member's page alone keeps the map clear.
            highlightedSegments: vm.selectedJourney.map { Set($0.segments) } ?? [],
            replay: vm.replay,
            replayMember: vm.historyMember.map { h in vm.displayMembers.first { $0.userId == h.userId } ?? h },
            viewport: vm.mapViewport,
            onUserMoving: { moving in vm.setMapUserMoving(moving) }
        )
    }

    /// Photo chips on the map's edge for people whose pins are off screen; tap to go to them.
    private func offscreenIndicators(visible: CGRect) -> some View {
        OffscreenIndicatorsView(
            viewport: vm.mapViewport,
            members: vm.displayMembers,
            serverURL: vm.serverURL,
            selfId: vm.currentUser?.id,
            visible: visible,
            avoid: [railFrame, locateFrame].compactMap { $0 },
            onTap: { people in
                if people.count == 1 {
                    focus(people[0])
                } else {
                    SankaHaptics.tap()
                    vm.fitMembers(people)
                }
            }
        )
        .ignoresSafeArea()
    }

    // MARK: - Floating controls

    private func groupSwitcher(elevated: Bool) -> some View {
        let live = vm.displayMembers.filter { $0.sharingVisible && $0.location != nil }.count
        let accent = selectedGroup.map { Color(hex: $0.accentColor) } ?? SankaColors.brandPrimary
        let label = HStack(spacing: 9) {
            Image(systemName: selectedGroup.map { SankaIconCatalog.groupSymbol($0.icon) } ?? "person.2.badge.plus")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .background(accent, in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(selectedGroup?.name ?? "Create or join a group")
                    .font(.sanka(.subheadline, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                    .lineLimit(1)
                Text(selectedGroup != nil ? "\(live) live · \(vm.displayMembers.count) members" : "Private circles only")
                    .font(.sanka(.caption2))
                    .foregroundStyle(SankaColors.muted)
                    .lineLimit(1)
            }
            Image(systemName: vm.groups.isEmpty ? "chevron.right" : "chevron.up.chevron.down")
                .font(.caption2.weight(.bold))
                .foregroundStyle(SankaColors.muted)
        }
        .padding(.leading, 6)
        .padding(.trailing, 12)
        .padding(.vertical, 6)

        return Group {
            if vm.groups.isEmpty {
                Button {
                    SankaHaptics.tap()
                    vm.activeTab = .groups
                } label: {
                    glassOrFlat(label, elevated: elevated)
                }
                .buttonStyle(.plain)
            } else {
                Menu {
                    ForEach(vm.groups) { g in
                        Button {
                            SankaHaptics.tick()
                            vm.selectGroup(g.id)
                        } label: {
                            Label(g.name, systemImage: g.id == vm.selectedGroupId ? "checkmark" : SankaIconCatalog.groupSymbol(g.icon))
                        }
                    }
                    Divider()
                    Button {
                        vm.locationTracker.requestOneShotFix()
                        if let gid = vm.selectedGroupId {
                            Task { await vm.loadGroupLive(gid, trigger: .manual) }
                        }
                    } label: {
                        Label("Refresh locations", systemImage: "arrow.clockwise")
                    }
                    Button {
                        vm.activeTab = .groups
                    } label: {
                        Label("Manage groups", systemImage: "slider.horizontal.3")
                    }
                } label: {
                    glassOrFlat(label, elevated: elevated)
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func glassOrFlat<V: View>(_ content: V, elevated: Bool) -> some View {
        if elevated {
            content.sankaGlass(Capsule(), interactive: true)
        } else {
            content.background(SankaColors.bgElevated, in: Capsule())
        }
    }

    /// Unified sharing status & menu: shows the exact effective state (including live timed pause
    /// countdowns) and clearly distinguishes Global Visibility (overrides all groups) from This Phone's GPS.
    @ViewBuilder
    private var statusPill: some View {
        let hasTimer = vm.currentUser?.sharingPausedUntil != nil
        if hasTimer {
            TimelineView(.periodic(from: .now, by: 1)) { ctx in
                statusPillBody(now: ctx.date)
            }
        } else {
            statusPillBody(now: Date())
        }
    }

    @ViewBuilder
    private func statusPillBody(now: Date) -> some View {
        let eff = SharingStatusHelper.resolve(
            user: vm.currentUser,
            trackingEnabled: vm.trackingEnabled,
            groups: vm.groups,
            now: now
        )
        let paused = eff.isGloballyPaused
        let summary = SharingStatusHelper.statusSummary(for: eff)
        let needsAttention = vm.trackingEnabled && !paused && (vm.needsAlwaysLocation || vm.locationAccessDenied || vm.preciseLocationOff)

        Menu {
            Section(summary.title) {
                Text(summary.detail)
            }

            if vm.locationAccessDenied || vm.needsAlwaysLocation {
                Button {
                    vm.requestAlwaysOrOpenSettings()
                } label: {
                    Label(vm.canPromptForAlwaysInApp && !vm.locationAccessDenied
                          ? "Allow \"Always\" location…"
                          : "Set Location to \"Always\" in Settings…",
                          systemImage: "exclamationmark.triangle")
                }
            } else if vm.preciseLocationOff {
                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                } label: {
                    Label("Turn on Precise Location in Settings…", systemImage: "location.slash")
                }
            }

            Section("Visibility (all groups)") {
                if paused {
                    Button {
                        Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 0) }
                    } label: {
                        Label("Resume sharing now", systemImage: "eye")
                    }
                } else {
                    Button {
                        Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 60) }
                    } label: {
                        Label("Pause for 1 hour", systemImage: "timer")
                    }
                    Button {
                        Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 240) }
                    } label: {
                        Label("Pause for 4 hours", systemImage: "timer")
                    }
                    Button {
                        Task { await vm.updateGlobalSharing(enabled: false, pauseMinutes: nil) }
                    } label: {
                        Label("Pause until I resume", systemImage: "eye.slash")
                    }
                }
            }

            Section("This phone's GPS") {
                if vm.trackingEnabled {
                    Button {
                        vm.locateMe()
                    } label: {
                        Label("Center on me", systemImage: "location.fill")
                    }
                    Button(role: .destructive) {
                        SankaHaptics.tap()
                        vm.setTrackingEnabled(false)
                    } label: {
                        Label("Turn off GPS on this phone", systemImage: "location.slash")
                    }
                } else {
                    Button {
                        SankaHaptics.tap()
                        vm.requestStartSharing()
                    } label: {
                        Label("Turn on GPS on this phone", systemImage: "location.fill")
                    }
                }
            }
        } label: {
            statusPillLabel(eff: eff, needsAttention: needsAttention)
        }
        .buttonStyle(.plain)
    }

    private func statusPillLabel(eff: SharingEffectiveState, needsAttention: Bool) -> some View {
        let paused = eff.isGloballyPaused
        return HStack(spacing: 7) {
            switch eff {
            case .pausedIndefinitely:
                Image(systemName: "eye.slash.fill")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.white)
            case .pausedTemporarily:
                Image(systemName: "timer")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.white)
            case .gpsOff:
                Image(systemName: "location.slash.fill")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SankaColors.batteryMedium)
            case .noGroupsEnabled:
                Image(systemName: "person.2.slash.fill")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SankaColors.muted)
            case .sharingLive:
                PulsingLiveDotView(color: needsAttention ? SankaColors.batteryMedium : SankaColors.activityWalking, size: 7)
            }
            Text(SharingStatusHelper.mapPillTitle(for: eff))
                .font(.sanka(.footnote, weight: .semibold))
                .foregroundStyle(paused ? .white : SankaColors.ink)
                .monospacedDigit()
            Image(systemName: "chevron.down")
                .font(.caption2.weight(.bold))
                .foregroundStyle(paused ? .white : SankaColors.muted)
        }
        .padding(.horizontal, 14)
        .frame(height: 46)
        .background(paused ? SankaColors.ghostViolet : Color.clear, in: Capsule())
        .sankaGlass(Capsule(), interactive: true)
    }

    private var controlRail: some View {
        VStack(spacing: 0) {
            if railFolded {
                // Folded while the map is being moved: one small button brings the tools back.
                railButton(systemName: "square.3.layers.3d", active: false) {
                    withAnimation(sheetSpring) { railFolded = false }
                }
                .accessibilityLabel("Show map tools")
                .transition(.opacity)
            } else {
                railButton(systemName: "dot.radiowaves.left.and.right", active: vm.showBubblesOnMap) {
                    vm.showBubblesOnMap.toggle()
                }
                if vm.showBubblesOnMap {
                    railButton(systemName: vm.showBubbleRadius ? "circle.dashed.inset.filled" : "circle.dashed", active: vm.showBubbleRadius) {
                        vm.toggleBubbleRadius()
                    }
                    .accessibilityLabel(vm.showBubbleRadius ? "Hide place alert circles" : "Show place alert circles")
                    .transition(.scale.combined(with: .opacity))
                }
                Divider().frame(width: 26)
                railButton(systemName: "mappin.and.ellipse", active: false) {
                    vm.startBubbleStudio(lat: mapCenter.0, lng: mapCenter.1)
                }
            }
        }
        .sankaGlass(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .animation(sheetSpring, value: vm.showBubblesOnMap)
        .animation(sheetSpring, value: railFolded)
        .reportGlobalFrame { railFrame = $0 }
    }

    private func railButton(systemName: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button {
            SankaHaptics.tap()
            action()
        } label: {
            Image(systemName: systemName)
                .font(.body.weight(.semibold))
                .foregroundStyle(active ? SankaColors.brandPrimary : SankaColors.ink)
                .frame(width: 34, height: 34)
                .background(active ? SankaColors.brandPrimary.opacity(0.16) : Color.clear, in: Circle())
                .frame(width: 46, height: 46)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var messageMember: GroupMemberLiveDto? {
        guard !replayFocus, let member = vm.historyMember, member.userId != vm.currentUser?.id else { return nil }
        return member
    }

    private var mapActions: some View {
        VStack(alignment: .trailing, spacing: 10) {
            if let member = messageMember {
                HStack(spacing: 8) {
                    if openingMessage {
                        SankaStagedLoader(
                            label: "Opening chat…",
                            stillTryingLabel: "Still trying…",
                            timeoutReason: "Couldn't open chat.",
                            style: .inline,
                            retryKey: member.userId,
                            onRetry: {
                                openingMessage = false
                                Task {
                                    openingMessage = true
                                    await vm.openChatWith(userId: member.userId)
                                    openingMessage = false
                                }
                            }
                        )
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .sankaGlass(Capsule())
                        .transition(.move(edge: .trailing).combined(with: .opacity))
                    }
                    Button {
                        SankaHaptics.tap()
                        openingMessage = true
                        Task {
                            await vm.openChatWith(userId: member.userId)
                            openingMessage = false
                        }
                    } label: {
                        Image(systemName: "bubble.left.fill")
                            .font(.headline)
                            .foregroundStyle(SankaColors.brandPrimary)
                            .opacity(openingMessage ? 0.45 : 1)
                            .frame(width: 48, height: 48)
                            .contentShape(Circle())
                            .sankaGlass(Circle(), interactive: true)
                    }
                    .buttonStyle(.plain)
                    .disabled(openingMessage)
                    .accessibilityLabel(openingMessage ? "Opening chat with \(member.displayName)" : "Message \(member.displayName)")
                }
                .transition(.scale.combined(with: .opacity))
            }
            locateButton
        }
    }

    /// Centers on you; tapped again (before the map is moved) it zooms out to everyone in the
    /// group, so it always does something visible. The icon shows what the next tap does.
    private var locateButton: some View {
        Button {
            SankaHaptics.tap()
            if vm.centeredOnMe {
                vm.showEveryone()
            } else {
                vm.locateMe()
            }
        } label: {
            Image(systemName: vm.centeredOnMe ? "person.3.fill" : "location.fill")
                .font(vm.centeredOnMe ? .subheadline.weight(.semibold) : .headline)
                .contentTransition(.symbolEffect(.replace))
                .foregroundStyle(vm.centeredOnMe || vm.ownLocation != nil ? SankaColors.brandPrimary : SankaColors.ink)
                .frame(width: 48, height: 48)
                .sankaGlass(Circle(), interactive: true)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(vm.centeredOnMe ? "Show everyone" : "Center on me")
        .reportGlobalFrame { locateFrame = $0 }
    }

    private var activityLegend: some View {
        HStack(spacing: 9) {
            legendItem("Walk", "walking")
            legendItem("Run", "running")
            legendItem("Drive", "driving")
            legendItem("Stop", "stationary")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .sankaGlass(Capsule())
    }

    private func legendItem(_ title: String, _ activity: String) -> some View {
        HStack(spacing: 4) {
            ActivityStatusBadge(activityType: activity, size: 18)
            Text(title).font(.sanka(.caption, weight: .semibold))
        }
    }

    // MARK: - People

    private func sheetHeader(expanded: Bool, collapsible: Bool) -> some View {
        let live = vm.displayMembers.filter { $0.sharingVisible && $0.location != nil }.count
        return HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 7) {
                    Text(selectedGroup.map { "People in \($0.name)" } ?? "Your people")
                        .font(.sanka(.headline, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                    if selectedGroup != nil && live > 0 {
                        Text("\(live) live")
                            .font(.sanka(.caption2, weight: .bold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(SankaColors.brandPrimary.opacity(0.13), in: Capsule())
                    }
                }
                Text(selectedGroup != nil ? "\(live) of \(vm.displayMembers.count) on map · tap to locate" : "Join a private group to see friends")
                    .font(.sanka(.caption))
                    .foregroundStyle(SankaColors.muted)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            if collapsible && !vm.groups.isEmpty {
                Button {
                    toggleSheet()
                } label: {
                    Image(systemName: expanded ? "chevron.down" : "chevron.up")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 36, height: 36)
                        .background(SankaColors.brandPrimary.opacity(0.12), in: Circle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 18)
        .padding(.top, 2)
        .padding(.bottom, 6)
    }

    private var emptyGroupsCTA: some View {
        Button {
            vm.activeTab = .groups
        } label: {
            Label("Create or Join a Private Group", systemImage: "person.badge.plus")
        }
        .buttonStyle(SankaPrimaryButtonStyle())
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    private var canInvite: Bool {
        guard let g = selectedGroup else { return false }
        return g.myRole == "owner" || g.myRole == "admin"
    }

    private var memberStrip: some View {
        Group {
            if vm.displayMembers.isEmpty && (vm.isLoadingGroupLive || vm.groupLiveError != nil) {
                SankaStagedLoader(
                    label: "Loading group…",
                    timeoutReason: "Couldn't load your group's locations right now.",
                    explicitError: vm.groupLiveError,
                    style: .inline,
                    retryKey: vm.selectedGroupId ?? "map",
                    onRetry: {
                        if let gid = vm.selectedGroupId {
                            Task { await vm.loadGroupLive(gid, trigger: .manual) }
                        }
                    }
                )
                .padding(.horizontal, 18)
                .padding(.vertical, 12)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 4) {
                        ForEach(vm.displayMembers) { member in
                            Button {
                                focus(member)
                            } label: {
                                MemberStripChip(
                                    member: member,
                                    checking: vm.checkingMembers[member.userId] != nil && !vm.timedOutMemberChecks.contains(member.userId),
                                    timedOut: vm.timedOutMemberChecks.contains(member.userId),
                                    isSelf: member.userId == vm.currentUser?.id,
                                    focused: member.userId == vm.historyMember?.userId,
                                    serverURL: vm.serverURL
                                )
                            }
                            .buttonStyle(.plain)
                        }
                        if canInvite {
                            Button {
                                SankaHaptics.tap()
                                vm.activeTab = .groups
                            } label: {
                                VStack(spacing: 3) {
                                    Image(systemName: "person.badge.plus")
                                        .font(.title3.weight(.semibold))
                                        .foregroundStyle(SankaColors.brandPrimary)
                                        .frame(width: 48, height: 48)
                                        .background(SankaColors.brandPrimary.opacity(0.14), in: Circle())
                                        .overlay(Circle().stroke(SankaColors.brandPrimary.opacity(0.45), lineWidth: 1.5))
                                        .frame(width: 56, height: 56)
                                    Text("Invite")
                                        .font(.sanka(.footnote, weight: .semibold))
                                        .foregroundStyle(SankaColors.brandPrimary)
                                    Text(" ").font(.sanka(.caption2))
                                }
                                .frame(width: 72)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 2)
                }
            }
        }
    }

    private func memberList(bottomInset: CGFloat = 0) -> some View {
        ScrollView {
            LazyVStack(spacing: 6) {
                if vm.displayMembers.isEmpty && (vm.isLoadingGroupLive || vm.groupLiveError != nil) {
                    SankaStagedLoader(
                        label: "Loading group members…",
                        timeoutReason: "Couldn't load your group's locations right now.",
                        explicitError: vm.groupLiveError,
                        style: .centered,
                        retryKey: vm.selectedGroupId ?? "list",
                        onRetry: {
                            if let gid = vm.selectedGroupId {
                                Task { await vm.loadGroupLive(gid, trigger: .manual) }
                            }
                        }
                    )
                } else {
                    ForEach(vm.displayMembers) { member in
                        MemberListRow(
                            member: member,
                            checking: vm.checkingMembers[member.userId] != nil,
                            timedOut: vm.timedOutMemberChecks.contains(member.userId),
                            isSelf: member.userId == vm.currentUser?.id,
                            selfTrackingEnabled: vm.trackingEnabled,
                            selfPermissionDenied: vm.locationAccessDenied,
                            selfGloballyPaused: SharingStatusHelper.resolve(user: vm.currentUser, trackingEnabled: vm.trackingEnabled, groups: vm.groups).isGloballyPaused,
                            focused: member.userId == vm.historyMember?.userId,
                            serverURL: vm.serverURL,
                            bubbles: vm.bubbles,
                            onFocus: { focus(member) },
                            onRetryCheck: { vm.retryMemberCheck(member) }
                        )
                    }
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 2)
            .padding(.bottom, 20 + bottomInset)
        }
    }
}

private struct MemberStripChip: View {
    let member: GroupMemberLiveDto
    let checking: Bool
    let timedOut: Bool
    let isSelf: Bool
    let focused: Bool
    let serverURL: String

    private var meta: String {
        if !member.sharingVisible { return "Paused" }
        let ago = SankaFormatting.relativeTime(member.location?.recordedAt)
        if !ago.isEmpty { return ago }
        if !checking, let d = member.device, d.batteryLevel >= 0, isSelf || !d.batteryIsStale {
            return "\(d.batteryLevel)%"
        }
        return " "
    }

    var body: some View {
        let moving = member.location.map { $0.displayActivity != "stationary" && $0.displayActivity != "unknown" } ?? false
        VStack(spacing: 3) {
            ZStack(alignment: .bottomTrailing) {
                MemberAvatarView(
                    displayName: member.displayName,
                    colorHex: member.avatarColor,
                    avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: member.avatarURL),
                    isMoving: moving,
                    size: 48
                )
                .overlay(
                    Circle()
                        .stroke(focused ? SankaColors.brandPrimary : Color.clear, lineWidth: 2.5)
                        .frame(width: 56, height: 56)
                )
                ActivityStatusBadge(
                    activityType: member.location?.displayActivity ?? "unknown",
                    paused: !member.sharingVisible,
                    size: 20
                )
                .offset(x: 2, y: 2)
            }
            Text(isSelf ? "You" : (member.displayName.split(separator: " ").first.map(String.init) ?? member.displayName))
                .font(.sanka(.footnote, weight: .semibold))
                .foregroundStyle(SankaColors.ink)
                .lineLimit(1)
            HStack(spacing: 3) {
                if timedOut {
                    Image(systemName: "exclamationmark.circle.fill")
                        .font(.caption2)
                        .foregroundStyle(SankaColors.batteryMedium)
                        .accessibilityLabel("No reply")
                } else if checking {
                    PulsingLiveDotView(color: SankaColors.brandPrimary, size: 5)
                        .accessibilityLabel("Checking location")
                }
                Text(timedOut ? "No reply" : (checking && meta == " " ? "Checking…" : meta))
                    .font(.sanka(.caption2))
                    .foregroundStyle(timedOut ? SankaColors.batteryMedium : SankaColors.muted)
                    .lineLimit(1)
            }
        }
        .frame(width: 72)
        .contentShape(Rectangle())
    }
}

private struct MemberListRow: View {
    let member: GroupMemberLiveDto
    let checking: Bool
    let timedOut: Bool
    let isSelf: Bool
    let selfTrackingEnabled: Bool
    let selfPermissionDenied: Bool
    let selfGloballyPaused: Bool
    let focused: Bool
    let serverURL: String
    let bubbles: [BubbleDto]
    let onFocus: () -> Void
    let onRetryCheck: () -> Void

    var body: some View {
        let moving = member.location.map { $0.displayActivity != "stationary" && $0.displayActivity != "unknown" } ?? false
        let updated = SankaFormatting.updatedRelativeTime(member.location?.recordedAt)
        HStack(spacing: 10) {
            MemberAvatarView(
                displayName: member.displayName,
                colorHex: member.avatarColor,
                avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: member.avatarURL),
                isMoving: moving,
                size: 40
            )
            VStack(alignment: .leading, spacing: 5) {
                SplitLine {
                    Text(isSelf ? "\(member.displayName) (You)" : member.displayName)
                        .font(.sanka(.body, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                } trailing: {
                    MemberActivityPlace(
                        member: member,
                        bubbles: bubbles,
                        isSelf: isSelf,
                        selfTrackingEnabled: selfTrackingEnabled,
                        selfPermissionDenied: selfPermissionDenied,
                        selfGloballyPaused: selfGloballyPaused
                    )
                }
                if member.sharingVisible && (member.device != nil || !updated.isEmpty) {
                    SplitLine(trailingMaxFraction: 0.48) {
                        MemberDeviceLine(device: member.device)
                    } trailing: {
                        Text(updated)
                            .font(.sanka(.caption, weight: .medium))
                            .foregroundStyle(SankaColors.muted)
                            .lineLimit(1)
                    }
                }
                if member.sharingVisible && (checking || timedOut) {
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
                        onRetry: onRetryCheck
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.leading, 4)
        .padding(.trailing, 12)
        .padding(.vertical, 8)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(focused ? SankaColors.brandPrimary.opacity(0.08) : SankaColors.bgElevated.opacity(0.6))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(focused ? SankaColors.brandPrimary.opacity(0.35) : Color.clear, lineWidth: 1)
        )
        .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .onTapGesture(perform: onFocus)
    }
}

private struct GlobalFrameKey: PreferenceKey {
    static let defaultValue: CGRect? = nil
    static func reduce(value: inout CGRect?, nextValue: () -> CGRect?) {
        value = nextValue() ?? value
    }
}

private extension View {
    /// Reports this view's frame in screen coordinates whenever it changes.
    func reportGlobalFrame(_ update: @escaping (CGRect) -> Void) -> some View {
        background(GeometryReader { g in
            Color.clear.preference(key: GlobalFrameKey.self, value: g.frame(in: .global))
        })
        .onPreferenceChange(GlobalFrameKey.self) { if let r = $0 { update(r) } }
    }
}