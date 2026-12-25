import CoreLocation
import Foundation
import Security
import UIKit

enum MemberRefreshTrigger {
    case map, manual, member(String)

    var memberID: String? {
        if case .member(let id) = self { return id }
        return nil
    }

    var body: [String: String] {
        switch self {
        case .map: return ["trigger": "map"]
        case .manual: return ["trigger": "manual"]
        case .member(let id): return ["trigger": "member", "member_id": id]
        }
    }

    func needsReport(_ member: GroupMemberLiveDto, viewer: String, now: Date) -> Bool {
        guard member.sharingVisible, member.userId != viewer,
              let device = member.device, device.locationPermission == "always",
              ["ios", "ipados", "iphone os", "android"].contains(device.osName.lowercased()) else { return false }
        if let memberID, memberID != member.userId { return false }
        guard let recorded = SankaFormatting.parseISO(member.location?.recordedAt) else { return true }
        if case .map = self { return now.timeIntervalSince(recorded) >= 120 }
        return now.timeIntervalSince(recorded) >= 30
    }
}

struct MemberCheck {
    static let stillTryingAfter: TimeInterval = 8
    static let spinnerTimeout: TimeInterval = 15
    static let autoMapCheckCooldown: TimeInterval = 90

    let batch: UUID
    let baseline: Date
    var batteryBaseline: Date? = nil
    var expiresAt: Date = .distantFuture
    let deviceID: String
    let memberOnly: Bool

    func isPending(for member: GroupMemberLiveDto, now: Date = Date()) -> Bool {
        guard now < expiresAt,
              member.sharingVisible, member.device?.deviceId == deviceID,
              member.device?.locationPermission == "always" else { return false }
        let locAt = SankaFormatting.parseISO(member.location?.recordedAt) ?? .distantPast
        if locAt > baseline { return false }
        if let batteryBaseline,
           let battAt = SankaFormatting.parseISO(member.device?.batteryRecordedAt),
           battAt > batteryBaseline {
            return false
        }
        return true
    }

    func didReceiveUpdate(for member: GroupMemberLiveDto) -> Bool {
        let locAt = SankaFormatting.parseISO(member.location?.recordedAt) ?? .distantPast
        if locAt > baseline { return true }
        if let batteryBaseline,
           let battAt = SankaFormatting.parseISO(member.device?.batteryRecordedAt),
           battAt > batteryBaseline {
            return true
        }
        return false
    }
}

extension SankaViewModel {
    func checkMembers(in group: String, trigger: MemberRefreshTrigger, viewer: String) async {
        guard activeTab == .map, UIApplication.shared.applicationState == .active, !showSetupWizard else { return }
        if let id = trigger.memberID, historyMember?.userId != id { return }
        let now = Date()
        updateMemberChecks(now: now)
        let isAutoMap: Bool = {
            if case .map = trigger { return true }
            return false
        }()
        let batch = UUID()
        var checks = checkingMembers
        for member in liveMembers where checks[member.userId] == nil && trigger.needsReport(member, viewer: viewer, now: now) {
            guard let device = member.device else { continue }
            if isAutoMap, let prev = lastAutoCheckAt[member.userId],
               now.timeIntervalSince(prev) < MemberCheck.autoMapCheckCooldown {
                continue
            }
            if isAutoMap { lastAutoCheckAt[member.userId] = now }
            timedOutMemberChecks.remove(member.userId)
            let locBaseline = SankaFormatting.parseISO(member.location?.recordedAt) ?? .distantPast
            let battBaseline = SankaFormatting.parseISO(device.batteryRecordedAt)
                ?? SankaFormatting.parseISO(device.updatedAt)
                ?? now
            checks[member.userId] = MemberCheck(
                batch: batch,
                baseline: locBaseline,
                batteryBaseline: battBaseline,
                expiresAt: now.addingTimeInterval(MemberCheck.spinnerTimeout),
                deviceID: device.deviceId,
                memberOnly: trigger.memberID != nil
            )
        }
        guard checks.count > checkingMembers.count else { return }
        checkingMembers = checks

        // Guaranteed wall-clock cleanup at 15 s so any silent timeout surfaces a clear reason + Retry.
        Task { [weak self] in
            for _ in 0..<16 {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard let self else { return }
                self.updateMemberChecks()
                if !self.checkingMembers.values.contains(where: { $0.batch == batch }) { return }
            }
            self?.endMemberCheck(batch, markTimedOut: true)
        }

        do {
            try await api.requestVoid("POST", path: "/api/v1/groups/\(group)/refresh", body: trigger.body)
            // Quiet follow-up reads pick up fixes even if APNs coalesced a silent wake or a realtime
            // event was missed; the staged UI transitions to error + Retry at MemberCheck.spinnerTimeout (15 s).
            for delaySec in [4, 10, 18, 30] {
                Task { [weak self] in
                    try? await Task.sleep(nanoseconds: UInt64(delaySec) * 1_000_000_000)
                    guard let self, self.selectedGroupId == group, UIApplication.shared.applicationState == .active else { return }
                    await self.loadGroupLive(group)
                }
            }
        } catch {
            guard !Task.isCancelled, checkingMembers.values.contains(where: { $0.batch == batch }) else { return }
            endMemberCheck(batch, markTimedOut: true)
            if !isAutoMap {
                errorMessage = "Could not request an update. Showing last known reports."
            }
        }
    }

