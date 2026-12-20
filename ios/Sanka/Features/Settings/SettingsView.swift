import PhotosUI
import SwiftUI
import UIKit

struct SettingsView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var confirmWipe = false
    @State private var showDeleteAccount = false
    @State private var deletePassword = ""
    @State private var showChangeUsername = false
    @State private var newUsername = ""
    @State private var pickedPhotoItem: PhotosPickerItem?

    private var appVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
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
                                    Task { await vm.removeAvatar() }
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

                    if user.role == "admin" {
                        let activeLinks = vm.adminInvites.filter { $0.revokedAt == nil && $0.useCount < $0.maxUses }.count
                        Button {
                            SankaHaptics.tap()
                            vm.showAdminConsole = true
                        } label: {
                            SankaCard {
                                HStack(spacing: 12) {
                                    Image(systemName: "shield.checkered")
                                        .font(.system(size: 18, weight: .semibold))
                                        .foregroundStyle(SankaColors.brandPrimary)
                                        .frame(width: 40, height: 40)
                                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("Admin Console").font(.headline).foregroundStyle(SankaColors.ink)
                                        Text(activeLinks > 0 ? "User creation links & accounts • \(activeLinks) active" : "User creation links & accounts")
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
                        Toggle(isOn: Binding(
                            get: { user.globalSharingEnabled },
                            set: { val in Task { await vm.updateGlobalSharing(enabled: val, pauseMinutes: nil) } }
                        )) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Global Location Sharing").font(.headline)
                                Text(user.globalSharingEnabled ? "Sharing in enabled private groups" : "Ghost Mode active — hidden everywhere")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tint(SankaColors.brandPrimary)

                        Text("Quick Ghost Timer").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                        HStack(spacing: 8) {
                            Button("1h") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 60) } }
                                .buttonStyle(SankaSecondaryButtonStyle())
                            Button("4h") { Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 240) } }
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
                            Text("Background Location & Motion").font(.headline)
                            Text("Records walking/driving paths & device status")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(SankaColors.brandPrimary)

                    Toggle(isOn: Binding(
                        get: { vm.highPrecision },
                        set: { vm.setHighPrecision($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("High Precision GPS").font(.subheadline.weight(.medium))
                            Text("Sharper walking/driving curves")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(SankaColors.brandPrimary)

                    Toggle(isOn: Binding(
                        get: { vm.liveBackground },
                        set: { vm.setLiveBackground($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Live Background Updates").font(.subheadline.weight(.medium))
                            Text("Shares your moves live while Sanka is closed. When you stay put, Sanka rests until you leave to save battery.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(SankaColors.brandPrimary)
                    .disabled(!vm.trackingEnabled)

                    Toggle(isOn: Binding(
                        get: { vm.allowLocationRequests },
                        set: { vm.setLocationRequests($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Allow one-time location requests").font(.subheadline.weight(.medium))
                            Text("People you share with can request your location, activity and battery when they open the map. Live only, not saved to journeys. Requires HTTPS, Live Background Updates, Always and Precise Location.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(SankaColors.brandPrimary)
                    .disabled(!vm.canAnswerLocationRequests && !vm.allowLocationRequests)

                    if vm.locationAccessDenied || vm.needsAlwaysLocation {
                        VStack(alignment: .leading, spacing: 8) {
                            Label {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(vm.locationAccessDenied ? "Location access is off" : "Location is set to While Using")
                                        .font(.subheadline.weight(.semibold))
                                    Text(vm.locationAccessDenied
                                         ? "Turn Location on and choose \"Always\" in Settings > Sanka > Location so Sanka can share where you are."
                                         : "For updates in the background and after closing Sanka, change Location to \"Always\".")
                                        .font(.caption)
                                        .foregroundStyle(SankaColors.muted)
                                        .multilineTextAlignment(.leading)
                                }
                            } icon: {
                                Image(systemName: "exclamationmark.triangle.fill")
                                    .foregroundStyle(SankaColors.batteryMedium)
                            }
                            Button {
                                SankaHaptics.tap()
                                vm.requestAlwaysOrOpenSettings()
                            } label: {
                                Label(vm.canPromptForAlwaysInApp && !vm.locationAccessDenied
                                      ? "Allow \"Always\" Location"
                                      : "Change to \"Always\" in Settings",
                                      systemImage: "location.fill")
                            }
                            .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
                        }
                    }

                    if vm.preciseLocationOff {
                        Button {
                            if let url = URL(string: UIApplication.openSettingsURLString) {
                                UIApplication.shared.open(url)
                            }
                        } label: {
                            Label {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("Precise Location is off").font(.subheadline.weight(.semibold))
                                    Text("Sanka only gets your area, so it can't share where you are. Turn on Precise Location in Settings > Sanka > Location.")
                                        .font(.caption)
                                        .foregroundStyle(SankaColors.muted)
                                        .multilineTextAlignment(.leading)
                                }
                            } icon: {
                                Image(systemName: "location.slash.fill")
                                    .foregroundStyle(SankaColors.batteryMedium)
                            }
                        }
                        .buttonStyle(.plain)
                    }

                    Label {
                        Text(vm.liveBackground
                             ? "Updates as you move, even with Sanka closed (needs Location set to Always), and as soon as you leave a place. Every \(vm.highPrecision ? 1 : 2) min while the app is open."
                             : "Updates when you move and every \(vm.highPrecision ? 1 : 2) min while the app is open. In the background iOS only wakes Sanka after larger moves (~500 m).")
                            .font(.caption)
                            .foregroundStyle(SankaColors.muted)
                    } icon: {
                        Image(systemName: "clock.arrow.circlepath")
                            .font(.caption)
                            .foregroundStyle(SankaColors.muted)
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
                    Text("Setup & App Tour").font(.headline)
                    Text("Revisit theme & permission setup or take a quick tour of Sanka's features.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    HStack(spacing: 8) {
                        Button {
                            SankaHaptics.tap()
                            vm.openSetupWizard(startAtTour: false)
                        } label: {
                            Label("Setup Wizard", systemImage: "slider.horizontal.3")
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
                        Button("Clear >7d") { Task { await vm.clearHistory(hoursAgo: 7 * 24) } }
                            .buttonStyle(SankaSecondaryButtonStyle())
                        Button("Wipe All") { confirmWipe = true }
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
                    Text("Server & Account").font(.headline)
                    Text("Server: \(vm.serverURL)").font(.footnote).foregroundStyle(.secondary)
                    Text("App Version: \(appVersion)").font(.footnote).foregroundStyle(.secondary)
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
                    Button {
                        Task { await vm.logout() }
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
            }
            .padding(16)
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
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
                    ? "Enter your password to permanently erase your account, profile photo, location history, Bubbles, and chats. Active App Store subscriptions should also be canceled in iOS Settings > Apple Account > Subscriptions."
                    : "Type DELETE to permanently erase your account, profile photo, location history, Bubbles, and chats. Active App Store subscriptions should also be canceled in iOS Settings > Apple Account > Subscriptions."
            )
        }
    }

    private var subscriptionSubtitle: String {
        guard let ent = vm.entitlements else { return "30-day history, unlimited groups & Circle Pass" }
        switch ent.tier {
        case "pro_circle":
            return "Circle Pass • \(ent.historyDays)-day history • Tap to manage group"
        case "circle_member":
            return "Unlocked via Group Circle Pass • \(ent.historyDays)-day history"
        case "pro_individual":
            return "Individual Pro • \(ent.historyDays)-day history"
        default:
            return "Free plan (\(ent.historyDays)-day history, \(ent.maxGroups) groups, \(ent.maxBubbles) Bubbles)"
        }
    }
}
