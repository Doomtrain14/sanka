import CoreLocation
import Foundation
import MapKit
import SwiftUI
import UIKit
import UserNotifications

@MainActor
final class SankaViewModel: ObservableObject {
    let store = SessionStore()
    lazy var api = SankaAPIClient(store: store)
    let ws = SankaWebSocketClient()
    let offlineQueue = OfflineLocationQueue()
    let deviceMonitor = DeviceMonitor()
    let locationTracker = LocationTracker()

    let storeKit = StoreKitManager()

    static var defaultCloudURL: String {
        let raw = Bundle.main.object(forInfoDictionaryKey: "SankaCloudURL") as? String ?? "https://api.sanka.app"
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        return trimmed.isEmpty ? "https://api.sanka.app" : trimmed
    }

    @Published var serverURL: String
    @Published var serverChecked: Bool = false
    @Published var serverInitialized: Bool = true
    @Published var serverVersion: String = ""
    @Published var registrationMode: String = "invite_only"
    @Published var passwordSignupEnabled: Bool = false
    @Published var billingEnabled: Bool = false
    @Published var oauthProviders: [String] = []
    @Published var googleClientId: String = ""
    @Published var privacyURL: String = ""
    @Published var termsURL: String = ""
    @Published var supportURL: String = ""
    @Published var entitlements: EntitlementsDto?
    @Published var showPaywall: Bool = false
    @Published var paywallFeaturePrompt: String? = nil
    @Published var paywallPreferredPlan: SankaPaidTier = .pro
    @Published var safetyAlertPrefs: SafetyAlertPrefsDto = .defaults
    @Published var sendingSOS: Bool = false
    @Published var pendingInviteToken: String = ""

    @Published var isAuthenticated: Bool
    @Published var currentUser: UserDto?
    @Published var themeMode: SankaThemeMode
    @Published var accentColorHex: String
    @Published var appIconPreset: SankaAppIconPreset
    @Published var appIconAppearance: SankaAppIconAppearance
    @Published var textSizePreference: SankaTextSizePreference
    @Published var showSetupWizard: Bool
    @Published var setupWizardInitialStep: Int = 0
    @Published var showAlwaysLocationPrompt: Bool = false
    @Published var alwaysLocationPromptGroupName: String? = nil
    @Published var showPlaceAlertNotificationPrompt: Bool = false
    @Published var placeAlertNotificationPlaceName: String = ""
    @Published var activeTab: SankaTab = .map
    @Published var isLoading: Bool = false
    @Published var errorMessage: String?
    @Published var bannerMessage: String?

    @Published var trackingEnabled: Bool
    @Published var highPrecision: Bool
    @Published var liveBackground: Bool
    @Published var allowLocationRequests = false
    let locationPushManager = CLLocationManager()
    var locationPushSession: AnyObject?
    var registrationTask: Task<Void, Never>?
    var registrationTaskID: UUID?
    var responseTask: Task<Void, Never>?
    var handlingLocationRequests: Set<String> = []
    var pendingAPNsToken: String?
    /// Location is allowed only approximately (iOS "Precise Location" off), so nothing can be shared.
    @Published var preciseLocationOff = false
    @Published var locationAuthStatus: CLAuthorizationStatus = .notDetermined
    @Published var canPromptForAlwaysInApp = false
    @Published var ownLocation: LiveLocationDto?
    @Published var ownDevice: DeviceStatus?

    /// Live background updates need "Always" location; When-In-Use stops once Sanka leaves the screen.
    var needsAlwaysLocation: Bool {
        trackingEnabled && liveBackground && locationAuthStatus == .authorizedWhenInUse
    }

    /// Location access was turned off in iOS Settings.
    var locationAccessDenied: Bool {
        trackingEnabled && (locationAuthStatus == .denied || locationAuthStatus == .restricted)
    }

    @Published var groups: [GroupDto] = []
    @Published var managingGroupDetail: GroupDetailDto?
    @Published var incomingGroupInvites: [GroupInviteDto] = []
    @Published var selectedGroupId: String? {
        didSet {
            if selectedGroupId != oldValue {
                appliedLiveRead = liveRead
                checkingMembers = [:]
                liveMembers = []
                closeMemberHistory()
            }
        }
    }
    @Published var liveMembers: [GroupMemberLiveDto] = []
    @Published var isLoadingGroupLive: Bool = false
    @Published var groupLiveError: String? = nil
    @Published var timedOutMemberChecks: Set<String> = []
    @Published var managingGroupDetailError: String? = nil
    @Published var checkingMembers: [String: MemberCheck] = [:]
    var lastAutoCheckAt: [String: Date] = [:]
    var liveRead = 0
    var appliedLiveRead = 0
    @Published var showBubblesOnMap: Bool = true
    @Published var showBubbleRadius: Bool
    @Published var cameraTarget: CameraTarget?

