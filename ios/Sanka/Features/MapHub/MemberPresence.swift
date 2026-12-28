import CoreLocation
import SwiftUI

enum MemberPresence {
    static func distanceMeters(_ lat1: Double, _ lng1: Double, _ lat2: Double, _ lng2: Double) -> Double {
        let r = 6_371_000.0
        let dLat = (lat2 - lat1) * .pi / 180
        let dLng = (lng2 - lng1) * .pi / 180
        let a = pow(sin(dLat / 2), 2) + cos(lat1 * .pi / 180) * cos(lat2 * .pi / 180) * pow(sin(dLng / 2), 2)
        return 2 * r * asin(sqrt(a))
    }

    /// The smallest active bubble that contains the point, so "Home" wins over a larger "Neighborhood".
    static func bubbleContaining(latitude: Double, longitude: Double, bubbles: [BubbleDto]) -> BubbleDto? {
        bubbles
            .filter { $0.isActive && distanceMeters(latitude, longitude, $0.centerLat, $0.centerLng) <= $0.radiusM }
            .min { $0.radiusM < $1.radiusM }
    }

    /// Short "where" text for a reverse-geocoded address: neighborhood, else city, else province.
    static func shortPlaceName(subLocality: String?, locality: String?, subAdministrativeArea: String?, administrativeArea: String?) -> String? {
        [subLocality, locality, subAdministrativeArea, administrativeArea]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first { !$0.isEmpty }
    }

    /// "5G" / "4G" / "Wi-Fi" style label and SF Symbol for a device network type.
    static func network(_ type: String) -> (symbol: String, label: String)? {
        switch type.lowercased() {
        case "wifi": return ("wifi", "Wi-Fi")
        case "cellular_5g": return ("cellularbars", "5G")
        case "cellular_lte": return ("cellularbars", "4G")
        case "cellular_3g": return ("cellularbars", "3G")
        case "cellular_2g": return ("cellularbars", "E")
        case "cellular": return ("cellularbars", "Cell")
        case "offline": return ("wifi.slash", "Offline")
        default: return nil
        }
    }

    /// Explains *why* a member has no live location yet instead of showing one generic placeholder.
    static func noLocationReason(
        member: GroupMemberLiveDto,
        isSelf: Bool = false,
        selfTrackingEnabled: Bool = true,
        selfPermissionDenied: Bool = false,
        selfGloballyPaused: Bool = false
    ) -> String {
        if !member.sharingVisible {
            return "Sharing paused"
        }
        if isSelf {
            if selfPermissionDenied { return "Location permission is off" }
            if selfGloballyPaused { return "Your sharing is paused" }
            if !selfTrackingEnabled { return "This phone's GPS is off" }
            return "Waiting for GPS fix…"
        }
        let first = member.displayName.split(separator: " ").first.map(String.init) ?? member.displayName
        guard let dev = member.device else {
            return "\(first) hasn't opened Sanka yet"
        }
        switch dev.locationPermission.lowercased() {
        case "denied", "restricted":
            return "Location access off on \(first)'s phone"
        case "when_in_use":
            return "\(first) only shares while app is open"
        default:
            break
        }
        if dev.networkType.lowercased() == "offline" {
            return "\(first)'s phone is offline"
        }
        return "Waiting for GPS from \(first)'s phone"
    }
}

/// Cached reverse geocoding (about 110 m buckets) so scrolling the member list stays cheap.
/// CLGeocoder handles one request at a time, so lookups are queued.
@MainActor
final class PlaceNameCache: ObservableObject {
    static let shared = PlaceNameCache()

    @Published private(set) var names: [String: String] = [:]
    private var queue: [(key: String, location: CLLocation)] = []
    private var inFlight = false
    private let geocoder = CLGeocoder()

    private func key(_ lat: Double, _ lng: Double) -> String {
        String(format: "%.3f,%.3f", lat, lng)
    }

    func name(latitude: Double, longitude: Double) -> String? {
        let k = key(latitude, longitude)
        if let cached = names[k] { return cached.isEmpty ? nil : cached }
        if !queue.contains(where: { $0.key == k }) {
            queue.append((k, CLLocation(latitude: latitude, longitude: longitude)))
            // Defer so lookups never mutate published state during a view update.
            DispatchQueue.main.async { [weak self] in self?.pump() }
        }
        return nil
    }

    private func pump() {
        guard !inFlight, !queue.isEmpty else { return }
        let next = queue.removeFirst()
        if names[next.key] != nil { pump(); return }
        inFlight = true
        geocoder.reverseGeocodeLocation(next.location) { [weak self] placemarks, _ in
            Task { @MainActor in
                guard let self else { return }
                let p = placemarks?.first
                let name = MemberPresence.shortPlaceName(
                    subLocality: p?.subLocality,
                    locality: p?.locality,
                    subAdministrativeArea: p?.subAdministrativeArea,
                    administrativeArea: p?.administrativeArea
                )
                // Misses are remembered (as empty) so offline devices don't retry on every redraw.
                self.names[next.key] = name ?? ""
                self.inFlight = false
                self.pump()
            }
        }
    }
}

