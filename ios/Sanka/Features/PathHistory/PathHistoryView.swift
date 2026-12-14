import SwiftUI

struct PathHistoryView: View {
    let member: GroupMemberLiveDto
    @ObservedObject var vm: SankaViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                MemberAvatarView(
                    displayName: member.displayName,
                    colorHex: member.avatarColor,
                    avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                    size: 40
                )
                VStack(alignment: .leading, spacing: 2) {
                    Text(member.displayName).font(.headline)
                    Text("Walking & Driving Path History")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button {
                    withAnimation {
                        vm.historyMember = nil
                        vm.historyResponse = nil
                    }
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                }
            }

            DeviceInfoChipsView(device: member.device, lastSeenISO: member.location?.recordedAt)

            // Equal-width date range selector
            HStack(spacing: 8) {
                ForEach([(1, "24h"), (3, "3d"), (7, "7d"), (30, "30d")], id: \.0) { days, label in
                    Button {
                        Task { await vm.openMemberHistory(member, days: days) }
                    } label: {
                        Text(label)
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .background(
                                vm.historyDays == days ? SankaColors.brandPrimary : Color(.tertiarySystemFill),
                                in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                            )
                            .foregroundStyle(vm.historyDays == days ? .white : .primary)
                    }
                }
            }

            if let hist = vm.historyResponse {
                // Summary stats
                HStack(spacing: 8) {
                    statPill(symbol: "figure.walk", label: "Walked", value: SankaFormatting.distance(hist.summary.walkingDistanceM), color: SankaColors.activityWalking)
                    statPill(symbol: "car.fill", label: "Drove", value: SankaFormatting.distance(hist.summary.drivingDistanceM), color: SankaColors.activityDriving)
                    statPill(symbol: "mappin.circle.fill", label: "Stops", value: "\(hist.summary.stopCount)", color: SankaColors.activityStationary)
                }

                // Interactive timeline scrubber
                let pts = vm.allHistoryPoints
                if pts.count >= 2 {
                    let cur = pts[min(vm.scrubberIndex, pts.count - 1)]
                    SankaCard(padding: 12) {
                        HStack {
                            Text("Timeline Scrubber").font(.caption.weight(.semibold))
                            Spacer()
                            ActivityBadgeView(activityType: cur.0, speedMPS: cur.1.speedMPS)
                        }
                        Slider(
                            value: Binding(
                                get: { Double(vm.scrubberIndex) },
                                set: { vm.setScrubberIndex(Int($0)) }
                            ),
                            in: 0...Double(pts.count - 1),
                            step: 1
                        )
                        .tint(SankaColors.brandPrimary)
                        Text("Point \(vm.scrubberIndex + 1)/\(pts.count) • \(SankaFormatting.shortTimeString(cur.1.recordedAt))")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }

                if hist.segments.isEmpty {
                    SankaCard {
                        Text("No recorded routes in this time window.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                } else {
                    ScrollView {
                        LazyVStack(spacing: 8) {
                            ForEach(hist.segments.reversed()) { seg in
                                let tint = SankaColors.activityColor(seg.activityType)
                                Button {
                                    vm.cameraTarget = CameraTarget(latitude: seg.centerLat, longitude: seg.centerLng, zoom: 15.5)
                                } label: {
                                    HStack(spacing: 12) {
                                        Image(systemName: SankaColors.activitySymbol(seg.activityType))
                                            .font(.body.weight(.semibold))
                                            .foregroundStyle(tint)
                                            .frame(width: 40, height: 40)
                                            .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 12))
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(seg.isStop
                                                 ? "Stopped • \(SankaFormatting.duration(seg.durationSec))"
                                                 : "\(SankaColors.activityLabel(seg.activityType)) • \(SankaFormatting.distance(seg.distanceM))")
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(.primary)
                                            Text("\(SankaFormatting.shortTimeString(seg.startedAt)) – \(SankaFormatting.shortTimeString(seg.endedAt)) • \(SankaFormatting.duration(seg.durationSec))")
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        if !seg.isStop && seg.avgSpeedMPS > 0.5 {
                                            Text("\(Int(seg.avgSpeedMPS * 3.6)) km/h")
                                                .font(.caption.weight(.semibold))
                                                .foregroundStyle(tint)
                                        }
                                    }
                                    .padding(12)
                                    .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 16))
                                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(SankaColors.borderSubtle, lineWidth: 1))
                                }
                            }
                        }
                    }
                }
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .padding(16)
    }

    private func statPill(symbol: String, label: String, value: String, color: Color) -> some View {
        VStack(spacing: 3) {
            Image(systemName: symbol).font(.caption).foregroundStyle(color)
            Text(value).font(.caption.weight(.bold)).foregroundStyle(color)
            Text(label).font(.caption2).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}
