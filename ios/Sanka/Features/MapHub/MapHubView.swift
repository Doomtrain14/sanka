import SwiftUI

/// Map-first hub: the map fills the screen, controls float on glass, and people live in a draggable sheet
/// (peek avatar strip → list → path history). On iPad the people panel floats beside the map instead.
struct MapHubView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @State private var mapCenter: (Double, Double) = (14.5995, 120.9842)
    @State private var focusedMemberId: String?
    @State private var detent: SheetDetent = .peek
    @State private var dragTranslation: CGFloat = 0
    @State private var dragIsVertical: Bool?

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
    private let sheetSpring = Animation.spring(response: 0.38, dampingFraction: 0.86)

    private var scrubberCoord: PathCoordinateDto? {
        let pts = vm.allHistoryPoints
        guard !pts.isEmpty else { return nil }
        return pts[min(vm.scrubberIndex, pts.count - 1)].1
    }

    private var focusedMember: GroupMemberLiveDto? {
        guard let id = focusedMemberId else { return nil }
        return vm.displayMembers.first { $0.userId == id }
    }

    private var selectedGroup: GroupDto? {
        vm.groups.first { $0.id == vm.selectedGroupId }
    }

    var body: some View {
        GeometryReader { geo in
            if isTablet {
                tabletLayout(geo)
            } else {
                phoneLayout(geo)
            }
        }
        .onChange(of: vm.historyMember?.userId) { _, newValue in
            withAnimation(sheetSpring) {
                if newValue != nil {
                    focusedMemberId = nil
                    detent = .mid
                } else {
                    detent = .peek
                }
                dragTranslation = 0
            }
        }
    }

    // MARK: - Phone

    private func heights(_ size: CGSize) -> SheetHeights {
        let full = max(peekHeight + 2, size.height - 70)
        let ratio: CGFloat = vm.historyMember != nil ? 0.60 : 0.46
        let mid = min(max(size.height * ratio, peekHeight + 1), full - 1)
        return SheetHeights(peek: peekHeight, mid: mid, full: full)
    }

    private func phoneLayout(_ geo: GeometryProxy) -> some View {
        let safe = geo.safeAreaInsets
        let hts = heights(geo.size)
        let height = min(max(hts.value(for: detent) - dragTranslation, hts.peek), hts.full)
        let expanded = height > hts.peek + 56
        let inHistory = vm.historyMember != nil
        let showFocusCard = focusedMember != nil && !expanded && !inHistory

        return ZStack(alignment: .top) {
            mapLayer(insets: UIEdgeInsets(top: safe.top + 64, left: 0, bottom: height + safe.bottom, right: 0), topInset: safe.top)
                .ignoresSafeArea()

            VStack(spacing: 10) {
                HStack(spacing: 8) {
                    groupSwitcher(elevated: true)
                    Spacer(minLength: 0)
                    statusPill
                }
                HStack {
                    Spacer()
                    controlRail
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 6)

            VStack(spacing: 10) {
                Spacer(minLength: 0)
                HStack(alignment: .bottom) {
                    if inHistory {
                        activityLegend
                            .transition(.opacity.combined(with: .move(edge: .bottom)))
                    }
                    Spacer()
                    locateButton
                }
                .padding(.horizontal, 12)

                if showFocusCard, let member = focusedMember {
                    focusedCard(member)
                        .padding(.horizontal, 12)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                peopleSheet(height: height, expanded: expanded, hts: hts)
            }
        }
        .animation(sheetSpring, value: focusedMemberId)
        .animation(sheetSpring, value: inHistory)
    }

    private func peopleSheet(height: CGFloat, expanded: Bool, hts: SheetHeights) -> some View {
        VStack(spacing: 0) {
            VStack(spacing: 0) {
                sheetHandle(hts: hts)
                if vm.historyMember == nil {
                    sheetHeader(expanded: expanded, collapsible: true)
                    if !expanded {
                        if vm.groups.isEmpty {
                            emptyGroupsCTA
                        } else {
                            memberStrip
                        }
                    }
                }
            }
            .contentShape(Rectangle())
            .simultaneousGesture(sheetDrag(hts: hts))

            if let member = vm.historyMember {
                PathHistoryView(member: member, vm: vm)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            } else if expanded && !vm.groups.isEmpty {
                memberList
                    .transition(.opacity)
            }
            Spacer(minLength: 0)
        }
        .frame(height: height, alignment: .top)
        .frame(maxWidth: .infinity)
        .clipped()
        .background(
            UnevenRoundedRectangle(topLeadingRadius: 26, topTrailingRadius: 26, style: .continuous)
                .fill(SankaColors.bgSurface)
                .overlay(
                    UnevenRoundedRectangle(topLeadingRadius: 26, topTrailingRadius: 26, style: .continuous)
                        .stroke(SankaColors.borderSubtle, lineWidth: 1)
                )
                .shadow(color: .black.opacity(colorScheme == .dark ? 0.40 : 0.14), radius: 18, y: -2)
                .ignoresSafeArea(edges: .bottom)
        )
    }

    private func sheetHandle(hts: SheetHeights) -> some View {
        Capsule()
            .fill(SankaColors.muted.opacity(0.35))
            .frame(width: 40, height: 5)
            .padding(.top, 9)
            .padding(.bottom, 8)
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
            .onTapGesture { toggleSheet() }
    }

    private func sheetDrag(hts: SheetHeights) -> some Gesture {
        DragGesture(minimumDistance: 5, coordinateSpace: .global)
            .onChanged { value in
                if dragIsVertical == nil {
                    dragIsVertical = abs(value.translation.height) > abs(value.translation.width)
                }
                guard dragIsVertical == true else { return }
                dragTranslation = value.translation.height
            }
            .onEnded { value in
                defer { dragIsVertical = nil }
                guard dragIsVertical == true else { return }
                let projected = hts.value(for: detent) - value.predictedEndTranslation.height
                let options: [(SheetDetent, CGFloat)] = [(.peek, hts.peek), (.mid, hts.mid), (.full, hts.full)]
                let next = options.min { abs($0.1 - projected) < abs($1.1 - projected) }?.0 ?? .peek
                withAnimation(sheetSpring) {
                    detent = next
                    dragTranslation = 0
                }
                SankaHaptics.tick()
            }
    }

    private func toggleSheet() {
        SankaHaptics.tap()
        withAnimation(sheetSpring) {
            detent = detent == .peek ? .mid : .peek
            dragTranslation = 0
        }
    }

    private func focus(_ member: GroupMemberLiveDto) {
        SankaHaptics.tap()
        withAnimation(sheetSpring) {
            focusedMemberId = member.userId
            if !isTablet {
                detent = .peek
                dragTranslation = 0
            }
        }
        vm.focusOnMember(member)
    }

    private func openHistory(_ member: GroupMemberLiveDto) {
        SankaHaptics.tap()
        withAnimation(sheetSpring) {
            vm.historyMember = member
        }
        Task { await vm.openMemberHistory(member, days: 1) }
    }

    // MARK: - Tablet

    private func tabletLayout(_ geo: GeometryProxy) -> some View {
        let panelWidth: CGFloat = vm.historyMember != nil ? 420 : 372
        return ZStack(alignment: .topLeading) {
            mapLayer(insets: UIEdgeInsets(top: 24, left: panelWidth + 32, bottom: 24, right: 72), topInset: 0)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                if let member = vm.historyMember {
                    PathHistoryView(member: member, vm: vm)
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
                        memberList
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
                if vm.historyMember != nil {
                    activityLegend
                }
                locateButton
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
            scrubberPoint: scrubberCoord,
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
            }
        )
    }

    // MARK: - Floating controls

    private func groupSwitcher(elevated: Bool) -> some View {
        let live = vm.displayMembers.filter { $0.sharingVisible && $0.location != nil }.count
        let accent = selectedGroup.map { Color(hex: $0.accentColor) } ?? SankaColors.brandPrimary
        let label = HStack(spacing: 9) {
            Image(systemName: selectedGroup.map { SankaIconCatalog.groupSymbol($0.icon) } ?? "person.2.badge.plus")
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .background(accent, in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(selectedGroup?.name ?? "Create or join a group")
                    .font(.sanka(14.5, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                    .lineLimit(1)
                Text(selectedGroup != nil ? "\(live) live · \(vm.displayMembers.count) members" : "Private circles only")
                    .font(.sanka(11))
                    .foregroundStyle(SankaColors.muted)
                    .lineLimit(1)
            }
            Image(systemName: vm.groups.isEmpty ? "chevron.right" : "chevron.up.chevron.down")
                .font(.system(size: 11, weight: .bold))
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
                            Task { await vm.loadGroupLive(gid) }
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

    private var statusPill: some View {
        let ghost = vm.currentUser?.globalSharingEnabled == false
        return Button {
            SankaHaptics.tap()
            if !vm.trackingEnabled {
                vm.setTrackingEnabled(true)
            } else {
                vm.locateMe()
            }
        } label: {
            HStack(spacing: 7) {
                if ghost {
                    Image(systemName: "eye.slash.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(.white)
                } else if vm.trackingEnabled {
                    PulsingLiveDotView(color: SankaColors.activityWalking, size: 7)
                } else {
                    Image(systemName: "location.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(SankaColors.brandPrimary)
                }
                Text(ghost ? "Ghost" : (vm.trackingEnabled ? "Live" : "Share"))
                    .font(.sanka(13.5, weight: .semibold))
                    .foregroundStyle(ghost ? .white : SankaColors.ink)
            }
            .padding(.horizontal, 14)
            .frame(height: 46)
            .background(ghost ? SankaColors.ghostViolet : Color.clear, in: Capsule())
            .sankaGlass(Capsule(), interactive: true)
        }
        .buttonStyle(.plain)
    }

    private var controlRail: some View {
        VStack(spacing: 0) {
            railButton(systemName: "dot.radiowaves.left.and.right", active: vm.showBubblesOnMap) {
                vm.showBubblesOnMap.toggle()
            }
            Divider().frame(width: 26)
            railButton(systemName: "mappin.and.ellipse", active: false) {
                vm.startBubbleStudio(lat: mapCenter.0, lng: mapCenter.1)
            }
            Divider().frame(width: 26)
            railButton(systemName: vm.trackingEnabled ? "location.fill" : "location.slash", active: vm.trackingEnabled) {
                vm.setTrackingEnabled(!vm.trackingEnabled)
            }
        }
        .sankaGlass(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func railButton(systemName: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button {
            SankaHaptics.tap()
            action()
        } label: {
            Image(systemName: systemName)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(active ? SankaColors.brandPrimary : SankaColors.ink)
                .frame(width: 34, height: 34)
                .background(active ? SankaColors.brandPrimary.opacity(0.16) : Color.clear, in: Circle())
                .frame(width: 46, height: 46)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var locateButton: some View {
        Button {
            SankaHaptics.tap()
            vm.locateMe()
        } label: {
            Image(systemName: "location.fill")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(vm.ownLocation != nil ? SankaColors.brandPrimary : SankaColors.ink)
                .frame(width: 48, height: 48)
                .sankaGlass(Circle(), interactive: true)
        }
        .buttonStyle(.plain)
    }

    private var activityLegend: some View {
        HStack(spacing: 10) {
            legendDot("Walk", SankaColors.activityWalking)
            legendDot("Drive", SankaColors.activityDriving)
            legendDot("Cycle", SankaColors.activityCycling)
            legendDot("Stop", SankaColors.activityStationary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .sankaGlass(Capsule())
    }

    private func legendDot(_ title: String, _ color: Color) -> some View {
        HStack(spacing: 4) {
            Circle().fill(color).frame(width: 8, height: 8)
            Text(title).font(.sanka(11, weight: .semibold))
        }
    }

    // MARK: - People

    private func sheetHeader(expanded: Bool, collapsible: Bool) -> some View {
        let live = vm.displayMembers.filter { $0.sharingVisible && $0.location != nil }.count
        return HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text(selectedGroup.map { "People in \($0.name)" } ?? "Your people")
                    .font(.sanka(16, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                    .lineLimit(1)
                Text(selectedGroup != nil ? "\(live) of \(vm.displayMembers.count) sharing live · tap to locate" : "Join a private group to see friends")
                    .font(.sanka(11.5))
                    .foregroundStyle(SankaColors.muted)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            if collapsible && !vm.groups.isEmpty {
                Button {
                    toggleSheet()
                } label: {
                    Image(systemName: expanded ? "chevron.down" : "chevron.up")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundStyle(SankaColors.muted)
                        .frame(width: 36, height: 36)
                        .background(SankaColors.bgElevated, in: Circle())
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
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) {
                ForEach(vm.displayMembers) { member in
                    Button {
                        focus(member)
                    } label: {
                        MemberStripChip(
                            member: member,
                            isSelf: member.userId == vm.currentUser?.id,
                            focused: member.userId == focusedMemberId,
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
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(SankaColors.brandPrimary)
                                .frame(width: 48, height: 48)
                                .background(SankaColors.brandPrimary.opacity(0.14), in: Circle())
                                .overlay(Circle().stroke(SankaColors.brandPrimary.opacity(0.45), lineWidth: 1.5))
                                .frame(width: 56, height: 56)
                            Text("Invite")
                                .font(.sanka(12.5, weight: .semibold))
                                .foregroundStyle(SankaColors.brandPrimary)
                            Text(" ").font(.sanka(10.5))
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

    private var memberList: some View {
        ScrollView {
            LazyVStack(spacing: 6) {
                ForEach(vm.displayMembers) { member in
                    MemberListRow(
                        member: member,
                        isSelf: member.userId == vm.currentUser?.id,
                        focused: member.userId == focusedMemberId,
                        serverURL: vm.serverURL,
                        canOpenHistory: member.sharingVisible && vm.selectedGroupId != nil,
                        onFocus: { focus(member) },
                        onHistory: { openHistory(member) },
                        onMessage: { Task { await vm.openChatWith(userId: member.userId) } }
                    )
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 2)
            .padding(.bottom, 20)
        }
    }

    private func focusedCard(_ member: GroupMemberLiveDto) -> some View {
        let isSelf = member.userId == vm.currentUser?.id
        let moving = member.location.map { $0.activityType != "stationary" && $0.activityType != "unknown" } ?? false
        return HStack(spacing: 8) {
            MemberAvatarView(
                displayName: member.displayName,
                colorHex: member.avatarColor,
                avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                isMoving: moving,
                size: 42
            )
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(isSelf ? "\(member.displayName) (You)" : member.displayName)
                        .font(.sanka(15, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                    if member.sharingVisible, let loc = member.location {
                        ActivityBadgeView(activityType: loc.activityType, speedMPS: loc.speedMPS)
                    } else if !member.sharingVisible {
                        Text("Paused")
                            .font(.sanka(11, weight: .semibold))
                            .foregroundStyle(SankaColors.ghostViolet)
                    }
                }
                if member.sharingVisible {
                    DeviceInfoChipsView(device: member.device, lastSeenISO: member.location?.recordedAt)
                }
            }
            Spacer(minLength: 0)
            if !isSelf {
                Button {
                    SankaHaptics.tap()
                    Task { await vm.openChatWith(userId: member.userId) }
                } label: {
                    Image(systemName: "bubble.left.fill")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 40, height: 40)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.brandPrimary.opacity(0.30), lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Message")
            }
            if member.sharingVisible && vm.selectedGroupId != nil {
                Button {
                    openHistory(member)
                } label: {
                    Image(systemName: "point.topleft.down.to.point.bottomright.curvepath.fill")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(SankaColors.brandPrimary, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(.plain)
            }
            Button {
                withAnimation(sheetSpring) { focusedMemberId = nil }
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(SankaColors.muted)
                    .frame(width: 28, height: 28)
                    .background(SankaColors.bgElevated, in: Circle())
            }
            .buttonStyle(.plain)
        }
        .padding(.leading, 4)
        .padding(.trailing, 10)
        .padding(.vertical, 8)
        .sankaGlass(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .onTapGesture { vm.focusOnMember(member) }
    }
}

private struct MemberStripChip: View {
    let member: GroupMemberLiveDto
    let isSelf: Bool
    let focused: Bool
    let serverURL: String

    private var dotColor: Color {
        if !member.sharingVisible { return SankaColors.ghostViolet }
        guard let loc = member.location else { return SankaColors.activityStationary }
        return SankaColors.activityColor(loc.activityType)
    }

    private var meta: String {
        if !member.sharingVisible { return "Paused" }
        var parts: [String] = []
        if let battery = member.device?.batteryLevel, battery >= 0 { parts.append("\(battery)%") }
        let ago = SankaFormatting.compactRelativeTime(member.location?.recordedAt)
        if !ago.isEmpty { parts.append(ago) }
        return parts.isEmpty ? " " : parts.joined(separator: " · ")
    }

    var body: some View {
        let moving = member.location.map { $0.activityType != "stationary" && $0.activityType != "unknown" } ?? false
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
                Circle()
                    .fill(dotColor)
                    .frame(width: 11, height: 11)
                    .overlay(Circle().stroke(SankaColors.bgSurface, lineWidth: 2.5))
                    .offset(x: -5, y: -5)
            }
            Text(isSelf ? "You" : (member.displayName.split(separator: " ").first.map(String.init) ?? member.displayName))
                .font(.sanka(12.5, weight: .semibold))
                .foregroundStyle(SankaColors.ink)
                .lineLimit(1)
            Text(meta)
                .font(.sanka(10.5))
                .foregroundStyle(SankaColors.muted)
                .lineLimit(1)
        }
        .frame(width: 72)
        .contentShape(Rectangle())
    }
}

private struct MemberListRow: View {
    let member: GroupMemberLiveDto
    let isSelf: Bool
    let focused: Bool
    let serverURL: String
    let canOpenHistory: Bool
    let onFocus: () -> Void
    let onHistory: () -> Void
    var onMessage: (() -> Void)? = nil

    var body: some View {
        let moving = member.location.map { $0.activityType != "stationary" && $0.activityType != "unknown" } ?? false
        HStack(spacing: 8) {
            MemberAvatarView(
                displayName: member.displayName,
                colorHex: member.avatarColor,
                avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: member.avatarURL),
                isMoving: moving,
                size: 40
            )
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(isSelf ? "\(member.displayName) (You)" : member.displayName)
                        .font(.sanka(14.5, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                    if member.sharingVisible, let loc = member.location {
                        ActivityBadgeView(activityType: loc.activityType, speedMPS: loc.speedMPS)
                    } else if !member.sharingVisible {
                        Text("Paused")
                            .font(.sanka(11, weight: .semibold))
                            .foregroundStyle(SankaColors.ghostViolet)
                    }
                    Spacer(minLength: 0)
                }
                if member.sharingVisible {
                    DeviceInfoChipsView(device: member.device, lastSeenISO: member.location?.recordedAt)
                }
            }
            if let onMessage, !isSelf {
                Button(action: onMessage) {
                    Image(systemName: "bubble.left")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 38, height: 38)
                        .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Message")
            }
            if canOpenHistory {
                Button(action: onHistory) {
                    Image(systemName: "point.topleft.down.to.point.bottomright.curvepath.fill")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 38, height: 38)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.leading, 2)
        .padding(.trailing, 10)
        .padding(.vertical, 6)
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