/// Right-aligned "Walking · in Makati" / "Stationary · at Home" label for a member.
/// Compact mode (floating card) keeps only the activity icon when a place is known.
struct MemberActivityPlace: View {
    let member: GroupMemberLiveDto
    let bubbles: [BubbleDto]
    var compact = false
    var isSelf = false
    var selfTrackingEnabled = true
    var selfPermissionDenied = false
    var selfGloballyPaused = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject private var places = PlaceNameCache.shared
    @State private var showUnknownReason = false

    /// Walking around a mall: "in SM Aura"; standing in it: "at SM Aura"; a landmark close by: "near Jollibee".
    static func establishmentPreposition(_ loc: LiveLocationDto) -> String {
        let still = loc.activityType == "stationary"
        if loc.place?.inside == true { return still ? "at" : "in" }
        return still && loc.place?.isNear != true ? "at" : "near"
    }

    var body: some View {
        let allowWrap = dynamicTypeSize.isAccessibilitySize
        if !member.sharingVisible {
            HStack(spacing: 4) {
                Image(systemName: "eye.slash.fill").font(.caption.weight(.semibold))
                Text("Sharing paused").font(.sanka(.caption, weight: .semibold))
            }
            .foregroundStyle(SankaColors.ghostViolet)
            .lineLimit(allowWrap ? 2 : 1)
        } else if let loc = member.location {
            let bubble = MemberPresence.bubbleContaining(latitude: loc.latitude, longitude: loc.longitude, bubbles: bubbles)
            // The server names nearby establishments ("Jollibee"); the phone's geocoder only knows areas.
            let establishment = bubble == nil ? loc.place?.name.flatMap { $0.isEmpty ? nil : $0 } : nil
            let serverArea = bubble == nil && establishment == nil ? (loc.place?.area ?? loc.place?.city).flatMap { $0.isEmpty ? nil : $0 } : nil
            let placeName = bubble == nil && establishment == nil
                ? (serverArea ?? places.name(latitude: loc.latitude, longitude: loc.longitude))
                : nil
            let hasPlace = bubble != nil || establishment != nil || placeName != nil
            let activity = loc.displayActivity
            let isUnknown = activity == "unknown"
            let color = SankaColors.activityColor(activity)
            let layout = allowWrap
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
                : AnyLayout(HStackLayout(spacing: 4))

            layout {
                if isUnknown {
                    Button {
                        SankaHaptics.tap()
                        showUnknownReason = true
                    } label: {
                        HStack(spacing: 3) {
                            Image(systemName: SankaColors.activitySymbol(activity))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(color)
                            if !compact || !hasPlace {
                                Text(SankaColors.activityLabel(activity))
                                    .font(.sanka(.caption, weight: .semibold))
                                    .foregroundStyle(color)
                                    .fixedSize(horizontal: !allowWrap, vertical: false)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("Tap to see why activity is unknown")
                } else {
                    HStack(spacing: 4) {
                        Image(systemName: SankaColors.activitySymbol(activity))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(color)
                        if !compact || !hasPlace {
                            Text(SankaColors.activityLabel(activity))
                                .font(.sanka(.caption, weight: .semibold))
                                .foregroundStyle(color)
                                .fixedSize(horizontal: !allowWrap, vertical: false)
                        }
                    }
                }
                if let bubble {
                    HStack(spacing: 4) {
                        if !compact && !allowWrap { Text("·").font(.sanka(.caption)).foregroundStyle(SankaColors.muted) }
                        Image(systemName: SankaIconCatalog.bubbleSymbol(bubble.icon))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                        Text("at \(bubble.name)")
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .truncationMode(.tail)
                    }
                } else if let establishment {
                    HStack(spacing: 4) {
                        if !compact && !allowWrap { Text("·").font(.sanka(.caption)).foregroundStyle(SankaColors.muted) }
                        Image(systemName: TimelineLabels.kindSymbol(loc.place?.kind))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SankaColors.muted)
                        Text("\(Self.establishmentPreposition(loc)) \(establishment)")
                            .font(.sanka(.caption, weight: .medium))
                            .foregroundStyle(SankaColors.muted)
                            .truncationMode(.tail)
                    }
                } else if let placeName {
                    HStack(spacing: 4) {
                        if !compact && !allowWrap { Text("·").font(.sanka(.caption)).foregroundStyle(SankaColors.muted) }
                        Text("in \(placeName)")
                            .font(.sanka(.caption, weight: .medium))
                            .foregroundStyle(SankaColors.muted)
                            .truncationMode(.tail)
                    }
                }
            }
            .lineLimit(allowWrap ? 3 : 1)
            .alert("Activity unknown", isPresented: $showUnknownReason) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(SankaFormatting.unknownActivityReason(displayName: member.displayName, location: loc))
            }
        } else {
            let reason = MemberPresence.noLocationReason(
                member: member,
                isSelf: isSelf,
                selfTrackingEnabled: selfTrackingEnabled,
                selfPermissionDenied: selfPermissionDenied,
                selfGloballyPaused: selfGloballyPaused
            )
            Text(reason)
                .font(.sanka(.caption))
                .foregroundStyle(SankaColors.muted)
                .lineLimit(allowWrap ? 3 : 1)
                .truncationMode(.tail)
        }
    }
}

/// Left-aligned battery · network · phone line (plain icons, no pill backgrounds).
struct MemberDeviceLine: View {
    let device: DeviceStatus?
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        if let d = device {
            let allowWrap = dynamicTypeSize.isAccessibilitySize
            let layout = allowWrap
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
                : AnyLayout(HStackLayout(spacing: 10))
            layout {
                if d.batteryLevel >= 0 {
                    let color = d.isCharging ? SankaColors.chargingBlue : SankaColors.batteryColor(d.batteryLevel)
                    let icon = d.isCharging ? "battery.100.bolt"
                        : d.batteryLevel >= 75 ? "battery.100"
                        : d.batteryLevel >= 40 ? "battery.75"
                        : d.batteryLevel >= 20 ? "battery.50" : "battery.25"
                    stat(icon, "\(d.batteryLevel)%" + (d.batteryIsStale ? " · \(d.batteryAge)" : ""), tint: d.batteryIsStale ? SankaColors.muted : color, allowWrap: allowWrap)
                        .fixedSize(horizontal: !allowWrap, vertical: false)
                }
                if let net = MemberPresence.network(d.networkType) {
                    stat(net.symbol, net.label, tint: SankaColors.muted, allowWrap: allowWrap)
                        .fixedSize(horizontal: !allowWrap, vertical: false)
                }
                let model = SankaFormatting.shortDeviceModel(d.deviceModel)
                if !model.isEmpty {
                    stat("iphone", model, tint: SankaColors.muted, allowWrap: allowWrap)
                        .layoutPriority(-1)
                }
            }
        }
    }

