import SwiftUI

/// How a place reads in the timeline: a bubble name wins, then an establishment, then the area.
struct PlaceLabel: Equatable {
    let title: String
    var subtitle: String? = nil
    /// Icon name of the bubble the place falls in, if any.
    var bubbleIcon: String? = nil
    var kind: String? = nil
    /// The point is within the establishment's area (a mall, campus, park).
    var inside = false

    var inBubble: Bool { bubbleIcon != nil }
}

/// A point sampled along a journey and what the server calls it (nil until known).
struct JourneyPlace: Equatable {
    let lat: Double
    let lng: Double
    let timeMs: Int64
    var place: PlaceDto?
}

enum TimelineLabels {
    static func placeLabel(_ place: PlaceDto?, latitude: Double, longitude: Double, bubbles: [BubbleDto], fallbackName: String? = nil) -> PlaceLabel? {
        if let bubble = MemberPresence.bubbleContaining(latitude: latitude, longitude: longitude, bubbles: bubbles) {
            return PlaceLabel(title: bubble.name, bubbleIcon: bubble.icon)
        }
        func clean(_ s: String?) -> String? {
            guard let t = s?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty else { return nil }
            return t
        }
        let name = clean(place?.name), area = clean(place?.area), city = clean(place?.city), street = clean(place?.street)
        if let name {
            var parts: [String] = []
            if let first = area ?? street { parts.append(first) }
            if let city, !parts.contains(city) { parts.append(city) }
            let title = place?.isNear == true ? "Near \(name)" : name
            return PlaceLabel(title: title, subtitle: parts.isEmpty ? nil : parts.joined(separator: ", "), kind: place?.kind,
                              inside: place?.inside == true)
        }
        if let area { return PlaceLabel(title: area, subtitle: city) }
        if let street { return PlaceLabel(title: street, subtitle: city) }
        if let city { return PlaceLabel(title: city) }
        if let fallback = clean(fallbackName) { return PlaceLabel(title: fallback) }
        return nil
    }

    /// An activity's place: "at Home", "in SM Aura" (walking inside it), "near Jollibee", then the area.
    static func segmentPlaceText(_ label: PlaceLabel, stopped: Bool) -> String {
        let phrase: String
        if label.title.hasPrefix("Near ") {
            phrase = "near " + label.title.dropFirst(5)
        } else if label.inside {
            phrase = (stopped ? "at " : "in ") + label.title
        } else {
            phrase = (stopped ? "at " : "near ") + label.title
        }
        return phrase + (label.subtitle.map { " · \($0)" } ?? "")
    }

    /// "Home → SM North EDSA", "Home → now near Katipunan" while still travelling.
    static func journeyTitle(start: PlaceLabel?, end: PlaceLabel?, ongoing: Bool) -> String {
        let from = start?.title
        let to = end?.title
        if let from {
            if ongoing {
                if let to, to != from {
                    let landmark = to.hasPrefix("Near ") ? String(to.dropFirst(5)) : to
                    return "\(from) → now near \(landmark)"
                }
                return "Left \(from)"
            }
            if let to { return "\(from) → \(to)" }
            return "From \(from)"
        }
        if let to { return "To \(to)" }
        return ongoing ? "On the move" : "Journey"
    }

    /// Points about every `minSpacingM` (more apart on long journeys) along a time-ordered path,
    /// ends included, at most `max`.
    static func samplePath(_ points: [JourneyPlace], max maxCount: Int = 40, minSpacingM: Double = 200) -> [JourneyPlace] {
        guard points.count > 2 else { return points }
        func dist(_ a: JourneyPlace, _ b: JourneyPlace) -> Double { MemberPresence.distanceMeters(a.lat, a.lng, b.lat, b.lng) }
        var total = 0.0
        for i in 1..<points.count { total += dist(points[i - 1], points[i]) }
        let spacing = max(minSpacingM, total / Double(maxCount - 1))
        var out = [points[0]]
        var since = 0.0
        for i in 1..<(points.count - 1) {
            since += dist(points[i - 1], points[i])
            if since >= spacing && out.count < maxCount - 1 {
                out.append(points[i])
                since = 0
            }
        }
        out.append(points[points.count - 1])
        return out
    }

