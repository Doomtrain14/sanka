import CoreLocation
import Foundation
import MapKit
import SwiftUI

extension SankaViewModel {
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