    @Published var historyMember: GroupMemberLiveDto? {
        didSet {
            if let id = oldValue?.userId, id != historyMember?.userId, checkingMembers[id]?.memberOnly == true {
                checkingMembers[id] = nil
            }
        }
    }
    @Published var historyResponse: MemberHistoryResponse?
    /// Why the open member's history couldn't be loaded (paused sharing, offline), shown on their page.
    @Published var historyError: String?
    /// startedAt of the journey picked in path history; the map and timeline focus on it.
    @Published var selectedJourneyId: String?
    /// Places along the selected journey, for the replay player's "where now".
    @Published var journeyPlaces: [JourneyPlace] = []
    /// Hangouts and near misses with the open member (not on your own page).
    @Published var encounters: EncounterStatsDto?
    /// Driving safety report for the open member (Sanka Pro).
    @Published var drivingSummary: DrivingSummaryDto?
    @Published var drivingSummaryLoading: Bool = false
    /// How long it takes to get to the open member.
    @Published var memberEta: MemberEta?
    /// Time-lapse replay of the selected journey (observed only by the replay controls).
    let replay = JourneyReplayController()
    /// Camera changes for the views over the map (off-screen indicators); not published here.
    let mapViewport = MapViewportModel()
    /// The user is dragging or pinching the map (the tool rail folds meanwhile).
    @Published var mapUserMoving = false
    /// The map was just centered on you (until it moves): the locate button then shows everyone.
    @Published var centeredOnMe = false
    var centerOnNextFix = false
    /// The map takes the whole screen (tab bar hidden) while a replay plays in its compact player.
    @Published var mapImmersive = false

    @Published var bubbles: [BubbleDto] = []
    @Published var bubbleEvents: [BubbleEventDto] = []
    @Published var bubbleDraft: BubbleDraft = BubbleDraft()

    @Published var adminInvites: [AdminInviteDto] = []
    @Published var latestCreatedInvite: AdminInviteDto?
    @Published var adminUsers: [AdminUserDto] = []
    @Published var adminOverview: AdminOverviewResponse?
    @Published var adminLogs: [AdminAuditLogDto] = []
    @Published var latestGroupJoinCode: String?
    @Published var showAdminConsole = false

    // Inbox & chat navigation (data lives in `inbox`)
    @Published var inboxSegment: InboxSegment = .chats
    @Published var activeChatThreadId: String?

    lazy var inbox: SankaInboxStore = SankaInboxStore(
        api: api,
        currentUserId: { [weak self] in self?.currentUser?.id },
        isSignedIn: { [weak self] in
            guard let self else { return false }
            return self.isAuthenticated && !(self.store.accessToken ?? "").isEmpty
        }
    )

    var selectedJourney: TimelineEntryDto? {
        guard let id = selectedJourneyId else { return nil }
        return historyResponse?.timeline?.first { $0.isJourney && $0.startedAt == id }
    }

    /// Segments of the selected journey, in order.
    var selectedJourneySegments: [ActivitySegmentDto] {
        guard let segs = historyResponse?.segments else { return [] }
        return selectedJourneySegmentIndexes.map { segs[$0] }
    }

    /// Positions in the history of `selectedJourneySegments`.
    var selectedJourneySegmentIndexes: [Int] {
        guard let journey = selectedJourney, let segs = historyResponse?.segments else { return [] }
        return journey.segments.filter { segs.indices.contains($0) }
    }

    // MARK: - Subscription Entitlement Helpers (Free / Sanka Plus / Sanka Pro)

    var isBillingEnforced: Bool {
        billingEnabled && (entitlements?.billingEnabled ?? true)
    }

    var hasPlusOrHigher: Bool {
        !isBillingEnforced || (entitlements?.hasPlusOrHigher ?? false)
    }

    var hasFamilyPro: Bool {
        !isBillingEnforced || (entitlements?.hasFamilyPro ?? false)
    }

    var ownedBubblesCount: Int {
        guard let me = currentUser?.id else { return bubbles.count }
        return bubbles.filter { $0.ownerUserId == me }.count
    }

    var canCreateMoreGroups: Bool {
        guard isBillingEnforced else { return true }
        let limit = entitlements?.maxGroups ?? 1
        return limit == 0 || groups.count < limit
    }

    var canCreateMoreBubbles: Bool {
        guard isBillingEnforced else { return true }
        let limit = entitlements?.maxBubbles ?? 1
        return limit == 0 || ownedBubblesCount < limit
    }

