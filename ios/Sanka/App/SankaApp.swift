import BackgroundTasks
import SwiftUI
import UIKit
import UserNotifications

@MainActor
final class SankaAppDelegate: NSObject, UIApplicationDelegate {
    private static var registeredRefreshId: String?

    private static var refreshTaskId: String? {
        (Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String])?.first
    }

    /// Made at launch rather than with the first window: iOS also starts Sanka in the background
    /// for location events (leaving a place), and tracking and uploads must pick up then too.
    private(set) lazy var vm = SankaViewModel()
    private var launchBackgroundWork: BackgroundWork?

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        // Set before launch completes so a notification tap that started the app is routed too.
        UNUserNotificationCenter.current().delegate = SankaNotificationManager.shared
        // Read the identifier from Info.plist dynamically so Sideloadly/AltStore bundle-ID
        // rewriting never causes a mismatch exception on launch.
        if Self.registeredRefreshId == nil, let taskId = Self.refreshTaskId, !taskId.isEmpty {
            let ok = BGTaskScheduler.shared.register(forTaskWithIdentifier: taskId, using: .main) { [weak self] task in
                MainActor.assumeIsolated {
                    self?.handleAppRefresh(task)
                }
            }
            if ok { Self.registeredRefreshId = taskId }
        }
        // When locationd relaunches Sanka in the background after termination/Recents removal,
        // hold a background task so iOS cannot suspend Sanka before GPS locks and uploads.
        if launchOptions?[.location] != nil || application.applicationState == .background {
            launchBackgroundWork = BackgroundWork(name: "sanka-bg-relaunch", maxSeconds: 24)
        }
        _ = vm
        // Always register for remote notifications so silent background APNs pushes work
        // even before alert notification permission is granted.
        UIApplication.shared.registerForRemoteNotifications()
        return true
    }

    func applicationDidEnterBackground(_ application: UIApplication) {
        scheduleAppRefresh()
    }

    func applicationWillTerminate(_ application: UIApplication) {
        vm.prepareForTermination()
    }

    private func scheduleAppRefresh() {
        guard let taskId = Self.registeredRefreshId else { return }
        let req = BGAppRefreshTaskRequest(identifier: taskId)
        req.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(req)
    }

    private func handleAppRefresh(_ task: BGTask) {
        scheduleAppRefresh()
        let work = Task { @MainActor [weak self] in
            await self?.vm.performBackgroundRefresh()
            task.setTaskCompleted(success: true)
        }
        task.expirationHandler = {
            work.cancel()
            task.setTaskCompleted(success: false)
        }
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        let hex = deviceToken.map { String(format: "%02x", $0) }.joined()
        vm.registerAPNsToken(hex)
    }

    func application(
        _ application: UIApplication,
        didReceiveRemoteNotification userInfo: [AnyHashable: Any],
        fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void
    ) {
        guard (userInfo["type"] as? String) == "location.request",
              let requestID = userInfo["request_id"] as? String else {
            completionHandler(.noData)
            return
        }
        let work = BackgroundWork(name: "sanka-loc-req", maxSeconds: 26)
        Task { @MainActor [weak self] in
            defer { work.end() }
            guard let self else {
                completionHandler(.noData)
                return
            }
            let updated = await self.vm.handleBackgroundLocationRequest(requestID)
            completionHandler(updated ? .newData : .noData)
        }
    }
}

@main
struct SankaApp: App {
    @UIApplicationDelegateAdaptor(SankaAppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            SankaAppRoot(vm: delegate.vm)
        }
    }
}

/// Observes the view model for the app-wide theme and accent.
private struct SankaAppRoot: View {
    @ObservedObject var vm: SankaViewModel
    @Environment(\.dynamicTypeSize) private var systemDynamicTypeSize
    /// The animated logo plays once as the app opens (not with Reduce Motion on).
    @State private var splashDone = UIAccessibility.isReduceMotionEnabled

