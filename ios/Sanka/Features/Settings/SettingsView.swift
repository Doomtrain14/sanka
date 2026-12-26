import PhotosUI
import SwiftUI
import UIKit

struct SettingsView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var confirmWipe = false
    @State private var confirmClearOlder = false
    @State private var confirmRemoveAvatar = false
    @State private var confirmSignOut = false
    @State private var showDeleteAccount = false
    @State private var deletePassword = ""
    @State private var showChangeUsername = false
    @State private var newUsername = ""
    @State private var pickedPhotoItem: PhotosPickerItem?
    @State private var showTrackingOptions = false
    @State private var showAdminSection = false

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
                Text("Settings & Privacy").font(.title2.bold())

                if let user = vm.currentUser {
                    let avatarURL = AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: user.avatarURL)
                    SankaCard {
                        HStack(spacing: 12) {
                            PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                                ZStack(alignment: .bottomTrailing) {
                                    MemberAvatarView(
                                        displayName: user.displayName,
                                        colorHex: user.avatarColor,
                                        avatarURL: avatarURL,
                                        size: 56
                                    )
                                    Image(systemName: "camera.fill")
                                        .font(.system(size: 11, weight: .bold))
                                        .foregroundStyle(.white)
                                        .frame(width: 24, height: 24)
                                        .background(SankaColors.brandPrimary, in: Circle())
                                }
                            }
                            VStack(alignment: .leading, spacing: 2) {
                                Text(user.displayName).font(.title3.bold())
                                Text("@\(user.username) • \(user.role.capitalized)")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                Text("Shown on your live map PhotoPin")
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(SankaColors.brandPrimary)
                            }
                        }

                        HStack(spacing: 8) {
                            PhotosPicker(selection: $pickedPhotoItem, matching: .images) {
                                Label(avatarURL != nil ? "Change Photo" : "Add Profile Photo", systemImage: "camera.fill")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 48)
                                    .background(SankaColors.brandPrimary, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                            if avatarURL != nil {
                                Button {
                                    SankaHaptics.tap()
                                    confirmRemoveAvatar = true
                                } label: {
                                    Label("Remove", systemImage: "trash")
                                }
                                .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
                                .frame(maxWidth: 130)
                            }
                        }

                        if !(user.usernameChanged ?? false) {
                            Button {
                                newUsername = user.username
                                showChangeUsername = true
                            } label: {
                                Label("Change Username (One-Time)", systemImage: "at")
                            }
                            .buttonStyle(SankaSecondaryButtonStyle())
                        } else {
                            Text("Username already changed once (locked)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .onChange(of: pickedPhotoItem) { _, newItem in
                        guard let newItem else { return }
                        Task {
                            if let data = try? await newItem.loadTransferable(type: Data.self) {
                                await vm.uploadAvatar(rawData: data)
                            }
                            pickedPhotoItem = nil
                        }
                    }

                    SankaCard {
                        Toggle(isOn: Binding(
                            get: { user.globalSharingEnabled },
                            set: { val in Task { await vm.updateGlobalSharing(enabled: val, pauseMinutes: nil) } }
                        )) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Share Location").font(.headline)
                                Text(user.globalSharingEnabled ? "Sharing in enabled private groups" : "Sharing paused — hidden in all groups")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tint(SankaColors.brandPrimary)

                        Text("Pause sharing temporarily").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                        HStack(spacing: 8) {
                            Button("Pause 1h") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 60) } }
                                .buttonStyle(SankaSecondaryButtonStyle())
                            Button("Pause 4h") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 240) } }
                                .buttonStyle(SankaSecondaryButtonStyle())
                            Button("Resume") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 0) } }
                                .buttonStyle(SankaSecondaryButtonStyle())
                        }
                    }
                }

                SankaCard {
                    Toggle(isOn: Binding(
                        get: { vm.trackingEnabled },
                        set: { vm.setTrackingEnabled($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Background tracking").font(.headline)
                            Text("Records location, motion and device status.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(SankaColors.brandPrimary)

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

                SankaCard {
                    Text("Appearance").font(.sanka(15, weight: .semibold))
                    Picker("Theme", selection: Binding(
                        get: { vm.themeMode },
                        set: { SankaHaptics.tick(); vm.setTheme($0) }
                    )) {
                        ForEach(SankaThemeMode.allCases) { mode in
                            Text(mode.rawValue).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)

                    Text("Accent Color").font(.sanka(12.5, weight: .semibold)).foregroundStyle(SankaColors.muted)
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
                                            .font(.system(size: 10.5, weight: .bold))
                                            .foregroundStyle(.white)
                                            .opacity(selected ? 1 : 0)
                                    )
                                    .overlay(
                                        Circle().stroke(SankaColors.ink, lineWidth: selected ? 2 : 0)
                                            .padding(-3)
                                    )
                            }
                            .buttonStyle(.plain)
                            if idx < SANKA_ACCENT_PRESETS.count - 1 {
                                Spacer(minLength: 4)
                            }
                        }
                    }
                    .padding(.vertical, 4)
                    .padding(.horizontal, 2)
                }

                SankaCard {
                    Text("Theme & App Tour").font(.headline)
                    Text("Customize light or dark appearance or take a quick tour of Sanka's features.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    HStack(spacing: 8) {
                        Button {
                            SankaHaptics.tap()
                            vm.openSetupWizard(startAtTour: false)
                        } label: {
                            Label("Theme Picker", systemImage: "paintpalette.fill")
                        }
                        .buttonStyle(SankaSecondaryButtonStyle())

                        Button {
                            SankaHaptics.tap()
                            vm.openSetupWizard(startAtTour: true)
                        } label: {
                            Label("Quick Tour", systemImage: "safari.fill")
                        }
                        .buttonStyle(SankaSecondaryButtonStyle())
                    }
                }

                SankaCard {
                    Text("Location History").font(.headline)
                    HStack(spacing: 8) {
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

                if vm.billingEnabled {
                    Button {
                        SankaHaptics.tap()
                        vm.showPaywall = true
                    } label: {
                        SankaCard {
                            HStack(spacing: 12) {
                                Image(systemName: vm.entitlements?.isPro == true ? "checkmark.seal.fill" : "sparkles")
                                    .font(.system(size: 18, weight: .semibold))
                                    .foregroundStyle(SankaColors.brandPrimary)
                                    .frame(width: 40, height: 40)
                                    .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(vm.entitlements?.isPro == true ? "Sanka Pro Active" : "Upgrade to Sanka Pro")
                                        .font(.headline)
                                        .foregroundStyle(SankaColors.ink)
                                    Text(subscriptionSubtitle)
                                        .font(.caption)
                                        .foregroundStyle(SankaColors.muted)
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(SankaColors.muted)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }

                SankaCard {
                    Text("Account").font(.headline)
                    Button {
                        SankaHaptics.tap()
                        confirmSignOut = true
                    } label: {
                        Label("Sign Out", systemImage: "rectangle.portrait.and.arrow.right")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: .red))

                    Button {
                        deletePassword = ""
                        showDeleteAccount = true
                    } label: {
                        Label("Delete Account", systemImage: "trash.fill")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
                }

                // Server Admin section — decoupled from About and shown only to server admins
                if vm.currentUser?.role == "admin" {
                    let activeLinks = vm.adminInvites.filter { $0.revokedAt == nil && $0.useCount < $0.maxUses }.count
                    SankaCard {
                        Button {
                            SankaHaptics.tap()
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                                showAdminSection.toggle()
                            }
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: "shield.checkered")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(SankaColors.brandPrimary)
                                Text("Server Administration").font(.headline).foregroundStyle(SankaColors.ink)
                                Spacer()
                                Image(systemName: showAdminSection ? "chevron.up" : "chevron.down")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(SankaColors.muted)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        if showAdminSection {
                            Divider()
                            Text("Manage accounts, invite links, and server settings.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Button {
                                SankaHaptics.tap()
                                vm.showAdminConsole = true
                            } label: {
                                Label(
                                    activeLinks > 0 ? "Open Admin Console (\(activeLinks) active)" : "Open Admin Console",
                                    systemImage: "shield.checkered"
                                )
                            }
                            .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
                        }
                    }
                }

                // Always-visible About card with app icon, version, and Cloud vs Self-hosted indicator
                SankaCard {
                    Text("About").font(.headline)
                    HStack(spacing: 12) {
                        Canvas { ctx, size in
                            let unit = min(size.width, size.height) / 108.0
                            var g = ctx
                            g.scaleBy(x: unit, y: unit)
                            g.translateBy(x: 54, y: 54)
                            g.scaleBy(x: 1.24, y: 1.24)
                            g.translateBy(x: -54, y: -54)
                            g.draw(Image("SankaMark"), in: SankaSplashOverlay.markBounds)
                        }
                        .frame(width: 48, height: 48)
                        .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 13, style: .continuous)
                                .stroke(SankaColors.borderSubtle, lineWidth: 1)
                        )
                        .accessibilityLabel("Sanka App Icon")

                        VStack(alignment: .leading, spacing: 3) {
                            Text("Sanka").font(.sanka(16, weight: .bold)).foregroundStyle(SankaColors.ink)
                            Text("Version \(appVersion)").font(.footnote).foregroundStyle(.secondary)
                            let modeTint = isSelfHostedServer ? SankaColors.ghostViolet : SankaColors.activityWalking
                            HStack(spacing: 5) {
                                Image(systemName: isSelfHostedServer ? "server.rack" : "icloud.fill")
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(modeTint)
                                Text(isSelfHostedServer ? "Self-hosted · \(serverHostLabel)" : "Sanka Cloud")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(modeTint)
                                    .lineLimit(1)
                            }
                        }
                        Spacer(minLength: 0)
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
                    .padding(.top, 2)
                }
            }
            .padding(16)
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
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
        .alert("Delete All Location History?", isPresented: $confirmWipe) {
            Button("Cancel", role: .cancel) {}
            Button("Delete All", role: .destructive) {
                Task { await vm.clearHistory(hoursAgo: nil) }
            }
        } message: {
            Text("This permanently deletes all of your recorded walking and driving paths from the server.")
        }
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

    private var subscriptionSubtitle: String {
        guard let ent = vm.entitlements else { return "30-day history, unlimited groups & Family plan (Circle Pass)" }
        switch ent.tier {
        case "pro_circle":
            return "Family plan (Circle Pass) • \(ent.historyDays)-day history • Tap to manage group"
        case "circle_member":
            return "Unlocked via Family plan (Circle Pass) • \(ent.historyDays)-day history"
        case "pro_individual":
            return "Individual Pro • \(ent.historyDays)-day history"
        default:
            return "Free plan (\(ent.historyDays)-day history, \(ent.maxGroups) groups, \(ent.maxBubbles) place alerts)"
        }
    }
}
