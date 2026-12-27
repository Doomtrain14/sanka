import PhotosUI
import SwiftUI
import UIKit

struct SettingsView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var confirmWipe = false
    @State private var confirmClearOlder = false
    @State private var confirmRemoveAvatar = false
    @State private var confirmSignOut = false
    @State private var confirmDeletePersonalBubble: BubbleDto?
    @State private var showDeleteAccount = false
    @State private var deletePassword = ""
    @State private var showChangeUsername = false
    @State private var newUsername = ""
    @State private var pickedPhotoItem: PhotosPickerItem?
    @State private var showTrackingOptions = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var appVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
    }

    private var isSelfHostedServer: Bool {
        let active = vm.serverURL.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let cloud = SankaViewModel.defaultCloudURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        return !active.isEmpty && active.caseInsensitiveCompare(cloud) != .orderedSame
    }

    private var serverHostLabel: String {
        let active = vm.serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
        let withScheme = (active.hasPrefix("http://") || active.hasPrefix("https://")) ? active : "https://\(active)"
        return URL(string: withScheme)?.host ?? active
    }

    private func trackingSwitch(_ title: String, detail: String, isOn: Binding<Bool>) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
            .accessibilityHidden(true)
            Toggle(title, isOn: isOn)
                .labelsHidden()
                .fixedSize()
                .accessibilityHint(detail)
        }
    }

    private var trackingOptions: some View {
        VStack(alignment: .leading, spacing: 12) {
            Button {
                withAnimation { showTrackingOptions.toggle() }
            } label: {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Tracking options").fontWeight(.medium)
                        if vm.trackingEnabled {
                            Text("\(vm.highPrecision ? "High precision" : "Standard") · Live updates \(vm.liveBackground ? "on" : "off") · Requests \(vm.allowLocationRequests ? "on" : "off")")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: showTrackingOptions ? "chevron.up" : "chevron.down")
                        .foregroundStyle(SankaColors.brandPrimary)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(showTrackingOptions ? "Expanded" : "Collapsed")
            if showTrackingOptions {
                trackingSwitch("High precision GPS", detail: "More detailed routes, higher battery use.",
                               isOn: Binding(get: { vm.highPrecision }, set: vm.setHighPrecision))
                trackingSwitch("Live background updates", detail: "Update as you move with Sanka closed. Rest while stationary.",
                               isOn: Binding(get: { vm.liveBackground }, set: vm.setLiveBackground))
                    .disabled(!vm.trackingEnabled)
                trackingSwitch("Allow one-time location requests",
                               detail: "People you share with can refresh your location, activity and battery. Not saved to journeys.",
                               isOn: Binding(get: { vm.allowLocationRequests }, set: vm.setLocationRequests))
                    .disabled(!vm.canAnswerLocationRequests && !vm.allowLocationRequests)
                if !vm.canAnswerLocationRequests {
                    Text("Requests need HTTPS, background tracking, live updates, and Always and Precise Location access.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .font(.subheadline)
        .tint(SankaColors.brandPrimary)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let user = vm.currentUser {
                    profileCard(user: user)
                }

                if vm.billingEnabled {
                    proStatusCard
                }

                appearanceCard

                if let user = vm.currentUser {
                    sharingVisibilityCard(user: user)
                }

                phoneGPSCard

                Group {
                    locationHistoryCard
                    personalPlaceAlertsCard
                    appTourCard
                    accountCard
                    aboutFooter
                }
            }
            .padding(16)
        }
        .background { SankaScreenBackground() }
        .modifier(SettingsAlertsModifier(
            vm: vm,
            confirmRemoveAvatar: $confirmRemoveAvatar,
            confirmSignOut: $confirmSignOut,
            confirmClearOlder: $confirmClearOlder,
            confirmWipe: $confirmWipe,
            confirmDeletePersonalBubble: $confirmDeletePersonalBubble,
            showChangeUsername: $showChangeUsername,
            newUsername: $newUsername,
            showDeleteAccount: $showDeleteAccount,
            deletePassword: $deletePassword
        ))
    }

    private func profileCard(user: UserDto) -> some View {
        let avatarURL = AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: user.avatarURL)
        let sharingActive = !SharingStatusHelper.resolve(
            user: user,
            trackingEnabled: vm.trackingEnabled,
            groups: vm.groups
        ).isGloballyPaused && vm.trackingEnabled

        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                    ZStack(alignment: .bottomTrailing) {
                        MemberAvatarView(
                            displayName: user.displayName,
                            colorHex: user.avatarColor,
                            avatarURL: avatarURL,
                            isMoving: sharingActive,
                            size: 56
                        )
                        Image(systemName: "camera.fill")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .frame(width: 24, height: 24)
                            .background(.white, in: Circle())
                            .overlay(Circle().stroke(SankaColors.brandPrimary.opacity(0.25), lineWidth: 1))
                            .shadow(color: .black.opacity(0.18), radius: 3, y: 1)
                    }
                }
                .accessibilityLabel("Change profile photo")

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 8) {
                        Text(user.displayName)
                            .font(.sanka(.title3, weight: .bold))
                            .foregroundStyle(.white)
                            .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
                        Text(user.role.capitalized)
                            .font(.sanka(.caption2, weight: .semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(.white.opacity(0.22), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    }
                    Text("@\(user.username)")
                        .font(.sanka(.subheadline, weight: .medium))
                        .foregroundStyle(.white.opacity(0.90))
                    Text("Shown on your live map PhotoPin")
                        .font(.sanka(.caption2, weight: .medium))
                        .foregroundStyle(.white.opacity(0.76))
                }
                Spacer(minLength: 0)
            }

            Rectangle()
                .fill(.white.opacity(0.18))
                .frame(height: 1)

            HStack(spacing: 8) {
                PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                    Label(avatarURL != nil ? "Change Photo" : "Add Profile Photo", systemImage: "camera.fill")
                        .font(.sanka(.subheadline, weight: .semibold))
                        .multilineTextAlignment(.center)
                        .foregroundStyle(SankaColors.brandPrimary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .frame(maxWidth: .infinity, minHeight: SankaButtonMetrics.height)
                        .background(.white, in: RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous))
                        .shadow(color: .black.opacity(0.14), radius: 5, y: 2)
                }
                if avatarURL != nil {
                    Button {
                        SankaHaptics.tap()
                        confirmRemoveAvatar = true
                    } label: {
                        Label("Remove", systemImage: "trash")
                            .font(.sanka(.subheadline, weight: .semibold))
                            .multilineTextAlignment(.center)
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .frame(maxWidth: .infinity, minHeight: SankaButtonMetrics.height)
                            .background(.white.opacity(0.18), in: RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous)
                                    .stroke(.white.opacity(0.30), lineWidth: 1)
                            )
                    }
                    .buttonStyle(.plain)
                    .frame(maxWidth: 130)
                }
            }

            if !(user.usernameChanged ?? false) {
                Button {
                    SankaHaptics.tap()
                    newUsername = user.username
                    showChangeUsername = true
                } label: {
                    Label("Change Username (One-Time)", systemImage: "at")
                        .font(.sanka(.subheadline, weight: .semibold))
                        .multilineTextAlignment(.center)
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .frame(maxWidth: .infinity, minHeight: SankaButtonMetrics.height)
                        .background(.white.opacity(0.18), in: RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous)
                                .stroke(.white.opacity(0.30), lineWidth: 1)
                        )
                }
                .buttonStyle(.plain)
            } else {
                Text("Username already changed once (locked)")
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.78))
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background { SankaRadarHeroBackdrop(centerYFraction: 0.28) }
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(.white.opacity(0.18), lineWidth: 1)
        )
        .shadow(color: SankaColors.brandPrimary.opacity(0.24), radius: 9, y: 3)
        .onChange(of: pickedPhotoItem) { _, newItem in
            guard let newItem else { return }
            Task {
                if let data = try? await newItem.loadTransferable(type: Data.self) {
                    await vm.uploadAvatar(rawData: data)
                }
                pickedPhotoItem = nil
            }
        }
    }

    private var proStatusCard: some View {
        let isPro = vm.entitlements?.isPro == true
        return Button {
            SankaHaptics.tap()
            vm.showPaywall = true
        } label: {
            SankaCard(accent: SankaColors.brandPrimary) {
                HStack(spacing: 12) {
                    Image(systemName: isPro ? "checkmark.seal.fill" : "sparkles")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(width: 42, height: 42)
                        .background(
                            LinearGradient(
                                colors: [SankaColors.brandPrimary, Color(hex: "#5C6BC0")],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            ),
                            in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                        )
                        .shadow(color: SankaColors.brandPrimary.opacity(0.28), radius: 5, y: 2)
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(isPro ? "Sanka Pro Active" : "Upgrade to Sanka Pro")
                                .font(.sanka(.headline, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            Text(isPro ? "Pro" : "Save 33%")
                                .font(.sanka(.caption2, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2)
                                .background(
                                    isPro ? SankaColors.activityWalking : SankaColors.brandPrimary,
                                    in: Capsule()
                                )
                        }
                        Text(subscriptionSubtitle)
                            .font(.caption)
                            .foregroundStyle(SankaColors.muted)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 4)
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(SankaColors.brandPrimary)
                }
            }
        }
        .buttonStyle(.plain)
    }

    private var appearanceCard: some View {
        SankaCard(accent: SankaColors.brandPrimary) {
            SankaSectionHeader(title: "Appearance", symbol: "paintpalette.fill", tint: SankaColors.brandPrimary)
            Picker("Theme", selection: Binding(
                get: { vm.themeMode },
                set: { SankaHaptics.tick(); vm.setTheme($0) }
            )) {
                ForEach(SankaThemeMode.allCases) { mode in
                    Text(mode.rawValue).tag(mode)
                }
            }
            .pickerStyle(.segmented)

            Text("Accent Color").font(.sanka(.footnote, weight: .semibold)).foregroundStyle(SankaColors.muted)
            HStack(spacing: 0) {
                ForEach(Array(SANKA_ACCENT_PRESETS.enumerated()), id: \.element.id) { idx, preset in
                    let selected = vm.accentColorHex.caseInsensitiveCompare(preset.hex) == .orderedSame
                    Button {
                        SankaHaptics.tick()
                        vm.setAccentColor(preset.hex)
                    } label: {
                        Circle()
                            .fill(Color(hex: preset.hex))
                            .frame(width: 26, height: 26)
                            .overlay(
                                Image(systemName: "checkmark")
                                    .font(.caption2.weight(.bold))
                                    .foregroundStyle(.white)
                                    .opacity(selected ? 1 : 0)
                            )
                            .overlay(
                                Circle().stroke(SankaColors.ink, lineWidth: selected ? 2 : 0)
                                    .padding(-3)
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(preset.name) accent color\(selected ? ", selected" : "")")
                    if idx < SANKA_ACCENT_PRESETS.count - 1 {
                        Spacer(minLength: 4)
                    }
                }
            }
            .padding(.vertical, 4)
            .padding(.horizontal, 2)

            Divider()

            VStack(alignment: .leading, spacing: 6) {
                Text("Text Size").font(.sanka(.footnote, weight: .semibold)).foregroundStyle(SankaColors.muted)
                Picker("Text Size", selection: Binding(
                    get: { vm.textSizePreference },
                    set: { SankaHaptics.tick(); vm.setTextSizePreference($0) }
                )) {
                    ForEach(SankaTextSizePreference.allCases) { pref in
                        Text(pref.rawValue).tag(pref)
                    }
                }
                .pickerStyle(.segmented)
                Text(textSizeDescription)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var textSizeDescription: String {
        switch vm.textSizePreference {
        case .system:
            return "Following iPhone Text Size (\(SankaTextSizePreference.displayName(for: dynamicTypeSize))). Change in iOS Settings or pick a size above to preview."
        case .compact:
            return "Locked to Sanka's compact layout (ignores iPhone Text Size)."
        case .large:
            return "Larger text throughout Sanka."
        case .extraLarge:
            return "Accessibility text size with wrapped layouts."
        }
    }

    private var locationHistoryCard: some View {
        let buttonLayout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: 8))
            : AnyLayout(HStackLayout(spacing: 8))
        return SankaCard(accent: SankaColors.brandPrimary) {
            SankaSectionHeader(title: "Location History", symbol: "clock.arrow.circlepath", tint: SankaColors.brandPrimary)
            buttonLayout {
                Button("Clear >7d") {
                    SankaHaptics.tap()
                    confirmClearOlder = true
                }
                .buttonStyle(SankaSecondaryButtonStyle())
                Button("Wipe All") {
                    SankaHaptics.tap()
                    confirmWipe = true
                }
                .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
            }
        }
    }

    private var appTourCard: some View {
        SankaCard(accent: SankaColors.brandPrimary) {
            SankaSectionHeader(
                title: "App Tour",
                symbol: "safari.fill",
                tint: SankaColors.brandPrimary,
                subtitle: "Take a quick animated tour of Sanka's live map, journey replay, and place alerts."
            )
            Button {
                SankaHaptics.tap()
                vm.openSetupWizard(startAtTour: true)
            } label: {
                Label("Take Quick Tour", systemImage: "safari.fill")
            }
            .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
        }
    }

    private var accountCard: some View {
        let isAdmin = vm.currentUser?.role == "admin"
        let activeLinks = vm.adminInvites.filter { $0.revokedAt == nil && $0.useCount < $0.maxUses }.count
        return SankaCard(accent: isAdmin ? SankaColors.brandPrimary : nil) {
            SankaSectionHeader(title: "Account", symbol: "person.badge.shield.checkmark.fill", tint: SankaColors.brandPrimary)

            if isAdmin {
                Button {
                    SankaHaptics.tap()
                    vm.showAdminConsole = true
                } label: {
                    Label(
                        activeLinks > 0 ? "Admin Console (\(activeLinks) active)" : "Admin Console",
                        systemImage: "shield.checkered"
                    )
                }
                .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))

                Button {
                    SankaHaptics.tap()
                    vm.startFakeLocationPicker()
                } label: {
                    HStack(spacing: 8) {
                        Label("Fake Location", systemImage: "mappin.and.ellipse")
                        if vm.isFakeLocationActive {
                            Text("Active")
                                .font(.sanka(.caption2, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2)
                                .background(SankaColors.brandPrimary, in: Capsule())
                        }
                    }
                }
                .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
            }

            Button {
                SankaHaptics.tap()
                confirmSignOut = true
            } label: {
                Label("Sign Out", systemImage: "rectangle.portrait.and.arrow.right")
            }
            .buttonStyle(SankaSecondaryButtonStyle(tint: .red))

            if !isAdmin {
                Button {
                    deletePassword = ""
                    showDeleteAccount = true
                } label: {
                    Label("Delete Account", systemImage: "trash.fill")
                }
                .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
            }
        }
    }

    private var aboutFooter: some View {
        let modeTint = isSelfHostedServer ? SankaColors.ghostViolet : SankaColors.activityWalking
        return VStack(spacing: 8) {
            Canvas { ctx, size in
                let unit = min(size.width, size.height) / 108.0
                var g = ctx
                g.scaleBy(x: unit, y: unit)
                g.translateBy(x: 54, y: 54)
                g.scaleBy(x: 1.24, y: 1.24)
                g.translateBy(x: -54, y: -54)
                g.draw(Image("SankaMark"), in: SankaSplashOverlay.markBounds)
            }
            .frame(width: 56, height: 56)
            .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 15, style: .continuous)
                    .stroke(SankaColors.borderSubtle, lineWidth: 1)
            )
            .accessibilityLabel("Sanka App Icon")

            VStack(spacing: 2) {
                Text("Sanka")
                    .font(.sanka(17, weight: .bold))
                    .foregroundStyle(SankaColors.ink)
                Text("Version \(appVersion)")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            HStack(spacing: 5) {
                Image(systemName: isSelfHostedServer ? "server.rack" : "icloud.fill")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(modeTint)
                Text(isSelfHostedServer ? "Self-hosted · \(serverHostLabel)" : "Sanka Cloud")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(modeTint)
                    .lineLimit(1)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(modeTint.opacity(0.10), in: Capsule())

            HStack(spacing: 14) {
                if let url = URL(string: vm.privacyURL) {
                    Link("Privacy Policy", destination: url).font(.footnote)
                }
                if let url = URL(string: vm.termsURL) {
                    Link("Terms", destination: url).font(.footnote)
                }
                if let url = URL(string: vm.supportURL) {
                    Link("Support", destination: url).font(.footnote)
                }
            }
            .padding(.top, 4)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 14)
        .padding(.bottom, 22)
    }

    @ViewBuilder
    private func sharingVisibilityCard(user: UserDto) -> some View {
        let hasTimer = user.sharingPausedUntil != nil
        if hasTimer {
            TimelineView(.periodic(from: .now, by: 1)) { ctx in
                sharingVisibilityCardBody(user: user, now: ctx.date)
            }
        } else {
            sharingVisibilityCardBody(user: user, now: Date())
        }
    }

    private func sharingVisibilityCardBody(user: UserDto, now: Date) -> some View {
        let eff = SharingStatusHelper.resolve(
            user: user,
            trackingEnabled: vm.trackingEnabled,
            groups: vm.groups,
            now: now
        )
        let summary = SharingStatusHelper.statusSummary(for: eff)
        let bannerTint: Color = {
            switch eff {
            case .pausedIndefinitely, .pausedTemporarily: return SankaColors.ghostViolet
            case .gpsOff: return SankaColors.batteryMedium
            case .noGroupsEnabled: return SankaColors.muted
            case .sharingLive: return SankaColors.activityWalking
            }
        }()
        let bannerSymbol: String = {
            switch eff {
            case .pausedIndefinitely: return "eye.slash.fill"
            case .pausedTemporarily: return "timer"
            case .gpsOff: return "location.slash.fill"
            case .noGroupsEnabled: return "person.2.slash.fill"
            case .sharingLive: return "location.fill"
            }
        }()

        return SankaCard(accent: bannerTint) {
            // Effective status summary banner showing the exact override hierarchy
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: bannerSymbol)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(bannerTint)
                    .frame(width: 30, height: 30)
                    .background(bannerTint.opacity(0.16), in: Circle())
                VStack(alignment: .leading, spacing: 2) {
                    Text(summary.title)
                        .font(.sanka(14, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                        .monospacedDigit()
                    Text(summary.detail)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 0)
            }
            .padding(10)
            .background(bannerTint.opacity(0.10), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(bannerTint.opacity(0.26), lineWidth: 1))

            Toggle(isOn: Binding(
                get: { !eff.isGloballyPaused },
                set: { val in
                    Task { await vm.updateGlobalSharing(enabled: val, pauseMinutes: val ? 0 : nil) }
                }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Visible to groups").font(.headline)
                    Text("Master switch — overrides every group toggle on the Groups tab.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .tint(SankaColors.brandPrimary)

            Divider()

            VStack(alignment: .leading, spacing: 6) {
                Text("Timed pause").font(.subheadline.weight(.semibold))
                Text("Temporarily hides your location in all groups, then resumes automatically when the timer ends.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)

                if case .pausedTemporarily(let until, let secs) = eff {
                    HStack(spacing: 8) {
                        Image(systemName: "timer")
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(SankaColors.ghostViolet)
                        Text("\(SharingStatusHelper.detailedCountdown(secs)) left · resumes at \(SharingStatusHelper.shortTime(until))")
                            .font(.sanka(.footnote, weight: .semibold))
                            .foregroundStyle(SankaColors.ghostViolet)
                            .monospacedDigit()
                        Spacer(minLength: 4)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(SankaColors.ghostViolet.opacity(0.12), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }

                let pauseButtons = dynamicTypeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(spacing: 8))
                    : AnyLayout(HStackLayout(spacing: 8))
                pauseButtons {
                    Button("Pause 1h") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 60) } }
                        .buttonStyle(SankaSecondaryButtonStyle())
                    Button("Pause 4h") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 240) } }
                        .buttonStyle(SankaSecondaryButtonStyle())
                    if eff.isGloballyPaused {
                        Button("Resume now") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 0) } }
                            .buttonStyle(SankaPrimaryButtonStyle(tint: SankaColors.ghostViolet))
                    }
                }
            }
        }
    }

    private var phoneGPSCard: some View {
        let eff = SharingStatusHelper.resolve(
            user: vm.currentUser,
            trackingEnabled: vm.trackingEnabled,
            groups: vm.groups
        )
        return SankaCard(accent: vm.trackingEnabled ? SankaColors.brandPrimary : SankaColors.batteryMedium) {
            Toggle(isOn: Binding(
                get: { vm.trackingEnabled },
                set: { enabled in
                    if enabled {
                        vm.requestStartSharing()
                    } else {
                        vm.setTrackingEnabled(false)
                    }
                }
            )) {
                SankaSectionHeader(
                    title: "This phone's GPS",
                    symbol: "location.fill",
                    tint: vm.trackingEnabled ? SankaColors.brandPrimary : SankaColors.batteryMedium,
                    subtitle: "Records & uploads location from this device. Doesn't change your group switches."
                )
            }
            .tint(SankaColors.brandPrimary)

            if eff.isGloballyPaused && vm.trackingEnabled {
                Text("Global pause is active — your phone's GPS is still ready, but nobody in any group can see your location until you resume.")
                    .font(.caption)
                    .foregroundStyle(SankaColors.ghostViolet)
                    .fixedSize(horizontal: false, vertical: true)
            }

            trackingOptions

            if vm.locationAccessDenied || vm.needsAlwaysLocation {
                VStack(alignment: .leading, spacing: 8) {
                    Label(vm.locationAccessDenied ? "Location access is off" : "Background updates need Always access",
                          systemImage: "exclamationmark.triangle.fill")
                        .font(.subheadline.weight(.semibold))
                    Button {
                        SankaHaptics.tap()
                        vm.requestAlwaysOrOpenSettings()
                    } label: {
                        Label(vm.canPromptForAlwaysInApp && !vm.locationAccessDenied
                              ? "Allow Always access"
                              : "Set Location to Always in Settings",
                              systemImage: "location.fill")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
                }
            }

            if vm.trackingEnabled && vm.preciseLocationOff {
                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                } label: {
                    Label("Turn on Precise Location in Settings", systemImage: "location.slash.fill")
                        .font(.subheadline.weight(.semibold))
                }
                .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
            }
        }
    }

    private var personalPlaceAlertsCard: some View {
        let personal = vm.bubbles.filter { $0.scope == "personal" }
        return SankaCard(accent: SankaColors.brandPrimary) {
            HStack {
                SankaSectionHeader(
                    title: "Personal Place Alerts",
                    symbol: "dot.radiowaves.left.and.right",
                    tint: SankaColors.brandPrimary,
                    subtitle: "Only visible to you. Shared alerts live inside each group."
                )
                Button {
                    SankaHaptics.tap()
                    vm.startBubbleStudio(scope: "personal", groupId: nil)
                } label: {
                    Label("Add", systemImage: "plus")
                        .font(.sanka(12.5, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: Capsule())
                }
                .buttonStyle(.plain)
            }

            if personal.isEmpty {
                Text("Long-press anywhere on the map to create a place alert, or tap Add for a private alert only you see.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                ForEach(personal) { b in
                    let tint = Color(hex: b.color)
                    HStack(spacing: 10) {
                        Image(systemName: SankaIconCatalog.bubbleSymbol(b.icon))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(tint)
                            .frame(width: 34, height: 34)
                            .background(tint.opacity(0.14), in: Circle())
                        VStack(alignment: .leading, spacing: 2) {
                            Text(b.name).font(.sanka(.subheadline, weight: .semibold)).lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
                            Text("\(Int(b.radiusM)) m radius\(b.muted ? " • Muted" : "")")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button {
                            SankaHaptics.tap()
                            Task { await vm.toggleBubbleMute(b) }
                        } label: {
                            Image(systemName: b.muted ? "bell.slash.fill" : "bell.badge.fill")
                                .foregroundStyle(b.muted ? .secondary : tint)
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(b.muted ? "Unmute \(b.name)" : "Mute \(b.name)")

                        Button {
                            SankaHaptics.tap()
                            vm.editBubble(b)
                        } label: {
                            Image(systemName: "pencil")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(SankaColors.brandPrimary)
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Edit \(b.name)")

                        Button {
                            SankaHaptics.tap()
                            confirmDeletePersonalBubble = b
                        } label: {
                            Image(systemName: "trash")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Color(hex: "#EA4335"))
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Delete \(b.name)")
                    }
                    if b.id != personal.last?.id {
                        Divider()
                    }
                }
            }
        }
    }

    private var subscriptionSubtitle: String {
        guard let ent = vm.entitlements else { return "30-day route history, unlimited circles & Family Plan (up to 6)" }
        switch ent.tier {
        case "pro_circle":
            return "Family Plan (Circle Pass) • \(ent.historyDays)-day history • Tap to choose covered group"
        case "circle_member":
            return "Covered by your group's Family Plan • \(ent.historyDays)-day history"
        case "pro_individual":
            return "Pro Individual • \(ent.historyDays)-day history • Unlimited groups & alerts"
        default:
            return "Unlock 30-day history, unlimited groups & alerts — or cover up to \(ent.circleMaxMembers) with Family Plan"
        }
    }
}

private struct SettingsAlertsModifier: ViewModifier {
    @ObservedObject var vm: SankaViewModel
    @Binding var confirmRemoveAvatar: Bool
    @Binding var confirmSignOut: Bool
    @Binding var confirmClearOlder: Bool
    @Binding var confirmWipe: Bool
    @Binding var confirmDeletePersonalBubble: BubbleDto?
    @Binding var showChangeUsername: Bool
    @Binding var newUsername: String
    @Binding var showDeleteAccount: Bool
    @Binding var deletePassword: String

    private var deleteBubblePresented: Binding<Bool> {
        Binding(get: { confirmDeletePersonalBubble != nil }, set: { if !$0 { confirmDeletePersonalBubble = nil } })
    }

    func body(content: Content) -> some View {
        let step1 = content
            .alert("Remove Profile Photo?", isPresented: $confirmRemoveAvatar) {
                Button("Cancel", role: .cancel) {}
                Button("Remove Photo", role: .destructive) {
                    Task { await vm.removeAvatar() }
                }
            } message: {
                Text("Your map pin will switch back to your initials until you add a new photo.")
            }
            .alert("Sign Out?", isPresented: $confirmSignOut) {
                Button("Cancel", role: .cancel) {}
                Button("Sign Out", role: .destructive) {
                    Task { await vm.logout() }
                }
            } message: {
                Text("Live location sharing will pause on this device until you sign back in.")
            }
            .alert("Clear History Older Than 7 Days?", isPresented: $confirmClearOlder) {
                Button("Cancel", role: .cancel) {}
                Button("Clear >7d", role: .destructive) {
                    Task { await vm.clearHistory(hoursAgo: 7 * 24) }
                }
            } message: {
                Text("This permanently deletes your recorded paths older than 7 days from the server.")
            }

        let step2 = step1
            .alert("Delete All Location History?", isPresented: $confirmWipe) {
                Button("Cancel", role: .cancel) {}
                Button("Delete All", role: .destructive) {
                    Task { await vm.clearHistory(hoursAgo: nil) }
                }
            } message: {
                Text("This permanently deletes all of your recorded walking and driving paths from the server.")
            }
            .alert(
                "Delete \(confirmDeletePersonalBubble?.name ?? "place alert")?",
                isPresented: deleteBubblePresented,
                presenting: confirmDeletePersonalBubble
            ) { doomed in
                Button("Cancel", role: .cancel) {}
                Button("Delete", role: .destructive) {
                    SankaHaptics.tap()
                    Task { await vm.deleteBubble(doomed.id) }
                }
            } message: { _ in
                Text("Its arrival and departure alerts stop. This can't be undone.")
            }

        return step2
            .alert("Change Username (One-Time)", isPresented: $showChangeUsername) {
                TextField("New username", text: $newUsername)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                Button("Cancel", role: .cancel) { newUsername = "" }
                Button("Change Username") {
                    let candidate = newUsername
                    newUsername = ""
                    Task { _ = await vm.changeUsernameOnce(candidate) }
                }
            } message: {
                Text("You can only change your @username once. Use 3–32 letters, numbers, _, ., or -.")
            }
            .alert("Permanently Delete Account?", isPresented: $showDeleteAccount) {
                if vm.currentUser?.hasPassword ?? true {
                    SecureField("Enter your password", text: $deletePassword)
                } else {
                    TextField("Type DELETE to confirm", text: $deletePassword)
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                }
                Button("Cancel", role: .cancel) { deletePassword = "" }
                Button("Delete Forever", role: .destructive) {
                    let input = deletePassword
                    let hasPw = vm.currentUser?.hasPassword ?? true
                    deletePassword = ""
                    Task {
                        if hasPw {
                            _ = await vm.deleteAccount(password: input)
                        } else {
                            _ = await vm.deleteAccount(password: "", confirm: input)
                        }
                    }
                }
            } message: {
                Text(
                    (vm.currentUser?.hasPassword ?? true)
                        ? "Enter your password to permanently erase your account, profile photo, location history, place alerts (Bubbles), and chats. Active App Store subscriptions should also be canceled in iOS Settings > Apple Account > Subscriptions."
                        : "Type DELETE to permanently erase your account, profile photo, location history, place alerts (Bubbles), and chats. Active App Store subscriptions should also be canceled in iOS Settings > Apple Account > Subscriptions."
                )
            }
    }
}