    var body: some View {
        ZStack {
            SankaRootShell(vm: vm, inbox: vm.inbox)
            if !splashDone {
                SankaSplashOverlay(iconPreset: vm.appIconPreset) { splashDone = true }
            }
        }
            .font(.sanka(.body))
            .environment(\.dynamicTypeSize, vm.textSizePreference.resolved(system: systemDynamicTypeSize))
            .preferredColorScheme(vm.themeMode.colorScheme)
            .tint(Color(hex: vm.accentColorHex))
            .onOpenURL { url in
                vm.handleDeepLink(url)
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                if let url = activity.webpageURL {
                    vm.handleDeepLink(url)
                }
            }
    }
}

struct SankaRootShell: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var inbox: SankaInboxStore
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.scenePhase) private var scenePhase
    @State private var tabDirection: CGFloat = 1
    @State private var hasSwitchedTab = false

    // Four focused consumer tabs: Map, Groups, Inbox, Me (place alerts live on the map & in each group).
    private let visibleTabs: [SankaTab] = SankaTab.consumerTabs

    private func badgeCount(for tab: SankaTab) -> Int {
        guard tab == .inbox else { return 0 }
        return inbox.badgeCount + vm.incomingGroupInvites.count
    }

    var body: some View {
        let accent = Color(hex: vm.accentColorHex)
        ZStack(alignment: .top) {
            if !vm.isAuthenticated {
                OnboardingView(vm: vm)
            } else if vm.showSetupWizard {
                SetupWizardView(vm: vm)
            } else if horizontalSizeClass == .regular {
                // iPad Adaptive NavigationSplitView shell
                NavigationSplitView {
                    List(visibleTabs, selection: Binding(
                        get: { Optional(vm.activeTab) },
                        set: { if let t = $0 { selectTab(t) } }
                    )) { tab in
                        Label(tab.rawValue, systemImage: vm.activeTab == tab ? tab.symbol : tab.outlinedSymbol)
                            .badge(badgeCount(for: tab))
                            .tag(tab)
                    }
                    .navigationTitle("Sanka")
                } detail: {
                    tabView(for: vm.activeTab, isTablet: true)
                        .id(vm.activeTab)
                        .transition(
                            .asymmetric(
                                insertion: .offset(x: tabDirection * SankaTabTransition.slideDistance).combined(with: .opacity),
                                removal: .offset(x: -tabDirection * SankaTabTransition.slideDistance).combined(with: .opacity)
                            )
                        )
                        .animation(SankaTabTransition.animation, value: vm.activeTab)
                }
                .tint(accent)
            } else {
                // Native SwiftUI TabView with per-tab NavigationStack (matches Piks' native iOS 26 Liquid Glass floating tab bar)
                TabView(selection: Binding(
                    get: { vm.activeTab },
                    set: { selectTab($0) }
                )) {
                    ForEach(visibleTabs) { tab in
                        phoneTab(for: tab)
                            .tabItem {
                                Label(tab.rawValue, systemImage: vm.activeTab == tab ? tab.symbol : tab.outlinedSymbol)
                            }
                            .badge(badgeCount(for: tab))
                            .tag(tab)
                    }
                }
                .tint(accent)
                .sankaTabBarMinimizeOnScroll(enabled: vm.activeTab != .map)
            }

            // Errors stay visible until dismissed or resolved and are announced by VoiceOver;
            // success messages auto-dismiss after 3 seconds.
            if let err = vm.errorMessage {
                HStack(spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.subheadline.weight(.bold))
                    Text(err)
                        .font(.sanka(.footnote, weight: .semibold))
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 4)
                    Button {
                        SankaHaptics.tap()
                        vm.errorMessage = nil
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.92))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Dismiss error")
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .frame(maxWidth: 460)
                .background(Color(hex: "#EA4335"), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .shadow(color: .black.opacity(0.24), radius: 10, y: 4)
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .transition(.move(edge: .top).combined(with: .opacity))
                .accessibilityElement(children: .contain)
            } else if let msg = vm.bannerMessage {
                HStack(spacing: 8) {
                    Image(systemName: "checkmark.circle.fill")
                    Text(msg).font(.sanka(13, weight: .semibold))
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(accent, in: Capsule())
                .shadow(color: .black.opacity(0.20), radius: 8, y: 4)
                .padding(.top, 12)
                .transition(.move(edge: .top).combined(with: .opacity))
                .onTapGesture {
                    vm.bannerMessage = nil
                }
                .task(id: msg) {
                    try? await Task.sleep(nanoseconds: 3_000_000_000)
                    guard !Task.isCancelled else { return }
                    await MainActor.run {
                        if vm.bannerMessage == msg { vm.bannerMessage = nil }
                    }
                }
            }
        }
        .onChange(of: vm.errorMessage) { _, err in
            if let err, !err.isEmpty {
                UIAccessibility.post(notification: .announcement, argument: "Error: \(err)")
            }
        }
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: vm.bannerMessage)
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: vm.errorMessage)
        .fullScreenCover(isPresented: $vm.bubbleDraft.active) {
            PlaceAlertEditorSheet(vm: vm, isTablet: horizontalSizeClass == .regular)
        }
        .fullScreenCover(isPresented: $vm.fakeLocationDraft.active) {
            FakeLocationPickerView(vm: vm, isTablet: horizontalSizeClass == .regular)
        }
        .fullScreenCover(isPresented: $vm.fakeJourneyDraft.active) {
            FakeJourneyPickerView(vm: vm, isTablet: horizontalSizeClass == .regular)
        }
        .sheet(isPresented: Binding(
            get: { vm.showAdminConsole && vm.currentUser?.role == "admin" },
            set: { vm.showAdminConsole = $0 }
        )) {
            NavigationStack {
                AdminView(vm: vm)
                    .navigationTitle("Admin Console")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Done") { vm.showAdminConsole = false }
                        }
                    }
            }
        }
        .sheet(isPresented: $vm.showPaywall) {
            PaywallView(vm: vm, storeKit: vm.storeKit)
        }
        .sheet(isPresented: $vm.showAlwaysLocationPrompt) {
            AlwaysLocationPromptSheet(
                groupName: vm.alwaysLocationPromptGroupName,
                needsSettings: !vm.canPromptForAlwaysInApp || vm.locationAccessDenied,
                onAllow: { vm.confirmAlwaysLocationPrompt() },
                onNotNow: { vm.dismissAlwaysLocationPrompt() }
            )
            .presentationDetents([.medium])
        }
        .sheet(isPresented: $vm.showPlaceAlertNotificationPrompt) {
            PlaceAlertNotificationSheet(
                placeName: vm.placeAlertNotificationPlaceName,
                onAllow: { vm.confirmPlaceAlertNotificationPrompt() },
                onNotNow: { vm.dismissPlaceAlertNotificationPrompt() }
            )
            .presentationDetents([.medium])
        }
        .onChange(of: vm.activeTab) { oldTab, newTab in
            guard oldTab != newTab else { return }
            let fromIdx = visibleTabs.firstIndex(of: oldTab) ?? 0
            let toIdx = visibleTabs.firstIndex(of: newTab) ?? 0
            tabDirection = toIdx >= fromIdx ? 1 : -1
            hasSwitchedTab = true
        }
        .onAppear {
            if scenePhase == .active && vm.isAuthenticated {
                vm.resumeRealtime()
            }
        }
        .task(id: activeMapGroup) {
            vm.checkingMembers = [:]
            if let gid = activeMapGroup { await vm.loadGroupLive(gid, trigger: .map) }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active && vm.isAuthenticated {
                vm.resumeRealtime()
                Task {
                    await vm.pushDeviceStatus()
                    if vm.activeTab != .map, let gid = vm.selectedGroupId {
                        await vm.loadGroupLive(gid)
                    }
                }
            } else if phase == .background {
                vm.pauseRealtime()
            }
        }
    }

    private var activeMapGroup: String? {
        scenePhase == .active && vm.isAuthenticated && !vm.showSetupWizard && vm.activeTab == .map ? vm.selectedGroupId : nil
    }

    private func selectTab(_ tab: SankaTab) {
        guard tab != vm.activeTab else { return }
        SankaHaptics.tick()
        let fromIdx = visibleTabs.firstIndex(of: vm.activeTab) ?? 0
        let toIdx = visibleTabs.firstIndex(of: tab) ?? 0
        tabDirection = toIdx >= fromIdx ? 1 : -1
        hasSwitchedTab = true
        vm.activeTab = tab
        Task {
            switch tab {
            case .map:
                break // The active map task also handles deep links and group changes.
            case .groups:
                await vm.loadGroups()
                await vm.loadIncomingGroupInvites()
                await vm.loadBubbles()
            case .inbox:
                await inbox.refreshThreads()
                await inbox.refreshNotifications()
                await vm.loadIncomingGroupInvites()
            case .bubbles:
                await vm.loadBubbles()
                await vm.loadBubbleEvents()
            case .admin:
                await vm.loadAdminData()
            case .settings:
                await vm.refreshMe()
                await vm.loadBubbles()
            }
        }
    }

    @ViewBuilder
    private func phoneTab(for tab: SankaTab) -> some View {
        if tab == .inbox {
            // Inbox owns a data-driven stack so a route survives its tab's first appearance.
            TabTransitionContainer(isActive: vm.activeTab == tab, direction: tabDirection, animateOnMount: hasSwitchedTab) {
                InboxView(vm: vm, inbox: inbox, isTablet: false)
            }
        } else {
            NavigationStack {
                TabTransitionContainer(isActive: vm.activeTab == tab, direction: tabDirection, animateOnMount: hasSwitchedTab) {
                    tabView(for: tab, isTablet: false)
                }
                .toolbar(.hidden, for: .navigationBar)
                .toolbar(tab == .map && vm.mapImmersive ? .hidden : .visible, for: .tabBar)
                .animation(.spring(response: 0.36, dampingFraction: 0.86), value: vm.mapImmersive)
            }
        }
    }

    @ViewBuilder
    private func tabView(for tab: SankaTab, isTablet: Bool) -> some View {
        switch tab {
        case .map: MapHubView(vm: vm, isTablet: isTablet)
        case .groups: GroupsView(vm: vm)
        case .inbox: InboxView(vm: vm, inbox: inbox, isTablet: isTablet)
        case .bubbles: BubblesView(vm: vm, isTablet: isTablet)
        case .admin: AdminView(vm: vm)
        case .settings: SettingsView(vm: vm)
        }
    }
}