    var requiredTierForMoreBubbles: SankaPaidTier {
        hasPlusOrHigher ? .pro : .plus
    }

    var canUseBatteryAlerts: Bool {
        !isBillingEnforced || (entitlements?.effectiveCanBatteryAlerts ?? false)
    }

    var canUseDrivingReports: Bool {
        !isBillingEnforced || (entitlements?.effectiveCanDrivingReports ?? false)
    }

    var canUsePrioritySOS: Bool {
        !isBillingEnforced || (entitlements?.effectiveCanPrioritySOS ?? false)
    }

    func canUseCustomIcon(_ preset: SankaAppIconPreset) -> Bool {
        preset.isFreeIcon || !isBillingEnforced || (entitlements?.effectiveCanCustomIcons ?? false)
    }

    /// Free users can replay all of their own 2-day journeys, never friends' journeys;
    /// Sanka Plus & Pro unlock 30-day replay for both own and friends' journeys.
    func canReplayJourney(isSelf: Bool, startedAtISO: String?) -> Bool {
        guard isBillingEnforced else { return true }
        if !isSelf && !(entitlements?.effectiveCanReplayFriends ?? false) {
            return false
        }
        let maxDays = entitlements?.effectiveReplayDays ?? (hasPlusOrHigher ? 30 : 2)
        if let raw = startedAtISO, let dt = SankaFormatting.parseISO(raw) {
            return Date().timeIntervalSince(dt) <= Double(maxDays) * 86_400 + 3600
        }
        return true
    }

    func presentPaywall(for feature: String? = nil, preferred: SankaPaidTier = .pro) {
        paywallFeaturePrompt = feature
        paywallPreferredPlan = preferred
        showPaywall = true
    }

    /// Location to display for the signed-in user.
    var effectiveOwnLocation: LiveLocationDto? {
        ownLocation
    }