    private func stat(_ symbol: String, _ text: String, tint: Color, allowWrap: Bool) -> some View {
        HStack(spacing: 3) {
            Image(systemName: symbol)
                .font(.caption.weight(.medium))
                .foregroundStyle(tint)
            Text(text)
                .font(.sanka(.caption, weight: .medium))
                .foregroundStyle(SankaColors.muted)
                .lineLimit(allowWrap ? 2 : 1)
                .truncationMode(.tail)
        }
    }
}

/// Two views on one line: the leading one left-aligned, the trailing one right-aligned and capped
/// at a fraction of the width, so a long name can't push the status off (or the reverse).
struct LeadingTrailingRow: Layout {
    var trailingMaxFraction: CGFloat = 0.55
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard subviews.count == 2 else { return .zero }
        let ideals = subviews.map { $0.sizeThatFits(.unspecified) }
        let width = proposal.width ?? (ideals[0].width + spacing + ideals[1].width)
        let widths = split(width, ideals)
        let h0 = subviews[0].sizeThatFits(ProposedViewSize(width: widths.0, height: nil)).height
        let h1 = subviews[1].sizeThatFits(ProposedViewSize(width: widths.1, height: nil)).height
        return CGSize(width: width, height: max(h0, h1))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard subviews.count == 2 else { return }
        let ideals = subviews.map { $0.sizeThatFits(.unspecified) }
        let (lw, tw) = split(bounds.width, ideals)
        subviews[0].place(at: CGPoint(x: bounds.minX, y: bounds.midY), anchor: .leading, proposal: ProposedViewSize(width: lw, height: nil))
        subviews[1].place(at: CGPoint(x: bounds.maxX, y: bounds.midY), anchor: .trailing, proposal: ProposedViewSize(width: tw, height: nil))
    }

    private func split(_ width: CGFloat, _ ideals: [CGSize]) -> (CGFloat, CGFloat) {
        let available = max(0, width - spacing)
        var trailing = min(ideals[1].width, width * trailingMaxFraction)
        let leading = min(ideals[0].width, available - trailing)
        // Hand any room the leading view doesn't need back to the trailing one.
        trailing = min(ideals[1].width, available - leading)
        return (max(0, available - trailing), max(0, trailing))
    }
}

/// `LeadingTrailingRow` as a plain view: `SplitLine { name } trailing: { status }`.
/// Automatically stacks vertically at accessibility Dynamic Type sizes so neither side clips.
struct SplitLine<Leading: View, Trailing: View>: View {
    var trailingMaxFraction: CGFloat = 0.55
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ViewBuilder let leading: () -> Leading
    @ViewBuilder let trailing: () -> Trailing

    var body: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                leading()
                trailing()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            let layout = LeadingTrailingRow(trailingMaxFraction: trailingMaxFraction)
            layout {
                leading()
                trailing()
            }
        }
    }
}