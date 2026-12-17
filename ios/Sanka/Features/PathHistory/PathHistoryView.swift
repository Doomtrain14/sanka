import SwiftUI

struct PathHistoryView: View {
    let member: GroupMemberLiveDto
    @ObservedObject var vm: SankaViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            // Compact header: avatar, name, inline date-range chips & close button on one row
            HStack(spacing: 8) {
                ZStack {
                    if journey != nil {
                        // In a journey: the avatar becomes a back button to the whole activity list.
                        Button(action: backToAllActivity) {
                            Image(systemName: "chevron.backward")
                                .font(.system(size: 15, weight: .bold))
                                .foregroundStyle(SankaColors.brandPrimary)
                                .frame(width: 34, height: 34)
                                .background(SankaColors.brandPrimary.opacity(0.12), in: Circle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Back to all activity")
                        .transition(.scale(scale: 0.7).combined(with: .opacity))
                    } else {
                        MemberAvatarView(
                            displayName: member.displayName,
                            colorHex: member.avatarColor,
                            avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL),
                            size: 34
                        )
                        .transition(.scale(scale: 0.7).combined(with: .opacity))
                    }
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(member.displayName)
                        .font(.sanka(15, weight: .semibold))
                        .lineLimit(1)
                    Text(journey != nil ? "Journey · back to all activity" : "Path History")
                        .font(.sanka(11, weight: journey != nil ? .medium : .regular))
                        .foregroundStyle(journey != nil ? SankaColors.brandPrimary : SankaColors.muted)
                        .lineLimit(1)
                }
                .contentShape(Rectangle())
                .onTapGesture { if journey != nil { backToAllActivity() } }
                .layoutPriority(-1)
                Spacer(minLength: 4)

                // Range pills: [selected journey] 24h 3d 7d 30d
                HStack(spacing: 3) {
                    if journey != nil {
                        Image(systemName: "point.topleft.down.to.point.bottomright.curvepath.fill")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 4)
                            .background(SankaColors.brandPrimary, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                            .accessibilityLabel("Selected journey")
                            .transition(.scale.combined(with: .opacity))
                    }
                    ForEach([(1, "24h"), (3, "3d"), (7, "7d"), (30, "30d")], id: \.0) { days, label in
                        let sel = vm.historyDays == days && journey == nil
                        Button {
                            SankaHaptics.tick()
                            withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
                                if journey != nil && days == vm.historyDays {
                                    vm.clearSelectedJourney()
                                } else {
                                    Task { await vm.openMemberHistory(member, days: days) }
                                }
                            }
                        } label: {
                            Text(label)
                                .font(.sanka(11, weight: .semibold))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 5)
                                .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                                .foregroundStyle(sel ? .white : SankaColors.muted)
                        }
                    }
                    Button {
                        SankaHaptics.tap()
                        withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
                            vm.closeMemberHistory()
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
                // Slim single-row summary: the selected journey's numbers, or the whole range
                HStack(spacing: 6) {
                    if let journey = journey {
                        let segs = vm.selectedJourneySegments
                        let dist = segs.reduce(0.0) { $0 + $1.distanceM }
                        compactStatChip(symbol: SankaColors.activitySymbol(journey.primaryActivity), value: SankaFormatting.distance(dist > 0 ? dist : journey.distanceM), color: SankaColors.activityColor(journey.primaryActivity))
                        compactStatChip(symbol: "clock", value: SankaFormatting.duration(journey.durationSec), color: SankaColors.activityStationary)
                        compactStatChip(symbol: "gauge.with.dots.needle.67percent", value: "max \(Self.maxKmh(segs)) km/h", color: SankaColors.activityRunning)
                    } else {
                        let s = hist.summary
                        compactStatChip(symbol: "figure.walk", value: SankaFormatting.distance(s.walkingDistanceM + s.runningDistanceM), color: SankaColors.activityWalking)
                        compactStatChip(symbol: "car.fill", value: SankaFormatting.distance(s.drivingDistanceM + s.cyclingDistanceM + s.transitDistanceM), color: SankaColors.activityDriving)
                        compactStatChip(symbol: "mappin.circle.fill", value: "\(s.stopCount) stops", color: SankaColors.activityStationary)
                    }
                }

                let pts = vm.allHistoryPoints
                if journey != nil, vm.replay.track != nil {
                    JourneyReplayCard(replay: vm.replay)
                        .transition(.opacity.combined(with: .scale(scale: 0.97)))
                } else if pts.count >= 2 {
                    // Slim inline timeline scrubber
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
                    ScrollViewReader { proxy in
                    ScrollView {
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
                        .padding(.bottom, 12)
                    }
                    // A fresh scroll position per mode: picking a journey far down the list used to
                    // leave the view scrolled past its now single card, so it looked empty.
                    .id(journey.map { "journey-\($0.startedAt)" } ?? "range-\(vm.historyDays)")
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
        .animation(.spring(response: 0.36, dampingFraction: 0.86), value: vm.selectedJourneyId)
    }

    private var journey: TimelineEntryDto? { vm.selectedJourney }

    private func backToAllActivity() {
        SankaHaptics.tap()
        withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
            vm.clearSelectedJourney()
        }
    }

    /// Top speed across a journey's moving segments, in whole km/h.
    static func maxKmh(_ segments: [ActivitySegmentDto]) -> Int {
        let top = segments.filter { !$0.isStop }.map { max($0.maxSpeedMPS, $0.points.map(\.speedMPS).max() ?? 0) }.max() ?? 0
        return Int((top * 3.6).rounded())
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

/// Time-lapse replay controls for the selected journey. Only this view observes the replay clock,
/// so playback never re-renders the rest of the screen.
struct JourneyReplayCard: View {
    @ObservedObject var replay: JourneyReplayController

    private static let clock: DateFormatter = {
        let f = DateFormatter()
        f.timeStyle = .short
        f.dateStyle = .none
        return f
    }()

    var body: some View {
        let frame = replay.active ? replay.track?.frame(at: replay.progress, withTrail: false) : nil
        let done = !replay.playing && replay.progress >= 1
        let red = Color(hex: PhotoPinRenderer.pinCoralRedHex)
        HStack(spacing: 10) {
            Button {
                SankaHaptics.tap()
                replay.togglePlay()
            } label: {
                Image(systemName: replay.playing ? "pause.fill" : (done ? "arrow.counterclockwise" : "play.fill"))
                    .font(.system(size: 17, weight: .bold))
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

            // Moved the map by hand: bring the moving dot back to the middle.
            if replay.active && !replay.follow {
                Button {
                    SankaHaptics.tick()
                    replay.follow = true
                } label: {
                    Image(systemName: "scope")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 34, height: 30)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Follow the replay")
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
                        .font(.system(size: 11, weight: .semibold))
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
                        Image(systemName: "chevron.up").font(.system(size: 11, weight: .bold))
                        Text("Activities").font(.sanka(12.5, weight: .semibold))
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
                        .font(.system(size: 12, weight: .bold))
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