package com.sanka.app.ui

import androidx.lifecycle.viewModelScope
import com.sanka.app.data.model.*
import com.sanka.app.data.repo.apiMessage
import com.sanka.app.data.repo.isUpgradeRequired
import com.sanka.app.data.repo.parseServerInstant
import com.sanka.app.ui.components.SankaPaidTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit

// ---- Path History ----


internal fun SankaViewModel.historyDiskFile(userId: String): java.io.File {
    val dir = java.io.File(app.cacheDir, "sanka_history")
    dir.mkdirs()
    return java.io.File(dir, "$userId.json")
}

internal fun SankaViewModel.loadDiskHistory(userId: String): MemberHistoryResponse? = runCatching {
    val f = historyDiskFile(userId)
    if (!f.exists()) return null
    diskJson.decodeFromString<MemberHistoryResponse>(f.readText())
}.getOrNull()

internal fun SankaViewModel.saveDiskHistory(userId: String, hist: MemberHistoryResponse) {
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            historyDiskFile(userId).writeText(diskJson.encodeToString(MemberHistoryResponse.serializer(), hist))
        }
    }
}

internal fun SankaViewModel.bubblesDiskFile(): java.io.File = java.io.File(app.cacheDir, "sanka_bubbles.json")

internal fun SankaViewModel.loadCachedBubblesIfEmpty() {
    if (_state.value.bubbles.isNotEmpty()) return
    runCatching {
        val f = bubblesDiskFile()
        if (!f.exists()) return
        val list = diskJson.decodeFromString<BubblesListResponse>(f.readText()).bubbles
        if (list.isNotEmpty()) _state.update { it.copy(bubbles = list) }
    }
}

internal fun SankaViewModel.persistBubblesCache(list: List<BubbleDto>) {
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            bubblesDiskFile().writeText(diskJson.encodeToString(BubblesListResponse.serializer(), BubblesListResponse(list)))
        }
    }
}

/**
 * Opens a member's page: the map goes to them, and everything the server keeps for them (the
 * retention period its admin set) loads as journeys. A history seen in the last few minutes
 * (or cached on disk from a prior session) shows right away and is refreshed behind it.
 */
internal fun SankaViewModel.openMemberHistoryImpl(member: GroupMemberLiveDto) {
    val gid = _state.value.selectedGroupId ?: return
    placesRefreshJob?.cancel()
    journeyPlacesJob?.cancel()
    val now = System.currentTimeMillis()
    val cached = historyCache[member.userId]?.takeIf { it.groupId == gid && now - it.atMs < 10 * 60_000L }
    val diskCached = if (cached == null) loadDiskHistory(member.userId) else null
    _state.update {
        it.copy(
            historyMember = member,
            historyResponse = cached?.history ?: diskCached,
            historyError = null,
            selectedJourneyId = null,
            journeyPlaces = emptyList(),
            encounters = null,
            memberEta = it.memberEta?.takeIf { eta -> eta.userId == member.userId },
            centeredOnMe = false,
            cameraTarget = member.location?.let { l -> CameraTarget(l.latitude, l.longitude, 15.5) } ?: it.cameraTarget
        )
    }
    if (!member.sharingVisible) {
        _state.update { it.copy(historyResponse = null, historyError = "${member.displayName.substringBefore(' ')} has paused sharing, so their journeys are hidden.") }
        return
    }
    if (member.userId != _state.value.currentUser?.id) {
        loadEncounters(gid, member)
        loadGroupLive(gid, refreshTrigger = "member", refreshMemberId = member.userId)
    }
    if (_state.value.canUseDrivingReports) {
        loadDrivingSummary(gid, member.userId)
    } else {
        _state.update { it.copy(drivingSummary = null, drivingSummaryLoading = false) }
    }
    if (cached != null && now - cached.atMs < 30_000L) return
    viewModelScope.launch {
        // Ask for everything: the server clamps it to the days it keeps.
        val to = Instant.now()
        val from = to.minus(HISTORY_REQUEST_DAYS, ChronoUnit.DAYS)
        runCatching {
            repo.apiFor().getMemberHistory(gid, member.userId, from.toString(), to.toString())
        }.onSuccess { hist ->
            historyCache[member.userId] = SankaViewModel.CachedHistory(gid, System.currentTimeMillis(), hist)
            saveDiskHistory(member.userId, hist)
            if (_state.value.historyMember?.userId != member.userId) return@onSuccess
            // Without a live position, show where they last went.
            val latest = hist.timelineOrEmpty.lastOrNull { it.isJourney } ?: hist.timelineOrEmpty.lastOrNull()
            _state.update {
                it.copy(
                    historyResponse = hist,
                    historyError = null,
                    cameraTarget = if (member.location == null && latest != null && it.historyResponse == null) {
                        cameraToFit(entryPoints(hist, latest))
                    } else it.cameraTarget
                )
            }
            if (hist.placesPending) refreshPendingPlaces(gid, member, from.toString(), to.toString())
        }.onFailure { err ->
            if (_state.value.historyMember?.userId != member.userId) return@onFailure
            // A history already on screen stays; otherwise say why there is none.
            if (_state.value.historyResponse == null) {
                _state.update { it.copy(historyError = err.apiMessage("Couldn't load their journeys. Check your connection.")) }
            }
        }
    }
}


