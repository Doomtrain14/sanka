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

struct SankaAccentPreset: Identifiable, Equatable {
    let name: String
    let hex: String
    var id: String { hex }
}

/// 9 curated accent presets sized to fit a single non-scrolling row across all phone widths.
let SANKA_ACCENT_PRESETS: [SankaAccentPreset] = [
    SankaAccentPreset(name: "Blue", hex: "#448AFF"),
    SankaAccentPreset(name: "Cyan", hex: "#0891B2"),
    SankaAccentPreset(name: "Teal", hex: "#0D9488"),
    SankaAccentPreset(name: "Emerald", hex: "#10B981"),
    SankaAccentPreset(name: "Amber", hex: "#F59E0B"),
    SankaAccentPreset(name: "Orange", hex: "#F97316"),
    SankaAccentPreset(name: "Coral", hex: "#F43F5E"),
    SankaAccentPreset(name: "Red", hex: "#EA4335"),
    SankaAccentPreset(name: "Violet", hex: "#7C3AED"),
]

enum SankaHaptics {
    @MainActor private static let lightImpact = UIImpactFeedbackGenerator(style: .light)
    @MainActor private static let mediumImpact = UIImpactFeedbackGenerator(style: .medium)
    @MainActor private static let selectionFeedback = UISelectionFeedbackGenerator()

    @MainActor static func tap() { lightImpact.impactOccurred() }
    @MainActor static func medium() { mediumImpact.impactOccurred() }
    @MainActor static func tick() { selectionFeedback.selectionChanged() }
}

extension Font {
    /// Maps a base point size to its corresponding Apple HIG TextStyle so Outfit scales along
    /// the right Dynamic Type curve (headlines don't blow up like body text; captions stay readable).
    static func sankaTextStyle(for size: CGFloat) -> Font.TextStyle {
        switch size {
        case 30...: return .largeTitle
        case 24..<30: return .title
        case 20..<24: return .title2
        case 17..<20: return .title3
        case 15.5..<17: return .headline
        case 14.5..<15.5: return .body
        case 13.5..<14.5: return .subheadline
        case 12.5..<13.5: return .footnote
        case 11.5..<12.5: return .caption
        default: return .caption2
        }
    }

    static func sanka(_ size: CGFloat, weight: Font.Weight = .regular, relativeTo style: Font.TextStyle? = nil) -> Font {
        Font.custom("Outfit", size: size, relativeTo: style ?? sankaTextStyle(for: size)).weight(weight)
    }

    /// Semantic Outfit text styles matching Sanka's default visual proportions while scaling natively with Dynamic Type.
    static func sanka(_ style: Font.TextStyle, weight: Font.Weight = .regular) -> Font {
        let baseSize: CGFloat
        switch style {
        case .largeTitle: baseSize = 32
        case .title: baseSize = 26
        case .title2: baseSize = 22
        case .title3: baseSize = 18
        case .headline: baseSize = 16
        case .callout: baseSize = 15.5
        case .body: baseSize = 15
        case .subheadline: baseSize = 14
        case .footnote: baseSize = 13
        case .caption: baseSize = 12
        case .caption2: baseSize = 11.5
        @unknown default: baseSize = 15
        }
        return Font.custom("Outfit", size: baseSize, relativeTo: style).weight(weight)
    }
}

enum SankaColors {
    static var activeAccentHex: String = "#448AFF"

    static var brandPrimary: Color { Color(hex: activeAccentHex) }
    static let brandSecondary = Color(hex: "#5C6BC0")
    static let photoPinRed = Color(hex: "#EA4335")

