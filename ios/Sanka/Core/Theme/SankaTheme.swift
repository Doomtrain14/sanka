import CoreImage.CIFilterBuiltins
import SwiftUI

enum SankaThemeMode: String, CaseIterable, Identifiable {
    case system = "System"
    case light = "Light"
    case dark = "Dark"

    var id: String { rawValue }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

enum SankaColors {
    static let brandPrimary = Color(hex: "#0D9488")
    static let brandSecondary = Color(hex: "#4F46E5")

    static let activityWalking = Color(hex: "#10B981")
    static let activityRunning = Color(hex: "#F59E0B")
    static let activityCycling = Color(hex: "#06B6D4")
    static let activityDriving = Color(hex: "#6366F1")
    static let activityTransit = Color(hex: "#8B5CF6")
    static let activityStationary = Color(hex: "#64748B")

    static let batteryHigh = Color(hex: "#10B981")
    static let batteryMedium = Color(hex: "#F59E0B")
    static let batteryLow = Color(hex: "#F43F5E")
    static let chargingBlue = Color(hex: "#38BDF8")
    static let ghostViolet = Color(hex: "#8B5CF6")

    static func activityColor(_ type: String) -> Color {
        switch type.lowercased() {
        case "walking": return activityWalking
        case "running": return activityRunning
        case "cycling": return activityCycling
        case "driving": return activityDriving
        case "transit": return activityTransit
        default: return activityStationary
        }
    }

    static func activityHex(_ type: String) -> String {
        switch type.lowercased() {
        case "walking": return "#10B981"
        case "running": return "#F59E0B"
        case "cycling": return "#06B6D4"
        case "driving": return "#6366F1"
        case "transit": return "#8B5CF6"
        default: return "#64748B"
        }
    }

    static func activitySymbol(_ type: String) -> String {
        switch type.lowercased() {
        case "walking": return "figure.walk"
        case "running": return "figure.run"
        case "cycling": return "bicycle"
        case "driving": return "car.fill"
        case "transit": return "tram.fill"
        default: return "mappin.circle.fill"
        }
    }

    static func activityLabel(_ type: String) -> String {
        switch type.lowercased() {
        case "walking": return "Walking"
        case "running": return "Running"
        case "cycling": return "Cycling"
        case "driving": return "Driving"
        case "transit": return "Transit"
        case "stationary": return "Stationary"
        default: return "Active"
        }
    }

    static func batteryColor(_ level: Int) -> Color {
        if level < 0 { return activityStationary }
        if level < 20 { return batteryLow }
        if level < 50 { return batteryMedium }
        return batteryHigh
    }
}

extension Color {
    init(hex: String) {
        let cleaned = hex.trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
        var int: UInt64 = 0
        Scanner(string: cleaned).scanHexInt64(&int)
        let r, g, b: UInt64
        switch cleaned.count {
        case 6:
            (r, g, b) = ((int >> 16) & 0xFF, (int >> 8) & 0xFF, int & 0xFF)
        default:
            (r, g, b) = (13, 148, 136)
        }
        self.init(.sRGB, red: Double(r) / 255, green: Double(g) / 255, blue: Double(b) / 255, opacity: 1)
    }
}

struct SankaPrimaryButtonStyle: ButtonStyle {
    var tint: Color = SankaColors.brandPrimary

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .padding(.horizontal, 14)
            .background(tint.opacity(configuration.isPressed ? 0.85 : 1.0), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .scaleEffect(configuration.isPressed ? 0.985 : 1.0)
            .animation(.spring(response: 0.25, dampingFraction: 0.82), value: configuration.isPressed)
    }
}

struct SankaSecondaryButtonStyle: ButtonStyle {
    var tint: Color = .primary

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(tint)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .padding(.horizontal, 14)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(Color(.separator).opacity(0.6), lineWidth: 1)
            )
            .scaleEffect(configuration.isPressed ? 0.985 : 1.0)
            .animation(.spring(response: 0.25, dampingFraction: 0.82), value: configuration.isPressed)
    }
}

