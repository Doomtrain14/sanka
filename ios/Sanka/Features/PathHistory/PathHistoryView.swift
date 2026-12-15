import SwiftUI

struct PathHistoryView: View {
    let member: GroupMemberLiveDto
    @ObservedObject var vm: SankaViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            // Compact header: avatar, name, inline date-range chips & close button on one row
            HStack(spacing: 8) {
                MemberAvatarView(
                    displayName: member.displayName,
                    colorHex: member.avatarColor,
                    avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                    size: 34
                )
                VStack(alignment: .leading, spacing: 1) {
                    Text(member.displayName)
                        .font(.sanka(15, weight: .semibold))
                        .lineLimit(1)
                    Text("Path History")
                        .font(.sanka(11))
                        .foregroundStyle(SankaColors.muted)
                }
                Spacer(minLength: 4)

                HStack(spacing: 4) {
                    ForEach([(1, "24h"), (3, "3d"), (7, "7d"), (30, "30d")], id: \.0) { days, label in
                        let sel = vm.historyDays == days
                        Button {
                            SankaHaptics.tick()
                            Task { await vm.openMemberHistory(member, days: days) }
                        } label: {
                            Text(label)
                                .font(.sanka(11, weight: .semibold))
                                .padding(.horizontal, 7)
                                .padding(.vertical, 5)
                                .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                                .foregroundStyle(sel ? .white : SankaColors.muted)
                        }
                    }
                    Button {
                        SankaHaptics.tap()
                        withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
                            vm.historyMember = nil
                            vm.historyResponse = nil
                        }
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 20))
                            .foregroundStyle(SankaColors.muted)
                    }
                    .padding(.leading, 2)
                }
            }

            DeviceInfoChipsView(device: member.device, lastSeenISO: member.location?.recordedAt)

            if let hist = vm.historyResponse {
                // Slim single-row inline summary stats strip (maximizes vertical room for activities)
                HStack(spacing: 6) {
                    compactStatChip(symbol: "figure.walk", value: SankaFormatting.distance(hist.summary.walkingDistanceM), color: SankaColors.activityWalking)
                    compactStatChip(symbol: "car.fill", value: SankaFormatting.distance(hist.summary.drivingDistanceM), color: SankaColors.activityDriving)
                    compactStatChip(symbol: "mappin.circle.fill", value: "\(hist.summary.stopCount) stops", color: SankaColors.activityStationary)
                }

                // Slim inline timeline scrubber
                let pts = vm.allHistoryPoints
                if pts.count >= 2 {
                    let cur = pts[min(vm.scrubberIndex, pts.count - 1)]
                    VStack(spacing: 4) {
                        HStack {
                            Text("\(SankaFormatting.shortTimeString(cur.1.recordedAt)) • \(vm.scrubberIndex + 1)/\(pts.count)")
                                .font(.sanka(11, weight: .medium))
                                .foregroundStyle(SankaColors.muted)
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
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                }

                // Activities: journeys (A → B) with their walks, drives and stops, plus stays in between
                let timeline = hist.timeline ?? []
                let journeys = timeline.filter(\.isJourney).count
                let stays = timeline.count - journeys
                HStack(spacing: 6) {
                    Text(timeline.isEmpty
                         ? "Activities (\(hist.segments.count))"
                         : "Activities · \(journeys) \(journeys == 1 ? "journey" : "journeys") · \(stays) \(stays == 1 ? "place" : "places")")
                        .font(.sanka(12.5, weight: .semibold))
                        .foregroundStyle(SankaColors.muted)
                    Spacer(minLength: 4)
                    if hist.placesPending == true {
                        ProgressView().controlSize(.mini)
                        Text("Finding places…")
                            .font(.sanka(11))
                            .foregroundStyle(SankaColors.muted)
                    }
                }
                .padding(.top, 2)

                if hist.timeline == nil && !hist.segments.isEmpty {
                    Text("Your Sanka server needs updating to group these into journeys with place names.")
                        .font(.sanka(11.5))
                        .foregroundStyle(SankaColors.batteryMedium)
                }

                if !timeline.isEmpty {
                    ScrollView {
                        JourneyTimelineView(
                            history: hist,
                            bubbles: vm.bubbles,
                            onFocusEntry: { vm.focusTimelineEntry($0) },
                            onFocusSegment: { seg in
                                vm.cameraTarget = CameraTarget(latitude: seg.centerLat, longitude: seg.centerLng, zoom: 15.5)
                            }
                        )
                        .padding(.bottom, 12)
                    }
                } else if hist.segments.isEmpty {
                    SankaCard(padding: 12) {
                        Text("No recorded routes in this time window.")
                            .font(.sanka(13))
                            .foregroundStyle(SankaColors.muted)
                    }
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 7) {
                            ForEach(hist.segments.reversed()) { seg in
                                let tint = SankaColors.activityColor(seg.activityType)
                                Button {
                                    SankaHaptics.tap()
                                    vm.cameraTarget = CameraTarget(latitude: seg.centerLat, longitude: seg.centerLng, zoom: 15.5)
                                } label: {
                                    HStack(spacing: 10) {
                                        Image(systemName: SankaColors.activitySymbol(seg.activityType))
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(tint)
                                            .frame(width: 36, height: 36)
                                            .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 9))
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(seg.isStop
                                                 ? "Stopped • \(SankaFormatting.duration(seg.durationSec))"
                                                 : "\(SankaColors.activityLabel(seg.activityType)) • \(SankaFormatting.distance(seg.distanceM))")
                                                .font(.sanka(14, weight: .semibold))
                                                .foregroundStyle(SankaColors.ink)
                                            Text("\(SankaFormatting.shortTimeString(seg.startedAt)) – \(SankaFormatting.shortTimeString(seg.endedAt)) • \(SankaFormatting.duration(seg.durationSec))")
                                                .font(.sanka(11))
                                                .foregroundStyle(SankaColors.muted)
                                        }
                                        Spacer()
                                        if !seg.isStop && seg.avgSpeedMPS > 0.5 {
                                            Text("\(Int(seg.avgSpeedMPS * 3.6)) km/h")
                                                .font(.sanka(12.5, weight: .semibold))
                                                .foregroundStyle(tint)
                                        }
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 10)
                                    .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12))
                                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(SankaColors.borderSubtle, lineWidth: 1))
                                }
                            }
                        }
                        .padding(.bottom, 12)
                    }
                }
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }

    private func compactStatChip(symbol: String, value: String, color: Color) -> some View {
        HStack(spacing: 5) {
            Image(systemName: symbol).font(.system(size: 11, weight: .semibold)).foregroundStyle(color)
            Text(value).font(.sanka(12, weight: .semibold)).foregroundStyle(color).lineLimit(1)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 6)
        .padding(.horizontal, 6)
        .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(color.opacity(0.24), lineWidth: 1))
    }
}
