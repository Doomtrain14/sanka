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
                }
        }
    }
}

struct SankaRootShell: View {
    @ObservedObject var vm: SankaViewModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Namespace private var tabPillNamespace
    @State private var tabDirection: CGFloat = 1

    private var visibleTabs: [SankaTab] {
        var tabs: [SankaTab] = [.map, .groups, .bubbles]
        if vm.currentUser?.role == "admin" {
            tabs.append(.admin)
        }
        tabs.append(.settings)
        return tabs
    }

    var body: some View {
        let accent = Color(hex: vm.accentColorHex)
        ZStack(alignment: .top) {
            if !vm.isAuthenticated {
                OnboardingView(vm: vm)
            } else if horizontalSizeClass == .regular {
                // iPad Adaptive NavigationSplitView shell with animated detail transitions
                NavigationSplitView {
                    List(visibleTabs, selection: Binding(
                        get: { Optional(vm.activeTab) },
                        set: { if let t = $0 { selectTab(t) } }
                    )) { tab in
                        Label(tab.rawValue, systemImage: vm.activeTab == tab ? tab.symbol : tab.outlinedSymbol)
                            .tag(tab)
                    }
                    .navigationTitle("Sanka")
                } detail: {
                    animatedTabViewport(isTablet: true)
                }
                .tint(accent)
            } else {
                // iPhone Adaptive Piks-style Bottom Tab Bar + Smooth Animated Tab Transitions
                VStack(spacing: 0) {
                    animatedTabViewport(isTablet: false)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)

                    piksBottomTabBar(accent: accent)
                }
                .background(SankaColors.bgCanvas.ignoresSafeArea())
                .tint(accent)
            }

            if let msg = vm.errorMessage ?? vm.bannerMessage {
                let isErr = vm.errorMessage != nil
                HStack(spacing: 8) {
                    Image(systemName: isErr ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                    Text(msg).font(.sanka(13, weight: .semibold))
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(isErr ? Color(hex: "#EA4335") : accent, in: Capsule())
                .shadow(color: .black.opacity(0.20), radius: 8, y: 4)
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
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: vm.bannerMessage)
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: vm.errorMessage)
    }

    @ViewBuilder
    private func animatedTabViewport(isTablet: Bool) -> some View {
        ZStack {
            tabView(for: vm.activeTab, isTablet: isTablet)
                .id(vm.activeTab)
                .transition(
                    .asymmetric(
                        insertion: .opacity.combined(with: .offset(x: tabDirection * 24)),
                        removal: .opacity.combined(with: .offset(x: -tabDirection * 18))
                    )
                )
        }
        .animation(.spring(response: 0.30, dampingFraction: 0.88), value: vm.activeTab)
    }

    /// Exact Piks-style Bottom Tab Bar: 1pt top hairline, flat One Dark Pro / Daylight chrome,
    /// sliding 14% accent pill indicator, filled vs outlined icons, and Outfit labels.
    private func piksBottomTabBar(accent: Color) -> some View {
        VStack(spacing: 0) {
            Rectangle()
                .fill(SankaColors.borderSubtle)
                .frame(height: 1)

            HStack(spacing: 2) {
                ForEach(visibleTabs) { tab in
                    let active = vm.activeTab == tab
                    Button {
                        selectTab(tab)
                    } label: {
                        VStack(spacing: 3) {
                            ZStack {
                                if active {
                                    Capsule()
                                        .fill(accent.opacity(0.14))
                                        .frame(width: 52, height: 30)
                                        .matchedGeometryEffect(id: "piksActiveTabPill", in: tabPillNamespace)
                                }
                                Image(systemName: active ? tab.symbol : tab.outlinedSymbol)
                                    .font(.system(size: 17, weight: active ? .semibold : .regular))
                                    .foregroundStyle(active ? accent : SankaColors.muted)
                                    .scaleEffect(active ? 1.04 : 1.0)
                            }
                            .frame(height: 30)

                            Text(tab.rawValue)
                                .font(.sanka(10.5, weight: active ? .semibold : .medium))
                                .foregroundStyle(active ? accent : SankaColors.muted)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.top, 7)
                        .padding(.bottom, 4)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 6)
            .background(SankaColors.bgChrome.ignoresSafeArea(edges: .bottom))
        }
    }

    private func selectTab(_ tab: SankaTab) {
        guard tab != vm.activeTab else { return }
        let oldIdx = visibleTabs.firstIndex(of: vm.activeTab) ?? 0
        let newIdx = visibleTabs.firstIndex(of: tab) ?? 0
        tabDirection = newIdx >= oldIdx ? 1 : -1
        SankaHaptics.tick()
        withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
            vm.activeTab = tab
        }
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
