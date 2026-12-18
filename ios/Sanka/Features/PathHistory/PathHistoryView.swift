import SwiftUI

/// A member's page in the people sheet: who they are and what they're doing at the top, their phone
/// and their numbers below, and their journeys further down (scroll, or pull the sheet higher).
/// Picking a journey narrows the page to it, with a replay. Others get a floating message button.
struct MemberPageView: View {
    let member: GroupMemberLiveDto
    @ObservedObject var vm: SankaViewModel
    /// The sheet is up far enough for the floating message button.
    var showMessageButton: Bool = true

    private var journey: TimelineEntryDto? { vm.selectedJourney }
    private var isSelf: Bool { member.userId == vm.currentUser?.id }
    private var firstName: String { member.displayName.split(separator: " ").first.map(String.init) ?? member.displayName }
    private var showFab: Bool { showMessageButton && !isSelf }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            header
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if let journey, let hist = vm.historyResponse {
                            journeyStats(journey)
                            if vm.replay.track != nil {
                                JourneyReplayCard(replay: vm.replay)
                                    .transition(.opacity.combined(with: .scale(scale: 0.97)))
                            }
                            timeline(hist, proxy: proxy)
                        } else {
                            overview
                            journeysSection(proxy)
                        }
                    }
                    .padding(.bottom, showFab ? 84 : 16)
                }
                // A fresh scroll position per mode: picking a journey far down the list used to
                // leave the view scrolled past its now single card, so it looked empty.
                .id(journey.map { "journey-\($0.startedAt)" } ?? "page-\(member.userId)")
            }
        }
        .padding(.horizontal, 14)
        .padding(.top, 2)
        .overlay(alignment: .bottomTrailing) {
            if showFab {
                messageButton.transition(.scale(scale: 0.6).combined(with: .opacity))
            }
        }
        .animation(.spring(response: 0.36, dampingFraction: 0.86), value: vm.selectedJourneyId)
        .animation(.spring(response: 0.3, dampingFraction: 0.8), value: showFab)
    }

    // MARK: - Header

    private var header: some View {
        let moving = member.location.map { $0.activityType != "stationary" && $0.activityType != "unknown" } ?? false
        return HStack(spacing: 12) {
            ZStack {
                if journey != nil {
                    // In a journey: the avatar becomes a back button to the whole page.
                    Button(action: backToPage) {
                        Image(systemName: "chevron.backward")
                            .font(.system(size: 16, weight: .bold))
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
                Text(isSelf ? "\(member.displayName) (You)" : member.displayName)
                    .font(.sanka(16, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                    .lineLimit(1)
                if journey != nil {
                    Text("Journey · back to \(isSelf ? "your page" : firstName)")
                        .font(.sanka(11.5, weight: .medium))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .lineLimit(1)
                } else {
                    MemberActivityPlace(member: member, bubbles: vm.bubbles)
                    let updated = SankaFormatting.relativeTime(member.location?.recordedAt ?? member.device?.updatedAt)
                    if !updated.isEmpty {
                        Text("Updated \(updated)")
                            .font(.sanka(11.5))
                            .foregroundStyle(SankaColors.muted)
                            .lineLimit(1)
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
                    .font(.system(size: 22))
                    .foregroundStyle(SankaColors.muted)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Close \(member.displayName)")
        }
    }

    private func backToPage() {
        SankaHaptics.tap()
        withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
            vm.clearSelectedJourney()
        }
    }

    // MARK: - Overview

    private struct InfoTile: Identifiable {
        let symbol: String
        let value: String
        let caption: String
        let tint: Color
        var id: String { symbol + caption }
    }

    private var infoTiles: [InfoTile] {
        var tiles: [InfoTile] = []
        if let d = member.device {
            if d.batteryLevel >= 0 {
                let symbol = d.isCharging ? "battery.100.bolt"
                    : d.batteryLevel >= 75 ? "battery.100"
                    : d.batteryLevel >= 40 ? "battery.75"
                    : d.batteryLevel >= 20 ? "battery.50" : "battery.25"
                let caption = d.isCharging ? "Charging" : d.lowPowerMode ? "Low Power Mode" : "Battery"
                tiles.append(InfoTile(symbol: symbol, value: "\(d.batteryLevel)%", caption: caption,
                                      tint: d.isCharging ? SankaColors.chargingBlue : SankaColors.batteryColor(d.batteryLevel)))
            }
            if let net = MemberPresence.network(d.networkType) {
                tiles.append(InfoTile(symbol: net.symbol, value: net.label, caption: "Connection", tint: SankaColors.muted))
            }
            let model = SankaFormatting.shortDeviceModel(d.deviceModel)
            if !model.isEmpty {
                let os = [d.osName, d.osVersion].filter { !$0.isEmpty }.joined(separator: " ")
                let android = d.osName.lowercased().contains("android")
                tiles.append(InfoTile(symbol: android ? "candybarphone" : "iphone", value: model, caption: os.isEmpty ? "Phone" : os, tint: SankaColors.muted))
            }
        }
        if let l = member.location {
            let moving = l.activityType != "stationary" && l.activityType != "unknown"
            if moving {
                tiles.append(InfoTile(symbol: "gauge.with.dots.needle.67percent", value: "\(Int((l.speedMPS * 3.6).rounded())) km/h",
                                      caption: SankaColors.activityLabel(l.activityType), tint: SankaColors.activityColor(l.activityType)))
            } else if let since = MemberPageMath.stillSince(vm.historyResponse, now: Date()) {
                let label = MemberPageMath.sinceLabels(since, now: Date(), calendar: .current)
                tiles.append(InfoTile(symbol: "clock", value: label.value, caption: label.caption, tint: SankaColors.activityStationary))
            }
            if !isSelf, let me = vm.ownLocation {
                let meters = MemberPresence.distanceMeters(me.latitude, me.longitude, l.latitude, l.longitude)
                tiles.append(InfoTile(symbol: "location.north.fill", value: SankaFormatting.distance(meters), caption: "From you", tint: SankaColors.brandPrimary))
            } else if l.accuracyM > 0 {
                tiles.append(InfoTile(symbol: "scope", value: "±\(Int(l.accuracyM.rounded())) m", caption: "Accuracy", tint: SankaColors.muted))
            }
        }
        return tiles
    }

    @ViewBuilder
    private var overview: some View {
        if !member.sharingVisible {
            notice(isSelf ? "You have paused location sharing." : "\(firstName) has paused location sharing.",
                   symbol: "eye.slash.fill", tint: SankaColors.ghostViolet)
        } else {
            let tiles = infoTiles
            if !tiles.isEmpty {
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
                    ForEach(tiles) { tileView($0) }
                }
            }
        }
        if let hist = vm.historyResponse {
            periodStats(hist)
        }
    }

    private func tileView(_ tile: InfoTile) -> some View {
        HStack(spacing: 10) {
            Image(systemName: tile.symbol)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(tile.tint)
                .frame(width: 32, height: 32)
                .background(tile.tint.opacity(0.14), in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(tile.value)
                    .font(.sanka(14, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                    .lineLimit(1)
                Text(tile.caption)
                    .font(.sanka(11))
                    .foregroundStyle(SankaColors.muted)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 9)
        .background(SankaColors.bgElevated.opacity(0.6), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func periodStats(_ hist: MemberHistoryResponse) -> some View {
        let today = MemberPageMath.dayTotals(hist.segments, day: Date(), calendar: .current)
        let s = hist.summary
        return VStack(alignment: .leading, spacing: 10) {
            statsLine("Today", onFoot: today.onFootM, driving: today.drivingM, stops: today.stops)
            if hist.coveredDays > 1 {
                statsLine("Last \(MemberHistoryResponse.daysLabel(hist.coveredDays))",
                          onFoot: s.walkingDistanceM + s.runningDistanceM,
                          driving: s.drivingDistanceM + s.cyclingDistanceM + s.transitDistanceM,
                          stops: s.stopCount)
            }
        }
    }

    private func statsLine(_ label: String, onFoot: Double, driving: Double, stops: Int) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(label)
                .font(.sanka(12, weight: .semibold))
                .foregroundStyle(SankaColors.muted)
            HStack(spacing: 6) {
                compactStatChip(symbol: "figure.walk", value: SankaFormatting.distance(onFoot), color: SankaColors.activityWalking)
                compactStatChip(symbol: "car.fill", value: SankaFormatting.distance(driving), color: SankaColors.activityDriving)
                compactStatChip(symbol: "mappin.circle.fill", value: "\(stops) \(stops == 1 ? "stop" : "stops")", color: SankaColors.activityStationary)
            }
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
            notice(error)
        } else {
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Loading journeys…")
                    .font(.sanka(12.5))
                    .foregroundStyle(SankaColors.muted)
            }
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
                    .font(.sanka(15, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                Spacer(minLength: 4)
                if hist.placesPending == true {
                    ProgressView().controlSize(.mini)
                    Text("Finding places…")
                        .font(.sanka(11))
                        .foregroundStyle(SankaColors.muted)
                }
            }
            if hist.timeline == nil && !hist.segments.isEmpty {
                Text("Your Sanka server needs updating to group these into journeys with place names.")
                    .font(.sanka(11.5))
                    .foregroundStyle(SankaColors.batteryMedium)
            } else if !timeline.isEmpty {
                Text("\(journeys) \(journeys == 1 ? "journey" : "journeys") · \(stays) \(stays == 1 ? "place" : "places")"
                     + (hist.coveredDays > 0 ? " · last \(MemberHistoryResponse.daysLabel(hist.coveredDays))" : ""))
                    .font(.sanka(11.5))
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

    private var messageButton: some View {
        Button {
            SankaHaptics.tap()
            Task { await vm.openChatWith(userId: member.userId) }
        } label: {
            Image(systemName: "bubble.left.fill")
                .font(.system(size: 20, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 56, height: 56)
                .background(SankaColors.brandPrimary, in: Circle())
                .shadow(color: .black.opacity(0.22), radius: 10, y: 4)
        }
        .buttonStyle(.plain)
        .padding(.trailing, 18)
        .padding(.bottom, 16)
        .accessibilityLabel("Message \(member.displayName)")
    }

    private func notice(_ text: String, symbol: String = "info.circle.fill", tint: Color = SankaColors.muted) -> some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(tint)
            Text(text)
                .font(.sanka(13))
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

    /// "Since 2:58 PM" today; "Since yesterday" / "Since Mon" with the time in the caption otherwise.
    static func sinceLabels(_ iso: String, now: Date, calendar: Calendar) -> (value: String, caption: String) {
        guard let at = SankaFormatting.parseISO(iso) else { return ("Here now", "At this place") }
        func format(_ pattern: String) -> String {
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_US_POSIX")
            f.timeZone = calendar.timeZone
            f.dateFormat = pattern
            return f.string(from: at)
        }
        let clock = format("h:mm a")
        if calendar.isDate(at, inSameDayAs: now) { return ("Since \(clock)", "At this place") }
        let startOfToday = calendar.startOfDay(for: now)
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: startOfToday), at >= yesterday {
            return ("Since yesterday", "At this place · \(clock)")
        }
        if let week = calendar.date(byAdding: .day, value: -6, to: startOfToday), at >= week {
            return ("Since \(format("EEE"))", "At this place · \(clock)")
        }
        return ("Since \(format("MMM d"))", "At this place · \(clock)")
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