/** The server is still naming places: fetch the same window again a few times to fill them in. */
internal fun SankaViewModel.refreshPendingPlaces(groupId: String, member: GroupMemberLiveDto, from: String, to: String) {
    placesRefreshJob?.cancel()
    placesRefreshJob = viewModelScope.launch {
        repeat(3) {
            delay(6_000L)
            if (_state.value.historyMember?.userId != member.userId) return@launch
            val fresh = runCatching { repo.apiFor().getMemberHistory(groupId, member.userId, from, to) }.getOrNull()
                ?: return@repeat
            historyCache[member.userId] = SankaViewModel.CachedHistory(groupId, System.currentTimeMillis(), fresh)
            _state.update {
                if (it.historyMember?.userId == member.userId) it.copy(historyResponse = fresh) else it
            }
            if (!fresh.placesPending) return@launch
        }
    }
}

/** Picks a journey: the map highlights its path and the list shows only it. */
internal fun SankaViewModel.selectJourneyImpl(entry: TimelineEntryDto) {
    _state.update { it.copy(selectedJourneyId = entry.startedAt, journeyPlaces = emptyList()) }
    focusTimelineEntry(entry)
    loadJourneyPlaces(entry)
}

/** Back from a journey to the member's page: routes hide again and the map returns to them. */
internal fun SankaViewModel.clearSelectedJourneyImpl() {
    journeyPlacesJob?.cancel()
    _state.update { it.copy(selectedJourneyId = null, journeyPlaces = emptyList()) }
    val s = _state.value
    val live = s.historyMember?.let { m -> s.displayMembers.firstOrNull { it.userId == m.userId }?.location ?: m.location }
    if (live != null) {
        _state.update { it.copy(cameraTarget = CameraTarget(live.latitude, live.longitude, 15.5)) }
    } else {
        val points = s.historyResponse?.segments.orEmpty().flatMap { seg -> seg.points.map { it.latitude to it.longitude } }
        if (points.isNotEmpty()) _state.update { it.copy(cameraTarget = cameraToFit(points)) }
    }
}


/**
 * Names points along a journey so the replay can say where it is. The server answers from its
 * cache right away and looks up the rest in the background, so ask again while it is pending.
 */
internal fun SankaViewModel.loadJourneyPlaces(entry: TimelineEntryDto) {
    journeyPlacesJob?.cancel()
    val hist = _state.value.historyResponse ?: return
    val path = entry.segments.mapNotNull { hist.segments.getOrNull(it) }
        .flatMap { seg -> seg.points.map { com.sanka.app.ui.history.JourneyPlace(it.latitude, it.longitude, com.sanka.app.ui.history.parseIsoMs(it.recordedAt), null) } }
        .sortedBy { it.timeMs }
    val samples = com.sanka.app.ui.history.samplePath(path)
    if (samples.isEmpty()) return
    journeyPlacesJob = viewModelScope.launch {
        var known = samples
        repeat(8) {
            val res = runCatching {
                repo.apiFor().lookupPlaces(PlaceLookupRequest(samples.map { LatLngDto(it.lat, it.lng) }))
            }.getOrNull() ?: return@launch
            known = known.mapIndexed { i, s -> res.places.getOrNull(i)?.let { p -> s.copy(place = p) } ?: s }
            _state.update { if (it.selectedJourneyId == entry.startedAt) it.copy(journeyPlaces = known) else it }
            if (!res.pending || _state.value.selectedJourneyId != entry.startedAt) return@launch
            delay(5_000L)
        }
    }
}