struct SankaCard<Content: View>: View {
    let padding: CGFloat
    @ViewBuilder let content: Content

    init(padding: CGFloat = 16, @ViewBuilder content: () -> Content) {
        self.padding = padding
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            content
        }
        .padding(padding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(Color(.separator).opacity(0.35), lineWidth: 1)
        )
    }
}

struct FloatingMapButton: View {
    let systemName: String
    var active: Bool = false
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(active ? .white : .primary)
                .frame(width: 44, height: 44)
                .background(
                    active ? AnyShapeStyle(SankaColors.brandPrimary) : AnyShapeStyle(.ultraThinMaterial),
                    in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(Color(.separator).opacity(0.45), lineWidth: 1)
                )
                .shadow(color: .black.opacity(0.14), radius: 6, y: 3)
        }
    }
}

struct MemberAvatarView: View {
    let displayName: String
    let colorHex: String
    var avatarURL: URL? = nil
    var isMoving: Bool = false
    var size: CGFloat = 44

    @State private var pulse = false
    @State private var loadedImage: UIImage?

    private var initials: String {
        let parts = displayName.split(separator: " ").prefix(2)
        let res = parts.compactMap { $0.first.map { String($0).uppercased() } }.joined()
        return res.isEmpty ? "?" : res
    }

    var body: some View {
        let color = Color(hex: colorHex)
        ZStack {
            if isMoving {
                Circle()
                    .fill(color.opacity(0.24))
                    .frame(width: size, height: size)
                    .scaleEffect(pulse ? 1.28 : 1.0)
                    .animation(.easeInOut(duration: 1.3).repeatForever(autoreverses: true), value: pulse)
            }
            if let uiImage = loadedImage ?? AvatarImageCache.shared.cachedImage(for: avatarURL) {
                Image(uiImage: uiImage)
                    .resizable()
                    .scaledToFill()
                    .frame(width: size, height: size)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(Color(.systemBackground), lineWidth: 2))
            } else {
                Circle()
                    .fill(color)
                    .frame(width: size, height: size)
                    .overlay(Circle().stroke(Color(.systemBackground), lineWidth: 2))
                Text(initials)
                    .font(.system(size: size * 0.36, weight: .bold))
                    .foregroundStyle(.white)
            }
        }
        .frame(width: size + 8, height: size + 8)
        .onAppear { pulse = true }
        .task(id: avatarURL?.absoluteString) {
            if let avatarURL {
                loadedImage = await AvatarImageCache.shared.loadImage(from: avatarURL)
            } else {
                loadedImage = nil
            }
        }
    }
}

struct ActivityBadgeView: View {
    let activityType: String
    var speedMPS: Double = 0

    var body: some View {
        let color = SankaColors.activityColor(activityType)
        let kmh = Int(speedMPS * 3.6)
        let title = (kmh >= 4 && activityType.lowercased() != "stationary")
            ? "\(SankaColors.activityLabel(activityType)) • \(kmh) km/h"
            : SankaColors.activityLabel(activityType)

        HStack(spacing: 5) {
            Image(systemName: SankaColors.activitySymbol(activityType))
                .font(.caption2.weight(.semibold))
            Text(title)
                .font(.caption2.weight(.semibold))
        }
        .foregroundStyle(color)
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(color.opacity(0.14), in: Capsule())
        .overlay(Capsule().stroke(color.opacity(0.32), lineWidth: 1))
        .animation(.spring(response: 0.3, dampingFraction: 0.8), value: title)
    }
}

struct DeviceInfoChipsView: View {
    let device: DeviceStatus?
    let lastSeenISO: String?