    func retryMemberCheck(_ member: GroupMemberLiveDto) {
        guard let gid = selectedGroupId else { return }
        timedOutMemberChecks.remove(member.userId)
        lastAutoCheckAt[member.userId] = nil
        Task { await loadGroupLive(gid, trigger: .member(member.userId)) }
    }

    func updateMemberChecks(now: Date = Date()) {
        guard !checkingMembers.isEmpty || !timedOutMemberChecks.isEmpty else { return }
        var remaining: [String: MemberCheck] = [:]
        for (id, check) in checkingMembers {
            guard let member = liveMembers.first(where: { $0.userId == id }) else { continue }
            if check.didReceiveUpdate(for: member) {
                timedOutMemberChecks.remove(id)
                continue
            }
            if check.isPending(for: member, now: now) {
                remaining[id] = check
            } else if now >= check.expiresAt {
                timedOutMemberChecks.insert(id)
            }
        }
        checkingMembers = remaining
    }

    private func endMemberCheck(_ batch: UUID, markTimedOut: Bool = false) {
        guard checkingMembers.values.contains(where: { $0.batch == batch }) else { return }
        if markTimedOut {
            for (id, check) in checkingMembers where check.batch == batch {
                if let member = liveMembers.first(where: { $0.userId == id }), !check.didReceiveUpdate(for: member) {
                    timedOutMemberChecks.insert(id)
                }
            }
        }
        checkingMembers = checkingMembers.filter { $0.value.batch != batch }
    }

    var canAnswerLocationRequests: Bool {
        isAuthenticated && trackingEnabled && liveBackground && locationAuthStatus == .authorizedAlways &&
            !preciseLocationOff && serverURL.hasPrefix("https://")
    }