/** Frames a whole journey (or a stay) on the map. */
internal fun SankaViewModel.focusTimelineEntryImpl(entry: TimelineEntryDto) {
    val hist = _state.value.historyResponse ?: return
    _state.update { it.copy(cameraTarget = cameraToFit(entryPoints(hist, entry))) }
}

internal fun SankaViewModel.entryPoints(hist: MemberHistoryResponse, entry: TimelineEntryDto): List<Pair<Double, Double>> = buildList {
    add(entry.startLat to entry.startLng)
    add(entry.endLat to entry.endLng)
    entry.segments.mapNotNull { hist.segments.getOrNull(it) }.forEach { seg ->
        seg.points.forEach { add(it.latitude to it.longitude) }
    }
}

internal fun SankaViewModel.closeMemberHistoryImpl() {
    placesRefreshJob?.cancel()
    journeyPlacesJob?.cancel()
    encountersJob?.cancel()
    drivingSummaryJob?.cancel()
    etaJob?.cancel()
    _state.update {
        it.copy(
            historyMember = null, historyResponse = null, historyError = null, selectedJourneyId = null,
            journeyPlaces = emptyList(), encounters = null, drivingSummary = null, drivingSummaryLoading = false
        )
    }
}

internal fun SankaViewModel.loadDrivingSummary(groupId: String, memberId: String) {
    drivingSummaryJob?.cancel()
    _state.update { it.copy(drivingSummary = null, drivingSummaryLoading = true) }
    drivingSummaryJob = viewModelScope.launch {
        val summary = runCatching { repo.apiFor().getMemberDrivingSummary(groupId, memberId) }.getOrNull()
        if (_state.value.historyMember?.userId != memberId) return@launch
        _state.update { it.copy(drivingSummary = summary, drivingSummaryLoading = false) }
    }
}


/** How often you and [member] were together or nearly met; asked again while places are being named. */
internal fun SankaViewModel.loadEncounters(groupId: String, member: GroupMemberLiveDto) {
    encountersJob?.cancel()
    encountersJob = viewModelScope.launch {
        repeat(3) {
            // Older servers don't know encounters: the page just doesn't show them.
            val stats = runCatching { repo.apiFor().getMemberEncounters(groupId, member.userId) }.getOrNull() ?: return@launch
            if (_state.value.historyMember?.userId != member.userId) return@launch
            _state.update { it.copy(encounters = stats) }
            if (!stats.placesPending) return@launch
            delay(6_000L)
        }
    }
}


/**
 * Works out how long it takes to get to [member] from where you are: a walk when close, else a
 * drive from the server's router (a rough guess shows until it answers, or if it can't).
 */
