import Foundation
import SwiftUI

extension SankaViewModel {
    // MARK: - Admin Console (Zero Location Access)

    func loadAdminData() async {
        guard currentUser?.role == "admin" else { return }
        async let ovReq: AdminOverviewResponse? = try? api.request("GET", path: "/api/v1/admin/overview")
        async let invReq: AdminInvitesListResponse? = try? api.request("GET", path: "/api/v1/admin/invites")
        async let usrReq: AdminUsersListResponse? = try? api.request("GET", path: "/api/v1/admin/users")
        async let logReq: AdminLogsResponse? = try? api.request("GET", path: "/api/v1/admin/logs?limit=60")
        let (ov, inv, usr, log) = await (ovReq, invReq, usrReq, logReq)
        if let ov { adminOverview = ov }
        if let inv { adminInvites = inv.invites }
        if let usr { adminUsers = usr.users }
        if let log { adminLogs = log.logs }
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
