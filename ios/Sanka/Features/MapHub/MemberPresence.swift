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
    @ObservedObject private var places = PlaceNameCache.shared
    @State private var showUnknownReason = false

    /// Walking around a mall: "in SM Aura"; standing in it: "at SM Aura"; a landmark close by: "near Jollibee".
    static func establishmentPreposition(_ loc: LiveLocationDto) -> String {
        let still = loc.activityType == "stationary"
        if loc.place?.inside == true { return still ? "at" : "in" }
        return still && loc.place?.isNear != true ? "at" : "near"
    }

    var body: some View {
        if !member.sharingVisible {
            HStack(spacing: 4) {
                Image(systemName: "eye.slash.fill").font(.system(size: 11, weight: .semibold))
                Text("Sharing paused").font(.sanka(12, weight: .semibold))
            }
            .foregroundStyle(SankaColors.ghostViolet)
            .lineLimit(1)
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
            HStack(spacing: 4) {
                if isUnknown {
                    Button {
                        SankaHaptics.tap()
                        showUnknownReason = true
                    } label: {
                        HStack(spacing: 3) {
                            Image(systemName: SankaColors.activitySymbol(activity))
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(color)
                            if !compact || !hasPlace {
                                Text(SankaColors.activityLabel(activity))
                                    .font(.sanka(12, weight: .semibold))
                                    .foregroundStyle(color)
                                    .fixedSize()
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("Tap to see why activity is unknown")
                } else {
                    Image(systemName: SankaColors.activitySymbol(activity))
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(color)
                    if !compact || !hasPlace {
                        Text(SankaColors.activityLabel(activity))
                            .font(.sanka(12, weight: .semibold))
                            .foregroundStyle(color)
                            .fixedSize()
                    }
                }
                if let bubble {
                    if !compact { Text("·").font(.sanka(12)).foregroundStyle(SankaColors.muted) }
                    Image(systemName: SankaIconCatalog.bubbleSymbol(bubble.icon))
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                    Text("at \(bubble.name)")
                        .font(.sanka(12, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .truncationMode(.tail)
                } else if let establishment {
                    if !compact { Text("·").font(.sanka(12)).foregroundStyle(SankaColors.muted) }
                    Image(systemName: TimelineLabels.kindSymbol(loc.place?.kind))
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(SankaColors.muted)
                    Text("\(Self.establishmentPreposition(loc)) \(establishment)")
                        .font(.sanka(12, weight: .medium))
                        .foregroundStyle(SankaColors.muted)
                        .truncationMode(.tail)
                } else if let placeName {
                    if !compact { Text("·").font(.sanka(12)).foregroundStyle(SankaColors.muted) }
                    Text("in \(placeName)")
                        .font(.sanka(12, weight: .medium))
                        .foregroundStyle(SankaColors.muted)
                        .truncationMode(.tail)
                }
            }
            .lineLimit(1)
            .alert("Activity unknown", isPresented: $showUnknownReason) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(SankaFormatting.unknownActivityReason(displayName: member.displayName, location: loc))
            }
        } else {
            Text("No location yet")
                .font(.sanka(12))
                .foregroundStyle(SankaColors.muted)
                .lineLimit(1)
        }
    }
}

/// Left-aligned battery · network · phone line (plain icons, no pill backgrounds).
struct MemberDeviceLine: View {
    let device: DeviceStatus?

    var body: some View {
        if let d = device {
            HStack(spacing: 10) {
                if d.batteryLevel >= 0 {
                    let color = d.isCharging ? SankaColors.chargingBlue : SankaColors.batteryColor(d.batteryLevel)
                    let icon = d.isCharging ? "battery.100.bolt"
                        : d.batteryLevel >= 75 ? "battery.100"
                        : d.batteryLevel >= 40 ? "battery.75"
                        : d.batteryLevel >= 20 ? "battery.50" : "battery.25"
                    stat(icon, "\(d.batteryLevel)%" + (d.batteryIsStale ? " · \(d.batteryAge)" : ""), tint: d.batteryIsStale ? SankaColors.muted : color)
                        .fixedSize()
                }
                if let net = MemberPresence.network(d.networkType) {
                    stat(net.symbol, net.label, tint: SankaColors.muted)
                        .fixedSize()
                }
                let model = SankaFormatting.shortDeviceModel(d.deviceModel)
                if !model.isEmpty {
                    stat("iphone", model, tint: SankaColors.muted)
                        .layoutPriority(-1)
                }
            }
        }
    }

    private func stat(_ symbol: String, _ text: String, tint: Color) -> some View {
        HStack(spacing: 3) {
            Image(systemName: symbol)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(tint)
            Text(text)
                .font(.sanka(11.5, weight: .medium))
                .foregroundStyle(SankaColors.muted)
                .lineLimit(1)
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
struct SplitLine<Leading: View, Trailing: View>: View {
    var trailingMaxFraction: CGFloat = 0.55
    @ViewBuilder let leading: () -> Leading
    @ViewBuilder let trailing: () -> Trailing

    var body: some View {
        let layout = LeadingTrailingRow(trailingMaxFraction: trailingMaxFraction)
        layout {
            leading()
            trailing()
        }
    }
}