internal fun SankaViewModel.refreshMemberEtaImpl(member: GroupMemberLiveDto) {
    val s = _state.value
    val meId = s.currentUser?.id ?: return
    if (member.userId == meId) return
    val here = s.effectiveOwnLocation ?: s.displayMembers.firstOrNull { it.userId == meId }?.location ?: return
    val there = member.location ?: return
    fun dist(aLat: Double, aLng: Double, bLat: Double, bLng: Double) =
        com.sanka.app.service.TrackingPolicy.distanceMeters(aLat, aLng, bLat, bLng)
    val prev = s.memberEta
    val now = System.currentTimeMillis()
    if (prev != null && prev.userId == member.userId && !prev.estimated && now - prev.atMs < 5 * 60_000L &&
        dist(prev.fromLat, prev.fromLng, here.latitude, here.longitude) < 150.0 &&
        dist(prev.toLat, prev.toLng, there.latitude, there.longitude) < 150.0
    ) return
    val straight = dist(here.latitude, here.longitude, there.latitude, there.longitude)
    fun eta(seconds: Double, walking: Boolean, estimated: Boolean) = com.sanka.app.ui.history.MemberEta(
        member.userId, seconds, walking, estimated, here.latitude, here.longitude, there.latitude, there.longitude, now
    )
    etaJob?.cancel()
    if (straight < com.sanka.app.ui.history.TravelTime.WALK_UNDER_M) {
        _state.update { it.copy(memberEta = eta(com.sanka.app.ui.history.TravelTime.walkSeconds(straight), walking = true, estimated = false)) }
        return
    }
    if (prev == null || prev.userId != member.userId || prev.walking) {
        _state.update { it.copy(memberEta = eta(com.sanka.app.ui.history.TravelTime.guessDriveSeconds(straight), walking = false, estimated = true)) }
    }
    etaJob = viewModelScope.launch {
        val route = runCatching {
            fun at(lat: Double, lng: Double) = String.format(java.util.Locale.US, "%.6f,%.6f", lat, lng)
            repo.apiFor().getRouteEta(at(here.latitude, here.longitude), at(there.latitude, there.longitude))
        }.getOrNull() ?: return@launch
        if (_state.value.historyMember?.userId != member.userId) return@launch
        _state.update { it.copy(memberEta = eta(route.durationSec, walking = false, estimated = false)) }
    }
}

// ---- Bubble Map Spaces ----

internal fun SankaViewModel.toggleBubblesOnMapImpl() {
    _state.update { it.copy(showBubblesOnMap = !it.showBubblesOnMap) }
}

internal fun SankaViewModel.toggleBubbleRadiusImpl() {
    val next = !_state.value.showBubbleRadius
    repo.store.showBubbleRadius = next
    _state.update { it.copy(showBubbleRadius = next, showBubblesOnMap = true) }
}


internal fun SankaViewModel.loadBubblesImpl() {
    viewModelScope.launch {
        runCatching { repo.apiFor().listBubbles().bubbles }
            .onSuccess { list ->
                _state.update { it.copy(bubbles = list) }
                persistBubblesCache(list)
            }
    }
}

internal fun SankaViewModel.loadBubbleEventsImpl() {
    viewModelScope.launch {
        runCatching { repo.apiFor().listBubbleEvents(50).events }
            .onSuccess { list -> _state.update { it.copy(bubbleEvents = list) } }
    }
}

internal fun SankaViewModel.startBubbleStudioImpl(
    centerLat: Double?,
    centerLng: Double?,
    scope: String?,
    groupId: String?
) {
    val cur = _state.value
    if (!cur.canCreateMoreBubbles) {
        val tier = cur.requiredTierForMoreBubbles
        val msg = if (tier == SankaPaidTier.PRO) {
            "Sanka Plus includes up to 5 Place Alerts. Upgrade to Sanka Pro for unlimited Place Alerts."
        } else {
            "Free plan includes 1 Place Alert. Upgrade to Sanka Plus (5 places) or Sanka Pro (unlimited)."
        }
        openPaywall(featurePrompt = msg, preferredPlan = tier)
        return
    }
    val fallback = cur.effectiveOwnLocation
        ?: cur.liveMembers.firstOrNull { it.location != null }?.location
    val lat = centerLat ?: fallback?.latitude ?: 14.5995
    val lng = centerLng ?: fallback?.longitude ?: 120.9842
    _state.update {
        val targetGroup = groupId ?: it.selectedGroupId
        val effectiveScope = scope ?: if (targetGroup != null) "group" else "personal"
        it.copy(
            bubbleDraft = BubbleDraft(
                active = true,
                editingBubbleId = null,
                scope = effectiveScope,
                centerLat = lat,
                centerLng = lng,
                groupId = if (effectiveScope == "group") targetGroup else null
            ),
            cameraTarget = CameraTarget(lat, lng, 15.0)
        )
    }
}

internal fun SankaViewModel.editBubbleImpl(bubble: BubbleDto) {
    _state.update {
        it.copy(
            bubbleDraft = BubbleDraft(
                active = true,
                editingBubbleId = bubble.id,
                name = bubble.name,
                scope = bubble.scope,
                groupId = bubble.groupId,
                icon = bubble.icon,
                color = bubble.color,
                centerLat = bubble.centerLat,
                centerLng = bubble.centerLng,
                radiusM = bubble.radiusM,
                triggerOnEnter = bubble.triggerOnEnter,
                triggerOnExit = bubble.triggerOnExit,
                canChangeSharing = bubble.ownerUserId == it.currentUser?.id
            ),
            cameraTarget = CameraTarget(bubble.centerLat, bubble.centerLng, 15.2)
        )
    }
}

