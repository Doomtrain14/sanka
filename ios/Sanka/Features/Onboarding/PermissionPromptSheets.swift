import SwiftUI

/// Contextual pre-permission sheet shown when the user turns on sharing to a group
/// (or starts live sharing) without "Always" location permission yet.
/// Shows one plain sentence and a visual illustration of what stops working if left on "While Using".
struct AlwaysLocationPromptSheet: View {
    let groupName: String?
    let needsSettings: Bool
    let onAllow: () -> Void
    let onNotNow: () -> Void

    private var summaryText: String {
        if let groupName, !groupName.isEmpty {
            return "Allow \"Always\" location so \(groupName) still sees your trips and place alerts when Sanka is closed."
        }
        return "Allow \"Always\" location so your group still sees your trips and place alerts when Sanka is closed."
    }

    var body: some View {
        VStack(spacing: 18) {
            Capsule()
                .fill(SankaColors.muted.opacity(0.35))
                .frame(width: 40, height: 5)
                .padding(.top, 10)

            AlwaysLocationIllustration()
                .frame(height: 176)

            VStack(spacing: 8) {
                Text("Keep sharing when Sanka is closed")
                    .font(.sanka(20, weight: .bold))
                    .foregroundStyle(SankaColors.ink)
                    .multilineTextAlignment(.center)

                Text(summaryText)
                    .font(.sanka(14))
                    .foregroundStyle(SankaColors.muted)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 8)

            VStack(spacing: 10) {
                Button {
                    SankaHaptics.tap()
                    onAllow()
                } label: {
                    Label(
                        needsSettings ? "Open Settings for \"Always\"" : "Allow \"Always\" Location",
                        systemImage: "location.fill"
                    )
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                Button("Not now") {
                    SankaHaptics.tap()
                    onNotNow()
                }
                .buttonStyle(SankaSecondaryButtonStyle())
            }
            .padding(.top, 4)

            Spacer(minLength: 0)
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 16)
        .background(SankaColors.bgCanvas.ignoresSafeArea())
    }
}

/// Visual contrast showing what works when the phone is locked/closed with "Always" vs paused without it.
private struct AlwaysLocationIllustration: View {
    var body: some View {
        ZStack {
            LinearGradient(
                colors: [SankaColors.brandPrimary.opacity(0.14), SankaColors.bgSurface, SankaColors.activityWalking.opacity(0.10)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            HStack(spacing: 14) {
                // Left: "While Using" — stops updating once phone is locked
                VStack(spacing: 8) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(SankaColors.bgElevated)
                            .frame(width: 68, height: 96)
                            .overlay(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .stroke(SankaColors.borderStrong, lineWidth: 1.5)
                            )
                        VStack(spacing: 6) {
                            Image(systemName: "lock.fill")
                                .font(.body.weight(.semibold))
                                .foregroundStyle(SankaColors.muted)
                            Image(systemName: "location.slash.fill")
                                .font(.title3.weight(.semibold))
                                .foregroundStyle(SankaColors.batteryLow.opacity(0.85))
                        }
                    }
                    Text("While Using")
                        .font(.sanka(.caption, weight: .bold))
                        .foregroundStyle(SankaColors.muted)
                    Text("Stops when locked")
                        .font(.sanka(.caption2))
                        .foregroundStyle(SankaColors.muted)
                }
                .frame(maxWidth: .infinity)

                Image(systemName: "arrow.right")
                    .font(.body.weight(.bold))
                    .foregroundStyle(SankaColors.brandPrimary)

                // Right: "Always" — keeps live trips & place alerts working when phone is locked
                VStack(spacing: 8) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(SankaColors.bgSurface)
                            .frame(width: 68, height: 96)
                            .overlay(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .stroke(SankaColors.activityWalking, lineWidth: 2)
                            )
                        VStack(spacing: 6) {
                            Image(systemName: "lock.fill")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(SankaColors.muted)
                            Image(systemName: "mappin.and.ellipse")
                                .font(.title3.weight(.bold))
                                .foregroundStyle(SankaColors.photoPinRed)
                            HStack(spacing: 3) {
                                Image(systemName: "house.fill")
                                    .font(.caption2.weight(.bold))
                                Text("Home")
                                    .font(.sanka(.caption2, weight: .bold))
                            }
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(SankaColors.activityWalking, in: Capsule())
                            .dynamicTypeSize(.large)
                        }
                    }
                    Text("Always")
                        .font(.sanka(.caption, weight: .bold))
                        .foregroundStyle(SankaColors.activityWalking)
                    Text("Trips & place alerts")
                        .font(.sanka(.caption2))
                        .foregroundStyle(SankaColors.ink)
                }
                .frame(maxWidth: .infinity)
            }
            .padding(.horizontal, 16)
        }
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(SankaColors.borderSubtle, lineWidth: 1)
        )
    }
}

/// Contextual pre-permission sheet shown when the user creates their first place alert (Bubble).
struct PlaceAlertNotificationSheet: View {
    let placeName: String
    let onAllow: () -> Void
    let onNotNow: () -> Void

    var body: some View {
        VStack(spacing: 18) {
            Capsule()
                .fill(SankaColors.muted.opacity(0.35))
                .frame(width: 40, height: 5)
                .padding(.top, 10)

            ZStack {
                LinearGradient(
                    colors: [SankaColors.activityDriving.opacity(0.14), SankaColors.bgSurface, SankaColors.brandPrimary.opacity(0.10)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )

                HStack(spacing: 12) {
                    Image(systemName: "bell.badge.fill")
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(width: 48, height: 48)
                        .background(SankaColors.brandPrimary, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Place alert saved")
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                        Text("Ana arrived at \(placeName.isEmpty ? "Home" : placeName)")
                            .font(.sanka(.subheadline, weight: .bold))
                            .foregroundStyle(SankaColors.ink)
                        Text("Just now")
                            .font(.sanka(.caption))
                            .foregroundStyle(SankaColors.muted)
                    }
                    Spacer()
                }
                .padding(14)
                .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                .shadow(color: .black.opacity(0.08), radius: 8, y: 3)
                .padding(.horizontal, 18)
            }
            .frame(height: 136)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))

            VStack(spacing: 8) {
                Text("Turn on place notifications?")
                    .font(.sanka(20, weight: .bold))
                    .foregroundStyle(SankaColors.ink)
                    .multilineTextAlignment(.center)

                Text("Allow notifications so Sanka can alert you the moment someone arrives at or leaves \(placeName.isEmpty ? "this place" : placeName).")
                    .font(.sanka(14))
                    .foregroundStyle(SankaColors.muted)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 8)

            VStack(spacing: 10) {
                Button {
                    SankaHaptics.tap()
                    onAllow()
                } label: {
                    Label("Allow Notifications", systemImage: "bell.badge.fill")
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                Button("Not now") {
                    SankaHaptics.tap()
                    onNotNow()
                }
                .buttonStyle(SankaSecondaryButtonStyle())
            }
            .padding(.top, 4)

            Spacer(minLength: 0)
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 16)
        .background(SankaColors.bgCanvas.ignoresSafeArea())
    }
}
