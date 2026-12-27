import CoreLocation
import Foundation
import MapKit
import SwiftUI
import UIKit
import UserNotifications

enum SankaTab: String, CaseIterable, Identifiable {
    case map = "Map"
    case groups = "Groups"
    case inbox = "Inbox"
    case bubbles = "Places"
    case admin = "Admin"
    case settings = "Me"

    /// The 4 primary consumer navigation tabs (Place Alerts live on the Map & in Groups/Me; Admin lives inside Me).
    static let consumerTabs: [SankaTab] = [.map, .groups, .inbox, .settings]

    var id: String { rawValue }

    var symbol: String {
        switch self {
        case .map: return "map.fill"
        case .groups: return "person.3.fill"
        case .inbox: return "bubble.left.and.bubble.right.fill"
        case .bubbles: return "dot.radiowaves.left.and.right"
        case .admin: return "shield.checkered"
        case .settings: return "person.crop.circle.fill"
        }
    }

    var outlinedSymbol: String {
        switch self {
        case .map: return "map"
        case .groups: return "person.3"
        case .inbox: return "bubble.left.and.bubble.right"
        case .bubbles: return "dot.radiowaves.left.and.right"
        case .admin: return "shield"
        case .settings: return "person.crop.circle"
        }
    }
}

enum InboxSegment: String, CaseIterable, Identifiable {
    case chats = "Chats"
    case alerts = "Alerts"

    var id: String { rawValue }
}

struct CameraTarget: Equatable {
    let latitude: Double
    let longitude: Double
    let zoom: Double
    let seq: UUID = UUID()
}

struct BubbleDraft: Equatable {
    var active: Bool = false
    var editingBubbleId: String? = nil
    var name: String = ""
    var scope: String = "personal"
    var groupId: String? = nil
    var icon: String = "home"
    var color: String = "#448AFF"
    var centerLat: Double = 14.5995
    var centerLng: Double = 120.9842
    var radiusM: Double = 200.0
    var triggerOnEnter: Bool = true
    var triggerOnExit: Bool = true
    /// Only a bubble's owner may change who sees it.
    var canChangeSharing: Bool = true
}