/// Shared tab transition metrics matching Android's directional slide + fade transition.
enum SankaTabTransition {
    static let slideDistance: CGFloat = 28
    static let animation: Animation = .spring(response: 0.30, dampingFraction: 0.90)
}

/// Gives native SwiftUI TabView a genuine directional horizontal slide + fade transition when
/// switching tabs (matching Android) while preserving Apple's native Liquid Glass bottom tab bar.
private struct TabTransitionContainer<Content: View>: View {
    let isActive: Bool
    let direction: CGFloat
    let animateOnMount: Bool
    @ViewBuilder let content: Content
    @State private var settled: Bool

    init(isActive: Bool, direction: CGFloat, animateOnMount: Bool, @ViewBuilder content: () -> Content) {
        self.isActive = isActive
        self.direction = direction
        self.animateOnMount = animateOnMount
        self.content = content()
        _settled = State(initialValue: isActive && !animateOnMount)
    }

    var body: some View {
        let reduceMotion = UIAccessibility.isReduceMotionEnabled
        content
            .opacity(settled ? 1.0 : 0.0)
            .offset(x: (settled || reduceMotion) ? 0 : direction * SankaTabTransition.slideDistance)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(SankaColors.bgCanvas.ignoresSafeArea())
            .onAppear {
                if isActive && !settled {
                    triggerEntrance()
                }
            }
            .onChange(of: isActive) { _, active in
                if !active {
                    var tx = Transaction()
                    tx.disablesAnimations = true
                    withTransaction(tx) { settled = false }
                } else {
                    triggerEntrance()
                }
            }
    }

    private func triggerEntrance() {
        if UIAccessibility.isReduceMotionEnabled {
            settled = true
            return
        }
        // Defer one main-runloop turn so SwiftUI commits the offset/zero-opacity start frame
        // instead of coalescing the reset and animation into a single no-op transaction.
        DispatchQueue.main.async {
            guard isActive else { return }
            withAnimation(SankaTabTransition.animation) {
                settled = true
            }
        }
    }
}
