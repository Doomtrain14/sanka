import SwiftUI

/// Centralized feature flags for easily toggling consumer vs. self-hosted app capabilities.
/// Flip `SANKA_ALLOW_SELF_HOSTED: YES` in `ios/project.yml` (or Info.plist `SankaAllowSelfHosted`)
/// to re-enable custom self-hosted server URL selection without code rewrites.
enum SankaFeatureFlags {
    static var allowSelfHostedServer: Bool {
        if let flag = Bundle.main.object(forInfoDictionaryKey: "SankaAllowSelfHosted") as? Bool {
            return flag
        }
        if let raw = Bundle.main.object(forInfoDictionaryKey: "SankaAllowSelfHosted") as? String {
            return ["1", "true", "yes"].contains(raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
        }
        return false
    }
}

/// Identifies which paid tier unlocks a gated feature so UI badges and paywall pre-selection match.
enum SankaPaidTier: String, Equatable {
    case plus = "PLUS"
    case pro = "PRO"

    var displayName: String {
        switch self {
        case .plus: return "Sanka Plus"
        case .pro: return "Sanka Pro"
        }
    }

    var tint: Color {
        switch self {
        case .plus: return Color(hex: "#4F46E5")
        case .pro: return Color(hex: "#EA580C")
        }
    }
}

/// Compact pill indicator placed on paid/capped buttons & settings rows.
struct SankaPaidBadge: View {
    let tier: SankaPaidTier
    var compact: Bool = false

    var body: some View {
        HStack(spacing: compact ? 2 : 3) {
            Image(systemName: tier == .pro ? "crown.fill" : "sparkles")
                .font(.caption2.weight(.bold))
            Text(tier.rawValue)
                .font(.sanka(.caption2, weight: .bold))
                .tracking(0.3)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, compact ? 5 : 7)
        .padding(.vertical, compact ? 2 : 3)
        .background(
            LinearGradient(
                colors: tier == .pro
                    ? [Color(hex: "#FF735D"), Color(hex: "#C91E48")]
                    : [Color(hex: "#6366F1"), Color(hex: "#4338CA")],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            ),
            in: Capsule()
        )
        .accessibilityLabel("\(tier.displayName) feature")
    }
}

extension SankaAppIconPreset {
    /// Coral (default) and Green are available on Free; the remaining 6 colors unlock with Sanka Plus or Pro.
    var isFreeIcon: Bool {
        self == .coral || self == .green
    }
}