    /// Always merges the signed-in user's latest avatar & live GPS fix so your own PhotoPin is always visible on the map.
    var displayMembers: [GroupMemberLiveDto] {
        guard let me = currentUser else { return liveMembers }
        let selfLoc = effectiveOwnLocation
        let selfAppVersion = [ownDevice?.appVersion, Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })
        let merged = liveMembers.map { m -> GroupMemberLiveDto in
            if m.userId == me.id {
                return GroupMemberLiveDto(
                    userId: m.userId,
                    username: m.username,
                    displayName: me.displayName,
                    avatarColor: me.avatarColor,
                    avatarURL: me.avatarURL ?? m.avatarURL,
                    role: m.role,
                    sharingVisible: true,
                    location: selfLoc.map { own in
                        // Keep the server's place name while still near the spot it describes.
                        guard own.place == nil, let server = m.location,
                              MemberPresence.distanceMeters(own.latitude, own.longitude, server.latitude, server.longitude) <= 120 else { return own }
                        var merged = own
                        merged.place = server.place
                        return merged
                    } ?? m.location,
                    // The server knows the retail name ("iPhone 14 Pro Max") for the raw model code.
                    device: ownDevice.map { own in
                        guard let name = m.device?.deviceModel, !name.isEmpty else { return own }
                        var named = own
                        named.deviceModel = name
                        return named
                    } ?? m.device,
                    appVersion: selfAppVersion ?? m.appVersion
                )
            }
            return m
        }
        // You always come first, whatever order the server lists the group in.
        if let mine = merged.firstIndex(where: { $0.userId == me.id }) {
            var ordered = merged
            ordered.insert(ordered.remove(at: mine), at: 0)
            return ordered
        }
        let selfEntry = GroupMemberLiveDto(
            userId: me.id,
            username: me.username,
            displayName: me.displayName,
            avatarColor: me.avatarColor,
            avatarURL: me.avatarURL,
            role: me.role,
            sharingVisible: true,
            location: selfLoc,
            device: ownDevice,
            appVersion: selfAppVersion
        )
        return [selfEntry] + merged
    }

    init() {
        let initialURL: String
        if SankaFeatureFlags.allowSelfHostedServer && !store.serverURL.isEmpty {
            initialURL = store.serverURL
        } else {
            initialURL = Self.defaultCloudURL
            if !SankaFeatureFlags.allowSelfHostedServer && store.serverURL != initialURL {
                store.serverURL = initialURL
            }
        }
        let savedUser = store.loadUser()
        self.serverURL = initialURL
        self.privacyURL = initialURL + "/privacy"
        self.termsURL = initialURL + "/terms"
        self.supportURL = initialURL + "/support"
        let initialAccess = store.accessToken
        let initialRefresh = store.refreshToken
        let hasValidTokens = !(initialAccess ?? "").isEmpty || !(initialRefresh ?? "").isEmpty
        self.currentUser = savedUser
        // Keep the user signed in if tokens exist OR if Keychain is temporarily locked during a pre-unlock background wake.
        self.isAuthenticated = savedUser != nil && (hasValidTokens || store.isKeychainTemporarilyUnavailable)
        self.themeMode = store.themeMode
        self.accentColorHex = store.accentColorHex
        self.appIconPreset = store.appIconPreset
        self.appIconAppearance = store.appIconAppearance
        self.textSizePreference = store.textSizePreference
        // Users land directly on the Map first; Theme & Quick Tour remain available in Settings.
        self.showSetupWizard = false
        SankaColors.activeAccentHex = store.accentColorHex
        self.trackingEnabled = store.trackingEnabled
        self.highPrecision = store.highPrecisionTracking
        self.showBubbleRadius = store.showBubbleRadius
        self.liveBackground = store.liveBackgroundUpdates
        locationTracker.setLiveBackground(store.liveBackgroundUpdates)

        ws.tokenProvider = { [store] in store.accessToken }
        ws.deviceID = store.deviceID
        ws.onEvent = { [weak self] ev in
            Task { @MainActor in
                self?.handleRealtimeEvent(ev)
            }
        }
        ws.onConnectionChange = { [weak self] connected in
            Task { @MainActor in
                self?.inbox.connected = connected
            }
        }
        ws.onAuthRejected = { [weak self] in
            // Any authenticated call lets the API client rotate an expired access token.
            await self?.refreshMe()
        }
        inbox.onGroupsChanged = { [weak self] in Task { await self?.loadGroups() } }
        inbox.onThreadUnavailable = { [weak self] id, reason in
            guard let self, self.activeChatThreadId == id else { return }
            self.activeChatThreadId = nil
            if let reason { self.errorMessage = reason }
        }
        inbox.onGroupInvitesChanged = { [weak self] in Task { await self?.loadIncomingGroupInvites() } }
        inbox.onBubbleEventsChanged = { [weak self] in Task { await self?.loadBubbleEvents() } }
        SankaNotificationManager.shared.setRouteHandler { [weak self] route in
            Task { @MainActor in
                self?.handleNotificationRoute(route)
            }
        }

        api.onSessionExpired = { [weak self] in
            Task { @MainActor in
                self?.endExpiredSession()
            }
        }

        storeKit.onVerifiedJWS = { [weak self] jws in
            guard let self else { return }
            try await self.verifyApplePurchase(jws: jws)
        }

        locationTracker.onPointRecorded = { [weak self] point, urgent in
            let work = BackgroundWork(name: "sanka-bg-point", maxSeconds: 25)
            Task { @MainActor in
                defer { work.end() }
                guard let self else { return }
                let live = LiveLocationDto(
                    latitude: point.latitude,
                    longitude: point.longitude,
                    accuracyM: point.accuracyM,
                    altitudeM: point.altitudeM,
                    speedMPS: point.speedMPS,
                    headingDeg: point.headingDeg,
                    activityType: point.activityType,
                    activityConfidence: point.activityConfidence,
                    recordedAt: point.recordedAt
                )
                self.ownLocation = live
                self.ownDevice = self.deviceMonitor.collect(deviceID: self.store.deviceID, authStatus: self.locationTracker.authorizationStatus)
                if self.cameraTarget == nil || self.centerOnNextFix {
                    self.cameraTarget = CameraTarget(latitude: live.latitude, longitude: live.longitude, zoom: self.centerOnNextFix ? 15.8 : 15.2)
                    self.centerOnNextFix = false
                }
                let bgUrgent = urgent || (UIApplication.shared.applicationState != .active && self.locationTracker.backgroundMode == .still)
                await self.enqueueLocation(point, urgent: bgUrgent)
                if UIApplication.shared.applicationState != .active {
                    self.inbox.backgroundPollIfDue()
                }
            }
        }
        locationTracker.onBackgroundMovingChange = { [weak self] moving in
            Task { @MainActor in self?.backgroundMovingChanged(moving) }
        }
        locationTracker.onAuthorizationChange = { [weak self] in
            Task { @MainActor in
                guard let self else { return }
                self.syncLocationAuthState()
                if self.isAuthenticated {
                    await self.pushDeviceStatus()
                }
            }
        }
        syncLocationAuthState()
        self.ownDevice = deviceMonitor.collect(deviceID: store.deviceID, authStatus: locationTracker.authorizationStatus)
        restoreLocationRequests()
        // Back online after a tunnel or a dead zone: send what piled up right away.
        deviceMonitor.onBackOnline = { [weak self] in
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 2_000_000_000)
                guard let self else { return }
                if self.allowLocationRequests {
                    self.registerLocationRequests(userInitiated: false)
                }
                self.unregisterLocationRequests()
                await self.flushLocations()
            }
        }

        NotificationCenter.default.addObserver(
            forName: UIApplication.protectedDataDidBecomeAvailableNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.restoreLockedSessionIfNeeded()
            }
        }

        // iOS may start Sanka headless in the background for a location event after termination:
        // focus immediately on GPS + uploading queued points instead of fetching 7 UI endpoints.
        let launchedInBackground = UIApplication.shared.applicationState == .background
        ws.setBackground(launchedInBackground)
        if isAuthenticated {
            if !launchedInBackground {
                ws.connect(baseURL: store.serverURL)
                if store.setupWizardCompleted {
                    SankaNotificationManager.shared.requestAuthorization()
                } else {
                    SankaNotificationManager.shared.registerIfAuthorized()
                }
            }
            if trackingEnabled {
                locationTracker.start(highPrecision: highPrecision)
            } else if !launchedInBackground {
                locationTracker.requestOneShotFix()
            }
            if launchedInBackground {
                needsInitialForegroundRefresh = true
                Task {
                    await flushLocations()
                    await pushDeviceStatus()
                }
            } else {
                Task { await refreshAll() }
            }
        }

        // Fallback for the map while it is on screen: realtime events do most of the work, so poll
        // every 15 s only when the socket is down (a minute otherwise, to catch anything missed).
        Task { [weak self] in
            while !Task.isCancelled {
                let connected = self?.inbox.connected ?? false
                try? await Task.sleep(nanoseconds: connected ? 60_000_000_000 : 15_000_000_000)
                guard let self else { break }
                if UIApplication.shared.applicationState == .active && self.activeTab == .map {
                    await self.refreshLiveNow()
                }
            }
        }
    }

    var liveRefreshTask: Task<Void, Never>?
    var lastLiveRefreshAt = Date.distantPast
    var needsInitialForegroundRefresh = false

    func refreshLiveNow() async {
        guard isAuthenticated, let gid = selectedGroupId else { return }
        lastLiveRefreshAt = Date()
        await loadGroupLive(gid)
    }

    /// Someone in the group moved or their phone changed. Moving members report every few seconds,
    /// so these come in bursts: refresh at most every 3 s, and not at all while Sanka is hidden.
    func requestLiveRefresh() {
        guard UIApplication.shared.applicationState == .active, liveRefreshTask == nil else { return }
        let wait = 3 - Date().timeIntervalSince(lastLiveRefreshAt)
        liveRefreshTask = Task { [weak self] in
            if wait > 0 { try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000)) }
            guard let self else { return }
            self.liveRefreshTask = nil
            await self.refreshLiveNow()
        }
    }

    func locateMe() {
        if let loc = effectiveOwnLocation ?? displayMembers.first(where: { $0.userId == currentUser?.id })?.location {
            cameraTarget = CameraTarget(latitude: loc.latitude, longitude: loc.longitude, zoom: 15.8)
        } else {
            // Nothing known yet: center as soon as the fix below arrives.
            centerOnNextFix = true
        }
        centeredOnMe = true
        locationTracker.requestOneShotFix()
    }

    /// Fits everyone in the group who shares a location on the map.
    func showEveryone() {
        fitMembers(displayMembers.filter(\.sharingVisible))
    }

    /// Fits these people on the map (one person: centers on them).
    func fitMembers(_ members: [GroupMemberLiveDto]) {
        let points = members.compactMap { m in m.location.map { ($0.latitude, $0.longitude) } }
        guard let first = points.first else { return }
        if points.count == 1 {
            cameraTarget = CameraTarget(latitude: first.0, longitude: first.1, zoom: 15.5)
        } else {
            let fit = SankaGeoMath.cameraToFit(points, minZoom: 2)
            cameraTarget = CameraTarget(latitude: fit.latitude, longitude: fit.longitude, zoom: fit.zoom)
        }
        centeredOnMe = false
        centerOnNextFix = false
    }

    /// Called as the user starts and stops moving the map by hand.
    func setMapUserMoving(_ moving: Bool) {
        guard mapUserMoving != moving else { return }
        mapUserMoving = moving
        if moving {
            if centeredOnMe { centeredOnMe = false }
            centerOnNextFix = false
        }
    }

    func handleDeepLink(_ url: URL) {
        let isJoin = (url.scheme == "sanka" && url.host == "join") ||
            ((url.scheme == "http" || url.scheme == "https") && url.path.hasPrefix("/join/"))
        if isJoin {
            if isAuthenticated {
                activeTab = .groups
                Task { await joinGroupFromScan(url.absoluteString) }
            } else {
                bannerMessage = "Sign in first, then open or scan the group code again"
            }
            return
        }
        let isInvite = (url.scheme == "sanka" && url.host == "invite") || url.path.contains("/invite/")
        if isInvite {
            let token = SankaFormatting.extractInviteToken(url.absoluteString)
            if !token.isEmpty {
                pendingInviteToken = token
            }
        }
        if SankaFeatureFlags.allowSelfHostedServer {
            var serverFromLink: String? = nil
            if let comps = URLComponents(url: url, resolvingAgainstBaseURL: false),
               let q = comps.queryItems?.first(where: { $0.name == "server" })?.value,
               !q.isEmpty {
                serverFromLink = q
            } else if (url.scheme == "http" || url.scheme == "https"), let host = url.host {
                let portPart = url.port.map { ":\($0)" } ?? ""
                serverFromLink = "\(url.scheme!)://\(host)\(portPart)"
            }
            if let serverFromLink, !isAuthenticated {
                Task { await checkServer(serverFromLink) }
            }
        }
    }

    func registerAPNsToken(_ tokenHex: String) {
        pendingAPNsToken = tokenHex
        guard isAuthenticated else { return }
        uploadAPNsToken(tokenHex)
    }

    func uploadAPNsToken(_ tokenHex: String) {
        guard isAuthenticated, !tokenHex.isEmpty else { return }
        Task {
            struct Req: Encodable { let device_id: String; let platform: String; let token: String }
            try? await api.requestVoid("PUT", path: "/api/v1/me/push-token", body: Req(device_id: store.deviceID, platform: "ios", token: tokenHex))
        }
    }

    func handleRealtimeEvent(_ ev: SankaRealtimeEvent) {
        switch ev.type {
        case "session.revoked":
            let reason = ev.payload["reason"] as? String
            endExpiredSession(reason: reason)
        case "member.location", "member.device", "member.profile":
            requestLiveRefresh()
        case "location.request":
            if let id = ev.payload["request_id"] as? String {
                answerLocationRequest(id)
            }
        case "bubbles.updated":
            Task { await loadBubbles() }
        case "bubble.triggered":
            let bubbleName = ev.payload["bubble_name"] as? String ?? "Place alert"
            let subject = ev.payload["subject_name"] as? String ?? "Friend"
            let eventType = ev.payload["event_type"] as? String ?? "enter"
            let verb = eventType == "exit" ? "left" : "arrived at"
            let text = "\(subject) \(verb) \(bubbleName)"
            bannerMessage = text
            postLocalBubbleNotification(title: "Sanka • \(bubbleName)", body: text)
            Task { await loadBubbleEvents() }
        case "sos.triggered":
            let title = ev.payload["title"] as? String ?? "SOS Alert"
            let body = ev.payload["body"] as? String ?? "A group member triggered SOS"
            errorMessage = "\(title) — \(body)"
            postLocalBubbleNotification(title: title, body: body)
        case SankaWebSocketClient.connectedEventType:
            inbox.handle(ev)
            Task { await refreshLiveNow() }
        default:
            inbox.handle(ev)
        }
    }

    func postLocalBubbleNotification(title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        let req = UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    func setTheme(_ mode: SankaThemeMode) {
        store.themeMode = mode
        themeMode = mode
    }

    func setAccentColor(_ hex: String) {
        store.accentColorHex = hex
        accentColorHex = hex
        SankaColors.activeAccentHex = hex
    }

    func setAppIcon(_ preset: SankaAppIconPreset, appearance: SankaAppIconAppearance? = nil) {
        guard canUseCustomIcon(preset) else {
            presentPaywall(for: "Unlock all 8 custom App Icon colors with Sanka Plus or Pro.", preferred: .plus)
            return
        }
        let targetAppearance = appearance ?? appIconAppearance
        let previousPreset = appIconPreset
        let previousAppearance = appIconAppearance
        store.appIconPreset = preset
        store.appIconAppearance = targetAppearance
        appIconPreset = preset
        appIconAppearance = targetAppearance
        guard UIApplication.shared.supportsAlternateIcons else { return }
        let targetName = preset.iosAlternateIconName(for: targetAppearance)
        guard UIApplication.shared.alternateIconName != targetName else { return }
        Task { @MainActor in
            do {
                try await UIApplication.shared.setAlternateIconName(targetName)
            } catch {
                self.store.appIconPreset = previousPreset
                self.store.appIconAppearance = previousAppearance
                self.appIconPreset = previousPreset
                self.appIconAppearance = previousAppearance
                self.errorMessage = "Couldn't change app icon: \(error.localizedDescription)"
            }
        }
    }

    func setTextSizePreference(_ pref: SankaTextSizePreference) {
        store.textSizePreference = pref
        textSizePreference = pref
    }

    func openSetupWizard(startAtTour: Bool = false) {
        setupWizardInitialStep = startAtTour ? 1 : 0
        showSetupWizard = true
    }

    func completeSetupWizard() {
        store.markSetupWizardCompleted(for: currentUser?.id)
        showSetupWizard = false
        setupWizardInitialStep = 0
        syncLocationAuthState()
        SankaNotificationManager.shared.registerIfAuthorized()
    }

    /// Prompts for "While Using" location only the first time the user lands on the Map.
    func promptWhenInUseOnMapIfNeeded() {
        guard isAuthenticated, !showSetupWizard else { return }
        syncLocationAuthState()
        guard locationAuthStatus == .notDetermined, !store.askedMapWhenInUse else { return }
        store.askedMapWhenInUse = true
        locationTracker.requestWhenInUseAccess()
    }

    /// Starts live sharing; if "Always" access isn't granted yet, explains what will be missed first.
    func requestStartSharing(groupName: String? = nil) {
        syncLocationAuthState()
        if locationAuthStatus == .authorizedAlways {
            setTrackingEnabled(true)
            return
        }
        alwaysLocationPromptGroupName = groupName
        showAlwaysLocationPrompt = true
    }

    func confirmAlwaysLocationPrompt() {
        showAlwaysLocationPrompt = false
        alwaysLocationPromptGroupName = nil
        setTrackingEnabled(true)
        requestAlwaysOrOpenSettings()
    }

    func dismissAlwaysLocationPrompt() {
        showAlwaysLocationPrompt = false
        alwaysLocationPromptGroupName = nil
        syncLocationAuthState()
        if locationAuthStatus == .authorizedWhenInUse && !trackingEnabled {
            setTrackingEnabled(true)
        }
    }

    func confirmPlaceAlertNotificationPrompt() {
        store.askedPlaceAlertNotifications = true
        showPlaceAlertNotificationPrompt = false
        SankaNotificationManager.shared.requestAuthorization()
    }

    func dismissPlaceAlertNotificationPrompt() {
        store.askedPlaceAlertNotifications = true
        showPlaceAlertNotificationPrompt = false
    }

    func maybePromptNotificationsForPlaceAlert(placeName: String) {
        guard !store.askedPlaceAlertNotifications else { return }
        UNUserNotificationCenter.current().getNotificationSettings { [weak self] settings in
            DispatchQueue.main.async {
                guard let self else { return }
                if settings.authorizationStatus == .notDetermined {
                    self.placeAlertNotificationPlaceName = placeName
                    self.showPlaceAlertNotificationPrompt = true
                } else {
                    self.store.askedPlaceAlertNotifications = true
                }
            }
        }
    }


    // MARK: - Internal Tasks & Caches (shared with extensions)
    var placesRefreshTask: Task<Void, Never>?
    struct CachedHistory {
        let groupId: String
        let at: Date
        let history: MemberHistoryResponse
    }
    var historyCache: [String: CachedHistory] = [:]
    var encountersTask: Task<Void, Never>?
    var drivingSummaryTask: Task<Void, Never>?
    var etaTask: Task<Void, Never>?
    var journeyPlacesTask: Task<Void, Never>?
    let googleOAuth = GoogleOAuthSession()

    func setTrackingEnabled(_ enabled: Bool) {
        store.trackingEnabled = enabled
        trackingEnabled = enabled
        if enabled {
            locationTracker.start(highPrecision: highPrecision)
            syncLocationAuthState()
            Task { await pushDeviceStatus() }
        } else {
            locationTracker.stop()
            syncLocationAuthState()
        }
    }

    func setLiveBackground(_ enabled: Bool) {
        store.liveBackgroundUpdates = enabled
        liveBackground = enabled
        locationTracker.setLiveBackground(enabled)
        syncLocationAuthState()
        if enabled && locationTracker.authorizationStatus != .authorizedAlways && !locationTracker.canPromptForAlwaysInApp {
            bannerMessage = "Set Location to \"Always\" in iOS Settings for background updates"
        }
    }

    func setHighPrecision(_ enabled: Bool) {
        store.highPrecisionTracking = enabled
        highPrecision = enabled
        if trackingEnabled {
            locationTracker.start(highPrecision: enabled)
        }
    }

    var flushTask: Task<Void, Never>?
    var flushWork: BackgroundWork?
    var lastFlushAt = Date.distantPast
    var flushing = false
    var flushAgain = false

    /// Points on the move go out in small batches instead of one request per fix, so the radio can
    /// rest in between; changes of activity, arrivals and one-off fixes go out right away.
    func enqueueLocation(_ point: PointInputDto, urgent: Bool) async {
        await offlineQueue.enqueue(point)
        let wait = uploadGap(for: point.activityType) - Date().timeIntervalSince(lastFlushAt)
        if urgent || wait <= 0 {
            await flushLocations()
        } else if flushTask == nil {
            if UIApplication.shared.applicationState != .active && flushWork == nil {
                flushWork = BackgroundWork(name: "sanka-batch-wait")
            }
            flushTask = Task { [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
                guard let self, !Task.isCancelled else {
                    self?.flushWork?.end()
                    self?.flushWork = nil
                    return
                }
                self.flushTask = nil
                await self.flushLocations()
                self.flushWork?.end()
                self.flushWork = nil
            }
        }
    }

    /// Every 10 s driving and 20 s on foot (half with high precision), like Android.
    func uploadGap(for activity: String) -> TimeInterval {
        let base: TimeInterval
        switch activity {
        case "driving": base = 10
        case "walking", "running": base = 20
        default: base = 0
        }
        return highPrecision ? base / 2 : base
    }

    func flushLocations() async {
        if flushing {
            flushAgain = true
            return
        }
        flushing = true
        let inBackground = UIApplication.shared.applicationState != .active
        let work = inBackground ? BackgroundWork(name: "sanka-flush", maxSeconds: 26) : nil
        defer {
            flushing = false
            work?.end()
        }
        struct BatchReq: Encodable { let points: [PointInputDto]; let device: DeviceStatus }
        repeat {
            flushAgain = false
            lastFlushAt = Date()
            // Up to 4,000 points per go, so a long offline stretch drains quickly.
            for _ in 0..<40 {
                let batch = await offlineQueue.peekBatch(limit: 100)
                guard !batch.isEmpty else { break }
                let dev = deviceMonitor.collect(deviceID: store.deviceID, authStatus: locationTracker.authorizationStatus)
                let body = BatchReq(points: batch, device: dev)
                var uploaded = (try? await api.request("POST", path: "/api/v1/locations/batch", body: body, waitForConnectivity: inBackground) as LocationBatchResponse) != nil
                if !uploaded && inBackground {
                    // One brief retry covers mid-handoff cellular transitions on geofence exit.
                    try? await Task.sleep(nanoseconds: 2_000_000_000)
                    uploaded = (try? await api.request("POST", path: "/api/v1/locations/batch", body: body, waitForConnectivity: true) as LocationBatchResponse) != nil
                }
                guard uploaded else { break }
                await offlineQueue.removeFirst(batch.count)
            }
        } while flushAgain
    }

    /// Sends what is waiting before iOS suspends the app (going to the background, or settling).
    func flushLocationsBeforeSuspend() {
        flushTask?.cancel()
        flushTask = nil
        flushWork?.end()
        flushWork = nil
        let work = BackgroundWork(name: "sanka-upload", maxSeconds: 26)
        Task { [weak self] in
            await self?.flushLocations()
            work.end()
        }
    }

    func updateGlobalSharing(enabled: Bool, pauseMinutes: Int? = nil) async {
        struct Req: Encodable { let global_sharing_enabled: Bool; let pause_minutes: Int? }
        do {
            let updated: UserDto = try await api.request("PATCH", path: "/api/v1/me/sharing", body: Req(global_sharing_enabled: enabled, pause_minutes: pauseMinutes))
            store.saveUser(updated)
            currentUser = updated
            errorMessage = nil
            if !enabled {
                bannerMessage = "Sharing paused in all groups"
            } else if let mins = pauseMinutes, mins > 0 {
                let hrs = mins / 60
                bannerMessage = hrs >= 1 ? "Sharing paused for \(hrs) \(hrs == 1 ? "hour" : "hours")" : "Sharing paused for \(mins) min"
            } else {
                bannerMessage = "Location sharing resumed"
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func clearHistory(hoursAgo: Int? = nil) async {
        var path = "/api/v1/me/history"
        if let hoursAgo {
            let cutoff = ISO8601DateFormatter().string(from: Date().addingTimeInterval(TimeInterval(-hoursAgo * 3600)))
            path += "?before=\(cutoff)"
        }
        do {
            let res: DeleteHistoryResponse = try await api.request("DELETE", path: path)
            bannerMessage = "Cleared \(res.deletedPoints) recorded location points"
        } catch {
            errorMessage = error.localizedDescription
        }
    }

}