internal fun SankaViewModel.updateBubbleDraftImpl(transform: (BubbleDraft) -> BubbleDraft) {
    _state.update { it.copy(bubbleDraft = transform(it.bubbleDraft)) }
}

internal fun SankaViewModel.saveBubbleDraftImpl() {
    val draft = _state.value.bubbleDraft
    if (draft.name.trim().isEmpty()) {
        _state.update { it.copy(errorMessage = "Please give your place alert a name (e.g. Home, Office)") }
        return
    }
    viewModelScope.launch {
        val editId = draft.editingBubbleId
        runCatching {
            if (editId != null) {
                repo.apiFor().updateBubble(
                    editId,
                    UpdateBubbleRequest(
                        scope = if (draft.canChangeSharing) draft.scope else null,
                        groupId = if (draft.canChangeSharing && draft.scope == "group") draft.groupId else null,
                        name = draft.name.trim(),
                        icon = draft.icon,
                        color = draft.color,
                        centerLat = draft.centerLat,
                        centerLng = draft.centerLng,
                        radiusM = draft.radiusM,
                        triggerOnEnter = draft.triggerOnEnter,
                        triggerOnExit = draft.triggerOnExit
                    )
                )
            } else {
                repo.apiFor().createBubble(
                    CreateBubbleRequest(
                        scope = draft.scope,
                        groupId = if (draft.scope == "group") (draft.groupId ?: _state.value.selectedGroupId) else null,
                        name = draft.name.trim(),
                        icon = draft.icon,
                        color = draft.color,
                        centerLat = draft.centerLat,
                        centerLng = draft.centerLng,
                        radiusM = draft.radiusM,
                        triggerOnEnter = draft.triggerOnEnter,
                        triggerOnExit = draft.triggerOnExit
                    )
                )
            }
        }.onSuccess { saved ->
            val updatedList = _state.value.bubbles.toMutableList().apply {
                val idx = indexOfFirst { it.id == saved.id }
                if (idx >= 0) set(idx, saved) else add(0, saved)
            }
            _state.update {
                it.copy(
                    bubbles = updatedList,
                    bubbleDraft = BubbleDraft(active = false),
                    bannerMessage = if (editId != null) "Place alert '${saved.name}' updated" else "Place alert '${saved.name}' created"
                )
            }
            persistBubblesCache(updatedList)
            if (editId == null) {
                maybePromptNotificationsForPlaceAlert(saved.name)
            }
        }.onFailure { err ->
            if (err.isUpgradeRequired()) {
                _state.update { it.copy(bubbleDraft = BubbleDraft(active = false)) }
                openPaywall(err.apiMessage(), _state.value.requiredTierForMoreBubbles)
            } else {
                _state.update { it.copy(errorMessage = err.apiMessage("Failed to save place alert")) }
            }
        }
    }
}

internal fun SankaViewModel.deleteBubbleImpl(bubbleId: String) {
    val before = _state.value.bubbles
    val after = before.filterNot { it.id == bubbleId }
    _state.update { it.copy(bubbles = after) }
    persistBubblesCache(after)
    viewModelScope.launch {
        runCatching { repo.apiFor().deleteBubble(bubbleId) }
            .onSuccess {
                _state.update { it.copy(bannerMessage = "Place alert deleted") }
            }
            .onFailure { err ->
                _state.update { it.copy(bubbles = before, errorMessage = err.apiMessage()) }
                persistBubblesCache(before)
            }
    }
}

internal fun SankaViewModel.toggleBubbleMuteImpl(bubble: BubbleDto) {
    viewModelScope.launch {
        runCatching {
            repo.apiFor().updateBubbleSubscription(
                bubble.id,
                BubbleSubscriptionRequest(bubble.triggerOnEnter, bubble.triggerOnExit, !bubble.muted)
            )
        }.onSuccess { loadBubbles() }
    }
}