struct FakeLocationDraft: Equatable {
    var active: Bool = false
    var latitude: Double = 14.5995
    var longitude: Double = 120.9842
    var activityType: String = "stationary"
    var label: String = ""
    /// 0 = active until turned off manually.
    var durationMinutes: Int = 0
}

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
    @Published var pendingInviteToken: String = ""

    @Published var isAuthenticated: Bool
    @Published var currentUser: UserDto?
    @Published var themeMode: SankaThemeMode
    @Published var accentColorHex: String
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
    private var pendingAPNsToken: String?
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
    private var liveRead = 0
    private var appliedLiveRead = 0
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
    private var centerOnNextFix = false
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
    @Published var adminFakeLocation: AdminFakeLocationDto?
    @Published var fakeLocationDraft: FakeLocationDraft = FakeLocationDraft()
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

    var isFakeLocationActive: Bool {
        currentUser?.role == "admin" && adminFakeLocation?.isActiveNow == true
    }

    /// Location to display for the signed-in user: reflects an active admin fake location so
    /// the admin's own map, Locate Me, ETA, and chat location pin stay consistent with what members see.
    var effectiveOwnLocation: LiveLocationDto? {
        if isFakeLocationActive, let fl = adminFakeLocation {
            let serverLoc = liveMembers.first(where: { $0.userId == currentUser?.id })?.location
            let serverNear = serverLoc.map {
                MemberPresence.distanceMeters(fl.latitude, fl.longitude, $0.latitude, $0.longitude) <= 120
            } ?? false
            return LiveLocationDto(
                latitude: fl.latitude,
                longitude: fl.longitude,
                accuracyM: fl.accuracyM > 0 ? fl.accuracyM : 10,
                altitudeM: fl.altitudeM,
                speedMPS: 0,
                headingDeg: 0,
                activityType: fl.activityType.isEmpty ? "stationary" : fl.activityType,
                activityConfidence: "high",
                recordedAt: (serverNear ? serverLoc?.recordedAt : nil) ?? fl.updatedAt ?? ISO8601DateFormatter().string(from: Date()),
                place: serverNear ? serverLoc?.place : nil
            )
        }
        return ownLocation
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
        let initialURL = store.serverURL.isEmpty ? Self.defaultCloudURL : store.serverURL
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
                if !self.isFakeLocationActive && (self.cameraTarget == nil || self.centerOnNextFix) {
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

    private var liveRefreshTask: Task<Void, Never>?
    private var lastLiveRefreshAt = Date.distantPast
    private var needsInitialForegroundRefresh = false

    func refreshLiveNow() async {
        guard isAuthenticated, let gid = selectedGroupId else { return }
        lastLiveRefreshAt = Date()
        await loadGroupLive(gid)
    }

    /// Someone in the group moved or their phone changed. Moving members report every few seconds,
    /// so these come in bursts: refresh at most every 3 s, and not at all while Sanka is hidden.
    private func requestLiveRefresh() {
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
        } else if !isFakeLocationActive {
            // Nothing known yet: center as soon as the fix below arrives.
            centerOnNextFix = true
        }
        centeredOnMe = true
        if !isFakeLocationActive {
            locationTracker.requestOneShotFix()
        }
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

    func registerAPNsToken(_ tokenHex: String) {
        pendingAPNsToken = tokenHex
        guard isAuthenticated else { return }
        uploadAPNsToken(tokenHex)
    }

    private func uploadAPNsToken(_ tokenHex: String) {
        guard isAuthenticated, !tokenHex.isEmpty else { return }
        Task {
            struct Req: Encodable { let device_id: String; let platform: String; let token: String }
            try? await api.requestVoid("PUT", path: "/api/v1/me/push-token", body: Req(device_id: store.deviceID, platform: "ios", token: tokenHex))
        }
    }

    private func handleRealtimeEvent(_ ev: SankaRealtimeEvent) {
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
            let bubbleName = ev.payload["bubble_name"] as? String ?? "Bubble"
            let subject = ev.payload["subject_name"] as? String ?? "Friend"
            let eventType = ev.payload["event_type"] as? String ?? "enter"
            let verb = eventType == "exit" ? "left" : "arrived at"
            let text = "\(subject) \(verb) \(bubbleName)"
            bannerMessage = text
            postLocalBubbleNotification(title: "Sanka • \(bubbleName)", body: text)
            Task { await loadBubbleEvents() }
        case SankaWebSocketClient.connectedEventType:
            inbox.handle(ev)
            Task { await refreshLiveNow() }
        default:
            inbox.handle(ev)
        }
    }

    private func postLocalBubbleNotification(title: String, body: String) {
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

    func setTextSizePreference(_ pref: SankaTextSizePreference) {
        store.textSizePreference = pref
        textSizePreference = pref
    }

    func openSetupWizard(startAtTour: Bool = false) {
        setupWizardInitialStep = startAtTour ? 1 : 0
        showSetupWizard = true
    }

    func completeSetupWizard() {
        store.setupWizardCompleted = true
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

    private func maybePromptNotificationsForPlaceAlert(placeName: String) {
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

    func checkServer(_ rawURL: String) async {
        let norm = SankaAPIClient.normalizeServerURL(rawURL)
        guard !norm.isEmpty else {
            errorMessage = "Please enter your Sanka server URL"
            return
        }
        isLoading = true
        errorMessage = nil
        do {
            let status: SystemStatusResponse = try await api.request("GET", path: "/api/v1/system/status", baseURLOverride: norm, authenticated: false)
            if norm != store.serverURL {
                clearLocationRequests()
                store.pendingLocationOptOut = false
            }
            store.serverURL = norm
            serverURL = norm
            serverChecked = true
            serverInitialized = status.initialized
            serverVersion = status.version
            registrationMode = status.registrationMode ?? "invite_only"
            passwordSignupEnabled = status.passwordSignupEnabled ?? (registrationMode != "open")
            billingEnabled = status.billingEnabled ?? false
            oauthProviders = status.oauthProviders ?? []
            googleClientId = status.googleClientId ?? ""
            privacyURL = status.privacyURL ?? (norm + "/privacy")
            termsURL = status.termsURL ?? (norm + "/terms")
            supportURL = status.supportURL ?? (norm + "/support")
        } catch {
            errorMessage = "Cannot reach server: \(error.localizedDescription)"
        }
        isLoading = false
    }

    private let googleOAuth = GoogleOAuthSession()

    func signInWithOAuth(
        provider: String,
        idToken: String,
        nonce: String? = nil,
        displayName: String? = nil,
        inviteToken: String? = nil
    ) async {
        struct Req: Encodable {
            let provider: String
            let id_token: String
            let nonce: String?
            let display_name: String?
            let invite_token: String?
            let device_id: String
        }
        isLoading = true
        errorMessage = nil
        do {
            let pair: TokenPairResponse = try await api.request(
                "POST", path: "/api/v1/auth/oauth",
                body: Req(
                    provider: provider,
                    id_token: idToken,
                    nonce: nonce,
                    display_name: displayName,
                    invite_token: inviteToken.flatMap { $0.isEmpty ? nil : SankaFormatting.extractInviteToken($0) },
                    device_id: store.deviceID
                ),
                authenticated: false
            )
            pendingInviteToken = ""
            completeLogin(pair)
            await refreshAll()
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func signInWithGoogle(inviteToken: String? = nil) async {
        isLoading = true
        errorMessage = nil
        do {
            let idToken = try await googleOAuth.signIn(clientID: GoogleOAuthSession.configuredIOSClientID)
            isLoading = false
            await signInWithOAuth(provider: "google", idToken: idToken, inviteToken: inviteToken)
        } catch OAuthHelperError.cancelled {
            isLoading = false
        } catch {
            errorMessage = error.localizedDescription
            isLoading = false
        }
    }

    func registerOpen(username: String, displayName: String, password: String) async {
        struct Req: Encodable { let username, display_name, password, device_id: String }
        isLoading = true
        errorMessage = nil
        do {
            let pair: TokenPairResponse = try await api.request(
                "POST", path: "/api/v1/auth/register",
                body: Req(username: username, display_name: displayName, password: password, device_id: store.deviceID),
                authenticated: false
            )
            completeLogin(pair)
            await refreshAll()
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func bootstrapAdmin(username: String, displayName: String, password: String) async {
        struct Req: Encodable { let username, display_name, password, device_id: String }
        isLoading = true
        errorMessage = nil
        do {
            let pair: TokenPairResponse = try await api.request(
                "POST", path: "/api/v1/auth/bootstrap-admin",
                body: Req(username: username, display_name: displayName, password: password, device_id: store.deviceID),
                authenticated: false
            )
            completeLogin(pair)
            await refreshAll()
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func registerWithInvite(token: String, username: String, displayName: String, password: String) async {
        struct Req: Encodable { let token, username, display_name, password, device_id: String }
        let cleanToken = SankaFormatting.extractInviteToken(token)
        isLoading = true
        errorMessage = nil
        do {
            let pair: TokenPairResponse = try await api.request(
                "POST", path: "/api/v1/auth/register-invite",
                body: Req(token: cleanToken, username: username, display_name: displayName, password: password, device_id: store.deviceID),
                authenticated: false
            )
            pendingInviteToken = ""
            completeLogin(pair)
            await refreshAll()
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func login(username: String, password: String) async {
        struct Req: Encodable { let username, password, device_id: String }
        isLoading = true
        errorMessage = nil
        do {
            let pair: TokenPairResponse = try await api.request(
                "POST", path: "/api/v1/auth/login",
                body: Req(username: username, password: password, device_id: store.deviceID),
                authenticated: false
            )
            completeLogin(pair)
            await refreshAll()
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    private func completeLogin(_ pair: TokenPairResponse) {
        if currentUser?.id != pair.user.id && allowLocationRequests { clearLocationRequests() }
        store.saveTokens(access: pair.accessToken, refresh: pair.refreshToken)
        store.saveUser(pair.user)
        currentUser = pair.user
        isAuthenticated = true
        ownDevice = deviceMonitor.collect(deviceID: store.deviceID, authStatus: locationTracker.authorizationStatus)
        serverInitialized = true
        setupWizardInitialStep = 0
        // Get users to the map first; ask for permissions contextually when they use features.
        showSetupWizard = false
        ws.connect(baseURL: store.serverURL)
        SankaNotificationManager.shared.registerIfAuthorized()
        UIApplication.shared.registerForRemoteNotifications()
        if let token = pendingAPNsToken {
            uploadAPNsToken(token)
        }
    }

    /// While Sanka follows a move in the background it keeps running, so the socket stays open
    /// (without live map traffic) and chats/alerts arrive in real time. Otherwise, and as soon as it
    /// settles, the socket closes (a live socket in a suspended sideloaded app can stall reinstalls)
    /// and location wakes poll for news instead.
    func pauseRealtime() {
        inbox.isAppActive = false
        ws.setBackground(true)
        flushLocationsBeforeSuspend()
        if !(trackingEnabled && locationTracker.followsMovesInBackground) {
            ws.disconnect()
        }
    }

    func syncLocationAuthState() {
        locationAuthStatus = locationTracker.authorizationStatus
        preciseLocationOff = locationTracker.isApproximateOnly
        canPromptForAlwaysInApp = locationTracker.canPromptForAlwaysInApp
        if allowLocationRequests && !canAnswerLocationRequests {
            suspendLocationRequestsForPermissions()
        } else if canAnswerLocationRequests {
            ensureDefaultLocationRequestsIfEligible()
        }
    }

    /// Asks iOS for "Always" location in-app if the one-time upgrade prompt is still available;
    /// otherwise opens Sanka's iOS Settings screen right away.
    func requestAlwaysOrOpenSettings() {
        syncLocationAuthState()
        if locationTracker.canPromptForAlwaysInApp && !locationAccessDenied {
            locationTracker.requestAlwaysAccess()
            syncLocationAuthState()
        } else if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
        }
    }

    /// Background App Refresh check-in: waits for the one-shot GPS/Wi-Fi fix before flushing so iOS
    /// does not suspend Sanka before CoreLocation delivers the sample.
    func performBackgroundRefresh() async {
        guard isAuthenticated else { return }
        if trackingEnabled {
            let prevRecorded = ownLocation?.recordedAt
            locationTracker.requestOneShotFix()
            for _ in 0..<12 {
                try? await Task.sleep(nanoseconds: 500_000_000)
                if ownLocation?.recordedAt != prevRecorded { break }
            }
        }
        await flushLocations()
        await pushDeviceStatus()
        inbox.backgroundPollIfDue()
    }

    func prepareForTermination() {
        locationTracker.prepareForTermination()
        flushLocationsBeforeSuspend()
    }

    /// Re-evaluates Keychain tokens after iOS protected data unlocks following a pre-unlock background launch.
    private func restoreLockedSessionIfNeeded() {
        guard let savedUser = currentUser ?? store.loadUser() else { return }
        let access = store.accessToken
        let refresh = store.refreshToken
        guard !store.isKeychainTemporarilyUnavailable else { return }
        if !(access ?? "").isEmpty || !(refresh ?? "").isEmpty {
            let wasUnauthenticated = !isAuthenticated
            currentUser = savedUser
            isAuthenticated = true
            restoreLocationRequests()
            if trackingEnabled {
                locationTracker.start(highPrecision: highPrecision)
            }
            if UIApplication.shared.applicationState == .active {
                ws.connect(baseURL: store.serverURL)
                if wasUnauthenticated || needsInitialForegroundRefresh {
                    needsInitialForegroundRefresh = false
                    Task { await refreshAll() }
                }
            } else {
                Task { await flushLocations() }
            }
        } else if isAuthenticated {
            clearLocalSession()
        }
    }

    func resumeRealtime() {
        restoreLockedSessionIfNeeded()
        syncLocationAuthState()
        inbox.isAppActive = true
        ws.setBackground(false)
        let hasAccess = !(store.accessToken ?? "").isEmpty
        let hasRefresh = !(store.refreshToken ?? "").isEmpty
        guard isAuthenticated, hasAccess || hasRefresh else { return }
        if !hasAccess && hasRefresh {
            Task {
                await refreshMe()
                if !(store.accessToken ?? "").isEmpty {
                    ws.connect(baseURL: store.serverURL)
                }
            }
        }
        ensureDefaultLocationRequestsIfEligible()
        if allowLocationRequests {
            registerLocationRequests()
        } else if store.pendingLocationOptOut {
            unregisterLocationRequests()
        }
        if hasAccess {
            ws.connect(baseURL: store.serverURL)
        }
        if needsInitialForegroundRefresh {
            needsInitialForegroundRefresh = false
            Task { await refreshAll() }
        } else {
            inbox.catchUp(postAlerts: false)
        }
    }

    private func backgroundMovingChanged(_ moving: Bool) {
        guard isAuthenticated, UIApplication.shared.applicationState != .active else { return }
        if moving {
            ws.connect(baseURL: store.serverURL)
        } else {
            flushLocationsBeforeSuspend()
            ws.disconnect()
        }
    }

    func logout() async {
        locationTracker.stop()
        if allowLocationRequests {
            setLocationRequests(false)
            await registrationTask?.value
        }
        if let refresh = store.refreshToken {
            try? await api.requestVoid("POST", path: "/api/v1/auth/logout", body: ["refresh_token": refresh], authenticated: false)
        }
        clearLocalSession()
    }

    func changeUsernameOnce(_ rawUsername: String) async -> Bool {
        struct Req: Encodable { let username: String }
        let cleaned = rawUsername.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else {
            errorMessage = "Please enter a new username."
            return false
        }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let updated: UserDto = try await api.request("PATCH", path: "/api/v1/me/username", body: Req(username: cleaned))
            currentUser = updated
            bannerMessage = "Username changed to @\(updated.username)."
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    func deleteAccount(password: String, confirm: String = "") async -> Bool {
        struct Req: Encodable { let password: String; let confirm: String }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/me", body: Req(password: password, confirm: confirm))
            locationTracker.stop()
            clearLocalSession()
            bannerMessage = "Your account and all data have been permanently deleted."
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    func loadEntitlements() async {
        if let ent: EntitlementsDto = try? await api.request("GET", path: "/api/v1/me/entitlements") {
            entitlements = ent
            billingEnabled = ent.billingEnabled
        }
    }

    func verifyApplePurchase(jws: String) async throws {
        guard isAuthenticated else {
            throw SankaAPIError.unauthorized
        }
        struct Req: Encodable { let signed_transaction: String }
        let ent: EntitlementsDto = try await api.request("POST", path: "/api/v1/billing/apple/verify", body: Req(signed_transaction: jws))
        entitlements = ent
        billingEnabled = ent.billingEnabled
    }

    func selectCircleGroup(_ groupId: String) async {
        struct Req: Encodable { let group_id: String }
        do {
            let ent: EntitlementsDto = try await api.request("PUT", path: "/api/v1/billing/circle-pass/group", body: Req(group_id: groupId))
            entitlements = ent
            bannerMessage = "Family plan (Circle Pass) applied to group!"
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// The server rejected this device's session (revoked, expired, or account disabled): ask to sign in again.
    private func endExpiredSession(reason: String? = nil) {
        guard isAuthenticated else { return }
        locationTracker.stop()
        clearLocalSession()
        switch reason {
        case "account_deleted":
            errorMessage = "Your account was removed by an administrator."
        case "account_suspended":
            errorMessage = "Your account has been suspended by an administrator."
        default:
            errorMessage = "Your session expired. Please sign in again."
        }
    }

    private func clearLocalSession() {
        clearLocationRequests()
        selectedGroupId = nil
        ws.disconnect()
        historyCache.removeAll()
        if let dir = Self.historyDiskDir { try? FileManager.default.removeItem(at: dir) }
        if let file = Self.bubblesCacheFile { try? FileManager.default.removeItem(at: file) }
        inbox.reset()
        activeChatThreadId = nil
        showAdminConsole = false
        adminFakeLocation = nil
        fakeLocationDraft = FakeLocationDraft()
        store.clearSession()
        serverChecked = false
        isAuthenticated = false
        currentUser = nil
        entitlements = nil
        showPaywall = false
        groups = []
        liveMembers = []
        bubbles = []
        closeMemberHistory()
    }

    func refreshAll() async {
        // Run independent startup/foreground fetches concurrently instead of waiting on 10+ serial round-trips.
        loadCachedBubblesIfEmpty()
        UIApplication.shared.registerForRemoteNotifications()
        async let meTask: Void = refreshMe()
        async let entTask: Void = loadEntitlements()
        async let grpTask: Void = loadGroups()
        async let invTask: Void = loadIncomingGroupInvites()
        async let bubTask: Void = loadBubbles()
        async let evTask: Void = loadBubbleEvents()
        async let devTask: Void = pushDeviceStatus()
        inbox.catchUp(postAlerts: false)
        locationTracker.requestOneShotFix()
        _ = await (meTask, entTask, grpTask, invTask, bubTask, evTask, devTask)
        if let token = pendingAPNsToken {
            uploadAPNsToken(token)
        }
        ensureDefaultLocationRequestsIfEligible()
        if allowLocationRequests {
            registerLocationRequests()
        } else if store.pendingLocationOptOut {
            unregisterLocationRequests()
        }
        if currentUser?.role == "admin" {
            await loadAdminData()
        }
    }

    func refreshMe() async {
        if let user: UserDto = try? await api.request("GET", path: "/api/v1/me") {
            store.saveUser(user)
            currentUser = user
        }
    }

    func uploadAvatar(rawData: Data) async {
        isLoading = true
        errorMessage = nil
        guard let jpeg = AvatarImageCache.encodeSquareAvatarJPEG(from: rawData) else {
            isLoading = false
            errorMessage = "Could not process selected photo"
            return
        }
        do {
            let updated: UserDto = try await api.uploadRaw("PUT", path: "/api/v1/me/avatar", contentType: "image/jpeg", data: jpeg)
            // Cache the uploaded JPEG under its new versioned URL right away so no re-download is needed.
            if let newURL = AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: updated.avatarURL) {
                AvatarImageCache.shared.store(data: jpeg, for: newURL)
            }
            store.saveUser(updated)
            currentUser = updated
            bannerMessage = "Profile picture updated — your PhotoPin is live!"
            if let gid = selectedGroupId {
                Task { await loadGroupLive(gid) }
            }
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func removeAvatar() async {
        isLoading = true
        errorMessage = nil
        do {
            let updated: UserDto = try await api.request("DELETE", path: "/api/v1/me/avatar")
            store.saveUser(updated)
            currentUser = updated
            bannerMessage = "Profile picture removed"
            if let gid = selectedGroupId {
                await loadGroupLive(gid)
            }
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func pushDeviceStatus() async {
        let status = deviceMonitor.collect(deviceID: store.deviceID, authStatus: locationTracker.authorizationStatus)
        ownDevice = status
        if let updated: DeviceStatus = try? await api.request("PUT", path: "/api/v1/me/device", body: status) {
            ownDevice = updated
        }
    }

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

    private var flushTask: Task<Void, Never>?
    private var flushWork: BackgroundWork?
    private var lastFlushAt = Date.distantPast
    private var flushing = false
    private var flushAgain = false

    /// Points on the move go out in small batches instead of one request per fix, so the radio can
    /// rest in between; changes of activity, arrivals and one-off fixes go out right away.
    private func enqueueLocation(_ point: PointInputDto, urgent: Bool) async {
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
    private func uploadGap(for activity: String) -> TimeInterval {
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
    private func flushLocationsBeforeSuspend() {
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

    // MARK: - Private Groups

    func loadGroups() async {
        if let res: GroupsListResponse = try? await api.request("GET", path: "/api/v1/groups") {
            let groupIds = Set(res.groups.map(\.id))
            let changed = Set(groups.map(\.id)) != groupIds
            groups = res.groups
            for id in inbox.threads.compactMap(\.groupId) where !groupIds.contains(id) { inbox.removeGroup(id) }
            if let detail = managingGroupDetail, !groupIds.contains(detail.id) { managingGroupDetail = nil }
            if changed && inbox.loadedThreads { Task { await inbox.refreshThreads(quiet: true) } }
            let previous = selectedGroupId
            if selectedGroupId == nil || !groups.contains(where: { $0.id == selectedGroupId }) {
                selectedGroupId = groups.first?.id
            }
            if let gid = selectedGroupId, liveMembers.isEmpty || previous == gid || activeTab != .map || showSetupWizard {
                await loadGroupLive(gid)
            }
        }
    }

    func selectGroup(_ gid: String) {
        let changed = selectedGroupId != gid
        selectedGroupId = gid
        if changed {
            timedOutMemberChecks = []
            groupLiveError = nil
        }
        closeMemberHistory()
        if !changed || activeTab != .map { Task { await loadGroupLive(gid) } }
    }

    func loadGroupLive(_ gid: String, trigger: MemberRefreshTrigger? = nil, allowRetryOnEmpty: Bool = true) async {
        guard selectedGroupId == gid, let userID = currentUser?.id else { return }
        liveRead += 1
        let read = liveRead
        if liveMembers.isEmpty {
            isLoadingGroupLive = true
            groupLiveError = nil
        }
        do {
            let res: GroupLiveResponse = try await api.request("GET", path: "/api/v1/groups/\(gid)/live")
            guard !Task.isCancelled, selectedGroupId == gid, currentUser?.id == userID, res.groupId == gid else { return }
            if read > appliedLiveRead {
                appliedLiveRead = read
                isLoadingGroupLive = false
                groupLiveError = nil
                liveMembers = res.members
                updateMemberChecks()
                if let open = historyMember, open.sharingVisible, !res.members.contains(where: { $0.userId == open.userId && $0.sharingVisible }) {
                    closeMemberHistory()
                }
                if cameraTarget == nil, let loc = res.members.compactMap({ $0.location }).first {
                    cameraTarget = CameraTarget(latitude: loc.latitude, longitude: loc.longitude, zoom: 14.0)
                }
            }
            if let trigger, res.supportsLocationRefresh == true {
                await checkMembers(in: gid, trigger: trigger, viewer: userID)
            }
        } catch {
            guard !Task.isCancelled, selectedGroupId == gid, currentUser?.id == userID, read > appliedLiveRead else { return }
            isLoadingGroupLive = false
            if case SankaAPIError.serverError(403, _) = error {
                appliedLiveRead = read
                liveMembers = []
                closeMemberHistory()
                checkingMembers = [:]
                timedOutMemberChecks = []
                return
            }
            if liveMembers.isEmpty {
                groupLiveError = "Could not load your group's locations. Check your connection and try again."
            }
            if trigger != nil { errorMessage = "Could not refresh the group map." }
            NSLog("Group map refresh failed.")
            if allowRetryOnEmpty && liveMembers.isEmpty {
                Task { [weak self] in
                    try? await Task.sleep(nanoseconds: 2_500_000_000)
                    guard let self, self.selectedGroupId == gid, self.liveMembers.isEmpty else { return }
                    await self.loadGroupLive(gid, trigger: trigger, allowRetryOnEmpty: false)
                }
            }
        }
    }

    func focusOnMember(_ m: GroupMemberLiveDto) {
        guard let loc = m.location else { return }
        cameraTarget = CameraTarget(latitude: loc.latitude, longitude: loc.longitude, zoom: 15.5)
        centeredOnMe = false
        centerOnNextFix = false
    }

    func focusOnCoordinate(latitude: Double, longitude: Double, zoom: Double = 16.0) {
        closeMemberHistory()
        mapImmersive = false
        cameraTarget = CameraTarget(latitude: latitude, longitude: longitude, zoom: zoom)
        centeredOnMe = false
        centerOnNextFix = false
        activeChatThreadId = nil
        activeTab = .map
    }

    func createGroup(name: String, icon: String = "people", accentColor: String = "#0D9488") async {
        struct Req: Encodable { let name, icon, accent_color: String }
        do {
            let created: GroupDto = try await api.request("POST", path: "/api/v1/groups", body: Req(name: name, icon: icon, accent_color: accentColor))
            selectedGroupId = created.id
            bannerMessage = "Private group '\(created.name)' created"
            await loadGroups()
        } catch SankaAPIError.upgradeRequired(let msg) {
            errorMessage = msg
            if billingEnabled { showPaywall = true }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func toggleGroupSharing(groupId: String, enabled: Bool) async {
        struct Req: Encodable { let sharing_enabled: Bool }
        let groupName = groups.first(where: { $0.id == groupId })?.name
        do {
            try await api.requestVoid("PATCH", path: "/api/v1/groups/\(groupId)/my-settings", body: Req(sharing_enabled: enabled))
            await loadGroups()
            bannerMessage = enabled ? "Sharing enabled for group" : "Sharing paused for group"
            if enabled {
                requestStartSharing(groupName: groupName)
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func inviteToGroup(groupId: String, username: String) async {
        struct Req: Encodable { let username: String; let ttl_hours: Int; let max_uses: Int }
        do {
            let inv: GroupInviteDto = try await api.request(
                "POST", path: "/api/v1/groups/\(groupId)/invites",
                body: Req(
                    username: username,
                    ttl_hours: 72,
                    max_uses: username.trimmingCharacters(in: .whitespaces).isEmpty ? SankaFormatting.joinCodeMaxUses : 1
                )
            )
            if let code = inv.joinCode, !code.isEmpty {
                latestGroupJoinCode = code
                bannerMessage = "Private join code generated"
            } else {
                bannerMessage = "Invitation sent to @\(username)"
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func loadIncomingGroupInvites() async {
        if let res: GroupInvitesListResponse = try? await api.request("GET", path: "/api/v1/me/group-invites") {
            incomingGroupInvites = res.invites
        }
    }

    func respondGroupInvite(id: String, accept: Bool, sharingEnabled: Bool) async {
        struct Req: Encodable { let accept: Bool; let sharing_enabled: Bool }
        let groupName = incomingGroupInvites.first(where: { $0.id == id })?.groupName
        do {
            try await api.requestVoid("POST", path: "/api/v1/group-invites/\(id)/respond", body: Req(accept: accept, sharing_enabled: sharingEnabled))
            inbox.resolveInviteNotification(inviteId: id, status: accept ? "accepted" : "declined")
            await loadIncomingGroupInvites()
            await loadGroups()
            bannerMessage = accept ? "Joined private group" : "Invitation declined"
            if accept && sharingEnabled {
                requestStartSharing(groupName: groupName)
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// Returns nil on success, otherwise the server's error message for inline display.
    func joinGroupByCode(_ code: String) async -> String? {
        struct Req: Encodable { let join_code: String; let sharing_enabled: Bool }
        do {
            let joined: GroupDetailDto = try await api.request(
                "POST", path: "/api/v1/groups/join-code",
                body: Req(join_code: code, sharing_enabled: true)
            )
            selectedGroupId = joined.id
            await loadGroups()
            bannerMessage = "Joined \(joined.name)"
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    /// Joins from a scanned QR / opened link; accepts sanka://join links, share text, or a bare code.
    func joinGroupFromScan(_ raw: String) async {
        guard let code = SankaFormatting.extractGroupJoinCode(raw) else {
            errorMessage = "That QR code isn't a Sanka group code"
            return
        }
        if let err = await joinGroupByCode(code) {
            errorMessage = err
        }
    }

    func loadGroupDetail(_ groupId: String) async {
        managingGroupDetailError = nil
        do {
            let detail: GroupDetailDto = try await api.request("GET", path: "/api/v1/groups/\(groupId)")
            managingGroupDetail = detail
            managingGroupDetailError = nil
        } catch {
            managingGroupDetailError = error.localizedDescription
            errorMessage = error.localizedDescription
        }
    }

    func updateGroup(groupId: String, name: String, icon: String, accentColor: String) async -> Bool {
        struct Req: Encodable { let name, icon, accent_color: String }
        do {
            let detail: GroupDetailDto = try await api.request(
                "PATCH", path: "/api/v1/groups/\(groupId)",
                body: Req(name: name, icon: icon, accent_color: accentColor)
            )
            managingGroupDetail = detail
            bannerMessage = "Group updated"
            await loadGroups()
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    func removeGroupMember(groupId: String, userId: String) async {
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/groups/\(groupId)/members/\(userId)")
            bannerMessage = "Member removed"
            await loadGroupDetail(groupId)
            await loadGroups()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func leaveGroup(_ groupId: String) async -> Bool {
        guard let myId = currentUser?.id else { return false }
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/groups/\(groupId)/members/\(myId)")
            inbox.removeGroup(groupId)
            managingGroupDetail = nil
            if selectedGroupId == groupId {
                selectedGroupId = nil
                liveMembers = []
            }
            bannerMessage = "Left group"
            await loadGroups()
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    func deleteGroup(_ groupId: String) async -> Bool {
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/groups/\(groupId)")
            inbox.removeGroup(groupId)
            managingGroupDetail = nil
            if selectedGroupId == groupId {
                selectedGroupId = nil
                liveMembers = []
            }
            bannerMessage = "Group deleted"
            await loadGroups()
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    // MARK: - Path History

    private var placesRefreshTask: Task<Void, Never>?

    /// Path history asks for this far back; the server answers with the days its admin keeps.
    private static let historyRequestDays = 3650

    private struct CachedHistory {
        let groupId: String
        let at: Date
        let history: MemberHistoryResponse
    }
    private var historyCache: [String: CachedHistory] = [:]

    private nonisolated static var historyDiskDir: URL? {
        guard let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first else { return nil }
        let dir = caches.appendingPathComponent("sanka_history", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private nonisolated static func loadDiskHistorySync(userId: String) -> MemberHistoryResponse? {
        guard let file = Self.historyDiskDir?.appendingPathComponent("\(userId).json"),
              let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(MemberHistoryResponse.self, from: data)
    }

    private func loadDiskHistoryAsync(userId: String) async -> MemberHistoryResponse? {
        await Task.detached(priority: .userInitiated) {
            Self.loadDiskHistorySync(userId: userId)
        }.value
    }

    private func saveDiskHistory(_ hist: MemberHistoryResponse, userId: String) {
        guard let file = Self.historyDiskDir?.appendingPathComponent("\(userId).json") else { return }
        Task.detached(priority: .utility) {
            guard let data = try? JSONEncoder().encode(hist) else { return }
            try? data.write(to: file, options: .atomic)
        }
    }

    /// Opens a member's page: the map goes to them, and everything the server keeps for them (the
    /// retention period its admin set) loads as journeys. A history seen in the last few minutes
    /// (or cached on disk from a prior session) shows right away and is refreshed behind it.
    func openMemberHistory(_ member: GroupMemberLiveDto, moveCamera: Bool = true) async {
        guard let gid = selectedGroupId else { return }
        if member.sharingVisible, member.userId != currentUser?.id {
            Task { await loadGroupLive(gid, trigger: .member(member.userId)) }
        }
        placesRefreshTask?.cancel()
        journeyPlacesTask?.cancel()
        journeyPlaces = []
        let cached = historyCache[member.userId].flatMap { $0.groupId == gid && Date().timeIntervalSince($0.at) < 600 ? $0 : nil }
        if historyMember?.userId != member.userId { historyMember = member }
        historyResponse = cached?.history
        if historyError != nil { historyError = nil }
        if selectedJourneyId != nil { selectedJourneyId = nil }
        if encounters != nil { encounters = nil }
        if memberEta?.userId != member.userId && memberEta != nil { memberEta = nil }
        if replay.track != nil { replay.load(nil) }
        if centeredOnMe { centeredOnMe = false }
        if centerOnNextFix { centerOnNextFix = false }
        if moveCamera, let loc = member.location {
            cameraTarget = CameraTarget(latitude: loc.latitude, longitude: loc.longitude, zoom: 15.5)
        }
        guard member.sharingVisible else {
            historyResponse = nil
            let first = member.displayName.split(separator: " ").first.map(String.init) ?? member.displayName
            historyError = "\(first) has paused sharing, so their journeys are hidden."
            return
        }
        if cached == nil {
            if let diskCached = await loadDiskHistoryAsync(userId: member.userId),
               historyMember?.userId == member.userId,
               historyResponse == nil {
                historyResponse = diskCached
            }
        }
        if member.userId != currentUser?.id { loadEncounters(groupId: gid, memberId: member.userId) }
        if let cached, Date().timeIntervalSince(cached.at) < 30 { return }

        // Ask for everything: the server clamps it to the days it keeps.
        let iso = ISO8601DateFormatter()
        let to = Date()
        let from = to.addingTimeInterval(TimeInterval(-Self.historyRequestDays * 86400))
        let path = "/api/v1/groups/\(gid)/members/\(member.userId)/history?from=\(iso.string(from: from))&to=\(iso.string(from: to))"
        do {
            let hist: MemberHistoryResponse = try await api.request("GET", path: path)
            historyCache[member.userId] = CachedHistory(groupId: gid, at: Date(), history: hist)
            saveDiskHistory(hist, userId: member.userId)
            guard historyMember?.userId == member.userId else { return }
            let hadHistory = historyResponse != nil
            historyResponse = hist
            historyError = nil
            // Without a live position, show where they last went.
            if member.location == nil && !hadHistory {
                let timeline = hist.timeline ?? []
                if let latest = timeline.last(where: \.isJourney) ?? timeline.last {
                    focusTimelineEntry(latest)
                }
            }
            if hist.placesPending == true {
                refreshPendingPlaces(path: path, memberId: member.userId, groupId: gid)
            }
        } catch {
            // A history already on screen stays; otherwise say why there is none.
            guard historyMember?.userId == member.userId, historyResponse == nil else { return }
            historyError = error.localizedDescription
        }
    }

    /// The server is still naming places: fetch the same window again a few times to fill them in.
    private func refreshPendingPlaces(path: String, memberId: String, groupId: String) {
        placesRefreshTask = Task { [weak self] in
            for _ in 0..<3 {
                try? await Task.sleep(nanoseconds: 6_000_000_000)
                guard let self, !Task.isCancelled, self.historyMember?.userId == memberId else { return }
                guard let fresh: MemberHistoryResponse = try? await self.api.request("GET", path: path) else { continue }
                guard !Task.isCancelled, self.historyMember?.userId == memberId else { return }
                self.historyCache[memberId] = CachedHistory(groupId: groupId, at: Date(), history: fresh)
                self.historyResponse = fresh
                if fresh.placesPending != true { return }
            }
        }
    }
    func closeMemberHistory() {
        placesRefreshTask?.cancel()
        journeyPlacesTask?.cancel()
        encountersTask?.cancel()
        etaTask?.cancel()
        journeyPlaces = []
        historyMember = nil
        historyResponse = nil
        historyError = nil
        selectedJourneyId = nil
        encounters = nil
        replay.load(nil)
    }

    private var encountersTask: Task<Void, Never>?

    /// How often you and the member were together or nearly met; asked again while places are named.
    private func loadEncounters(groupId: String, memberId: String) {
        encountersTask?.cancel()
        encountersTask = Task { [weak self] in
            for _ in 0..<3 {
                // Older servers don't know encounters: the page just doesn't show them.
                guard let self,
                      let stats: EncounterStatsDto = try? await self.api.request("GET", path: "/api/v1/groups/\(groupId)/members/\(memberId)/encounters"),
                      !Task.isCancelled, self.historyMember?.userId == memberId else { return }
                self.encounters = stats
                if stats.placesPending != true { return }
                try? await Task.sleep(nanoseconds: 6_000_000_000)
            }
        }
    }

    private var etaTask: Task<Void, Never>?

    /// Works out how long it takes to get to `member` from where you are, with Apple Maps' live
    /// traffic (the server's router, then a rough guess, if Apple Maps can't route).
    func refreshMemberEta(_ member: GroupMemberLiveDto) {
        guard let meId = currentUser?.id, member.userId != meId,
              let here = effectiveOwnLocation ?? displayMembers.first(where: { $0.userId == meId })?.location,
              let there = member.location else { return }
        let now = Date()
        if let prev = memberEta, prev.userId == member.userId, !prev.estimated, now.timeIntervalSince(prev.at) < 300,
           MemberPresence.distanceMeters(prev.fromLat, prev.fromLng, here.latitude, here.longitude) < 150,
           MemberPresence.distanceMeters(prev.toLat, prev.toLng, there.latitude, there.longitude) < 150 {
            return
        }
        let straight = MemberPresence.distanceMeters(here.latitude, here.longitude, there.latitude, there.longitude)
        let walking = straight < TravelTime.walkUnderM
        func eta(_ seconds: Double, estimated: Bool) -> MemberEta {
            MemberEta(userId: member.userId, seconds: seconds, walking: walking, estimated: estimated,
                      fromLat: here.latitude, fromLng: here.longitude, toLat: there.latitude, toLng: there.longitude, at: now)
        }
        etaTask?.cancel()
        if memberEta?.userId != member.userId || memberEta?.walking != walking {
            memberEta = eta(walking ? TravelTime.walkSeconds(straight) : TravelTime.guessDriveSeconds(straight), estimated: true)
        }
        let from = CLLocationCoordinate2D(latitude: here.latitude, longitude: here.longitude)
        let to = CLLocationCoordinate2D(latitude: there.latitude, longitude: there.longitude)
        etaTask = Task { [weak self] in
            var seconds = await TravelTime.appleETA(from: from, to: to, walking: walking)
            if seconds == nil, !walking, let self {
                let path = "/api/v1/routes/eta?from=\(TravelTime.coords(here.latitude, here.longitude))&to=\(TravelTime.coords(there.latitude, there.longitude))"
                let route: RouteEtaDto? = try? await self.api.request("GET", path: path)
                seconds = route?.durationSec
            }
            guard let self, let seconds, !Task.isCancelled, self.historyMember?.userId == member.userId else { return }
            self.memberEta = eta(seconds, estimated: false)
        }
    }

    /// Picks a journey: the map highlights its path and the list shows only it.
    func selectJourney(_ entry: TimelineEntryDto) {
        selectedJourneyId = entry.startedAt
        replay.load(ReplayTrack.fromSegments(selectedJourneySegments, indexes: selectedJourneySegmentIndexes))
        focusTimelineEntry(entry)
        loadJourneyPlaces(entry)
    }

    /// Back from a journey to the whole range: the map shows everything again.
    func clearSelectedJourney() {
        journeyPlacesTask?.cancel()
        journeyPlaces = []
        selectedJourneyId = nil
        replay.load(nil)
        // Routes hide again, so the map returns to the member rather than to their whole history.
        if let member = historyMember,
           let live = displayMembers.first(where: { $0.userId == member.userId })?.location ?? member.location {
            cameraTarget = CameraTarget(latitude: live.latitude, longitude: live.longitude, zoom: 15.5)
            return
        }
        let points = (historyResponse?.segments ?? []).flatMap { seg in seg.points.map { ($0.latitude, $0.longitude) } }
        if !points.isEmpty {
            let fit = SankaGeoMath.cameraToFit(points)
            cameraTarget = CameraTarget(latitude: fit.latitude, longitude: fit.longitude, zoom: fit.zoom)
        }
    }

    private var journeyPlacesTask: Task<Void, Never>?

    /// Names points along a journey so the replay can say where it is. The server answers from its
    /// cache right away and looks up the rest in the background, so ask again while it is pending.
    private func loadJourneyPlaces(_ entry: TimelineEntryDto) {
        journeyPlacesTask?.cancel()
        journeyPlaces = []
        guard let hist = historyResponse else { return }
        let path = entry.segments
            .filter { hist.segments.indices.contains($0) }
            .flatMap { idx in
                hist.segments[idx].points.map {
                    JourneyPlace(lat: $0.latitude, lng: $0.longitude,
                                 timeMs: Int64((SankaFormatting.parseISO($0.recordedAt)?.timeIntervalSince1970 ?? 0) * 1000), place: nil)
                }
            }
            .sorted { $0.timeMs < $1.timeMs }
        let samples = TimelineLabels.samplePath(path)
        guard !samples.isEmpty else { return }
        let journeyId = entry.startedAt
        journeyPlacesTask = Task { [weak self] in
            var known = samples
            for _ in 0..<8 {
                guard let self, !Task.isCancelled else { return }
                let body = PlaceLookupRequest(points: samples.map { LatLngDto(lat: $0.lat, lng: $0.lng) })
                guard let res: PlaceLookupResponse = try? await self.api.request("POST", path: "/api/v1/places/lookup", body: body),
                      !Task.isCancelled, self.selectedJourneyId == journeyId else { return }
                for i in known.indices {
                    if res.places.indices.contains(i), let place = res.places[i] { known[i].place = place }
                }
                self.journeyPlaces = known
                if !res.pending { return }
                try? await Task.sleep(nanoseconds: 5_000_000_000)
            }
        }
    }

    func toggleBubbleRadius() {
        showBubbleRadius.toggle()
        store.showBubbleRadius = showBubbleRadius
        showBubblesOnMap = true
    }

    /// Frames a whole journey (or a stay) on the map.
    func focusTimelineEntry(_ entry: TimelineEntryDto) {
        guard let hist = historyResponse else { return }
        var points: [(Double, Double)] = [(entry.startLat, entry.startLng), (entry.endLat, entry.endLng)]
        for idx in entry.segments where hist.segments.indices.contains(idx) {
            points += hist.segments[idx].points.map { ($0.latitude, $0.longitude) }
        }
        let fit = SankaGeoMath.cameraToFit(points)
        cameraTarget = CameraTarget(latitude: fit.latitude, longitude: fit.longitude, zoom: fit.zoom)
    }

    // MARK: - Bubble Map Spaces

    private static var bubblesCacheFile: URL? {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?.appendingPathComponent("sanka_bubbles.json")
    }

    private func loadCachedBubblesIfEmpty() {
        guard bubbles.isEmpty, let file = Self.bubblesCacheFile,
              let data = try? Data(contentsOf: file),
              let saved = try? JSONDecoder().decode([BubbleDto].self, from: data) else { return }
        bubbles = saved
    }

    private func persistBubblesCache(_ list: [BubbleDto]) {
        guard let file = Self.bubblesCacheFile,
              let data = try? JSONEncoder().encode(list) else { return }
        try? data.write(to: file, options: .atomic)
    }

    func loadBubbles() async {
        if let res: BubblesListResponse = try? await api.request("GET", path: "/api/v1/bubbles") {
            bubbles = res.bubbles
            persistBubblesCache(res.bubbles)
        }
    }

    func loadBubbleEvents() async {
        if let res: BubbleEventsResponse = try? await api.request("GET", path: "/api/v1/bubbles/events?limit=50") {
            bubbleEvents = res.events
        }
    }

    func startBubbleStudio(lat: Double? = nil, lng: Double? = nil, scope: String? = nil, groupId: String? = nil) {
        let fallback = effectiveOwnLocation ?? liveMembers.compactMap { $0.location }.first
        let cLat = lat ?? fallback?.latitude ?? 14.5995
        let cLng = lng ?? fallback?.longitude ?? 120.9842
        let targetGroup = groupId ?? selectedGroupId
        let effectiveScope = scope ?? (targetGroup != nil ? "group" : "personal")
        bubbleDraft = BubbleDraft(
            active: true,
            editingBubbleId: nil,
            scope: effectiveScope,
            groupId: effectiveScope == "group" ? targetGroup : nil,
            centerLat: cLat,
            centerLng: cLng
        )
        cameraTarget = CameraTarget(latitude: cLat, longitude: cLng, zoom: 15.0)
    }

    func editBubble(_ bubble: BubbleDto) {
        bubbleDraft = BubbleDraft(
            active: true,
            editingBubbleId: bubble.id,
            name: bubble.name,
            scope: bubble.scope,
            groupId: bubble.groupId,
            icon: bubble.icon,
            color: bubble.color,
            centerLat: bubble.centerLat,
            centerLng: bubble.centerLng,
            radiusM: bubble.radiusM,
            triggerOnEnter: bubble.triggerOnEnter,
            triggerOnExit: bubble.triggerOnExit,
            canChangeSharing: bubble.ownerUserId == currentUser?.id
        )
        cameraTarget = CameraTarget(latitude: bubble.centerLat, longitude: bubble.centerLng, zoom: 15.2)
    }

    func saveBubbleDraft() async {
        let name = bubbleDraft.name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else {
            errorMessage = "Please give your place alert a name"
            return
        }
        do {
            if let editId = bubbleDraft.editingBubbleId {
                struct PatchReq: Encodable {
                    /// Who sees it ("personal" or "group"); left out unless the owner edits it.
                    let scope: String?
                    let group_id: String?
                    let name, icon, color: String
                    let center_lat, center_lng, radius_m: Double
                    let trigger_on_enter, trigger_on_exit: Bool
                }
                let updated: BubbleDto = try await api.request(
                    "PATCH", path: "/api/v1/bubbles/\(editId)",
                    body: PatchReq(
                        scope: bubbleDraft.canChangeSharing ? bubbleDraft.scope : nil,
                        group_id: bubbleDraft.canChangeSharing && bubbleDraft.scope == "group" ? bubbleDraft.groupId : nil,
                        name: name,
                        icon: bubbleDraft.icon,
                        color: bubbleDraft.color,
                        center_lat: bubbleDraft.centerLat,
                        center_lng: bubbleDraft.centerLng,
                        radius_m: bubbleDraft.radiusM,
                        trigger_on_enter: bubbleDraft.triggerOnEnter,
                        trigger_on_exit: bubbleDraft.triggerOnExit
                    )
                )
                bubbleDraft = BubbleDraft(active: false)
                if let idx = bubbles.firstIndex(where: { $0.id == updated.id }) {
                    bubbles[idx] = updated
                } else {
                    bubbles.insert(updated, at: 0)
                }
                persistBubblesCache(bubbles)
                bannerMessage = "Place alert '\(updated.name)' updated"
            } else {
                struct CreateReq: Encodable {
                    let scope: String; let group_id: String?; let name, icon, color: String
                    let center_lat, center_lng, radius_m: Double
                    let trigger_on_enter, trigger_on_exit: Bool
                }
                let created: BubbleDto = try await api.request(
                    "POST", path: "/api/v1/bubbles",
                    body: CreateReq(
                        scope: bubbleDraft.scope,
                        group_id: bubbleDraft.scope == "group" ? (bubbleDraft.groupId ?? selectedGroupId) : nil,
                        name: name,
                        icon: bubbleDraft.icon,
                        color: bubbleDraft.color,
                        center_lat: bubbleDraft.centerLat,
                        center_lng: bubbleDraft.centerLng,
                        radius_m: bubbleDraft.radiusM,
                        trigger_on_enter: bubbleDraft.triggerOnEnter,
                        trigger_on_exit: bubbleDraft.triggerOnExit
                    )
                )
                bubbleDraft = BubbleDraft(active: false)
                bubbles.insert(created, at: 0)
                persistBubblesCache(bubbles)
                bannerMessage = "Place alert '\(created.name)' created"
                maybePromptNotificationsForPlaceAlert(placeName: created.name)
            }
        } catch SankaAPIError.upgradeRequired(let msg) {
            errorMessage = msg
            if billingEnabled { showPaywall = true }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func deleteBubble(_ id: String) async {
        let before = bubbles
        bubbles.removeAll { $0.id == id }
        persistBubblesCache(bubbles)
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/bubbles/\(id)")
            bannerMessage = "Bubble deleted"
        } catch {
            bubbles = before
            persistBubblesCache(before)
            errorMessage = error.localizedDescription
        }
    }

    func toggleBubbleMute(_ bubble: BubbleDto) async {
        struct Req: Encodable { let notify_on_enter, notify_on_exit, muted: Bool }
        try? await api.requestVoid(
            "PUT", path: "/api/v1/bubbles/\(bubble.id)/subscription",
            body: Req(notify_on_enter: bubble.triggerOnEnter, notify_on_exit: bubble.triggerOnExit, muted: !bubble.muted)
        )
        await loadBubbles()
    }

    // MARK: - Admin Console (Zero Location Access)

    func loadAdminData() async {
        guard currentUser?.role == "admin" else { return }
        async let ovReq: AdminOverviewResponse? = try? api.request("GET", path: "/api/v1/admin/overview")
        async let invReq: AdminInvitesListResponse? = try? api.request("GET", path: "/api/v1/admin/invites")
        async let usrReq: AdminUsersListResponse? = try? api.request("GET", path: "/api/v1/admin/users")
        async let logReq: AdminLogsResponse? = try? api.request("GET", path: "/api/v1/admin/logs?limit=60")
        async let fakeReq: AdminFakeLocationDto? = try? api.request("GET", path: "/api/v1/admin/my-location")
        let (ov, inv, usr, log, fake) = await (ovReq, invReq, usrReq, logReq, fakeReq)
        if let ov { adminOverview = ov }
        if let inv { adminInvites = inv.invites }
        if let usr { adminUsers = usr.users }
        if let log { adminLogs = log.logs }
        if let fake { adminFakeLocation = fake }
    }

    func startFakeLocationPicker(lat: Double? = nil, lng: Double? = nil) {
        guard currentUser?.role == "admin" else { return }
        let saved = adminFakeLocation
        let fallback = effectiveOwnLocation ?? liveMembers.compactMap { $0.location }.first
        let cLat = lat ?? (saved?.hasSavedCoordinates == true ? saved?.latitude : nil) ?? fallback?.latitude ?? 14.5995
        let cLng = lng ?? (saved?.hasSavedCoordinates == true ? saved?.longitude : nil) ?? fallback?.longitude ?? 120.9842
        let draft = FakeLocationDraft(
            active: true,
            latitude: cLat,
            longitude: cLng,
            activityType: (saved?.activityType.isEmpty == false ? saved?.activityType : nil) ?? "stationary",
            label: saved?.label ?? "",
            durationMinutes: 0
        )
        cameraTarget = CameraTarget(latitude: cLat, longitude: cLng, zoom: 15.2)
        if showAdminConsole {
            showAdminConsole = false
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 280_000_000)
                self.fakeLocationDraft = draft
            }
        } else {
            fakeLocationDraft = draft
        }
    }

    func saveFakeLocation() async {
        guard currentUser?.role == "admin" else { return }
        struct Req: Encodable {
            let enabled: Bool
            let latitude: Double
            let longitude: Double
            let activity_type: String
            let label: String
            let duration_minutes: Int?
        }
        let d = fakeLocationDraft
        do {
            let saved: AdminFakeLocationDto = try await api.request(
                "PUT",
                path: "/api/v1/admin/my-location",
                body: Req(
                    enabled: true,
                    latitude: d.latitude,
                    longitude: d.longitude,
                    activity_type: d.activityType,
                    label: d.label.trimmingCharacters(in: .whitespacesAndNewlines),
                    duration_minutes: d.durationMinutes > 0 ? d.durationMinutes : nil
                )
            )
            adminFakeLocation = saved
            fakeLocationDraft.active = false
            cameraTarget = CameraTarget(latitude: saved.latitude, longitude: saved.longitude, zoom: 15.4)
            bannerMessage = "Fake location active"
            await refreshLiveNow()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func reEnableLastFakeLocation() async {
        guard currentUser?.role == "admin", let saved = adminFakeLocation, saved.hasSavedCoordinates else {
            startFakeLocationPicker()
            return
        }
        fakeLocationDraft = FakeLocationDraft(
            active: false,
            latitude: saved.latitude,
            longitude: saved.longitude,
            activityType: saved.activityType.isEmpty ? "stationary" : saved.activityType,
            label: saved.label ?? "",
            durationMinutes: 0
        )
        await saveFakeLocation()
    }

    func disableFakeLocation() async {
        guard currentUser?.role == "admin" else { return }
        do {
            let res: AdminFakeLocationDto = try await api.request("DELETE", path: "/api/v1/admin/my-location")
            adminFakeLocation = res
            fakeLocationDraft.active = false
            bannerMessage = "Fake location turned off"
            locationTracker.requestOneShotFix()
            await refreshLiveNow()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// Searches places, landmarks, and addresses by name using Apple Maps first, with backend fallback.
    func searchPlaces(query: String, biasLat: Double? = nil, biasLng: Double? = nil) async -> [PlaceSearchResultDto] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 2 else { return [] }

        let req = MKLocalSearch.Request()
        req.naturalLanguageQuery = trimmed
        if let lat = biasLat, let lng = biasLng {
            req.region = MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: lat, longitude: lng),
                latitudinalMeters: 60_000,
                longitudinalMeters: 60_000
            )
        }
        if let response = try? await MKLocalSearch(request: req).start(), !response.mapItems.isEmpty {
            let mapped: [PlaceSearchResultDto] = response.mapItems.prefix(6).compactMap { item in
                let coord = item.placemark.coordinate
                guard coord.latitude.isFinite, coord.longitude.isFinite else { return nil }
                let rawName = item.name?.trimmingCharacters(in: .whitespacesAndNewlines)
                let fallbackName = item.placemark.locality ?? item.placemark.name
                guard let name = (rawName?.isEmpty == false ? rawName : fallbackName), !name.isEmpty else { return nil }
                let parts = [
                    item.placemark.thoroughfare,
                    item.placemark.subLocality,
                    item.placemark.locality,
                    item.placemark.administrativeArea
                ]
                .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty && $0.caseInsensitiveCompare(name) != .orderedSame }
                var unique: [String] = []
                for p in parts where !unique.contains(where: { $0.caseInsensitiveCompare(p) == .orderedSame }) {
                    unique.append(p)
                }
                return PlaceSearchResultDto(
                    name: name,
                    subtitle: unique.isEmpty ? nil : unique.joined(separator: ", "),
                    latitude: coord.latitude,
                    longitude: coord.longitude
                )
            }
            if !mapped.isEmpty { return mapped }
        }

        guard let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) else { return [] }
        var path = "/api/v1/places/search?q=\(encoded)&limit=6"
        if let lat = biasLat, let lng = biasLng {
            path += String(format: "&lat=%.5f&lng=%.5f", lat, lng)
        }
        if let res: PlaceSearchResponse = try? await api.request("GET", path: path) {
            return res.results
        }
        return []
    }

    func adminSetDisplayName(id: String, displayName: String) async {
        struct Req: Encodable { let display_name: String }
        do {
            let _: AdminUserDto = try await api.request("PATCH", path: "/api/v1/admin/users/\(id)", body: Req(display_name: displayName.trimmingCharacters(in: .whitespacesAndNewlines)))
            bannerMessage = "Display name updated"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func adminCreateUser(username: String, displayName: String, password: String, role: String) async {
        struct Req: Encodable { let username, display_name, password, role: String }
        do {
            let _: AdminUserDto = try await api.request(
                "POST", path: "/api/v1/admin/users",
                body: Req(username: username.trimmingCharacters(in: .whitespacesAndNewlines), display_name: displayName.trimmingCharacters(in: .whitespacesAndNewlines), password: password, role: role)
            )
            bannerMessage = "User @\(username.trimmingCharacters(in: .whitespacesAndNewlines)) created"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func adminSetUserRole(id: String, role: String) async {
        struct Req: Encodable { let role: String }
        do {
            let _: AdminUserDto = try await api.request("PATCH", path: "/api/v1/admin/users/\(id)", body: Req(role: role))
            bannerMessage = role == "admin" ? "Promoted to Admin" : "Changed to Member"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func adminResetPassword(id: String, password: String) async {
        struct Req: Encodable { let password: String }
        do {
            try await api.requestVoid("POST", path: "/api/v1/admin/users/\(id)/password", body: Req(password: password))
            bannerMessage = "Password reset; active sessions signed out"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func adminSetSubscription(id: String, tier: String, durationDays: Int) async {
        struct Req: Encodable { let tier: String; let duration_days: Int }
        do {
            let _: EntitlementsDto = try await api.request("POST", path: "/api/v1/admin/users/\(id)/subscription", body: Req(tier: tier, duration_days: durationDays))
            bannerMessage = tier == "free" ? "Manual plan revoked" : "Plan updated"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func adminDeleteUser(id: String) async {
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/admin/users/\(id)")
            bannerMessage = "User deleted"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func adminUpdateSettings(allowPasswordSignup: Bool? = nil, allowUsernameChange: Bool? = nil, auditLogRetentionDays: Int? = nil) async {
        struct Req: Encodable {
            let allow_password_signup: Bool?
            let allow_username_change: Bool?
            let audit_log_retention_days: Int?
        }
        do {
            try await api.requestVoid("PATCH", path: "/api/v1/admin/settings", body: Req(
                allow_password_signup: allowPasswordSignup,
                allow_username_change: allowUsernameChange,
                audit_log_retention_days: auditLogRetentionDays
            ))
            bannerMessage = "Server setting updated"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func adminClearLogs() async {
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/admin/logs")
            bannerMessage = "Activity logs cleared"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func createAdminInvite(label: String, ttlHours: Int) async {
        struct Req: Encodable { let label: String; let ttl_hours, max_uses: Int }
        do {
            let inv: AdminInviteDto = try await api.request("POST", path: "/api/v1/admin/invites", body: Req(label: label, ttl_hours: ttlHours, max_uses: 1))
            latestCreatedInvite = inv
            bannerMessage = "User creation link generated"
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func revokeAdminInvite(_ id: String) async {
        do {
            try await api.requestVoid("POST", path: "/api/v1/admin/invites/\(id)/revoke")
            await loadAdminData()
            bannerMessage = "Invite link revoked"
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func deleteAdminInvite(_ id: String) async {
        let before = adminInvites
        withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) {
            adminInvites.removeAll { $0.id == id }
        }
        do {
            try await api.requestVoid("DELETE", path: "/api/v1/admin/invites/\(id)")
            if latestCreatedInvite?.id == id { latestCreatedInvite = nil }
            bannerMessage = "Invite deleted"
        } catch {
            adminInvites = before
            errorMessage = error.localizedDescription
        }
    }

    /// onlyInactive removes used, expired and revoked links; otherwise every link is deleted.
    func clearAdminInvites(onlyInactive: Bool) async {
        do {
            let res: ClearInvitesResponse = try await api.request("DELETE", path: "/api/v1/admin/invites?scope=\(onlyInactive ? "inactive" : "all")")
            bannerMessage = res.deleted == 0 ? "Nothing to clear" : "Cleared \(res.deleted) invite\(res.deleted == 1 ? "" : "s")"
            if !onlyInactive { latestCreatedInvite = nil }
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    // MARK: - Inbox & Chat

    func openChat(_ threadId: String) {
        if activeTab == .map {
            closeMemberHistory()
            mapImmersive = false
        }
        inboxSegment = .chats
        activeChatThreadId = threadId
        activeTab = .inbox
    }

    func removeChat(_ threadId: String) async {
        let isGroup = inbox.thread(threadId)?.isGroup == true
        if let err = await inbox.clearThread(threadId) {
            errorMessage = err
        } else {
            bannerMessage = isGroup ? "Chat history cleared" : "Conversation removed"
        }
    }

    func openChatWith(userId: String) async {
        guard userId != currentUser?.id else { return }
        do {
            let t = try await inbox.openThread(with: userId)
            openChat(t.id)
        } catch is CancellationError {
            return
        } catch {
            errorMessage = "Couldn’t open chat: \(error.localizedDescription)"
        }
    }

    func openGroupChat(groupId: String) async {
        do {
            let t = try await inbox.openGroupThread(groupId)
            openChat(t.id)
        } catch is CancellationError {
            return
        } catch {
            errorMessage = "Couldn’t open group chat: \(error.localizedDescription)"
            await inbox.refreshThreads(quiet: true)
        }
    }

    func handleNotificationRoute(_ route: SankaNotificationManager.Route) {
        guard isAuthenticated else { return }
        switch route {
        case .chat(let threadId):
            openChat(threadId)
            Task { await inbox.refreshThreads(quiet: true) }
        case .inbox:
            inboxSegment = .alerts
            activeTab = .inbox
            activeChatThreadId = nil
            Task { await inbox.refreshNotifications() }
        }
    }

    func respondInviteFromInbox(inviteId: String, accept: Bool) async {
        struct Req: Encodable { let accept: Bool; let sharing_enabled: Bool }
        let groupName = incomingGroupInvites.first(where: { $0.id == inviteId })?.groupName
        do {
            try await api.requestVoid("POST", path: "/api/v1/group-invites/\(inviteId)/respond", body: Req(accept: accept, sharing_enabled: true))
            inbox.resolveInviteNotification(inviteId: inviteId, status: accept ? "accepted" : "declined")
            await loadIncomingGroupInvites()
            await loadGroups()
            errorMessage = nil
            bannerMessage = accept ? "Joined private group" : "Invitation declined"
            if accept {
                requestStartSharing(groupName: groupName)
            }
        } catch {
            let msg = error.localizedDescription
            if msg.localizedCaseInsensitiveContains("not found") || msg.localizedCaseInsensitiveContains("expired") {
                inbox.resolveInviteNotification(inviteId: inviteId, status: "expired")
            }
            errorMessage = msg
        }
    }

    func setUserActive(id: String, active: Bool) async {
        struct Req: Encodable { let is_active: Bool }
        do {
            let _: AdminUserDto = try await api.request("PATCH", path: "/api/v1/admin/users/\(id)", body: Req(is_active: active))
            await loadAdminData()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

/// Keeps the app awake until a short piece of work (a location wake or upload) finishes in the
/// background. Thread-safe so UIKit's expiration callback can run from any queue without trapping.
final class BackgroundWork: @unchecked Sendable {
    private let lock = NSLock()
    private var id: UIBackgroundTaskIdentifier = .invalid

    init(name: String, maxSeconds: TimeInterval? = nil) {
        let start = { [weak self] in
            guard let self else { return }
            let taskId = UIApplication.shared.beginBackgroundTask(withName: name) { [weak self] in
                self?.end()
            }
            self.lock.lock()
            if self.id == .invalid {
                self.id = taskId
                self.lock.unlock()
            } else {
                self.lock.unlock()
                if taskId != .invalid {
                    UIApplication.shared.endBackgroundTask(taskId)
                }
            }
        }
        if Thread.isMainThread {
            start()
        } else {
            DispatchQueue.main.sync(execute: start)
        }
        if let maxSeconds, maxSeconds > 0 {
            DispatchQueue.main.asyncAfter(deadline: .now() + maxSeconds) { [weak self] in
                self?.end()
            }
        }
    }

    func end() {
        lock.lock()
        let taskId = id
        id = .invalid
        lock.unlock()
        guard taskId != .invalid else { return }
        if Thread.isMainThread {
            UIApplication.shared.endBackgroundTask(taskId)
        } else {
            DispatchQueue.main.async {
                UIApplication.shared.endBackgroundTask(taskId)
            }
        }
    }
}