    // Exact Piks Palette: Gallery Daylight (Light) & One Dark Pro (Dark)
    static let bgCanvas = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0x28 / 255.0, green: 0x2C / 255.0, blue: 0x34 / 255.0, alpha: 1.0) // #282C34 One Dark Pro canvas
            : UIColor(red: 0xF6 / 255.0, green: 0xF7 / 255.0, blue: 0xF9 / 255.0, alpha: 1.0) // #F6F7F9 Gallery Daylight
    })
    static let bgSurface = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0x2C / 255.0, green: 0x31 / 255.0, blue: 0x3A / 255.0, alpha: 1.0) // #2C313A raised One Dark Pro card
            : UIColor.white
    })
    static let bgChrome = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0x21 / 255.0, green: 0x25 / 255.0, blue: 0x2B / 255.0, alpha: 1.0) // #21252B One Dark Pro chrome
            : UIColor.white
    })
    static let bgElevated = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0x32 / 255.0, green: 0x38 / 255.0, blue: 0x42 / 255.0, alpha: 1.0) // #323842 One Dark Pro subtle control
            : UIColor(red: 0xEE / 255.0, green: 0xF0 / 255.0, blue: 0xF5 / 255.0, alpha: 1.0) // #EEF0F5
    })
    static let ink = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0xDC / 255.0, green: 0xDF / 255.0, blue: 0xE4 / 255.0, alpha: 1.0) // #DCDFE4
            : UIColor(red: 0x0F / 255.0, green: 0x13 / 255.0, blue: 0x1A / 255.0, alpha: 1.0) // #0F131A
    })
    static let muted = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0xAB / 255.0, green: 0xB2 / 255.0, blue: 0xBF / 255.0, alpha: 1.0) // #ABB2BF
            : UIColor(red: 0x52 / 255.0, green: 0x5B / 255.0, blue: 0x6B / 255.0, alpha: 1.0) // #525B6B
    })
    static let borderSubtle = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0xAB / 255.0, green: 0xB2 / 255.0, blue: 0xBF / 255.0, alpha: 0.16)
            : UIColor(red: 0x0F / 255.0, green: 0x13 / 255.0, blue: 0x1A / 255.0, alpha: 0.09)
    })
    static let borderStrong = Color(uiColor: UIColor { tc in
        tc.userInterfaceStyle == .dark
            ? UIColor(red: 0xAB / 255.0, green: 0xB2 / 255.0, blue: 0xBF / 255.0, alpha: 0.26)
            : UIColor(red: 0x0F / 255.0, green: 0x13 / 255.0, blue: 0x1A / 255.0, alpha: 0.15)
    })

    static let activityWalking = Color(hex: "#10B981")
    static let activityRunning = Color(hex: "#F59E0B")
    static let activityCycling = Color(hex: "#06B6D4")
    static let activityDriving = Color(hex: "#6366F1")
    static let activityTransit = Color(hex: "#8B5CF6")
    static let activityStationary = Color(hex: "#7F848E")

    static let batteryHigh = Color(hex: "#10B981")
    static let batteryMedium = Color(hex: "#F59E0B")
    static let batteryLow = Color(hex: "#F43F5E")
    static let chargingBlue = Color(hex: "#38BDF8")
    static let ghostViolet = Color(hex: "#8B5CF6")

    /// The four activities the app shows: walk, run, drive (any vehicle, including bikes and transit) and stop.
    static func activityBucket(_ type: String) -> String {
        switch type.lowercased() {
        case "walking", "on_foot": return "walking"
        case "running": return "running"
        case "driving", "cycling", "transit", "in_vehicle", "automotive": return "driving"
        default: return "stationary"
        }
    }

    static func activityColor(_ type: String) -> Color {
        switch activityBucket(type) {
        case "walking": return activityWalking
        case "running": return activityRunning
        case "driving": return activityDriving
        default: return activityStationary
        }
    }

    static func activityHex(_ type: String) -> String {
        switch activityBucket(type) {
        case "walking": return "#10B981"
        case "running": return "#F59E0B"
        case "driving": return "#6366F1"
        default: return "#7F848E"
        }
    }

    static func activitySymbol(_ type: String) -> String {
        if type == "unknown" { return "info.circle" }
        switch activityBucket(type) {
        case "walking": return "figure.walk"
        case "running": return "figure.run"
        case "driving": return "car.fill"
        default: return "pause.circle.fill"
        }
    }

    /// Glyph for badges drawn on a colored disc (stop reads as a pause sign).
    static func activityGlyph(_ type: String) -> String {
        if type == "unknown" { return "circle.fill" }
        switch activityBucket(type) {
        case "walking": return "figure.walk"
        case "running": return "figure.run"
        case "driving": return "car.fill"
        default: return "pause.fill"
        }
    }

    static func activityLabel(_ type: String) -> String {
        if type == "unknown" { return "Activity unknown" }
        switch activityBucket(type) {
        case "walking": return "Walking"
        case "running": return "Running"
        case "driving": return "Driving"
        default: return "Stopped"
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

enum SankaTextSizePreference: String, CaseIterable, Identifiable {
    case system = "System"
    case compact = "Default"
    case large = "Large"
    case extraLarge = "XL"

    var id: String { rawValue }

    func resolved(system: DynamicTypeSize) -> DynamicTypeSize {
        switch self {
        case .system: return system
        case .compact: return .large
        case .large: return .xxLarge
        case .extraLarge: return .accessibility2
        }
    }

    static func displayName(for size: DynamicTypeSize) -> String {
        switch size {
        case .xSmall: return "XS"
        case .small: return "Small"
        case .medium: return "Medium"
        case .large: return "Default"
        case .xLarge: return "Large"
        case .xxLarge: return "XXL"
        case .xxxLarge: return "XXXL"
        case .accessibility1: return "AX1"
        case .accessibility2: return "AX2"
        case .accessibility3: return "AX3"
        case .accessibility4: return "AX4"
        case .accessibility5: return "AX5"
        @unknown default: return "Default"
        }
    }
}

enum SankaButtonMetrics {
    /// Reference height for all standard action buttons (matches "Change Photo").
    static let height: CGFloat = 48
    static let cornerRadius: CGFloat = 12
}

struct SankaPrimaryButtonStyle: ButtonStyle {
    var tint: Color? = nil

    func makeBody(configuration: Configuration) -> some View {
        let resolved = tint ?? SankaColors.brandPrimary
        configuration.label
            .font(.sanka(.subheadline, weight: .semibold))
            .multilineTextAlignment(.center)
            .foregroundStyle(.white)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: SankaButtonMetrics.height)
            .background(
                LinearGradient(
                    colors: [resolved, resolved.opacity(0.88)],
                    startPoint: .top,
                    endPoint: .bottom
                ),
                in: RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous)
                    .stroke(.white.opacity(0.18), lineWidth: 1)
            )
            .shadow(color: resolved.opacity(configuration.isPressed ? 0.12 : 0.28), radius: configuration.isPressed ? 2 : 6, y: configuration.isPressed ? 1 : 3)
            .scaleEffect(configuration.isPressed ? 0.975 : 1.0)
            .animation(.spring(response: 0.22, dampingFraction: 0.80), value: configuration.isPressed)
    }
}

