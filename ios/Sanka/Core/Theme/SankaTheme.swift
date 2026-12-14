import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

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

    // Adaptive Fiord-harmonized layered surfaces (rich twilight dark mode — never pitch-black or flat)
    static let bgCanvas = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0.098, green: 0.137, blue: 0.216, alpha: 1.0) // #192337 Fiord twilight slate
            : UIColor(red: 0.945, green: 0.961, blue: 0.980, alpha: 1.0) // #F1F5FA crisp cool canvas
    })
    static let bgSurface = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0.141, green: 0.196, blue: 0.302, alpha: 1.0) // #24324D elevated twilight card
            : UIColor.white
    })
    static let bgElevated = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0.188, green: 0.255, blue: 0.384, alpha: 1.0) // #304162 interactive pill/control
            : UIColor(red: 0.914, green: 0.937, blue: 0.965, alpha: 1.0) // #E9EFF6
    })
    static let borderSubtle = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0.286, green: 0.376, blue: 0.541, alpha: 0.55) // subtle luminous slate edge
            : UIColor(red: 0.855, green: 0.890, blue: 0.933, alpha: 1.0)
    })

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
            .background(
                LinearGradient(
                    colors: [tint.opacity(1.0), tint.opacity(0.84)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                ),
                in: RoundedRectangle(cornerRadius: 14, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(.white.opacity(0.22), lineWidth: 1)
            )
            .shadow(color: tint.opacity(configuration.isPressed ? 0.14 : 0.32), radius: configuration.isPressed ? 3 : 8, y: configuration.isPressed ? 1 : 4)
            .scaleEffect(configuration.isPressed ? 0.97 : 1.0)
            .animation(.spring(response: 0.24, dampingFraction: 0.78), value: configuration.isPressed)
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
            .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(SankaColors.borderSubtle, lineWidth: 1)
            )
            .shadow(color: .black.opacity(0.10), radius: 4, y: 2)
            .scaleEffect(configuration.isPressed ? 0.97 : 1.0)
            .animation(.spring(response: 0.24, dampingFraction: 0.78), value: configuration.isPressed)
    }
}

struct SankaCard<Content: View>: View {
    let padding: CGFloat
    @ViewBuilder let content: Content
    @Environment(\.colorScheme) private var colorScheme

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
        .background(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(SankaColors.bgSurface)
                .shadow(
                    color: colorScheme == .dark ? .black.opacity(0.30) : Color(hex: "#0F172A").opacity(0.08),
                    radius: colorScheme == .dark ? 12 : 10,
                    y: 4
                )
        )
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(
                    LinearGradient(
                        colors: [
                            colorScheme == .dark ? .white.opacity(0.18) : .white.opacity(0.9),
                            SankaColors.borderSubtle.opacity(0.6)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    ),
                    lineWidth: 1
                )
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
                    active ? AnyShapeStyle(LinearGradient(colors: [SankaColors.brandPrimary, Color(hex: "#0F766E")], startPoint: .topLeading, endPoint: .bottomTrailing))
                           : AnyShapeStyle(SankaColors.bgSurface.opacity(0.94)),
                    in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(active ? .white.opacity(0.25) : SankaColors.borderSubtle, lineWidth: 1)
                )
                .shadow(color: .black.opacity(0.22), radius: 8, y: 4)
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

struct PulsingLiveDotView: View {
    var color: Color = SankaColors.activityWalking
    var size: CGFloat = 8
    @State private var animate = false

    var body: some View {
        ZStack {
            Circle()
                .fill(color.opacity(animate ? 0.0 : 0.55))
                .frame(width: size, height: size)
                .scaleEffect(animate ? 2.1 : 1.0)
                .animation(.easeOut(duration: 1.3).repeatForever(autoreverses: false), value: animate)
            Circle()
                .fill(color)
                .frame(width: size, height: size)
        }
        .frame(width: size * 2.1, height: size * 2.1)
        .onAppear { animate = true }
    }
}

struct SankaRadarHeroCard: View {
    let title: String
    let subtitle: String
    let symbol: String
    var badge: String? = nil

    @State private var pulse = false
    @State private var orbit = false

    var body: some View {
        // Content defines intrinsic compact height; animated radar canvas lives in .background
        // so Groups, Bubbles, Admin, and Map all render the exact same compact size.
        HStack(spacing: 14) {
            Image(systemName: symbol)
                .font(.title3.weight(.semibold))
                .foregroundStyle(.white)
                .frame(width: 44, height: 44)
                .background(.white.opacity(0.18), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(.white.opacity(0.30), lineWidth: 1))

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 8) {
                    Text(title).font(.headline.bold()).foregroundStyle(.white)
                    if let badge, !badge.isEmpty {
                        Text(badge)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 2)
                            .background(.white.opacity(0.22), in: Capsule())
                    }
                }
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.88))
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            ZStack {
                LinearGradient(
                    colors: [Color(hex: "#0D9488"), Color(hex: "#1A607D"), Color(hex: "#3730A3")],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )

                GeometryReader { geo in
                    let cx = geo.size.width - 42
                    let cy = geo.size.height * 0.50
                    ZStack {
                        Circle()
                            .fill(Color(hex: "#5EEAD4").opacity(0.16))
                            .frame(width: 64, height: 64)
                            .scaleEffect(pulse ? 1.18 : 0.86)
                        Circle()
                            .stroke(Color(hex: "#99F6E4").opacity(0.38), lineWidth: 1.3)
                            .frame(width: 64, height: 64)
                            .scaleEffect(pulse ? 1.18 : 0.86)
                        Circle()
                            .stroke(Color(hex: "#5EEAD4").opacity(0.28), lineWidth: 1.1)
                            .frame(width: 112, height: 112)
                        Circle()
                            .fill(Color(hex: "#5EEAD4"))
                            .frame(width: 7, height: 7)
                            .shadow(color: Color(hex: "#5EEAD4"), radius: 4)
                            .offset(x: 56)
                            .rotationEffect(.degrees(orbit ? 360 : 0))
                    }
                    .position(x: cx, y: cy)
                }
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(.white.opacity(0.22), lineWidth: 1)
        )
        .shadow(color: Color(hex: "#0D9488").opacity(0.24), radius: 10, y: 5)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear {
            withAnimation(.easeInOut(duration: 2.4).repeatForever(autoreverses: true)) { pulse = true }
            withAnimation(.linear(duration: 11.0).repeatForever(autoreverses: false)) { orbit = true }
        }
    }
}

