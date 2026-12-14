import SwiftUI

struct MapHubView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @State private var mapCenter: (Double, Double) = (14.5995, 120.9842)
    @State private var sheetExpanded: Bool = false

    private var scrubberCoord: PathCoordinateDto? {
        let pts = vm.allHistoryPoints
        guard !pts.isEmpty else { return nil }
        return pts[min(vm.scrubberIndex, pts.count - 1)].1
    }

    var body: some View {
        Group {
            if isTablet {
                // iPad Adaptive Dual-Pane Layout: expands smoothly to 420pt when Path History is open
                HStack(spacing: 0) {
                    panelBody
                        .frame(width: vm.historyMember != nil ? 420 : 360)
                        .background(SankaColors.bgCanvas)
                    Divider()
                    mapCanvas
                }
                .animation(.spring(response: 0.36, dampingFraction: 0.85), value: vm.historyMember?.userId)
            } else {
                // iPhone Adaptive Layout: Path History glides smoothly up to 72% height so activities have generous room
                GeometryReader { geo in
                    let mapRatio: CGFloat = vm.historyMember != nil ? 0.28 : (sheetExpanded ? 0.42 : 0.58)
                    VStack(spacing: 0) {
                        mapCanvas
                            .frame(height: geo.size.height * mapRatio)
                        VStack(spacing: 0) {
                            if vm.historyMember == nil {
                                Capsule()
                                    .fill(SankaColors.borderStrong)
                                    .frame(width: 42, height: 4)
                                    .padding(.top, 8)
                                    .padding(.bottom, 4)
                                    .frame(maxWidth: .infinity)
                                    .contentShape(Rectangle())
                                    .onTapGesture {
                                        SankaHaptics.tap()
                                        withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) { sheetExpanded.toggle() }
                                    }
                            }
                            panelBody
                        }
                        .frame(maxHeight: .infinity)
                        .background(SankaColors.bgCanvas)
                        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .shadow(color: .black.opacity(0.24), radius: 14, y: -4)
                    }
                    .animation(.spring(response: 0.36, dampingFraction: 0.84), value: vm.historyMember?.userId)
                    .animation(.spring(response: 0.34, dampingFraction: 0.84), value: sheetExpanded)
                }
            }
        }
    }

    private var mapCanvas: some View {
        ZStack {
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
                onCameraIdleCenter: { lat, lng in mapCenter = (lat, lng) }
            )
            .ignoresSafeArea(edges: .top)

            // Top-left Live / Ghost Status Pill
            VStack {
                HStack(alignment: .top) {
                    let ghost = vm.currentUser?.globalSharingEnabled == false
                    Button {
                        if !vm.trackingEnabled {
                            vm.setTrackingEnabled(true)
                        } else {
                            vm.locateMe()
                        }
                    } label: {
                        HStack(spacing: 6) {
                            if ghost {
                                Image(systemName: "eye.slash.fill")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(.white)
                            } else if vm.trackingEnabled {
                                PulsingLiveDotView(color: SankaColors.activityWalking, size: 7)
                            } else {
                                Image(systemName: "location.fill")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(SankaColors.brandPrimary)
                            }
                            Text(ghost ? "Ghost Mode" : (vm.trackingEnabled ? "Sharing Live" : "Tap to Share"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(ghost ? .white : .primary)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(ghost ? AnyShapeStyle(SankaColors.ghostViolet) : AnyShapeStyle(.ultraThinMaterial), in: Capsule())
                        .shadow(color: .black.opacity(0.12), radius: 5, y: 2)
                    }

                    Spacer()

                    // Vertically aligned floating map buttons (44x44 uniform)
                    VStack(spacing: 10) {
                        FloatingMapButton(systemName: "scope", active: vm.ownLocation != nil) {
                            vm.locateMe()
                        }
                        FloatingMapButton(systemName: vm.trackingEnabled ? "location.fill" : "location.slash", active: vm.trackingEnabled) {
                            vm.setTrackingEnabled(!vm.trackingEnabled)
                        }
                        FloatingMapButton(systemName: "dot.radiowaves.left.and.right", active: vm.showBubblesOnMap) {
                            vm.showBubblesOnMap.toggle()
                        }
                        FloatingMapButton(systemName: "plus.circle.fill") {
                            vm.startBubbleStudio(lat: mapCenter.0, lng: mapCenter.1)
                        }
                        FloatingMapButton(systemName: "arrow.clockwise") {
                            vm.locationTracker.requestOneShotFix()
                            if let gid = vm.selectedGroupId {
                                Task { await vm.loadGroupLive(gid) }
                            }
                        }
                    }
                }
                .padding(14)
                Spacer()

                if vm.historyMember != nil {
                    HStack(spacing: 12) {
                        legendDot("Walk", SankaColors.activityWalking)
                        legendDot("Drive", SankaColors.activityDriving)
                        legendDot("Cycle", SankaColors.activityCycling)
                        legendDot("Stop", SankaColors.activityStationary)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(.ultraThinMaterial, in: Capsule())
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(14)
                }
            }
        }
    }

    private func legendDot(_ title: String, _ color: Color) -> some View {
        HStack(spacing: 4) {
            Circle().fill(color).frame(width: 8, height: 8)
            Text(title).font(.caption2.weight(.semibold))
        }
    }

    @ViewBuilder
    private var panelBody: some View {
        ZStack {
            if let member = vm.historyMember {
                PathHistoryView(member: member, vm: vm)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            } else {
                friendsListBody
                    .transition(.opacity)
            }
        }
        .animation(.spring(response: 0.36, dampingFraction: 0.84), value: vm.historyMember?.userId)
    }

    private var friendsListBody: some View {
            VStack(alignment: .leading, spacing: 10) {
                if vm.groups.isEmpty {
                    VStack(spacing: 10) {
                        SankaRadarHeroCard(
                            title: "Welcome to Sanka",
                            subtitle: "Create a private group or join with a code to see friends' PhotoPins and live activity.",
                            symbol: "person.3.fill"
                        )
                        Button {
                            vm.activeTab = .groups
                        } label: {
                            Label("Create or Join Private Group", systemImage: "person.badge.plus")
                        }
                        .buttonStyle(SankaPrimaryButtonStyle())
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 10)
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(vm.groups) { grp in
                                let selected = grp.id == vm.selectedGroupId
                                Button {
                                    vm.selectGroup(grp.id)
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: SankaIconCatalog.groupSymbol(grp.icon)).font(.caption2)
                                        Text("\(grp.name) (\(grp.memberCount))").font(.caption.weight(.semibold))
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .background(selected ? SankaColors.brandPrimary : SankaColors.bgSurface, in: Capsule())
                                    .overlay(Capsule().stroke(selected ? Color.clear : SankaColors.borderSubtle, lineWidth: 1))
                                    .foregroundStyle(selected ? .white : .primary)
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 10)
                    }
                }

                ScrollView {
                    LazyVStack(spacing: 7) {
                        ForEach(vm.displayMembers) { member in
                            let isSelf = member.userId == vm.currentUser?.id
                            let moving = member.location != nil &&
                                member.location?.activityType != "stationary" &&
                                member.location?.activityType != "unknown"
                            // Compact 1-row Member Card: tap avatar/card to locate; single sleek History button on right
                            SankaCard(padding: 10) {
                                HStack(spacing: 9) {
                                    MemberAvatarView(
                                        displayName: member.displayName,
                                        colorHex: member.avatarColor,
                                        avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                                        isMoving: moving,
                                        size: 38
                                    )
                                    .contentShape(Circle())
                                    .onTapGesture {
                                        SankaHaptics.tap()
                                        vm.focusOnMember(member)
                                    }

                                    VStack(alignment: .leading, spacing: 4) {
                                        HStack(spacing: 6) {
                                            Text(isSelf ? "\(member.displayName) (You)" : member.displayName)
                                                .font(.sanka(14.5, weight: .semibold))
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
                                    .contentShape(Rectangle())
                                    .onTapGesture {
                                        SankaHaptics.tap()
                                        vm.focusOnMember(member)
                                    }

                                    if member.sharingVisible && vm.selectedGroupId != nil {
                                        Button {
                                            SankaHaptics.tap()
                                            withAnimation(.spring(response: 0.36, dampingFraction: 0.84)) {
                                                vm.historyMember = member
                                            }
                                            Task { await vm.openMemberHistory(member, days: 1) }
                                        } label: {
                                            Image(systemName: "point.topleft.down.to.point.bottomright.curvepath.fill")
                                                .font(.system(size: 15, weight: .semibold))
                                                .foregroundStyle(SankaColors.brandPrimary)
                                                .frame(width: 36, height: 36)
                                                .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                                                .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous).stroke(SankaColors.brandPrimary.opacity(0.30), lineWidth: 1))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.bottom, 14)
                }
            }
    }
}