    var body: some View {
        if device != nil || lastSeenISO != nil {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    if let d = device, d.batteryLevel >= 0 {
                        let color = d.isCharging ? SankaColors.chargingBlue : SankaColors.batteryColor(d.batteryLevel)
                        let icon = d.isCharging ? "battery.100.bolt" : (d.batteryLevel < 20 ? "battery.25" : "battery.75")
                        chip(icon: icon, text: "\(d.batteryLevel)%\(d.lowPowerMode ? " LPM" : "")", tint: color)
                    }
                    if let d = device, !d.networkType.isEmpty, d.networkType != "unknown" {
                        let (icon, label): (String, String) = {
                            switch d.networkType.lowercased() {
                            case "wifi": return ("wifi", "Wi-Fi")
                            case "cellular_5g": return ("antenna.radiowaves.left.and.right", "5G")
                            case "cellular_lte": return ("antenna.radiowaves.left.and.right", "LTE")
                            case "cellular": return ("antenna.radiowaves.left.and.right", "Cellular")
                            case "offline": return ("wifi.slash", "Offline")
                            default: return ("antenna.radiowaves.left.and.right", d.networkType)
                            }
                        }()
                        chip(icon: icon, text: label, tint: .secondary)
                    }
                    if let d = device, !d.deviceModel.isEmpty {
                        let tag = d.osName.isEmpty ? d.deviceModel : "\(d.deviceModel) • \(d.osName)"
                        chip(icon: "iphone", text: tag, tint: .secondary)
                    }
                    let rel = SankaFormatting.relativeTime(lastSeenISO ?? device?.updatedAt)
                    if !rel.isEmpty {
                        chip(icon: nil, text: rel, tint: .secondary)
                    }
                }
            }
        }
    }

    private func chip(icon: String?, text: String, tint: Color) -> some View {
        HStack(spacing: 4) {
            if let icon {
                Image(systemName: icon)
                    .font(.caption2)
            }
            Text(text)
                .font(.caption2.weight(.medium))
                .lineLimit(1)
        }
        .foregroundStyle(tint)
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
}

struct QrCodeView: View {
    let content: String
    var size: CGFloat = 172

    private let context = CIContext()
    private let filter = CIFilter.qrCodeGenerator()

    var body: some View {
        if let uiImage = renderQR(content) {
            Image(uiImage: uiImage)
                .interpolation(.none)
                .resizable()
                .scaledToFit()
                .frame(width: size, height: size)
                .padding(10)
                .background(.white, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Color(.separator), lineWidth: 1))
        }
    }

    private func renderQR(_ string: String) -> UIImage? {
        filter.message = Data(string.utf8)
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        guard let cg = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

enum SankaFormatting {
    private static let isoFractional: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()
    private static let isoPlain = ISO8601DateFormatter()
    private static let shortTime: DateFormatter = {
        let f = DateFormatter()
        f.timeStyle = .short
        return f
    }()

    static func parseISO(_ iso: String?) -> Date? {
        guard let iso, !iso.isEmpty else { return nil }
        return isoFractional.date(from: iso) ?? isoPlain.date(from: iso)
    }

    static func shortTimeString(_ iso: String?) -> String {
        guard let date = parseISO(iso) else { return "" }
        return shortTime.string(from: date)
    }

    static func relativeTime(_ iso: String?) -> String {
        guard let date = parseISO(iso) else { return "" }
        let secs = max(0, Int(Date().timeIntervalSince(date)))
        if secs < 45 { return "Just now" }
        if secs < 3600 { return "\(secs / 60)m ago" }
        if secs < 86400 { return "\(secs / 3600)h ago" }
        return "\(secs / 86400)d ago"
    }

    static func distance(_ meters: Double) -> String {
        if meters >= 1000 {
            return String(format: "%.1f km", meters / 1000.0)
        }
        return "\(Int(meters)) m"
    }

    static func duration(_ seconds: Int64) -> String {
        let mins = max(1, seconds / 60)
        if mins >= 60 {
            return "\(mins / 60)h \(mins % 60)m"
        }
        return "\(mins) min"
    }
}
