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
                // iPad Adaptive Dual-Pane Layout: Persistent 360pt sidebar + full-bleed map
                HStack(spacing: 0) {
                    panelBody
                        .frame(width: 370)
                        .background(Color(.systemGroupedBackground))
                    Divider()
                    mapCanvas
                }
            } else {
                // iPhone Adaptive Layout: Full-bleed map + expandable bottom sheet
                GeometryReader { geo in
                    let mapRatio: CGFloat = (sheetExpanded || vm.historyMember != nil) ? 0.44 : 0.58
                    VStack(spacing: 0) {
                        mapCanvas
                            .frame(height: geo.size.height * mapRatio)
                        VStack(spacing: 0) {
                            if vm.historyMember == nil {
                                Capsule()
                                    .fill(Color(.separator))
                                    .frame(width: 42, height: 4)
                                    .padding(.top, 8)
                                    .padding(.bottom, 4)
                                    .frame(maxWidth: .infinity)
                                    .contentShape(Rectangle())
                                    .onTapGesture { withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) { sheetExpanded.toggle() } }
                            }
                            panelBody
                        }
                        .frame(maxHeight: .infinity)
                        .background(Color(.systemGroupedBackground))
                        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                    }
                }
            }
        }
    }

    private var mapCanvas: some View {
        ZStack {
            MapLibreView(
                serverURL: vm.serverURL,
                members: vm.liveMembers,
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
                    HStack(spacing: 6) {
                        Image(systemName: ghost ? "eye.slash.fill" : "location.fill")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(ghost ? .white : SankaColors.brandPrimary)
                        Text(ghost ? "Ghost Mode" : (vm.trackingEnabled ? "Sharing Live" : "Tracking Off"))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(ghost ? .white : .primary)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(ghost ? AnyShapeStyle(SankaColors.ghostViolet) : AnyShapeStyle(.ultraThinMaterial), in: Capsule())
                    .shadow(color: .black.opacity(0.12), radius: 5, y: 2)

                    Spacer()

                    // Vertically aligned floating map buttons (44x44 uniform)
                    VStack(spacing: 10) {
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
        if let member = vm.historyMember {
            PathHistoryView(member: member, vm: vm)
        } else {
            VStack(alignment: .leading, spacing: 10) {
                if vm.groups.isEmpty {
                    SankaCard {
                        Text("No Private Groups Yet").font(.headline)
                        Text("Create a private group or accept an invitation to see friends' live locations and device status.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Button {
                            vm.activeTab = .groups
                        } label: {
                            Label("Open Private Groups", systemImage: "person.3.fill")
                        }
                        .buttonStyle(SankaPrimaryButtonStyle())
                    }
                    .padding(16)
                    Spacer()
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(vm.groups) { grp in
                                let selected = grp.id == vm.selectedGroupId
                                Button {
                                    vm.selectGroup(grp.id)
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: "lock.fill").font(.caption2)
                                        Text("\(grp.name) (\(grp.memberCount))").font(.caption.weight(.semibold))
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .background(selected ? SankaColors.brandPrimary : Color(.secondarySystemGroupedBackground), in: Capsule())
                                    .foregroundStyle(selected ? .white : .primary)
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 10)
                    }

                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(vm.liveMembers) { member in
                                let moving = member.location != nil &&
                                    member.location?.activityType != "stationary" &&
                                    member.location?.activityType != "unknown"
                                SankaCard(padding: 14) {
                                    HStack(spacing: 12) {
                                        MemberAvatarView(
                                            displayName: member.displayName,
                                            colorHex: member.avatarColor,
                                            avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                                            isMoving: moving
                                        )
                                        VStack(alignment: .leading, spacing: 5) {
                                            HStack {
                                                Text(member.displayName).font(.headline)
                                                Spacer()
                                                if member.sharingVisible, let loc = member.location {
                                                    ActivityBadgeView(activityType: loc.activityType, speedMPS: loc.speedMPS)
                                                } else if !member.sharingVisible {
                                                    Text("Sharing paused")
                                                        .font(.caption2.weight(.semibold))
                                                        .foregroundStyle(SankaColors.ghostViolet)
                                                }
                                            }
                                            if member.sharingVisible {
                                                DeviceInfoChipsView(device: member.device, lastSeenISO: member.location?.recordedAt)
                                            }
                                        }
                                    }

                                    if member.sharingVisible {
                                        HStack(spacing: 8) {
                                            Button {
                                                vm.focusOnMember(member)
                                            } label: {
                                                Label("Locate", systemImage: "location.fill")
                                            }
                                            .buttonStyle(SankaSecondaryButtonStyle())
                                            .disabled(member.location == nil)

                                            Button {
                                                Task { await vm.openMemberHistory(member, days: 1) }
                                            } label: {
                                                Label("Path History", systemImage: "point.topleft.down.to.point.bottomright.curvepath.fill")
                                            }
                                            .buttonStyle(SankaPrimaryButtonStyle())
                                        }
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.bottom, 16)
                    }
                }
            }
        }
    }
}
