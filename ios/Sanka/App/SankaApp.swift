import SwiftUI
import UIKit

final class SankaAppDelegate: NSObject, UIApplicationDelegate {
    var onAPNsToken: ((String) -> Void)?

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        let hex = deviceToken.map { String(format: "%02x", $0) }.joined()
        onAPNsToken?(hex)
    }
}

@main
struct SankaApp: App {
    @UIApplicationDelegateAdaptor(SankaAppDelegate.self) private var delegate
    @StateObject private var vm = SankaViewModel()

    var body: some Scene {
        WindowGroup {
            SankaRootShell(vm: vm)
                .font(.sanka(15))
                .preferredColorScheme(vm.themeMode.colorScheme)
                .tint(Color(hex: vm.accentColorHex))
                .onOpenURL { url in
                    vm.handleDeepLink(url)
                }
                .onAppear {
                    delegate.onAPNsToken = { hex in
                        vm.registerAPNsToken(hex)
                    }
                    UIApplication.shared.registerForRemoteNotifications()
                }
        }
    }
}

struct SankaRootShell: View {
    @ObservedObject var vm: SankaViewModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    private var visibleTabs: [SankaTab] {
        var tabs: [SankaTab] = [.map, .groups, .bubbles]
        if vm.currentUser?.role == "admin" {
            tabs.append(.admin)
        }
        tabs.append(.settings)
        return tabs
    }

    var body: some View {
        ZStack(alignment: .top) {
            if !vm.isAuthenticated {
                OnboardingView(vm: vm)
            } else if horizontalSizeClass == .regular {
                // iPad Adaptive NavigationSplitView shell
                NavigationSplitView {
                    List(visibleTabs, selection: Binding(
                        get: { Optional(vm.activeTab) },
                        set: { if let t = $0 { selectTab(t) } }
                    )) { tab in
                        Label(tab.rawValue, systemImage: tab.symbol)
                            .tag(tab)
                    }
                    .navigationTitle("Sanka")
                } detail: {
                    tabContent(isTablet: true)
                }
                .tint(Color(hex: vm.accentColorHex))
            } else {
                // iPhone Adaptive TabView
                TabView(selection: Binding(
                    get: { vm.activeTab },
                    set: { selectTab($0) }
                )) {
                    ForEach(visibleTabs) { tab in
                        tabView(for: tab, isTablet: false)
                            .tabItem {
                                Label(tab.rawValue, systemImage: tab.symbol)
                            }
                            .tag(tab)
                    }
                }
                .tint(Color(hex: vm.accentColorHex))
            }

            if let msg = vm.errorMessage ?? vm.bannerMessage {
                let isErr = vm.errorMessage != nil
                HStack(spacing: 8) {
                    Image(systemName: isErr ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                    Text(msg).font(.footnote.weight(.semibold))
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(isErr ? Color.red : SankaColors.brandPrimary, in: Capsule())
                .shadow(color: .black.opacity(0.18), radius: 8, y: 4)
                .padding(.top, 12)
                .transition(.move(edge: .top).combined(with: .opacity))
                .onTapGesture {
                    vm.errorMessage = nil
                    vm.bannerMessage = nil
                }
                .task(id: msg) {
                    try? await Task.sleep(nanoseconds: 3_000_000_000)
                    await MainActor.run {
                        vm.errorMessage = nil
                        vm.bannerMessage = nil
                    }
                }
            }
        }
        .animation(.spring(response: 0.34, dampingFraction: 0.85), value: vm.bannerMessage)
        .animation(.spring(response: 0.34, dampingFraction: 0.85), value: vm.errorMessage)
    }

    private func selectTab(_ tab: SankaTab) {
        SankaHaptics.tick()
        vm.activeTab = tab
        Task {
            switch tab {
            case .map:
                if let gid = vm.selectedGroupId { await vm.loadGroupLive(gid) }
            case .groups:
                await vm.loadGroups()
                await vm.loadIncomingGroupInvites()
            case .bubbles:
                await vm.loadBubbles()
                await vm.loadBubbleEvents()
            case .admin:
                await vm.loadAdminData()
            case .settings:
                await vm.refreshMe()
            }
        }
    }

    @ViewBuilder
    private func tabContent(isTablet: Bool) -> some View {
        tabView(for: vm.activeTab, isTablet: isTablet)
    }

    @ViewBuilder
    private func tabView(for tab: SankaTab, isTablet: Bool) -> some View {
        switch tab {
        case .map: MapHubView(vm: vm, isTablet: isTablet)
        case .groups: GroupsView(vm: vm)
        case .bubbles: BubblesView(vm: vm, isTablet: isTablet)
        case .admin: AdminView(vm: vm)
        case .settings: SettingsView(vm: vm)
        }
    }
}
