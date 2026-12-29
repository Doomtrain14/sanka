import PhotosUI
import SwiftUI
import UIKit

struct SettingsView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var confirmWipe = false
    @State private var confirmClearOlder = false
    @State private var confirmRemoveAvatar = false
    @State private var confirmSignOut = false
    @State private var showAppIconPicker = false
    @State private var draftIconPreset: SankaAppIconPreset = .coral
    @State private var draftIconAppearance: SankaAppIconAppearance = .auto
    @State private var confirmApplyAppIcon = false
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

    /// Renders a crisp upper-left category label directly above its grouped Settings card.
    private func settingsCategory<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title.uppercased())
                .font(.sanka(.caption, weight: .bold))
                .tracking(0.8)
                .foregroundStyle(SankaColors.brandPrimary)
                .padding(.leading, 4)
            content()
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let user = vm.currentUser {
                    profileCard(user: user)
                }

                if vm.billingEnabled {
                    settingsCategory("Subscription") {
                        proStatusCard
                    }
                }

                settingsCategory("Appearance") {
                    appearanceCard
                }

                settingsCategory("Privacy & Location") {
                    privacyAndLocationCard
                }

                settingsCategory("Safety & Alerts") {
                    safetyAlertsCard
                }

                settingsCategory("Places & History") {
                    placesAndHistoryCard
                }

                settingsCategory("Account & Help") {
                    accountAndHelpCard
                }

                aboutFooter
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
        .sheet(isPresented: $showAppIconPicker) {
            appIconPickerSheet
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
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
        let ent = vm.entitlements
        let isPaid = ent?.hasPlusOrHigher == true && ent?.tier != "free"
        let isFamily = ent?.hasFamilyPro == true
        let title: String = {
            if isFamily { return "Sanka Pro Active" }
            if isPaid { return "Sanka Plus Active" }
            return "Upgrade to Plus or Pro"
        }()
        return Button {
            SankaHaptics.tap()
            vm.presentPaywall(for: nil, preferred: isPaid ? .pro : .pro)
        } label: {
            SankaCard(accent: SankaColors.brandPrimary) {
                HStack(spacing: 12) {
                    Image(systemName: isFamily ? "crown.fill" : (isPaid ? "checkmark.seal.fill" : "sparkles"))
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
                            Text(title)
                                .font(.sanka(.headline, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            if isFamily {
                                SankaPaidBadge(tier: .pro, compact: true)
                            } else if isPaid {
                                SankaPaidBadge(tier: .plus, compact: true)
                            }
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

            VStack(alignment: .leading, spacing: 8) {
                Text("App Icon").font(.sanka(.footnote, weight: .semibold)).foregroundStyle(SankaColors.muted)
                Button {
                    SankaHaptics.tap()
                    draftIconPreset = vm.appIconPreset
                    draftIconAppearance = vm.appIconAppearance
                    showAppIconPicker = true
                } label: {
                    HStack(spacing: 12) {
                        SankaAppIconBadge(
                            preset: vm.appIconPreset,
                            size: 46,
                            forceDark: vm.appIconAppearance.forceDarkOverride
                        )
                        VStack(alignment: .leading, spacing: 2) {
                            Text(vm.appIconPreset.displayName)
                                .font(.sanka(.subheadline, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            Text("Icon Theme: \(vm.appIconAppearance.displayName)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 4)
                        Text("Change")
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SankaColors.muted)
                    }
                    .padding(10)
                    .background(SankaColors.bgElevated.opacity(0.65), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(SankaColors.borderSubtle, lineWidth: 1)
                    )
                }
                .buttonStyle(.plain)
                .accessibilityLabel("App Icon, \(vm.appIconPreset.displayName), \(vm.appIconAppearance.displayName). Tap to change.")
            }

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

    private var placesAndHistoryCard: some View {
        let personal = vm.bubbles.filter { $0.scope == "personal" }
        let buttonLayout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: 8))
            : AnyLayout(HStackLayout(spacing: 8))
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
                    HStack(spacing: 5) {
                        Label("Add", systemImage: "plus")
                            .font(.sanka(.footnote, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                        if !vm.canCreateMoreBubbles {
                            SankaPaidBadge(tier: vm.requiredTierForMoreBubbles, compact: true)
                        }
                    }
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

            Divider().padding(.vertical, 2)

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

    private var accountAndHelpCard: some View {
        let isAdmin = vm.currentUser?.role == "admin"
        let activeLinks = vm.adminInvites.filter { $0.revokedAt == nil && $0.useCount < $0.maxUses }.count
        return SankaCard(accent: SankaColors.brandPrimary) {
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

            Divider().padding(.vertical, 2)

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

    private var appIconPickerSheet: some View {
        let hasChanges = draftIconPreset != vm.appIconPreset || draftIconAppearance != vm.appIconAppearance
        return NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    VStack(spacing: 6) {
                        SankaAppIconBadge(
                            preset: draftIconPreset,
                            size: 68,
                            forceDark: draftIconAppearance.forceDarkOverride
                        )
                        .shadow(color: .black.opacity(0.16), radius: 8, y: 3)
                        Text("\(draftIconPreset.displayName) · \(draftIconAppearance.displayName)")
                            .font(.sanka(.subheadline, weight: .bold))
                            .foregroundStyle(SankaColors.ink)
                    }
                    .padding(.top, 4)

                    VStack(alignment: .leading, spacing: 6) {
                        Text("Icon Theme")
                            .font(.sanka(.footnote, weight: .semibold))
                            .foregroundStyle(SankaColors.muted)
                        Picker("Icon Theme", selection: $draftIconAppearance) {
                            ForEach(SankaAppIconAppearance.allCases) { mode in
                                Text(mode.displayName).tag(mode)
                            }
                        }
                        .pickerStyle(.segmented)
                        Text("Auto matches your device theme; Light or Dark forces that icon style on your Home Screen.")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        Text("Icon Color")
                            .font(.sanka(.footnote, weight: .semibold))
                            .foregroundStyle(SankaColors.muted)
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 4), spacing: 12) {
                            ForEach(SankaAppIconPreset.allCases) { preset in
                                let selected = draftIconPreset == preset
                                let locked = !vm.canUseCustomIcon(preset)
                                Button {
                                    SankaHaptics.tick()
                                    if locked {
                                        showAppIconPicker = false
                                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                                            vm.presentPaywall(
                                                for: "Unlock all 8 custom App Icon colors with Sanka Plus or Pro.",
                                                preferred: .plus
                                            )
                                        }
                                    } else {
                                        draftIconPreset = preset
                                    }
                                } label: {
                                    VStack(spacing: 5) {
                                        ZStack(alignment: .topTrailing) {
                                            SankaAppIconBadge(
                                                preset: preset,
                                                size: 54,
                                                forceDark: draftIconAppearance.forceDarkOverride
                                            )
                                            .opacity(locked ? 0.82 : 1.0)
                                            .overlay(
                                                RoundedRectangle(cornerRadius: 54 * 0.225, style: .continuous)
                                                    .stroke(SankaColors.ink, lineWidth: selected ? 2.5 : 0)
                                                    .padding(-3)
                                            )
                                            if selected {
                                                Image(systemName: "checkmark.circle.fill")
                                                    .font(.caption.weight(.bold))
                                                    .foregroundStyle(.white, SankaColors.brandPrimary)
                                                    .offset(x: 4, y: -4)
                                            } else if locked {
                                                SankaPaidBadge(tier: .plus, compact: true)
                                                    .offset(x: 6, y: -5)
                                            }
                                        }
                                        Text(preset.displayName)
                                            .font(.sanka(.caption2, weight: selected ? .bold : .medium))
                                            .foregroundStyle(selected ? SankaColors.ink : SankaColors.muted)
                                            .lineLimit(1)
                                    }
                                    .frame(maxWidth: .infinity)
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("\(preset.displayName) app icon\(selected ? ", selected" : (locked ? ", Sanka Plus feature" : ""))")
                            }
                        }
                    }

                    HStack(spacing: 10) {
                        Button("Cancel") {
                            showAppIconPicker = false
                        }
                        .buttonStyle(SankaSecondaryButtonStyle())

                        Button("Apply Icon") {
                            SankaHaptics.tap()
                            confirmApplyAppIcon = true
                        }
                        .buttonStyle(SankaPrimaryButtonStyle())
                        .disabled(!hasChanges)
                        .opacity(hasChanges ? 1.0 : 0.45)
                    }
                    .padding(.top, 4)
                }
                .padding(16)
            }
            .background { SankaScreenBackground() }
            .navigationTitle("App Icon")
            .navigationBarTitleDisplayMode(.inline)
            .alert("Change App Icon?", isPresented: $confirmApplyAppIcon) {
                Button("Cancel", role: .cancel) {}
                Button("Change Icon") {
                    let chosenPreset = draftIconPreset
                    let chosenMode = draftIconAppearance
                    showAppIconPicker = false
                    vm.setAppIcon(chosenPreset, appearance: chosenMode)
                }
            } message: {
                Text("Switch the app icon to \(draftIconPreset.displayName) (\(draftIconAppearance.displayName))? Changing the app icon will close the app so your home screen can update.")
            }
        }
    }

    private var aboutFooter: some View {
        let modeTint = isSelfHostedServer ? SankaColors.ghostViolet : SankaColors.activityWalking
        return VStack(spacing: 8) {
            SankaAppIconBadge(preset: vm.appIconPreset, size: 58, forceDark: vm.appIconAppearance.forceDarkOverride)
                .shadow(color: .black.opacity(0.14), radius: 7, y: 3)
                .accessibilityLabel("Sanka App Icon")

            VStack(spacing: 2) {
                Text("Sanka")
                    .font(.sanka(.headline, weight: .bold))
                    .foregroundStyle(SankaColors.ink)
                Text("Version \(appVersion)")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            if SankaFeatureFlags.allowSelfHostedServer {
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
            }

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
    private var privacyAndLocationCard: some View {
        let hasTimer = vm.currentUser?.sharingPausedUntil != nil
        if hasTimer {
            TimelineView(.periodic(from: .now, by: 1)) { ctx in
                privacyAndLocationCardBody(now: ctx.date)
            }
        } else {
            privacyAndLocationCardBody(now: Date())
        }
    }

    private func privacyAndLocationCardBody(now: Date) -> some View {
        let eff = SharingStatusHelper.resolve(
            user: vm.currentUser,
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
            if vm.currentUser != nil {
                // Effective status summary banner showing the exact override hierarchy
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: bannerSymbol)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(bannerTint)
                        .frame(width: 30, height: 30)
                        .background(bannerTint.opacity(0.16), in: Circle())
                    VStack(alignment: .leading, spacing: 2) {
                        Text(summary.title)
                            .font(.sanka(.subheadline, weight: .bold))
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

                Divider().padding(.vertical, 2)
            }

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

    private var safetyAlertsCard: some View {
        let prefs = vm.safetyAlertPrefs
        let canBatt = vm.canUseBatteryAlerts
        let canDrive = vm.canUseDrivingReports

        return SankaCard(accent: SankaColors.brandPrimary) {
            SankaSectionHeader(
                title: "Safety & Driving Alerts",
                symbol: "bell.badge.waveform.fill",
                tint: SankaColors.brandPrimary,
                subtitle: "Automatic alerts for low battery, phone inactivity, and high-speed driving."
            )

            // 1. Low-Battery Alert (Plus+)
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text("Low-battery alerts").font(.sanka(.subheadline, weight: .semibold))
                            if !canBatt { SankaPaidBadge(tier: .plus, compact: true) }
                        }
                        Text("Notify me when a group member's phone drops below \(prefs.lowBatteryThreshold)%.")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 6)
                    Toggle("", isOn: Binding(
                        get: { canBatt && prefs.lowBatteryEnabled },
                        set: { val in
                            if !canBatt {
                                vm.presentPaywall(for: "Low-Battery alerts require Sanka Plus or Pro.", preferred: .plus)
                            } else {
                                var next = prefs; next.lowBatteryEnabled = val
                                Task { await vm.updateSafetyAlertPrefs(next) }
                            }
                        }
                    ))
                    .labelsHidden()
                    .tint(SankaColors.brandPrimary)
                }
                if canBatt && prefs.lowBatteryEnabled {
                    HStack(spacing: 6) {
                        ForEach([10, 15, 20, 25], id: \.self) { pct in
                            let sel = prefs.lowBatteryThreshold == pct
                            Button("\(pct)%") {
                                SankaHaptics.tick()
                                var next = prefs; next.lowBatteryThreshold = pct
                                Task { await vm.updateSafetyAlertPrefs(next) }
                            }
                            .font(.sanka(.caption, weight: .semibold))
                            .frame(maxWidth: .infinity).frame(height: 28)
                            .foregroundStyle(sel ? .white : SankaColors.ink)
                            .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 8))
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            Divider()

            // 2. Inactivity Alert (Plus+)
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text("Inactivity alerts").font(.sanka(.subheadline, weight: .semibold))
                            if !canBatt { SankaPaidBadge(tier: .plus, compact: true) }
                        }
                        Text("Notify me if a member's phone hasn't checked in for \(prefs.inactivityHours) hours.")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 6)
                    Toggle("", isOn: Binding(
                        get: { canBatt && prefs.inactivityEnabled },
                        set: { val in
                            if !canBatt {
                                vm.presentPaywall(for: "Inactivity alerts require Sanka Plus or Pro.", preferred: .plus)
                            } else {
                                var next = prefs; next.inactivityEnabled = val
                                Task { await vm.updateSafetyAlertPrefs(next) }
                            }
                        }
                    ))
                    .labelsHidden()
                    .tint(SankaColors.brandPrimary)
                }
                if canBatt && prefs.inactivityEnabled {
                    HStack(spacing: 6) {
                        ForEach([6, 12, 24, 48], id: \.self) { hrs in
                            let sel = prefs.inactivityHours == hrs
                            Button("\(hrs)h") {
                                SankaHaptics.tick()
                                var next = prefs; next.inactivityHours = hrs
                                Task { await vm.updateSafetyAlertPrefs(next) }
                            }
                            .font(.sanka(.caption, weight: .semibold))
                            .frame(maxWidth: .infinity).frame(height: 28)
                            .foregroundStyle(sel ? .white : SankaColors.ink)
                            .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 8))
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            Divider()

            // 3. High-Speed Driving Alert (Pro)
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text("High-speed driving alerts").font(.sanka(.subheadline, weight: .semibold))
                            if !canDrive { SankaPaidBadge(tier: .pro, compact: true) }
                        }
                        Text("Alert me when a group member drives over \(prefs.highSpeedKMH) km/h.")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 6)
                    Toggle("", isOn: Binding(
                        get: { canDrive && prefs.highSpeedEnabled },
                        set: { val in
                            if !canDrive {
                                vm.presentPaywall(for: "High-Speed Driving alerts and Driving Reports require Sanka Pro.", preferred: .pro)
                            } else {
                                var next = prefs; next.highSpeedEnabled = val
                                Task { await vm.updateSafetyAlertPrefs(next) }
                            }
                        }
                    ))
                    .labelsHidden()
                    .tint(SankaColors.brandPrimary)
                }
                if canDrive && prefs.highSpeedEnabled {
                    HStack(spacing: 6) {
                        ForEach([100, 110, 120, 130], id: \.self) { kmh in
                            let sel = prefs.highSpeedKMH == kmh
                            Button("\(kmh) km/h") {
                                SankaHaptics.tick()
                                var next = prefs; next.highSpeedKMH = kmh
                                Task { await vm.updateSafetyAlertPrefs(next) }
                            }
                            .font(.sanka(.caption2, weight: .semibold))
                            .frame(maxWidth: .infinity).frame(height: 28)
                            .foregroundStyle(sel ? .white : SankaColors.ink)
                            .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 8))
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }

    private var subscriptionSubtitle: String {
        guard let ent = vm.entitlements else {
            return "Sanka Plus (30d history, 5 Place Alerts) or Sanka Pro (90d history, Family up to 10)"
        }
        switch ent.tier {
        case "pro_circle":
            return "Sanka Pro (Family) • \(ent.historyDays)-day history • Tap to choose covered circle"
        case "circle_member":
            return "Covered by your circle's Sanka Pro plan • \(ent.historyDays)-day history"
        case "pro_individual":
            return "Sanka Plus • \(ent.historyDays)-day history • \(ent.maxBubbles) Place Alerts • Upgrade to Pro for Family"
        default:
            return "Free: 1 group, 1 Place Alert, 2d own / 24h friend history — Upgrade to Plus or Pro"
        }
    }
}
