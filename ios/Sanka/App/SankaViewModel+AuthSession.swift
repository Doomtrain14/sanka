import CoreLocation
import Foundation
import SwiftUI
import UIKit

extension SankaViewModel {
    func checkServer(_ rawURL: String) async {
        let effectiveRaw = SankaFeatureFlags.allowSelfHostedServer ? rawURL : Self.defaultCloudURL
        let norm = SankaAPIClient.normalizeServerURL(effectiveRaw)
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

    func completeLogin(_ pair: TokenPairResponse) {
        if currentUser?.id != pair.user.id && allowLocationRequests { clearLocationRequests() }
        store.saveTokens(access: pair.accessToken, refresh: pair.refreshToken)
        store.saveUser(pair.user)
        currentUser = pair.user
        isAuthenticated = true
        ownDevice = deviceMonitor.collect(deviceID: store.deviceID, authStatus: locationTracker.authorizationStatus)
        serverInitialized = true
        setupWizardInitialStep = 0
        // Show the non-blocking 4-slide Quick Tour on first sign-in for this account (all login methods).
        showSetupWizard = !store.hasCompletedSetupWizard(for: pair.user.id)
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
    func restoreLockedSessionIfNeeded() {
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

    func backgroundMovingChanged(_ moving: Bool) {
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
            bannerMessage = "Sanka Pro applied to group!"
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func loadSafetyAlertPrefs() async {
        if let prefs: SafetyAlertPrefsDto = try? await api.request("GET", path: "/api/v1/me/safety-alerts") {
            safetyAlertPrefs = prefs
        }
    }

    func updateSafetyAlertPrefs(_ prefs: SafetyAlertPrefsDto) async {
        let prev = safetyAlertPrefs
        safetyAlertPrefs = prefs
        do {
            let saved: SafetyAlertPrefsDto = try await api.request("PUT", path: "/api/v1/me/safety-alerts", body: prefs)
            safetyAlertPrefs = saved
        } catch SankaAPIError.upgradeRequired(let msg) {
            safetyAlertPrefs = prev
            let tier: SankaPaidTier = msg.localizedCaseInsensitiveContains("Sanka Pro") ? .pro : .plus
            presentPaywall(for: msg, preferred: tier)
        } catch {
            safetyAlertPrefs = prev
            errorMessage = error.localizedDescription
        }
    }

    func triggerSOS(groupId: String? = nil, message: String = "") async -> Bool {
        guard !sendingSOS else { return false }
        sendingSOS = true
        defer { sendingSOS = false }
        struct Req: Encodable {
            let group_id: String
            let latitude: Double?
            let longitude: Double?
            let message: String
        }
        let loc = effectiveOwnLocation ?? ownLocation
        do {
            let ev: SOSEventDto = try await api.request(
                "POST",
                path: "/api/v1/sos",
                body: Req(
                    group_id: groupId ?? "",
                    latitude: loc?.latitude,
                    longitude: loc?.longitude,
                    message: message.trimmingCharacters(in: .whitespacesAndNewlines)
                )
            )
            let kind = ev.priority ? "Priority SOS" : "SOS"
            bannerMessage = ev.notifiedCount > 0
                ? "\(kind) sent to \(ev.notifiedCount) member\(ev.notifiedCount == 1 ? "" : "s")"
                : "\(kind) recorded (no other group members to notify)"
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    /// The server rejected this device's session (revoked, expired, or account disabled): ask to sign in again.
    func endExpiredSession(reason: String? = nil) {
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

    func clearLocalSession() {
        clearLocationRequests()
        selectedGroupId = nil
        ws.disconnect()
        historyCache.removeAll()
        if let dir = Self.historyDiskDir { try? FileManager.default.removeItem(at: dir) }
        if let file = Self.bubblesCacheFile { try? FileManager.default.removeItem(at: file) }
        inbox.reset()
        activeChatThreadId = nil
        showAdminConsole = false
        store.clearSession()
        serverChecked = false
        isAuthenticated = false
        currentUser = nil
        entitlements = nil
        showPaywall = false
        paywallFeaturePrompt = nil
        safetyAlertPrefs = .defaults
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
        async let safetyTask: Void = loadSafetyAlertPrefs()
        async let grpTask: Void = loadGroups()
        async let invTask: Void = loadIncomingGroupInvites()
        async let bubTask: Void = loadBubbles()
        async let evTask: Void = loadBubbleEvents()
        async let devTask: Void = pushDeviceStatus()
        inbox.catchUp(postAlerts: false)
        locationTracker.requestOneShotFix()
        _ = await (meTask, entTask, safetyTask, grpTask, invTask, bubTask, evTask, devTask)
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

}
