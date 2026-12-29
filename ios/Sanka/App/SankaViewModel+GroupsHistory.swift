import CoreLocation
import Foundation
import MapKit
import SwiftUI

extension SankaViewModel {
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
            presentPaywall(for: msg, preferred: .plus)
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
        } catch SankaAPIError.upgradeRequired(let msg) {
            presentPaywall(for: msg, preferred: .plus)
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
        } catch SankaAPIError.upgradeRequired(let msg) {
            presentPaywall(for: msg, preferred: .plus)
            return msg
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


    /// Path history asks for this far back; the server answers with the days its admin keeps.
    private static let historyRequestDays = 3650


    nonisolated static var historyDiskDir: URL? {
        guard let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first else { return nil }
        let dir = caches.appendingPathComponent("sanka_history", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    nonisolated static func loadDiskHistorySync(userId: String) -> MemberHistoryResponse? {
        guard let file = Self.historyDiskDir?.appendingPathComponent("\(userId).json"),
              let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(MemberHistoryResponse.self, from: data)
    }

    func loadDiskHistoryAsync(userId: String) async -> MemberHistoryResponse? {
        await Task.detached(priority: .userInitiated) {
            Self.loadDiskHistorySync(userId: userId)
        }.value
    }

    func saveDiskHistory(_ hist: MemberHistoryResponse, userId: String) {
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
        if canUseDrivingReports {
            loadDrivingSummary(groupId: gid, memberId: member.userId)
        } else {
            drivingSummary = nil
            drivingSummaryLoading = false
        }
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
    func refreshPendingPlaces(path: String, memberId: String, groupId: String) {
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
        drivingSummaryTask?.cancel()
        etaTask?.cancel()
        journeyPlaces = []
        historyMember = nil
        historyResponse = nil
        historyError = nil
        selectedJourneyId = nil
        encounters = nil
        drivingSummary = nil
        drivingSummaryLoading = false
        replay.load(nil)
    }

    func loadDrivingSummary(groupId: String, memberId: String) {
        drivingSummaryTask?.cancel()
        drivingSummary = nil
        drivingSummaryLoading = true
        drivingSummaryTask = Task { [weak self] in
            guard let self else { return }
            let res: DrivingSummaryDto? = try? await self.api.request(
                "GET",
                path: "/api/v1/groups/\(groupId)/members/\(memberId)/driving-summary"
            )
            guard !Task.isCancelled, self.historyMember?.userId == memberId else { return }
            self.drivingSummary = res
            self.drivingSummaryLoading = false
        }
    }


    /// How often you and the member were together or nearly met; asked again while places are named.
    func loadEncounters(groupId: String, memberId: String) {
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


    /// Names points along a journey so the replay can say where it is. The server answers from its
    /// cache right away and looks up the rest in the background, so ask again while it is pending.
    func loadJourneyPlaces(_ entry: TimelineEntryDto) {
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

    static var bubblesCacheFile: URL? {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?.appendingPathComponent("sanka_bubbles.json")
    }

    func loadCachedBubblesIfEmpty() {
        guard bubbles.isEmpty, let file = Self.bubblesCacheFile,
              let data = try? Data(contentsOf: file),
              let saved = try? JSONDecoder().decode([BubbleDto].self, from: data) else { return }
        bubbles = saved
    }

    func persistBubblesCache(_ list: [BubbleDto]) {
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
        if !canCreateMoreBubbles {
            let tier = requiredTierForMoreBubbles
            let msg = tier == .pro
                ? "Sanka Plus includes up to 5 Place Alerts. Upgrade to Sanka Pro for unlimited Place Alerts."
                : "Free plan includes 1 Place Alert. Upgrade to Sanka Plus (5 places) or Sanka Pro (unlimited)."
            presentPaywall(for: msg, preferred: tier)
            return
        }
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
            bubbleDraft = BubbleDraft(active: false)
            presentPaywall(for: msg, preferred: requiredTierForMoreBubbles)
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
            bannerMessage = "Place alert deleted"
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

}
