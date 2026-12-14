import SwiftUI

struct SettingsView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var confirmWipe = false

    private var appVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("Settings & Privacy").font(.title2.bold())

                if let user = vm.currentUser {
                    SankaCard {
                        HStack(spacing: 12) {
                            MemberAvatarView(displayName: user.displayName, colorHex: user.avatarColor, size: 48)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(user.displayName).font(.title3.bold())
                                Text("@\(user.username) • \(user.role.capitalized)")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                        }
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
                }

                SankaCard {
                    Text("Appearance").font(.headline)
                    Picker("Theme", selection: Binding(
                        get: { vm.themeMode },
                        set: { vm.setTheme($0) }
                    )) {
                        ForEach(SankaThemeMode.allCases) { mode in
                            Text(mode.rawValue).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)
                }

                SankaCard {
                    Text("Location History (30-day retention)").font(.headline)
                    HStack(spacing: 8) {
                        Button("Clear >7d") { Task { await vm.clearHistory(hoursAgo: 7 * 24) } }
                            .buttonStyle(SankaSecondaryButtonStyle())
                        Button("Wipe All") { confirmWipe = true }
                            .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
                    }
                }

                SankaCard {
                    Text("Server & Build").font(.headline)
                    Text("Server: \(vm.serverURL)").font(.footnote).foregroundStyle(.secondary)
                    Text("App Version: \(appVersion)").font(.footnote).foregroundStyle(.secondary)
                    Button {
                        Task { await vm.logout() }
                    } label: {
                        Label("Sign Out", systemImage: "rectangle.portrait.and.arrow.right")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
                }
            }
            .padding(16)
        }
        .background(Color(.systemGroupedBackground))
        .alert("Delete All Location History?", isPresented: $confirmWipe) {
            Button("Cancel", role: .cancel) {}
            Button("Delete All", role: .destructive) {
                Task { await vm.clearHistory(hoursAgo: nil) }
            }
        } message: {
            Text("This permanently deletes all of your recorded walking and driving paths from the server.")
        }
    }
}