    /// The known place nearest a replay position, among the samples just before and after `timeMs`.
    static func journeyPlace(at samples: [JourneyPlace], lat: Double, lng: Double, timeMs: Int64) -> PlaceDto? {
        guard !samples.isEmpty else { return nil }
        let k = max(0, samples.lastIndex { $0.timeMs <= timeMs } ?? 0)
        return (k - 1...k + 1)
            .compactMap { samples.indices.contains($0) ? samples[$0] : nil }
            .filter { $0.place != nil }
            .min { MemberPresence.distanceMeters($0.lat, $0.lng, lat, lng) < MemberPresence.distanceMeters($1.lat, $1.lng, lat, lng) }?
            .place
    }

    /// Where a replay is right now: "At Home" (bubbles first), "Near Jollibee · Katipunan Avenue",
    /// or the street and area.
    static func replayLocation(_ place: PlaceDto?, latitude: Double, longitude: Double, bubbles: [BubbleDto]) -> String? {
        if let bubble = MemberPresence.bubbleContaining(latitude: latitude, longitude: longitude, bubbles: bubbles) {
            return "At \(bubble.name)"
        }
        guard let place else { return nil }
        func clean(_ s: String?) -> String? {
            guard let t = s?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty else { return nil }
            return t
        }
        let name = clean(place.name), street = clean(place.street), area = clean(place.area), city = clean(place.city)
        func join(_ parts: [String?], _ sep: String) -> String {
            var out: [String] = []
            for p in parts.compactMap({ $0 }) where !out.contains(p) { out.append(p) }
            return out.joined(separator: sep)
        }
        if let name { return join([(place.isNear ? "Near " : "At ") + name, street ?? area], " · ") }
        if let street { return join([street, area ?? city], ", ") }
        if let area { return join([area, city], ", ") }
        return city
    }

    /// SF Symbol for an OpenStreetMap place kind (amenity / shop value).
    static func kindSymbol(_ kind: String?) -> String {
        switch kind?.lowercased() {
        case "cafe", "coffee", "tea": return "cup.and.saucer.fill"
        case "restaurant", "fast_food", "food_court", "bar", "pub", "bakery", "ice_cream": return "fork.knife"
        case "mall", "retail", "supermarket", "convenience", "department_store", "marketplace", "clothes", "hardware": return "bag.fill"
        case "school", "university", "college", "kindergarten", "library": return "graduationcap.fill"
        case "hospital", "clinic", "pharmacy", "doctors", "dentist", "chemist": return "cross.case.fill"
        case "fuel", "charging_station": return "fuelpump.fill"
        case "place_of_worship", "church", "cathedral", "chapel", "mosque": return "building.columns.fill"
        case "bank", "townhall", "government", "courthouse": return "banknote.fill"
        case "gym", "fitness_centre", "sports_centre", "stadium": return "dumbbell.fill"
        case "park", "garden", "playground", "nature_reserve": return "leaf.fill"
        case "station", "halt", "tram_stop": return "tram.fill"
        case "aerodrome", "terminal": return "airplane"
        case "hotel", "hostel", "guest_house", "motel": return "bed.double.fill"
        case "office", "company", "coworking", "commercial": return "briefcase.fill"
        default: return "mappin.circle.fill"
        }
    }
}

/// Newest-first list of stays and journeys ("Home → Office" with its walks, drives and stops).
struct JourneyTimelineView: View {
    let history: MemberHistoryResponse
    let bubbles: [BubbleDto]
    /// When set, only this journey is listed (expanded) so the timeline follows the map highlight.
    var selectedJourneyId: String? = nil
    /// The activity being replayed lights up and scrolls into view.
    @ObservedObject var replaySegments: ReplaySegmentTracker
    var scrollProxy: ScrollViewProxy? = nil
    let onFocusEntry: (TimelineEntryDto) -> Void
    let onFocusSegment: (ActivitySegmentDto) -> Void

    @State private var toggled: Set<String> = []
    @ObservedObject private var places = PlaceNameCache.shared
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var timeline: [TimelineEntryDto] { history.timeline ?? [] }

    private struct Row: Identifiable {
        let id: String
        var dayTitle: String? = nil
        var index: Int? = nil
    }

