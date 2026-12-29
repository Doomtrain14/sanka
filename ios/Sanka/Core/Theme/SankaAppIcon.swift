import SwiftUI

/// Controls whether the app icon adapts automatically to system appearance or forces Light/Dark.
enum SankaAppIconAppearance: String, CaseIterable, Identifiable {
    case auto
    case light
    case dark

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .auto: return "Auto"
        case .light: return "Light"
        case .dark: return "Dark"
        }
    }

    /// Optional explicit dark-mode override for `SankaAppIconBadge(forceDark:)`.
    var forceDarkOverride: Bool? {
        switch self {
        case .auto: return nil
        case .light: return false
        case .dark: return true
        }
    }

    func resolvedDark(systemDark: Bool) -> Bool {
        switch self {
        case .auto: return systemDark
        case .light: return false
        case .dark: return true
        }
    }

    static func from(alternateIconName: String?) -> SankaAppIconAppearance {
        guard let name = alternateIconName, !name.isEmpty else { return .auto }
        if name.hasSuffix("Light") { return .light }
        if name.hasSuffix("Dark") { return .dark }
        return .auto
    }
}

/// Selectable Sanka app icon background themes. Default is Coral.
/// Each preset renders the Two-Toned + Framed Pin Ring mark in pure white on light mode
/// and deep obsidian (#0F172A) on dark mode (including iOS 18+ Home Screen Dark Icons).
enum SankaAppIconPreset: String, CaseIterable, Identifiable {
    case coral
    case green
    case emerald
    case teal
    case purple
    case blue
    case amber
    case slate

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .coral: return "Coral"
        case .green: return "Green"
        case .emerald: return "Emerald"
        case .teal: return "Teal"
        case .purple: return "Purple"
        case .blue: return "Blue"
        case .amber: return "Amber"
        case .slate: return "Obsidian"
        }
    }

    /// Alternate icon name registered in Assets.xcassets (`nil` selects the default Coral Auto `AppIcon`).
    var iosAlternateIconName: String? {
        iosAlternateIconName(for: .auto)
    }

    /// Alternate icon asset name for the given appearance (`Auto`, forced `Light`, or forced `Dark`).
    func iosAlternateIconName(for appearance: SankaAppIconAppearance) -> String? {
        let base: String = {
            switch self {
            case .coral: return "AppIconCoral"
            case .green: return "AppIconGreen"
            case .emerald: return "AppIconEmerald"
            case .teal: return "AppIconTeal"
            case .purple: return "AppIconPurple"
            case .blue: return "AppIconBlue"
            case .amber: return "AppIconAmber"
            case .slate: return "AppIconSlate"
            }
        }()
        switch appearance {
        case .auto:
            return self == .coral ? nil : base
        case .light:
            return "\(base)Light"
        case .dark:
            return "\(base)Dark"
        }
    }

    var lightGradientHex: (start: String, end: String) {
        switch self {
        case .coral: return ("#FF735D", "#C91E48")
        case .green: return ("#3AE874", "#16A34A")
        case .emerald: return ("#10B981", "#047857")
        case .teal: return ("#14B8A6", "#0F766E")
        case .purple: return ("#8B6CF6", "#665CAC")
        case .blue: return ("#448AFF", "#2563EB")
        case .amber: return ("#F59E0B", "#EA580C")
        case .slate: return ("#334155", "#0F172A")
        }
    }

    var darkGradientHex: (start: String, end: String) {
        switch self {
        case .coral: return ("#FF7D69", "#DC2F4A")
        case .green: return ("#3AE874", "#16A34A")
        case .emerald: return ("#34D399", "#059669")
        case .teal: return ("#2DD4BF", "#0D9488")
        case .purple: return ("#A78BFA", "#7C3AED")
        case .blue: return ("#60A5FA", "#3B82F6")
        case .amber: return ("#FBBF24", "#F59E0B")
        case .slate: return ("#CBD5E1", "#94A3B8")
        }
    }

    func gradient(isDark: Bool) -> LinearGradient {
        let pair = isDark ? darkGradientHex : lightGradientHex
        return LinearGradient(
            colors: [Color(hex: pair.start), Color(hex: pair.end)],
            startPoint: UnitPoint(x: 0.2, y: 0),
            endPoint: UnitPoint(x: 0.8, y: 1)
        )
    }

    func primaryColor(isDark: Bool) -> Color {
        let pair = isDark ? darkGradientHex : lightGradientHex
        return Color(hex: pair.start)
    }

    static func from(alternateIconName: String?) -> SankaAppIconPreset {
        guard let name = alternateIconName, !name.isEmpty else { return .coral }
        for preset in Self.allCases {
            for mode in SankaAppIconAppearance.allCases {
                if preset.iosAlternateIconName(for: mode) == name {
                    return preset
                }
            }
        }
        return .coral
    }
}

/// Renders the Two-Toned + Framed Pin Ring Sanka app icon using the user's chosen background color,
/// automatically switching the white mark to the dark obsidian mark in dark mode.
struct SankaAppIconBadge: View {
    let preset: SankaAppIconPreset
    var size: CGFloat = 56
    var cornerRadius: CGFloat? = nil
    var forceDark: Bool? = nil

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let isDark = forceDark ?? (colorScheme == .dark)
        let radius = cornerRadius ?? (size * 0.225)
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)

        ZStack {
            shape.fill(preset.gradient(isDark: isDark))
            Image(isDark ? "SankaMarkDark" : "SankaMarkWhite")
                .resizable()
                .interpolation(.high)
                .scaledToFit()
                .frame(width: size * 0.78, height: size * 0.78)
                .shadow(color: isDark ? .clear : .black.opacity(0.14), radius: max(1, size * 0.025), y: max(0.5, size * 0.015))
        }
        .frame(width: size, height: size)
        .clipShape(shape)
        .overlay(
            shape.stroke(Color.white.opacity(isDark ? 0.14 : 0.18), lineWidth: 0.75)
        )
    }
}