enum SankaIconCatalog {
    static func groupSymbol(_ name: String) -> String {
        switch name.lowercased() {
        case "home", "family": return "house.fill"
        case "car", "roadtrip": return "car.fill"
        case "work": return "briefcase.fill"
        case "heart": return "heart.fill"
        case "flight", "travel": return "airplane"
        case "sports": return "basketball.fill"
        default: return "person.3.fill"
        }
    }

    static func bubbleSymbol(_ name: String) -> String {
        switch name.lowercased() {
        case "home": return "house.fill"
        case "work": return "briefcase.fill"
        case "school": return "graduationcap.fill"
        case "cafe": return "cup.and.saucer.fill"
        case "gym": return "dumbbell.fill"
        case "radar": return "dot.radiowaves.left.and.right"
        default: return "mappin.circle.fill"
        }
    }
}

/// Simplified single-row, non-scrolling status strip:
/// [Battery] [Network] [Short Phone Model] [Updated]
struct DeviceInfoChipsView: View {
    let device: DeviceStatus?
    let lastSeenISO: String?

    var body: some View {
        if device != nil || lastSeenISO != nil {
            let shortModel = SankaFormatting.shortDeviceModel(device?.deviceModel)
            let rel = SankaFormatting.compactRelativeTime(lastSeenISO ?? device?.updatedAt)

            HStack(spacing: 5) {
                if let d = device, d.batteryLevel >= 0 {
                    let color = d.isCharging ? SankaColors.chargingBlue : SankaColors.batteryColor(d.batteryLevel)
                    let icon = d.isCharging ? "battery.100.bolt" : (d.batteryLevel < 20 ? "battery.25" : "battery.75")
                    compactPill(icon: icon, text: "\(d.batteryLevel)%", tint: color)
                        .fixedSize()
                }
                if let d = device, !d.networkType.isEmpty, d.networkType != "unknown" {
                    let (icon, label): (String, String) = {
                        switch d.networkType.lowercased() {
                        case "wifi": return ("wifi", "Wi-Fi")
                        case "cellular_5g": return ("antenna.radiowaves.left.and.right", "5G")
                        case "cellular_lte": return ("antenna.radiowaves.left.and.right", "LTE")
                        case "cellular": return ("antenna.radiowaves.left.and.right", "Cell")
                        case "offline": return ("wifi.slash", "Off")
                        default: return ("antenna.radiowaves.left.and.right", String(d.networkType.prefix(4)))
                        }
                    }()
                    compactPill(icon: icon, text: label, tint: .secondary)
                        .fixedSize()
                }
                if !shortModel.isEmpty {
                    compactPill(icon: "iphone", text: shortModel, tint: .secondary)
                        .layoutPriority(-1)
                }
                if !rel.isEmpty {
                    compactPill(icon: "clock", text: rel, tint: .secondary)
                        .fixedSize()
                }
                Spacer(minLength: 0)
            }
        }
    }

    private func compactPill(icon: String?, text: String, tint: Color) -> some View {
        HStack(spacing: 3) {
            if let icon {
                Image(systemName: icon)
                    .font(.system(size: 10, weight: .medium))
            }
            Text(text)
                .font(.system(size: 11, weight: .medium))
                .lineLimit(1)
                .truncationMode(.tail)
        }
        .foregroundStyle(tint)
        .padding(.horizontal, 6)
        .padding(.vertical, 3)
        .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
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

    static func shortDeviceModel(_ raw: String?) -> String {
        guard let raw else { return "" }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        let prefixes = ["samsung ", "google ", "xiaomi ", "oneplus ", "motorola ", "huawei ", "oppo ", "vivo ", "realme ", "sony "]
        let lower = trimmed.lowercased()
        for p in prefixes where lower.hasPrefix(p) {
            let cut = String(trimmed.dropFirst(p.count)).trimmingCharacters(in: .whitespaces)
            return cut.isEmpty ? trimmed : cut
        }
        return trimmed
    }

    static func compactRelativeTime(_ iso: String?) -> String {
        guard let date = parseISO(iso) else { return "" }
        let secs = max(0, Int(Date().timeIntervalSince(date)))
        if secs < 45 { return "Now" }
        if secs < 3600 { return "\(secs / 60)m" }
        if secs < 86400 { return "\(secs / 3600)h" }
        return "\(secs / 86400)d"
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