    func restoreLocationRequests() {
        guard !store.pendingLocationOptOut && !store.locationRequestsOptedOut else {
            clearLocationRequests()
            return
        }
        do {
            guard let registration = try RefreshRegistration.load() else {
                ensureDefaultLocationRequestsIfEligible()
                return
            }
            guard isAuthenticated, registration.server == serverURL, registration.userID == currentUser?.id,
                  registration.deviceID == store.deviceID else {
                clearLocationRequests()
                ensureDefaultLocationRequestsIfEligible()
                return
            }
            guard canAnswerLocationRequests else {
                suspendLocationRequestsForPermissions()
                return
            }
            allowLocationRequests = true
            if #available(iOS 18, *), RefreshRegistration.group != nil {
                locationPushSession = CLServiceSession(authorization: .always)
            }
        } catch {
            errorMessage = "Could not read location request settings."
        }
    }

    func ensureDefaultLocationRequestsIfEligible() {
        guard canAnswerLocationRequests,
              !allowLocationRequests,
              !store.locationRequestsOptedOut,
              let userID = currentUser?.id else { return }
        var bytes = [UInt8](repeating: 0, count: 32)
        guard SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) == errSecSuccess else { return }
        do {
            let credential = bytes.map { String(format: "%02x", $0) }.joined()
            try RefreshRegistration(server: serverURL, userID: userID, deviceID: store.deviceID, credential: credential).save()
            store.pendingLocationOptOut = false
            allowLocationRequests = true
            registerLocationRequests(userInitiated: false)
        } catch {
            clearLocationRequests()
        }
    }

    func suspendLocationRequestsForPermissions() {
        store.pendingLocationOptOut = true
        clearLocationRequests()
        unregisterLocationRequests()
    }

    func clearLocationRequests() {
        allowLocationRequests = false
        registrationTask?.cancel()
        registrationTask = nil
        registrationTaskID = nil
        responseTask?.cancel()
        locationPushSession = nil
        if RefreshRegistration.group != nil { locationPushManager.stopMonitoringLocationPushes() }
        do {
            try RefreshRegistration.clear()
        } catch {
            errorMessage = "Could not clear location request settings."
        }
    }

    func setLocationRequests(_ enabled: Bool) {
        if !enabled {
            store.locationRequestsOptedOut = true
            store.pendingLocationOptOut = true
            clearLocationRequests()
            unregisterLocationRequests()
            return
        }
        guard canAnswerLocationRequests, let userID = currentUser?.id else {
            errorMessage = "Location requests need HTTPS, live background tracking and Always with Precise Location."
            return
        }
        var bytes = [UInt8](repeating: 0, count: 32)
        guard SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) == errSecSuccess else {
            errorMessage = "Could not create a location request credential."
            return
        }
        do {
            let credential = bytes.map { String(format: "%02x", $0) }.joined()
            try RefreshRegistration(server: serverURL, userID: userID, deviceID: store.deviceID, credential: credential).save()
            store.locationRequestsOptedOut = false
            store.pendingLocationOptOut = false
            allowLocationRequests = true
            registerLocationRequests(userInitiated: true)
        } catch {
            clearLocationRequests()
            errorMessage = "Could not save location request settings."
        }
    }

    func unregisterLocationRequests() {
        guard isAuthenticated, !allowLocationRequests, store.pendingLocationOptOut else { return }
        let device = store.deviceID
        registrationTask?.cancel()
        let token = UUID()
        registrationTaskID = token
        registrationTask = Task {
            defer {
                if registrationTaskID == token {
                    registrationTask = nil
                    registrationTaskID = nil
                }
            }
            do {
                try Task.checkCancellation()
                try await api.requestVoid("DELETE", path: "/api/v1/me/location-refresh", body: ["device_id": device])
                if !Task.isCancelled { store.pendingLocationOptOut = false }
            } catch {
                if !Task.isCancelled { errorMessage = "Requests disabled on this phone. Sanka will retry removing the server registration." }
            }
        }
    }

    func registerLocationRequests(userInitiated: Bool = false) {
        guard canAnswerLocationRequests, allowLocationRequests else { return }
        if !userInitiated && registrationTask != nil { return }
        if userInitiated {
            registrationTask?.cancel()
        }
        let token = UUID()
        registrationTaskID = token
        registrationTask = Task {
            defer {
                if registrationTaskID == token {
                    registrationTask = nil
                    registrationTaskID = nil
                }
            }
            do {
                try Task.checkCancellation()
                guard let registration = try RefreshRegistration.load(), registration.server == serverURL,
                      registration.userID == currentUser?.id, registration.deviceID == store.deviceID else {
                    clearLocationRequests()
                    return
                }
                var body = ["device_id": registration.deviceID, "credential": registration.credential]
                if RefreshRegistration.group != nil {
                    if #available(iOS 18, *), locationPushSession == nil {
                        locationPushSession = CLServiceSession(authorization: .always)
                    }
                    do {
                        let pushToken = try await locationPushManager.startMonitoringLocationPushes()
                        body["location_token"] = pushToken.map { String(format: "%02x", $0) }.joined()
                    } catch {
                        if !Task.isCancelled && userInitiated {
                            bannerMessage = "Location push unavailable. Requests require a live connection."
                        } else if !Task.isCancelled {
                            NSLog("Location push unavailable during registration: %@", error.localizedDescription)
                        }
                    }
                }
                try Task.checkCancellation()
                guard allowLocationRequests, canAnswerLocationRequests, try RefreshRegistration.load() == registration else { return }
                do {
                    try await api.requestVoid("PUT", path: "/api/v1/me/location-refresh", body: body, waitForConnectivity: true)
                } catch SankaAPIError.serverError(404, let msg) {
                    throw SankaAPIError.serverError(404, msg)
                } catch is CancellationError {
                    return
                } catch let urlErr as URLError where urlErr.code == .cancelled {
                    return
                } catch {
                    try Task.checkCancellation()
                    try await Task.sleep(for: .seconds(2))
                    try Task.checkCancellation()
                    guard allowLocationRequests, canAnswerLocationRequests, try RefreshRegistration.load() == registration else { return }
                    try await api.requestVoid("PUT", path: "/api/v1/me/location-refresh", body: body, waitForConnectivity: true)
                }
            } catch SankaAPIError.serverError(404, _) {
                guard !Task.isCancelled else { return }
                clearLocationRequests()
                errorMessage = "This server does not support one-time location requests."
            } catch is CancellationError {
                return
            } catch let urlErr as URLError where urlErr.code == .cancelled {
                return
            } catch {
                guard !Task.isCancelled else { return }
                if userInitiated {
                    errorMessage = "Could not register location requests. Sanka will retry when reopened."
                } else {
                    NSLog("Could not register location requests (will retry automatically): %@", error.localizedDescription)
                }
            }
        }
    }

    func answerLocationRequest(_ id: String) {
        guard allowLocationRequests, canAnswerLocationRequests, responseTask == nil,
              !handlingLocationRequests.contains(id),
              currentUser?.globalSharingEnabled == true,
              (SankaFormatting.parseISO(currentUser?.sharingPausedUntil) ?? .distantPast) <= Date() else { return }
        handlingLocationRequests.insert(id)
        responseTask = Task {
            defer {
                responseTask = nil
                handlingLocationRequests.remove(id)
            }
            do {
                try await LocationRefresh().respond(to: id)
            } catch {
                if !Task.isCancelled { NSLog("One-time location request could not be completed.") }
            }
        }
    }

    func handleBackgroundLocationRequest(_ id: String) async -> Bool {
        guard UUID(uuidString: id) != nil,
              !store.pendingLocationOptOut,
              !store.locationRequestsOptedOut else { return false }
        let user = currentUser ?? store.loadUser()
        guard user?.globalSharingEnabled != false,
              (SankaFormatting.parseISO(user?.sharingPausedUntil) ?? .distantPast) <= Date() else { return false }
        if (try? RefreshRegistration.load()) == nil {
            ensureDefaultLocationRequestsIfEligible()
        }
        guard handlingLocationRequests.insert(id).inserted else { return false }
        defer { handlingLocationRequests.remove(id) }

        // Hold an active background activity session during the silent APNs wake so iOS 17–27
        // locationd delivers fresh GNSS/Wi-Fi fixes even while stationary in the background.
        let bgSession: CLBackgroundActivitySession? =
            locationTracker.authorizationStatus == .authorizedAlways ? CLBackgroundActivitySession() : nil
        defer { bgSession?.invalidate() }

        var responded = false
        if (try? RefreshRegistration.load()) != nil {
            do {
                responded = try await LocationRefresh().respond(to: id)
            } catch {
                if !Task.isCancelled { NSLog("Background location request could not be completed.") }
            }
        }
        // If LocationRefresh could not answer (e.g. credential still registering or rotated),
        // fall back to uploading a fresh one-shot point + device status via the main session.
        if !responded && isAuthenticated && trackingEnabled && locationTracker.authorizationStatus == .authorizedAlways {
            let prevRecorded = ownLocation?.recordedAt
            locationTracker.requestOneShotFix()
            for _ in 0..<12 {
                try? await Task.sleep(nanoseconds: 500_000_000)
                if ownLocation?.recordedAt != prevRecorded { break }
            }
            await flushLocations()
            await pushDeviceStatus()
            responded = ownLocation?.recordedAt != prevRecorded
        }
        return responded
    }
}