struct SankaSecondaryButtonStyle: ButtonStyle {
    var tint: Color? = nil

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.sanka(.subheadline, weight: .semibold))
            .multilineTextAlignment(.center)
            .foregroundStyle(tint ?? SankaColors.ink)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: SankaButtonMetrics.height)
            .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous)
                    .stroke(SankaColors.borderStrong, lineWidth: 1)
            )
            .scaleEffect(configuration.isPressed ? 0.975 : 1.0)
            .animation(.spring(response: 0.22, dampingFraction: 0.80), value: configuration.isPressed)
    }
}

struct SankaCard<Content: View>: View {
    let padding: CGFloat
    var accent: Color? = nil
    @ViewBuilder let content: Content
    @Environment(\.colorScheme) private var colorScheme

    init(padding: CGFloat = 14, accent: Color? = nil, @ViewBuilder content: () -> Content) {
        self.padding = padding
        self.accent = accent
        self.content = content()
    }

    var body: some View {
        let isDark = colorScheme == .dark
        VStack(alignment: .leading, spacing: 10) {
            content
        }
        .padding(padding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            ZStack(alignment: .top) {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(SankaColors.bgSurface)
                if let accent {
                    LinearGradient(
                        colors: [
                            accent.opacity(isDark ? 0.14 : 0.06),
                            accent.opacity(0.0)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .frame(height: 68)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
            }
            .shadow(
                color: isDark ? .black.opacity(0.24) : Color(hex: "#0F131A").opacity(0.06),
                radius: isDark ? 8 : 6,
                y: 2
            )
        }
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(
                    LinearGradient(
                        colors: [
                            accent?.opacity(isDark ? 0.36 : 0.24) ?? (isDark ? .white.opacity(0.14) : SankaColors.borderSubtle),
                            accent?.opacity(isDark ? 0.14 : 0.08) ?? SankaColors.borderSubtle
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    ),
                    lineWidth: 1
                )
        )
    }
}

/// Subtle accent-tinted top ambient wash so main screens feel warm and colorful without looking busy.
struct SankaScreenBackground: View {
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let isDark = colorScheme == .dark
        ZStack(alignment: .top) {
            SankaColors.bgCanvas
            LinearGradient(
                colors: [
                    SankaColors.brandPrimary.opacity(isDark ? 0.16 : 0.085),
                    SankaColors.brandPrimary.opacity(isDark ? 0.04 : 0.02),
                    Color.clear
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .frame(height: 260)
        }
        .ignoresSafeArea()
    }
}

/// Clean card section header with a subtle colored icon badge (defaults to active accent color).
struct SankaSectionHeader: View {
    let title: String
    let symbol: String
    var tint: Color = SankaColors.brandPrimary
    var subtitle: String? = nil

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.footnote.weight(.bold))
                .foregroundStyle(tint)
                .frame(width: 28, height: 28)
                .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                    .font(.sanka(.headline, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Spacer(minLength: 0)
        }
    }
}

struct FloatingMapButton: View {
    let systemName: String
    var active: Bool = false
    var action: () -> Void

    var body: some View {
        Button {
            SankaHaptics.tap()
            action()
        } label: {
            Image(systemName: systemName)
                .font(.body.weight(.semibold))
                .foregroundStyle(active ? .white : SankaColors.ink)
                .frame(width: 42, height: 42)
                .background(
                    active ? AnyShapeStyle(SankaColors.brandPrimary) : AnyShapeStyle(SankaColors.bgSurface.opacity(0.95)),
                    in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(active ? .white.opacity(0.22) : SankaColors.borderStrong, lineWidth: 1)
                )
                .shadow(color: .black.opacity(0.20), radius: 6, y: 3)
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
                    .font(.sanka(size * 0.36, weight: .bold))
                    .minimumScaleFactor(0.6)
                    .lineLimit(1)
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

/// Activity as a white glyph on its color (walk / run / drive / stop), readable even without color.
/// Unknown activity omits the glyph badge rather than showing a confusing bare "?".
struct ActivityStatusBadge: View {
    let activityType: String
    var paused: Bool = false
    var size: CGFloat = 20

    var body: some View {
        if paused || activityType != "unknown" {
            let color = paused ? SankaColors.ghostViolet : SankaColors.activityColor(activityType)
            Image(systemName: paused ? "eye.slash.fill" : SankaColors.activityGlyph(activityType))
                .font(.sanka(size * 0.5, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: size * 0.8, height: size * 0.8)
                .background(color, in: Circle())
                .padding(size * 0.1)
                .background(SankaColors.bgSurface, in: Circle())
                .accessibilityLabel(paused ? "Sharing paused" : SankaColors.activityLabel(activityType))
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

/// Shared animated radar-hero gradient backdrop (pulsing concentric rings + orbiting red beacon)
/// used by `SankaRadarHeroCard` (Groups, Inbox, Admin) and the Me tab Profile Hero Card.
struct SankaRadarHeroBackdrop: View {
    var centerYFraction: CGFloat = 0.50
    @State private var pulse = false
    @State private var orbit = false

    var body: some View {
        let reduceMotion = UIAccessibility.isReduceMotionEnabled
        ZStack {
            LinearGradient(
                colors: [SankaColors.brandPrimary, Color(hex: "#2962CC"), Color(hex: "#283593")],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            GeometryReader { geo in
                let cx = geo.size.width - 38
                let cy = geo.size.height * centerYFraction
                ZStack {
                    Circle()
                        .fill(.white.opacity(0.12))
                        .frame(width: 56, height: 56)
                        .scaleEffect(pulse ? 1.18 : 0.86)
                    Circle()
                        .stroke(.white.opacity(0.28), lineWidth: 1.2)
                        .frame(width: 56, height: 56)
                        .scaleEffect(pulse ? 1.18 : 0.86)
                    Circle()
                        .stroke(.white.opacity(0.20), lineWidth: 1.0)
                        .frame(width: 100, height: 100)
                    Circle()
                        .fill(Color(hex: "#EA4335"))
                        .frame(width: 7, height: 7)
                        .overlay(Circle().stroke(.white, lineWidth: 1.2))
                        .offset(x: 50)
                        .rotationEffect(.degrees(orbit ? 360 : 0))
                }
                .position(x: cx, y: cy)
            }
        }
        .onAppear {
            guard !reduceMotion else { return }
            withAnimation(.easeInOut(duration: 2.4).repeatForever(autoreverses: true)) { pulse = true }
            withAnimation(.linear(duration: 11.0).repeatForever(autoreverses: false)) { orbit = true }
        }
    }
}

struct SankaRadarHeroCard: View {
    /// Consistent minimum height across Groups, Inbox, Admin, and Bubbles regardless of 1- vs 2-line subtitles.
    static let minBannerHeight: CGFloat = 88

    let title: String
    let subtitle: String
    let symbol: String
    var badge: String? = nil

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: symbol)
                .font(.title3.weight(.semibold))
                .foregroundStyle(.white)
                .frame(width: 40, height: 40)
                .background(.white.opacity(0.18), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(.white.opacity(0.28), lineWidth: 1))

            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 8) {
                    Text(title).font(.sanka(.headline, weight: .bold)).foregroundStyle(.white)
                    if let badge, !badge.isEmpty {
                        Text(badge)
                            .font(.sanka(.caption2, weight: .semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(.white.opacity(0.22), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    }
                }
                Text(subtitle)
                    .font(.sanka(.footnote))
                    .foregroundStyle(.white.opacity(0.88))
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, minHeight: Self.minBannerHeight, alignment: .leading)
        .background { SankaRadarHeroBackdrop() }
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(.white.opacity(0.18), lineWidth: 1)
        )
        .shadow(color: SankaColors.brandPrimary.opacity(0.22), radius: 8, y: 3)
        .fixedSize(horizontal: false, vertical: true)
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
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        if device != nil || lastSeenISO != nil {
            let shortModel = SankaFormatting.shortDeviceModel(device?.deviceModel)
            let rel = SankaFormatting.updatedRelativeTime(lastSeenISO ?? device?.updatedAt)
            let layout = dynamicTypeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 5))
                : AnyLayout(HStackLayout(spacing: 5))

            layout {
                if let d = device, d.batteryLevel >= 0 {
                    let color = d.isCharging ? SankaColors.chargingBlue : SankaColors.batteryColor(d.batteryLevel)
                    let icon = d.isCharging ? "battery.100.bolt" : (d.batteryLevel < 20 ? "battery.25" : "battery.75")
                    compactPill(icon: icon, text: "\(d.batteryLevel)%", tint: color)
                        .fixedSize()
                }
                if let d = device, let net = MemberPresence.network(d.networkType) {
                    compactPill(icon: net.symbol, text: net.label, tint: .secondary)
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
                if !dynamicTypeSize.isAccessibilitySize {
                    Spacer(minLength: 0)
                }
            }
        }
    }

    private func compactPill(icon: String?, text: String, tint: Color) -> some View {
        HStack(spacing: 3) {
            if let icon {
                Image(systemName: icon)
                    .font(.caption2.weight(.medium))
            }
            Text(text)
                .font(.sanka(.caption, weight: .medium))
                .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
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

/// Compact version pill (e.g. `v0.1.54`) shown beside member names and roles.
struct AppVersionBadgeView: View {
    let rawVersion: String?

    var body: some View {
        if let badge = SankaFormatting.appVersionBadge(rawVersion) {
            Text(badge)
                .font(.sanka(.caption2, weight: .semibold))
                .foregroundStyle(SankaColors.muted)
                .lineLimit(1)
                .fixedSize()
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .background(SankaColors.muted.opacity(0.14), in: Capsule())
                .overlay(Capsule().stroke(SankaColors.borderSubtle, lineWidth: 0.75))
                .accessibilityLabel("App version \(badge)")
        }
    }
}

enum SankaFormatting {
    private static func cleanedAppVersion(_ raw: String?) -> String? {
        guard var s = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !s.isEmpty else { return nil }
        if s.hasPrefix("v") || s.hasPrefix("V") {
            s = String(s.dropFirst()).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return s.isEmpty ? nil : s
    }

    static func appVersionBadge(_ raw: String?) -> String? {
        guard let cleaned = cleanedAppVersion(raw) else { return nil }
        return "v\(cleaned)"
    }

    static func appVersionLabel(_ version: String?) -> String? {
        guard let badge = appVersionBadge(version) else { return nil }
        return "Sanka \(badge)"
    }

    private static let isoLock = NSLock()
    private static let isoCache: NSCache<NSString, NSDate> = {
        let c = NSCache<NSString, NSDate>()
        c.countLimit = 4096
        return c
    }()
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
        let key = iso as NSString
        if let cached = isoCache.object(forKey: key) {
            return cached as Date
        }
        isoLock.lock()
        let parsed = isoFractional.date(from: iso) ?? isoPlain.date(from: iso)
        isoLock.unlock()
        if let parsed {
            isoCache.setObject(parsed as NSDate, forKey: key)
        }
        return parsed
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

    static func compactRelativeTime(_ iso: String?, now: Date = Date()) -> String {
        relativeTime(iso, now: now)
    }

    static func relativeTime(_ iso: String?, now: Date = Date()) -> String {
        guard let date = parseISO(iso) else { return "" }
        let secs = max(0, Int(now.timeIntervalSince(date)))
        if secs < 45 { return "Just now" }
        if secs < 60 { return "\(secs) sec ago" }
        let mins = secs / 60
        if mins < 60 { return "\(mins) min ago" }
        let hrs = secs / 3600
        if hrs < 24 { return hrs == 1 ? "1 hr ago" : "\(hrs) hr ago" }
        let days = secs / 86400
        return days == 1 ? "1 day ago" : "\(days) days ago"
    }

    static func updatedRelativeTime(_ iso: String?, now: Date = Date()) -> String {
        let rel = relativeTime(iso, now: now)
        guard !rel.isEmpty else { return "" }
        if rel == "Just now" { return "Updated just now" }
        return "Updated \(rel)"
    }

    /// Plain-language explanation shown when a user taps "Activity unknown".
    static func unknownActivityReason(displayName: String, location: LiveLocationDto?, now: Date = Date()) -> String {
        let first = displayName.split(separator: " ").first.map(String.init) ?? displayName
        guard let loc = location else {
            return "\(first)'s phone hasn't shared a location update yet."
        }
        if loc.activityType == "unknown" {
            return "\(first)'s phone didn't report a motion activity with this update — Motion & Fitness access may be off or their phone hasn't moved recently."
        }
        let timeStr = shortTimeString(loc.recordedAt)
        let ago = relativeTime(loc.recordedAt, now: now)
        if !timeStr.isEmpty && !ago.isEmpty {
            return "\(first)'s last update was at \(timeStr) (\(ago)), so we don't know if they're still moving or stopped right now."
        }
        return "\(first)'s phone hasn't sent a recent update, so current activity isn't known."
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

    /// Auto-inserts hyphens as the user types SNK-XXXX-XXXX or GRP-XXXX-XXXX,
    /// while leaving pasted invite URLs or opaque link tokens intact.
    static func formatAutoHyphenCode(_ raw: String, allowLinks: Bool = true) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if allowLinks && (trimmed.contains("://") || trimmed.contains("/invite/")) {
            return trimmed
        }
        let stripped = trimmed.replacingOccurrences(of: "-", with: "")
        let upper = stripped.uppercased()
        if allowLinks && stripped.count > 11 && !upper.hasPrefix("SNK") && !upper.hasPrefix("GRP") {
            return trimmed
        }
        // A pasted share message ("…using code: GRP-ABCD-2345") keeps just the code, not the first 11 letters.
        if !allowLinks && upper.filter({ $0.isASCII && ($0.isLetter || $0.isNumber) }).count > 11,
           let code = extractGroupJoinCode(trimmed) {
            return code
        }
        let alnum = Array(upper.filter { $0.isASCII && ($0.isLetter || $0.isNumber) }.prefix(11))
        var out = ""
        for (i, ch) in alnum.enumerated() {
            if i == 3 || i == 7 { out.append("-") }
            out.append(ch)
        }
        return out
    }

    /// Generated join codes work for a whole family/barkada instead of a single person.
    static let joinCodeMaxUses = 10

    /// QR / link payload that opens Sanka and joins the group (scannable in-app or by the phone camera).
    static func groupJoinDeepLink(_ code: String) -> String {
        "sanka://join/\(code)"
    }

    /// Pulls a GRP-XXXX-XXXX join code out of typed input, a pasted share message, or a sanka://join link.
    static func extractGroupJoinCode(_ raw: String) -> String? {
        let upper = raw.uppercased()
        if let regex = try? NSRegularExpression(pattern: "GRP[^A-Z0-9]{0,3}([A-Z0-9]{4})[^A-Z0-9]{0,3}([A-Z0-9]{4})"),
           let match = regex.firstMatch(in: upper, range: NSRange(upper.startIndex..., in: upper)),
           let first = Range(match.range(at: 1), in: upper),
           let second = Range(match.range(at: 2), in: upper) {
            return "GRP-\(upper[first])-\(upper[second])"
        }
        let alnum = upper.filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        guard alnum.count == 8 else { return nil }
        return "GRP-\(alnum.prefix(4))-\(alnum.suffix(4))"
    }

    /// Formats like `formatAutoHyphenCode` and returns the UTF-16 caret offset that sits right after
    /// the same number of letters/digits that preceded the caret in the raw input.
    static func formatCodeKeepingCaret(_ raw: String, caret: Int, allowLinks: Bool = true) -> (text: String, caret: Int) {
        let formatted = formatAutoHyphenCode(raw, allowLinks: allowLinks)
        let nsRaw = raw as NSString
        let safeCaret = max(0, min(caret, nsRaw.length))
        let significant = nsRaw.substring(to: safeCaret).filter { $0.isASCII && ($0.isLetter || $0.isNumber) }.count
        if significant == 0 { return (formatted, 0) }
        var seen = 0
        for (offset, unit) in formatted.utf16.enumerated() {
            guard unit < 128, let scalar = UnicodeScalar(unit) else { continue }
            let ch = Character(scalar)
            if ch.isLetter || ch.isNumber {
                seen += 1
                if seen == significant { return (formatted, offset + 1) }
            }
        }
        return (formatted, (formatted as NSString).length)
    }

    static func extractInviteToken(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if let range = s.range(of: "/invite/") {
            s = String(s[range.upperBound...])
        } else if s.lowercased().hasPrefix("sanka://invite/") {
            s = String(s.dropFirst("sanka://invite/".count))
        }
        if let cut = s.firstIndex(where: { $0 == "?" || $0 == "#" || $0.isWhitespace }) {
            s = String(s[..<cut])
        }
        return s.trimmingCharacters(in: CharacterSet(charactersIn: "/ "))
    }
}

extension View {
    /// Native Liquid Glass on iOS 26+, frosted material with a hairline and soft shadow before that.
    @ViewBuilder
    func sankaGlass<S: Shape>(_ shape: S, interactive: Bool = false) -> some View {
        if #available(iOS 26.0, *) {
            if interactive {
                self.glassEffect(.regular.interactive(), in: shape)
            } else {
                self.glassEffect(.regular, in: shape)
            }
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .overlay(shape.stroke(SankaColors.borderSubtle, lineWidth: 1))
                .shadow(color: .black.opacity(0.16), radius: 10, y: 4)
        }
    }

    /// Reddit-style floating tab bar: minimizes while scrolling down on list tabs (disabled on the
    /// Map tab so scrolling inside the member sheet never resizes GeometryReader mid-animation).
    @ViewBuilder
    func sankaTabBarMinimizeOnScroll(enabled: Bool = true) -> some View {
        if #available(iOS 26.0, *) {
            if enabled {
                self.tabBarMinimizeBehavior(.onScrollDown)
            } else {
                self.tabBarMinimizeBehavior(.never)
            }
        } else {
            self
        }
    }
}