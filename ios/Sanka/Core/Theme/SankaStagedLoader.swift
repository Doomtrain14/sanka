import SwiftUI

/// Three-stage loading progression shared across the app so no spinner can hang forever:
/// - 0..8s: spinner
/// - ~8..15s: "Still trying…"
/// - ~15s+: error with specific reason and a Retry button
enum SankaLoadingStage: Equatable {
    case spinner
    case stillTrying
    case timedOut

    static func resolve(
        elapsed: TimeInterval,
        stillTryingAfter: TimeInterval = 8,
        timeoutAfter: TimeInterval = 15
    ) -> SankaLoadingStage {
        if elapsed >= timeoutAfter { return .timedOut }
        if elapsed >= stillTryingAfter { return .stillTrying }
        return .spinner
    }
}

enum SankaLoadingCopy {
    /// Reason message shown when a member's phone doesn't respond to a location refresh.
    static func memberNoCheckInReason(displayName: String, lastRecordedISO: String?) -> String {
        let first = displayName.split(separator: " ").first.map(String.init) ?? displayName
        let timeStr = SankaFormatting.shortTimeString(lastRecordedISO)
        if !timeStr.isEmpty {
            return "\(first)'s phone hasn't checked in since \(timeStr)."
        }
        return "\(first)'s phone hasn't checked in yet."
    }
}

struct SankaStagedLoader: View {
    enum Style {
        case inline
        case centered
    }

    var label: String = ""
    var stillTryingLabel: String = "Still trying…"
    var timeoutReason: String = "This is taking longer than expected."
    var explicitError: String? = nil
    var style: Style = .inline
    var stillTryingAfter: TimeInterval = 8
    var timeoutAfter: TimeInterval = 15
    var retryKey: AnyHashable = 0
    var onRetry: (() -> Void)? = nil

    @State private var elapsed: TimeInterval = 0
    @State private var attempt: Int = 0

    private var stage: SankaLoadingStage {
        if let err = explicitError, !err.isEmpty { return .timedOut }
        return SankaLoadingStage.resolve(
            elapsed: elapsed,
            stillTryingAfter: stillTryingAfter,
            timeoutAfter: timeoutAfter
        )
    }

    private var activeReason: String {
        if let err = explicitError, !err.isEmpty { return err }
        return timeoutReason
    }

    var body: some View {
        Group {
            switch style {
            case .inline:
                inlineBody
            case .centered:
                centeredBody
            }
        }
        .task(id: "\(retryKey)-\(attempt)-\(explicitError != nil)") {
            guard explicitError == nil else { return }
            elapsed = 0
            let limit = Int(ceil(timeoutAfter))
            for sec in 1...max(1, limit) {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled else { return }
                elapsed = TimeInterval(sec)
            }
        }
    }

    @ViewBuilder
    private var inlineBody: some View {
        switch stage {
        case .spinner:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                if !label.isEmpty {
                    Text(label)
                        .font(.sanka(.footnote))
                        .foregroundStyle(SankaColors.muted)
                }
            }
        case .stillTrying:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text(stillTryingLabel)
                    .font(.sanka(.footnote, weight: .medium))
                    .foregroundStyle(SankaColors.muted)
            }
        case .timedOut:
            HStack(spacing: 8) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(SankaColors.batteryMedium)
                Text(activeReason)
                    .font(.sanka(.caption))
                    .foregroundStyle(SankaColors.muted)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 4)
                if let onRetry {
                    Button("Retry") {
                        SankaHaptics.tap()
                        elapsed = 0
                        attempt += 1
                        onRetry()
                    }
                    .font(.sanka(.caption, weight: .semibold))
                    .foregroundStyle(SankaColors.brandPrimary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(SankaColors.brandPrimary.opacity(0.14), in: Capsule())
                    .buttonStyle(.plain)
                }
            }
        }
    }

    @ViewBuilder
    private var centeredBody: some View {
        VStack(spacing: 10) {
            switch stage {
            case .spinner:
                ProgressView()
                if !label.isEmpty {
                    Text(label)
                        .font(.sanka(.footnote))
                        .foregroundStyle(SankaColors.muted)
                }
            case .stillTrying:
                ProgressView()
                Text(stillTryingLabel)
                    .font(.sanka(.footnote, weight: .medium))
                    .foregroundStyle(SankaColors.muted)
            case .timedOut:
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.title2.weight(.semibold))
                    .foregroundStyle(SankaColors.batteryMedium)
                Text(activeReason)
                    .font(.sanka(.subheadline))
                    .foregroundStyle(SankaColors.muted)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                if let onRetry {
                    Button {
                        SankaHaptics.tap()
                        elapsed = 0
                        attempt += 1
                        onRetry()
                    } label: {
                        Label("Retry", systemImage: "arrow.clockwise")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
                    .frame(maxWidth: 160)
                    .padding(.top, 2)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 16)
        .padding(.horizontal, 20)
    }
}

/// Staged connection subtitle for Chat headers:
/// 0..8s "Connecting…", 8..15s "Still connecting…", 15s+ tappable "Offline · Tap to retry".
struct StagedConnectionSubtitle: View {
    let onRetry: () -> Void
    @State private var elapsed: TimeInterval = 0
    @State private var attempt: Int = 0

    private var stage: SankaLoadingStage {
        SankaLoadingStage.resolve(elapsed: elapsed)
    }

    var body: some View {
        Group {
            switch stage {
            case .spinner:
                Text("Connecting…").foregroundStyle(SankaColors.muted)
            case .stillTrying:
                Text("Still trying to connect…").foregroundStyle(SankaColors.muted)
            case .timedOut:
                Button {
                    SankaHaptics.tap()
                    elapsed = 0
                    attempt += 1
                    onRetry()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "wifi.slash")
                            .font(.caption2.weight(.semibold))
                        Text("Offline · Tap to retry")
                    }
                    .foregroundStyle(SankaColors.brandPrimary)
                }
                .buttonStyle(.plain)
            }
        }
        .task(id: attempt) {
            elapsed = 0
            for sec in 1...15 {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled else { return }
                elapsed = TimeInterval(sec)
            }
        }
    }
}