    private static let dayFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "EEE, MMM d"
        return f
    }()

    private func dayTitle(_ date: Date) -> String {
        let cal = Calendar.current
        if cal.isDateInToday(date) { return "Today" }
        if cal.isDateInYesterday(date) { return "Yesterday" }
        return Self.dayFormatter.string(from: date)
    }

    private final class CachedRows {
        let rows: [Row]
        init(rows: [Row]) {
            self.rows = rows
        }
    }

    private static let rowsCache: NSCache<NSString, CachedRows> = {
        let c = NSCache<NSString, CachedRows>()
        c.countLimit = 64
        return c
    }()

    /// All journeys start collapsed by default; tapping the chevron or selecting a journey expands it.
    static func isJourneyExpanded(entryId: String, startedAt: String, selectedJourneyId: String?, toggled: Set<String>) -> Bool {
        startedAt == selectedJourneyId || toggled.contains(entryId)
    }

    private func cachedLayout() -> CachedRows {
        let cal = Calendar.current
        let todayKey = Int(cal.startOfDay(for: Date()).timeIntervalSince1970)
        let cacheKey = "\(history.userId)|\(timeline.count)|\(timeline.first?.startedAt ?? "")|\(timeline.last?.endedAt ?? "")|\(selectedJourneyId ?? "")|\(todayKey)" as NSString
        if let hit = Self.rowsCache.object(forKey: cacheKey) {
            return hit
        }
        let builtRows: [Row]
        if let sel = selectedJourneyId, let i = timeline.firstIndex(where: { $0.isJourney && $0.startedAt == sel }) {
            builtRows = [Row(id: timeline[i].id, index: i)]
        } else {
            let days = timeline.compactMap { SankaFormatting.parseISO($0.endedAt).map { cal.startOfDay(for: $0) } }
            let multiDay = Set(days).count > 1 || days.first.map { !cal.isDateInToday($0) } == true
            var out: [Row] = []
            out.reserveCapacity(timeline.count + 8)
            var lastDay: Date?
            for i in timeline.indices.reversed() {
                let e = timeline[i]
                if multiDay, let end = SankaFormatting.parseISO(e.endedAt) {
                    let day = cal.startOfDay(for: end)
                    if day != lastDay {
                        out.append(Row(id: "day-\(day.timeIntervalSince1970)", dayTitle: dayTitle(day)))
                        lastDay = day
                    }
                }
                out.append(Row(id: e.id, index: i))
            }
            builtRows = out
        }
        let result = CachedRows(rows: builtRows)
        Self.rowsCache.setObject(result, forKey: cacheKey)
        return result
    }

    var body: some View {
        let layout = cachedLayout()
        LazyVStack(spacing: 12) {
            ForEach(layout.rows) { row in
                if let title = row.dayTitle {
                    HStack(spacing: 6) {
                        Text(title)
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(SankaColors.brandPrimary.opacity(0.11), in: Capsule())
                        Spacer(minLength: 0)
                    }
                    .padding(.top, 8)
                    .padding(.bottom, 2)
                } else if let i = row.index {
                    let e = timeline[i]
                    if e.isJourney {
                        let selected = e.startedAt == selectedJourneyId
                        let isOpen = Self.isJourneyExpanded(entryId: e.id, startedAt: e.startedAt, selectedJourneyId: selectedJourneyId, toggled: toggled)
                        journeyCard(e, open: isOpen, selected: selected)
                            .transition(.opacity)
                    } else {
                        stayCard(e)
                    }
                }
            }
        }
        .animation(.spring(response: 0.34, dampingFraction: 0.86), value: toggled)
        .animation(.spring(response: 0.36, dampingFraction: 0.86), value: selectedJourneyId)
        .animation(.easeInOut(duration: 0.25), value: replaySegments.activeSegment)
        .onChange(of: replaySegments.activeSegment) { _, idx in
            guard selectedJourneyId != nil, let idx, let scrollProxy else { return }
            withAnimation(.easeInOut(duration: 0.35)) { scrollProxy.scrollTo("seg-\(idx)", anchor: .center) }
        }
    }

    /// Bubbles first, then the server's place, then the phone's own geocoder as a last resort.
    private func label(_ place: PlaceDto?, _ lat: Double, _ lng: Double) -> PlaceLabel? {
        var fallback: String?
        if MemberPresence.bubbleContaining(latitude: lat, longitude: lng, bubbles: bubbles) == nil, place?.isEmpty ?? true {
            fallback = places.name(latitude: lat, longitude: lng)
        }
        return TimelineLabels.placeLabel(place, latitude: lat, longitude: lng, bubbles: bubbles, fallbackName: fallback)
    }

    private func symbol(for label: PlaceLabel?) -> String {
        if let icon = label?.bubbleIcon { return SankaIconCatalog.bubbleSymbol(icon) }
        return TimelineLabels.kindSymbol(label?.kind)
    }

    private func journeyCard(_ e: TimelineEntryDto, open: Bool, selected: Bool) -> some View {
        let start = label(e.startPlace, e.startLat, e.startLng)
        let end = label(e.endPlace, e.endLat, e.endLng)
        let tint = SankaColors.activityColor(e.primaryActivity)
        let segs = e.segments.compactMap { history.segments.indices.contains($0) ? history.segments[$0] : nil }
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        let maxKmh = MemberPageView.maxKmh(segs)
        // One icon per kind of movement (a bike ride shows as driving).
        var seen = Set<String>()
        let buckets = e.activities.map(SankaColors.activityBucket).filter { $0 != "stationary" && seen.insert($0).inserted }

        return VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                if JourneyPathPreview.hasPath(segs) {
                    JourneyPathPreview(segments: segs)
                        .frame(width: 68, height: 68)
                        .background(tint.opacity(0.10), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                } else {
                    Image(systemName: SankaColors.activitySymbol(e.primaryActivity))
                        .font(.headline)
                        .foregroundStyle(tint)
                        .frame(width: 40, height: 40)
                        .background(tint.opacity(0.15), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline, spacing: 4) {
                        if let icon = start?.bubbleIcon {
                            Image(systemName: SankaIconCatalog.bubbleSymbol(icon))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SankaColors.brandPrimary)
                        }
                        Text(TimelineLabels.journeyTitle(start: start, end: end, ongoing: e.isOngoing))
                            .font(.sanka(.subheadline, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                            .lineLimit(dynamicTypeSize.isAccessibilitySize ? 4 : 2)
                            .multilineTextAlignment(.leading)
                    }
                    Text("\(SankaFormatting.shortTimeString(e.startedAt)) – \(e.isOngoing ? "now" : SankaFormatting.shortTimeString(e.endedAt)) · \(SankaFormatting.duration(e.durationSec)) · \(SankaFormatting.distance(e.distanceM))")
                        .font(.sanka(.caption))
                        .foregroundStyle(SankaColors.muted)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? 3 : 1)
                    if buckets.count > 1 || e.isOngoing || maxKmh > 0 {
                        HStack(spacing: 5) {
                            if e.isOngoing {
                                Circle().fill(SankaColors.activityWalking).frame(width: 7, height: 7)
                                Text("In progress")
                                    .font(.sanka(.caption2, weight: .semibold))
                                    .foregroundStyle(SankaColors.activityWalking)
                            }
                            ForEach(buckets, id: \.self) { act in
                                Image(systemName: SankaColors.activitySymbol(act))
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(SankaColors.activityColor(act))
                            }
                            if maxKmh > 0 {
                                Image(systemName: "gauge.with.dots.needle.67percent")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(SankaColors.activityRunning)
                                Text("max \(maxKmh) km/h")
                                    .font(.sanka(.caption2, weight: .semibold))
                                    .foregroundStyle(SankaColors.muted)
                            }
                        }
                        .padding(.top, 2)
                    }
                }
                Spacer(minLength: 4)
                if !segs.isEmpty && !selected {
                    Button {
                        SankaHaptics.tick()
                        if toggled.contains(e.id) { toggled.remove(e.id) } else { toggled.insert(e.id) }
                    } label: {
                        Image(systemName: "chevron.down")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(SankaColors.muted)
                            .rotationEffect(.degrees(open ? 180 : 0))
                            .frame(width: 34, height: 34)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(open ? "Hide activities" : "Show activities")
                }
            }
            .padding(12)
            .contentShape(Rectangle())
            .onTapGesture {
                SankaHaptics.tap()
                onFocusEntry(e)
            }

            if open {
                VStack(spacing: 0) {
                    let indexes = e.segments.filter { history.segments.indices.contains($0) }
                    ForEach(Array(segs.enumerated()), id: \.offset) { i, seg in
                        let historyIndex = indexes.indices.contains(i) ? indexes[i] : -1
                        segmentRow(seg, first: i == 0, last: i == segs.count - 1,
                                   active: selected && historyIndex == replaySegments.activeSegment)
                            .id("seg-\(historyIndex)")
                    }
                }
                .padding(.leading, 12)
                .padding(.trailing, 10)
                .padding(.bottom, 10)
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .background(
            ZStack(alignment: .leading) {
                shape.fill(SankaColors.bgSurface)
                Rectangle()
                    .fill(selected ? SankaColors.brandPrimary : tint.opacity(0.75))
                    .frame(width: 3.5)
            }
        )
        .overlay(shape.stroke(selected ? SankaColors.brandPrimary : (e.isOngoing ? tint.opacity(0.55) : tint.opacity(0.22)), lineWidth: selected ? 2 : 1))
        .clipShape(shape)
    }

    private func segmentRow(_ seg: ActivitySegmentDto, first: Bool, last: Bool, active: Bool = false) -> some View {
        let stopped = seg.isStop || seg.activityType == "stationary"
        let tint = stopped ? SankaColors.activityStationary : SankaColors.activityColor(seg.activityType)
        let vehicle = SankaColors.activityBucket(seg.activityType) == "driving"
        let place = (!vehicle || stopped) ? label(seg.place, seg.centerLat, seg.centerLng) : nil
        let topKmh = Int((seg.maxSpeedMPS * 3.6).rounded())
        let speed = (!stopped && vehicle && seg.avgSpeedMPS > 0.5)
            ? " · \(Int(seg.avgSpeedMPS * 3.6)) km/h" + (topKmh > Int(seg.avgSpeedMPS * 3.6) ? " · max \(topKmh)" : "")
            : ""
        let title = stopped
            ? "Stopped · \(SankaFormatting.duration(seg.durationSec))"
            : "\(SankaColors.activityLabel(seg.activityType)) · \(SankaFormatting.distance(seg.distanceM))\(speed)"

        return Button {
            SankaHaptics.tap()
            onFocusSegment(seg)
        } label: {
            HStack(spacing: 8) {
                ZStack {
                    VStack(spacing: 0) {
                        Rectangle().fill(first ? Color.clear : SankaColors.borderStrong).frame(width: 2)
                        Rectangle().fill(last ? Color.clear : SankaColors.borderStrong).frame(width: 2)
                    }
                    .frame(maxHeight: .infinity)
                    Image(systemName: stopped ? "pause.fill" : SankaColors.activitySymbol(seg.activityType))
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(tint)
                        .frame(width: 24, height: 24)
                        .background(tint.opacity(0.18), in: Circle())
                        .background(SankaColors.bgSurface, in: Circle())
                }
                .frame(width: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.sanka(.footnote, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? 3 : 1)
                    if let place {
                        HStack(spacing: 4) {
                            Image(systemName: symbol(for: place))
                                .font(.caption2.weight(.semibold))
                            Text(TimelineLabels.segmentPlaceText(place, stopped: stopped))
                                .font(.sanka(.caption))
                                .lineLimit(dynamicTypeSize.isAccessibilitySize ? 3 : 1)
                        }
                        .foregroundStyle(place.inBubble ? SankaColors.brandPrimary : SankaColors.muted)
                    }
                }
                .padding(.vertical, 7)
                Spacer(minLength: 4)
                Text(SankaFormatting.shortTimeString(seg.startedAt))
                    .font(.sanka(.caption))
                    .foregroundStyle(SankaColors.muted)
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.trailing, active ? 6 : 0)
            .background(active ? tint.opacity(0.14) : Color.clear, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(active ? tint.opacity(0.55) : Color.clear, lineWidth: 1.5))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func stayCard(_ e: TimelineEntryDto) -> some View {
        let place = label(e.startPlace, e.startLat, e.startLng)
        let tint = place?.inBubble == true ? SankaColors.brandPrimary : SankaColors.activityStationary
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        return Button {
            SankaHaptics.tap()
            onFocusEntry(e)
        } label: {
            HStack(spacing: 10) {
                Image(systemName: symbol(for: place))
                    .font(.headline)
                    .foregroundStyle(tint)
                    .frame(width: 40, height: 40)
                    .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text(place.map { "At \($0.title)" } ?? "Stayed in one place")
                        .font(.sanka(.subheadline, weight: .semibold))
                        .foregroundStyle(place?.inBubble == true ? SankaColors.brandPrimary : SankaColors.ink)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? 3 : 1)
                    if let sub = place?.subtitle {
                        Text(sub)
                            .font(.sanka(.caption))
                            .foregroundStyle(SankaColors.muted)
                            .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
                    }
                    Text("\(SankaFormatting.shortTimeString(e.startedAt)) – \(e.isOngoing ? "now" : SankaFormatting.shortTimeString(e.endedAt)) · \(SankaFormatting.duration(e.durationSec))")
                        .font(.sanka(.caption))
                        .foregroundStyle(SankaColors.muted)
                }
                Spacer(minLength: 0)
            }
            .padding(12)
            .background(SankaColors.bgSurface, in: shape)
            .overlay(shape.stroke(SankaColors.borderSubtle, lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
    }
}
