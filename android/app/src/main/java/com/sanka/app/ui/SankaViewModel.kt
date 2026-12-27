package com.sanka.app.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.sanka.app.BuildConfig
import com.sanka.app.SankaApplication
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.*
import com.sanka.app.data.repo.InboxSignal
import com.sanka.app.data.repo.InboxState
import com.sanka.app.data.repo.SankaInbox
import com.sanka.app.data.repo.apiMessage
import com.sanka.app.data.repo.parseServerInstant
import com.sanka.app.ui.components.JOIN_CODE_MAX_USES
import com.sanka.app.service.DeviceInfoCollector
import com.sanka.app.service.LocationForegroundService
import com.sanka.app.ui.theme.TextSizePreference
import com.sanka.app.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.time.temporal.ChronoUnit

enum class SankaTab {
    MAP, GROUPS, INBOX, BUBBLES, ADMIN, SETTINGS;

    companion object {
        /** The 4 primary consumer navigation tabs (Place Alerts live on the Map & in Groups/Me; Admin lives inside Me). */
        val consumerTabs: List<SankaTab> = listOf(MAP, GROUPS, INBOX, SETTINGS)
    }
}

enum class InboxSegment { CHATS, ALERTS }

/** Path history asks for this far back; the server answers with the days its admin keeps. */
private const val HISTORY_REQUEST_DAYS = 3650L

internal fun needsLocationRefresh(
    member: GroupMemberLiveDto,
    viewerId: String?,
    trigger: String,
    targetMemberId: String? = null,
    nowMs: Long = System.currentTimeMillis()
): Boolean {
    if (!member.sharingVisible) return false
    if (viewerId != null && member.userId == viewerId) return false
    if (targetMemberId != null && member.userId != targetMemberId) return false
    if (member.device?.locationPermission != "always") return false
    val minAgeMs = when (trigger) {
        "map" -> 120_000L
        "member", "manual" -> 30_000L
        else -> return false
    }
    val recordedAt = member.location?.recordedAt ?: return true
    val instant = parseServerInstant(recordedAt) ?: return true
    return nowMs - instant.toEpochMilli() >= minAgeMs
}

data class CameraTarget(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double = 14.5,
    val seq: Long = System.nanoTime()
)

data class BubbleDraft(
    val active: Boolean = false,
    val editingBubbleId: String? = null,
    val name: String = "",
    val scope: String = "personal",
    val groupId: String? = null,
    val icon: String = "home",
    val color: String = "#448AFF",
    val centerLat: Double = 14.5995,
    val centerLng: Double = 120.9842,
    val radiusM: Double = 200.0,
    val triggerOnEnter: Boolean = true,
    val triggerOnExit: Boolean = true,
    /** Only a bubble's owner may change who sees it. */
    val canChangeSharing: Boolean = true
)

data class FakeLocationDraft(
    val active: Boolean = false,
    val latitude: Double = 14.5995,
    val longitude: Double = 120.9842,
    val activityType: String = "stationary",
    val label: String = "",
    /** 0 = active until turned off manually. */
    val durationMinutes: Int = 0
)

data class SankaUiState(
    val serverUrl: String = "",
    val serverChecked: Boolean = false,
    val serverInitialized: Boolean = true,
    val serverVersion: String = "",
    val registrationMode: String = "invite_only",
    val passwordSignupEnabled: Boolean = false,
    val billingEnabled: Boolean = false,
    val oauthProviders: List<String> = emptyList(),
    val googleClientId: String = "",
    val pendingInviteToken: String = "",
    val isAuthenticated: Boolean = false,
    val currentUser: UserDto? = null,
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val accentColorHex: String = "#448AFF",
    val textSizePreference: TextSizePreference = TextSizePreference.SYSTEM,
    val liquidGlassEnabled: Boolean = true,
    val showSetupWizard: Boolean = false,
    val setupWizardInitialStep: Int = 0,
    val showAlwaysLocationPrompt: Boolean = false,
    val alwaysLocationPromptGroupName: String? = null,
    val showPlaceAlertNotificationPrompt: Boolean = false,
    val placeAlertNotificationPlaceName: String = "",
    val activeTab: SankaTab = SankaTab.MAP,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val bannerMessage: String? = null,

    // Tracking & Own Immediate GPS Fix (ensures your own PhotoPin always renders)
    val trackingEnabled: Boolean = false,
    val highPrecision: Boolean = false,
    val allowLocationRequests: Boolean = false,
    val ownLocation: LiveLocationDto? = null,
    val ownDevice: DeviceStatus? = null,

    // Private Groups & Live Map
    val groups: List<GroupDto> = emptyList(),
    val managingGroupDetail: GroupDetailDto? = null,
    val incomingGroupInvites: List<GroupInviteDto> = emptyList(),
    val selectedGroupId: String? = null,
    val liveMembers: List<GroupMemberLiveDto> = emptyList(),
    val isLoadingGroupLive: Boolean = false,
    val groupLiveError: String? = null,
    val checkingMemberIds: Set<String> = emptySet(),
    val timedOutMemberIds: Set<String> = emptySet(),
    val groupDetailError: String? = null,
    val showBubblesOnMap: Boolean = true,
    val showBubbleRadius: Boolean = true,
    val cameraTarget: CameraTarget? = null,
    /** The map was just centered on you (until it moves): the locate button then shows everyone. */
    val centeredOnMe: Boolean = false,

    // Member Path History
    val historyMember: GroupMemberLiveDto? = null,
    val historyResponse: MemberHistoryResponse? = null,
    /** Why the open member's history couldn't be loaded (paused sharing, offline), shown on their page. */
    val historyError: String? = null,
    /** startedAt of the journey picked in path history; the map and timeline focus on it. */
    val selectedJourneyId: String? = null,
    /** Places along the selected journey, for the replay player's "where now". */
    val journeyPlaces: List<com.sanka.app.ui.history.JourneyPlace> = emptyList(),
    /** Hangouts and near misses with the open member (not on your own page). */
    val encounters: EncounterStatsDto? = null,
    /** How long it takes to get to the open member. */
    val memberEta: com.sanka.app.ui.history.MemberEta? = null,

    // Bubbles
    val bubbles: List<BubbleDto> = emptyList(),
    val bubbleEvents: List<BubbleEventDto> = emptyList(),
    val bubbleDraft: BubbleDraft = BubbleDraft(),

    // Admin
    val adminInvites: List<AdminInviteDto> = emptyList(),
    val latestCreatedInvite: AdminInviteDto? = null,
    val adminUsers: List<AdminUserDto> = emptyList(),
    val adminOverview: AdminOverviewResponse? = null,
    val adminLogs: List<AdminAuditLogDto> = emptyList(),
    val adminFakeLocation: AdminFakeLocationDto? = null,
    val fakeLocationDraft: FakeLocationDraft = FakeLocationDraft(),
    val latestGroupJoinCode: String? = null,

    // Inbox & chat navigation (data lives in SankaInbox)
    val inboxSegment: InboxSegment = InboxSegment.CHATS,
    val activeChatThreadId: String? = null,
    val openingChatUserId: String? = null,
    val showAdminConsole: Boolean = false
) {
    internal fun showingChat(threadId: String) = copy(
        activeTab = SankaTab.INBOX,
        inboxSegment = InboxSegment.CHATS,
        activeChatThreadId = threadId,
        openingChatUserId = null,
        showAdminConsole = false
    )

    val selectedJourney: TimelineEntryDto?
        get() = selectedJourneyId?.let { id -> historyResponse?.timelineOrEmpty?.firstOrNull { it.isJourney && it.startedAt == id } }

    /** Segments of the selected journey, in order. */
    val selectedJourneySegments: List<ActivitySegmentDto>
        get() {
            val j = selectedJourney ?: return emptyList()
            val segs = historyResponse?.segments.orEmpty()
            return j.segments.mapNotNull { segs.getOrNull(it) }
        }

    /** Positions in the history of [selectedJourneySegments]. */
    val selectedJourneySegmentIndexes: List<Int>
        get() {
            val j = selectedJourney ?: return emptyList()
            val segs = historyResponse?.segments.orEmpty()
            return j.segments.filter { segs.getOrNull(it) != null }
        }

    val isFakeLocationActive: Boolean
        get() = currentUser?.role == "admin" && adminFakeLocation?.isActiveNow() == true

    /**
     * Effective location for the signed-in user: reflects an active admin fake location so
     * Map, Locate Me, ETA, and Chat location sharing stay consistent with what members see.
     */
    val effectiveOwnLocation: LiveLocationDto?
        get() {
            if (isFakeLocationActive) {
                val fl = adminFakeLocation
                if (fl != null) {
                    val serverLoc = liveMembers.firstOrNull { it.userId == currentUser?.id }?.location
                    val near = serverLoc != null && com.sanka.app.service.TrackingPolicy.distanceMeters(
                        fl.latitude, fl.longitude, serverLoc.latitude, serverLoc.longitude
                    ) <= 120.0
                    return LiveLocationDto(
                        latitude = fl.latitude,
                        longitude = fl.longitude,
                        accuracyM = if (fl.accuracyM > 0) fl.accuracyM else 10.0,
                        altitudeM = fl.altitudeM,
                        speedMps = 0.0,
                        headingDeg = 0.0,
                        activityType = fl.activityType.ifBlank { "stationary" },
                        activityConfidence = "high",
                        recordedAt = (if (near) serverLoc?.recordedAt else null)
                            ?: fl.updatedAt
                            ?: Instant.now().toString(),
                        place = if (near) serverLoc?.place else null
                    )
                }
            }
            return ownLocation
        }

    /**
     * Members to display on the map & friend list, always including the signed-in user's
     * latest avatar and live GPS fix so your own PhotoPin is always visible.
     */
    val displayMembers: List<GroupMemberLiveDto>
        get() {
            val me = currentUser ?: return liveMembers
            val selfLoc = effectiveOwnLocation
            val myVersion = ownDevice?.appVersion?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
            val merged = liveMembers.map { m ->
                if (m.userId == me.id) {
                    m.copy(
                        displayName = me.displayName,
                        avatarColor = me.avatarColor,
                        avatarUrl = me.avatarUrl ?: m.avatarUrl,
                        sharingVisible = true,
                        appVersion = myVersion,
                        location = selfLoc?.let { own ->
                            // Keep the server's place name while still near the spot it describes.
                            val serverLoc = m.location
                            val near = serverLoc != null && com.sanka.app.service.TrackingPolicy.distanceMeters(
                                own.latitude, own.longitude, serverLoc.latitude, serverLoc.longitude
                            ) <= 120.0
                            if (own.place == null && near) own.copy(place = serverLoc?.place) else own
                        } ?: m.location,
                        // The server knows the retail name ("iPhone 14 Pro Max") for the raw model code.
                        device = ownDevice?.let { own -> m.device?.deviceModel?.takeIf { it.isNotBlank() }?.let { own.copy(deviceModel = it) } ?: own } ?: m.device
                    )
                } else m
            }
            // You always come first, whatever order the server lists the group in.
            if (merged.any { it.userId == me.id }) {
                return merged.sortedBy { if (it.userId == me.id) 0 else 1 }
            }
            val selfEntry = GroupMemberLiveDto(
                userId = me.id,
                username = me.username,
                displayName = me.displayName,
                avatarColor = me.avatarColor,
                avatarUrl = me.avatarUrl,
                role = me.role,
                sharingVisible = true,
                appVersion = myVersion,
                location = selfLoc,
                device = ownDevice
            )
            return listOf(selfEntry) + merged
        }
}

class SankaViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SankaApplication
    private val repo = app.repository
    val inbox: SankaInbox = app.inbox
    val inboxState: StateFlow<InboxState> = inbox.state

    private val _state = MutableStateFlow(
        SankaUiState(
            serverUrl = repo.store.serverUrl,
            isAuthenticated = !repo.store.accessToken.isNullOrBlank() && repo.store.loadUser() != null,
            currentUser = repo.store.loadUser(),
            themeMode = repo.store.themeMode,
            accentColorHex = repo.store.accentColorHex,
            textSizePreference = repo.store.textSizePreference,
            liquidGlassEnabled = repo.store.liquidGlassEnabled,
            showSetupWizard = false,
            trackingEnabled = repo.store.trackingEnabled,
            highPrecision = repo.store.highPrecisionTracking,
            allowLocationRequests = repo.store.allowLocationRequests,
            showBubbleRadius = repo.store.showBubbleRadius
        )
    )
    val state: StateFlow<SankaUiState> = _state.asStateFlow()

    init {
        observeOwnLocation()
        if (_state.value.isAuthenticated) {
            _state.update { cur ->
                cur.copy(ownDevice = cur.ownDevice ?: runCatching { DeviceInfoCollector.collect(app, repo.store.deviceId) }.getOrNull())
            }
            repo.connectRealtimeIfAuthenticated()
            refreshAll()
            fetchOwnLocationOnce(centerCamera = true)
        }
        observeRealtimeEvents()
        observeInbox()
        observeSessionExpiry()
        startLivePollFallback()
        AvatarImageCache.init(app)
        loadCachedBubblesIfEmpty()
    }

    private fun clearDiskCaches() {
        runCatching { java.io.File(app.cacheDir, "sanka_history").deleteRecursively() }
        runCatching { bubblesDiskFile().delete() }
    }

    private fun forceLogoutLocally(message: String) {
        if (!_state.value.isAuthenticated) return
        LocationForegroundService.stop(app)
        historyCache.clear()
        clearDiskCaches()
        repo.endLocalSession()
        inbox.reset()
        val targetServer = repo.store.serverUrl.ifBlank { BuildConfig.SANKA_CLOUD_URL }
        _state.update {
            SankaUiState(
                serverUrl = repo.store.serverUrl,
                serverChecked = false,
                themeMode = repo.store.themeMode,
                accentColorHex = repo.store.accentColorHex,
                textSizePreference = repo.store.textSizePreference,
                liquidGlassEnabled = repo.store.liquidGlassEnabled,
                errorMessage = message
            )
        }
        if (targetServer.isNotBlank()) checkServer(targetServer, preserveError = true)
    }

    private fun observeSessionExpiry() {
        viewModelScope.launch {
            repo.sessionExpired.collect {
                forceLogoutLocally("Your session expired. Please sign in again.")
            }
        }
    }

    /**
     * Keeps the map fresh while it is on screen: realtime events do most of the work, so this only
     * polls every 15 s when the socket is down (a minute otherwise, to catch anything missed). In
     * the background nothing is fetched; coming back refreshes right away.
     */
    private fun startLivePollFallback() {
        viewModelScope.launch {
            var seen = false
            var away = false
            inbox.foreground.collectLatest { visible ->
                if (!visible) {
                    away = seen
                    return@collectLatest
                }
                seen = true
                if (away) {
                    away = false
                    refreshLiveNow()
                }
                while (true) {
                    delay(if (inbox.state.value.connected) 60_000L else 15_000L)
                    if (_state.value.activeTab == SankaTab.MAP) refreshLiveNow()
                }
            }
        }
    }

    private var liveRefreshJob: Job? = null
    private var lastLiveRefreshMs = 0L

    private fun refreshLiveNow() {
        val s = _state.value
        if (!s.isAuthenticated) return
        lastLiveRefreshMs = System.currentTimeMillis()
        s.selectedGroupId?.let { loadGroupLive(it) }
    }

    /**
     * Someone in the group moved or their phone changed. Moving members report every few seconds,
     * so these come in bursts: refresh at most every 3 s, and not at all while the app is hidden.
     */
    private fun requestLiveRefresh() {
        if (!inbox.appInForeground || liveRefreshJob?.isActive == true) return
        val wait = lastLiveRefreshMs + 3_000L - System.currentTimeMillis()
        liveRefreshJob = viewModelScope.launch {
            if (wait > 0) delay(wait)
            refreshLiveNow()
        }
    }

    private fun observeOwnLocation() {
        viewModelScope.launch {
            inbox.foreground.collectLatest { visible ->
                if (!visible) return@collectLatest
                LocationForegroundService.liveOwnLocation.collect { loc ->
                    if (loc != null) {
                        val dev = DeviceInfoCollector.collect(app, repo.store.deviceId)
                        _state.update { cur ->
                            cur.copy(
                                ownLocation = loc,
                                ownDevice = dev,
                                cameraTarget = if (!cur.isFakeLocationActive && cur.cameraTarget == null) {
                                    CameraTarget(loc.latitude, loc.longitude, 15.0)
                                } else cur.cameraTarget
                            )
                        }
                    }
                }
            }
        }
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun fetchOwnLocationOnce(centerCamera: Boolean = false, uploadToServer: Boolean = true) {
        if (!hasLocationPermission()) return
        val fused = LocationServices.getFusedLocationProviderClient(app)

        val applyLoc: (android.location.Location) -> Unit = { loc ->
            val speed = if (loc.hasSpeed()) loc.speed.toDouble().coerceAtLeast(0.0) else 0.0
            val act = LocationForegroundService.classifyActivityFromSpeed(speed)
            val recAt = Instant.ofEpochMilli(loc.time).toString()
            val live = LiveLocationDto(
                latitude = loc.latitude,
                longitude = loc.longitude,
                accuracyM = loc.accuracy.toDouble(),
                altitudeM = loc.altitude,
                speedMps = speed,
                headingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                activityType = act,
                activityConfidence = if (loc.accuracy <= 25f) "high" else "medium",
                recordedAt = recAt
            )
            val dev = DeviceInfoCollector.collect(app, repo.store.deviceId)
            _state.update { cur ->
                cur.copy(
                    ownLocation = live,
                    ownDevice = dev,
                    cameraTarget = if (!cur.isFakeLocationActive && (centerCamera || cur.cameraTarget == null)) {
                        CameraTarget(live.latitude, live.longitude, 15.2)
                    } else cur.cameraTarget
                )
            }
            if (uploadToServer && _state.value.isAuthenticated) {
                viewModelScope.launch {
                    val pt = PointInputDto(
                        latitude = live.latitude,
                        longitude = live.longitude,
                        accuracyM = live.accuracyM,
                        altitudeM = live.altitudeM,
                        speedMps = live.speedMps,
                        headingDeg = live.headingDeg,
                        activityType = live.activityType,
                        activityConfidence = live.activityConfidence,
                        recordedAt = live.recordedAt
                    )
                    repo.enqueueAndFlushLocation(pt, dev)
                }
            }
        }

        try {
            fused.lastLocation.addOnSuccessListener { last ->
                if (last != null) applyLoc(last)
            }
            val cts = CancellationTokenSource()
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { fresh ->
                    if (fresh != null) applyLoc(fresh)
                }
        } catch (_: SecurityException) {
            // Permission revoked mid-flight
        }
    }

    fun locateMe(): Boolean {
        val cur = _state.value
        if (cur.isFakeLocationActive) {
            val target = cur.effectiveOwnLocation
                ?: cur.displayMembers.firstOrNull { it.userId == cur.currentUser?.id }?.location
            _state.update {
                it.copy(
                    cameraTarget = target?.let { e -> CameraTarget(e.latitude, e.longitude, 15.8) } ?: it.cameraTarget,
                    centeredOnMe = true
                )
            }
            return true
        }
        if (!hasLocationPermission()) return false
        val existing = cur.effectiveOwnLocation
            ?: cur.displayMembers.firstOrNull { it.userId == cur.currentUser?.id }?.location
        _state.update {
            it.copy(
                cameraTarget = existing?.let { e -> CameraTarget(e.latitude, e.longitude, 15.8) } ?: it.cameraTarget,
                centeredOnMe = true
            )
        }
        // A fresh fix re-centers the map once it arrives (or centers it the first time).
        fetchOwnLocationOnce(centerCamera = true, uploadToServer = true)
        return true
    }

    /** Fits everyone in the group who shares a location on the map. */
    fun showEveryone() {
        fitMembers(_state.value.displayMembers.filter { it.sharingVisible })
    }

    /** Fits these people on the map (one person: centers on them). */
    fun fitMembers(members: List<GroupMemberLiveDto>) {
        val points = members.mapNotNull { m -> m.location?.let { it.latitude to it.longitude } }
        if (points.isEmpty()) return
        val target = if (points.size == 1) CameraTarget(points[0].first, points[0].second, 15.5) else cameraToFit(points, minZoom = 2.0)
        _state.update { it.copy(cameraTarget = target, centeredOnMe = false) }
    }

    /** The user moved the map: the locate button goes back to "center on me". */
    fun mapMovedByUser() {
        if (_state.value.centeredOnMe) _state.update { it.copy(centeredOnMe = false) }
    }

    private fun observeRealtimeEvents() {
        viewModelScope.launch {
            repo.realtimeEvents.collect { ev ->
                when (ev.type) {
                    "session.revoked" -> {
                        val raw = ev.rawPayload
                        val msg = when {
                            raw.contains("account_deleted") -> "Your account was removed by an administrator."
                            raw.contains("account_suspended") -> "Your account has been suspended by an administrator."
                            else -> "Your session expired. Please sign in again."
                        }
                        forceLogoutLocally(msg)
                    }
                    com.sanka.app.data.api.SankaWebSocket.EVENT_CONNECTED -> refreshLiveNow()
                    "member.location", "member.device", "member.profile" -> requestLiveRefresh()
                    "bubbles.updated" -> loadBubbles()
                }
            }
        }
    }

    /** Bubble alerts and system notifications are raised app-wide by [SankaInbox]; the UI only reacts. */
    private fun observeInbox() {
        viewModelScope.launch {
            inbox.unavailableChats.collect { threadId ->
                _state.update {
                    if (it.activeChatThreadId == threadId) {
                        it.copy(activeChatThreadId = null, errorMessage = "This conversation is no longer available.")
                    } else it
                }
            }
        }
        viewModelScope.launch {
            inbox.banners.collect { msg -> _state.update { it.copy(bannerMessage = msg) } }
        }
        viewModelScope.launch {
            inbox.signals.collect { signal ->
                if (!_state.value.isAuthenticated) return@collect
                when (signal) {
                    InboxSignal.GROUPS_CHANGED -> loadGroups()
                    InboxSignal.GROUP_INVITES_CHANGED -> loadIncomingGroupInvites()
                    InboxSignal.BUBBLE_EVENTS_CHANGED -> loadBubbleEvents()
                }
            }
        }
    }

    // ---- Inbox & Chat ----
    fun setInboxSegment(segment: InboxSegment) {
        _state.update { it.copy(inboxSegment = segment) }
        if (segment == InboxSegment.ALERTS) inbox.refreshNotifications() else inbox.refreshThreads()
    }

    fun openChat(threadId: String) {
        openingChat?.cancel()
        _state.update { it.showingChat(threadId) }
    }

    fun removeChat(threadId: String) {
        val group = inboxState.value.thread(threadId)?.isGroup == true
        if (_state.value.activeChatThreadId == threadId) _state.update { it.copy(activeChatThreadId = null) }
        inbox.clearThread(
            threadId,
            onSuccess = { _state.update { it.copy(bannerMessage = if (group) "Chat history cleared" else "Conversation removed") } },
            onError = ::showError
        )
    }

    fun closeChat() {
        _state.value.activeChatThreadId?.let { inbox.closeConversation(it) }
        _state.update { it.copy(activeChatThreadId = null) }
        inbox.refreshThreads()
    }

    private var openingChat: Job? = null

    fun openChatWith(userId: String) {
        if (userId == _state.value.currentUser?.id) return
        if (userId.isBlank()) return showError("Couldn't identify this member.")
        openChat(OpenChatRequest(userId = userId))
    }

    fun openGroupChat(groupId: String) = openChat(OpenChatRequest(groupId = groupId))

    private fun openChat(request: OpenChatRequest) {
        openingChat?.cancel()
        _state.update { it.copy(openingChatUserId = request.userId) }
        openingChat = viewModelScope.launch {
            try {
                val chat = inbox.openThread(request)
                _state.update { it.showingChat(chat.id) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _state.update { it.copy(openingChatUserId = null, errorMessage = err.apiMessage("Couldn't open chat")) }
            }
        }
    }

    /** Handles taps on Sanka system notifications. */
    fun handleNotificationTap(openChatThreadId: String?, openInbox: Boolean) {
        if (!_state.value.isAuthenticated) return
        when {
            !openChatThreadId.isNullOrBlank() -> {
                openChat(openChatThreadId)
                inbox.refreshThreads()
            }
            openInbox -> {
                openingChat?.cancel()
                _state.update { it.copy(activeTab = SankaTab.INBOX, inboxSegment = InboxSegment.ALERTS, activeChatThreadId = null, openingChatUserId = null) }
                inbox.refreshNotifications()
            }
        }
    }

    fun respondInviteFromInbox(inviteId: String, accept: Boolean) {
        val groupName = _state.value.incomingGroupInvites.firstOrNull { it.id == inviteId }?.groupName
        viewModelScope.launch {
            runCatching { repo.apiFor().respondGroupInvite(inviteId, RespondGroupInviteRequest(accept, true)) }
                .onSuccess {
                    inbox.resolveInviteNotification(inviteId, if (accept) "accepted" else "declined")
                    loadIncomingGroupInvites()
                    loadGroups()
                    _state.update {
                        it.copy(
                            errorMessage = null,
                            bannerMessage = if (accept) "Joined private group" else "Invitation declined"
                        )
                    }
                    if (accept) requestStartSharing(groupName)
                }
                .onFailure { err ->
                    val msg = err.apiMessage("Couldn't answer the invite")
                    if (msg.contains("not found", ignoreCase = true) || msg.contains("expired", ignoreCase = true)) {
                        inbox.resolveInviteNotification(inviteId, "expired")
                    }
                    _state.update { it.copy(errorMessage = msg) }
                }
        }
    }

    fun openAdminConsole(open: Boolean) {
        _state.update { it.copy(showAdminConsole = open) }
        if (open) loadAdminData()
    }

    fun handleDeepLink(rawUri: String?) {
        if (rawUri.isNullOrBlank()) return
        val parsed = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return
        val isJoin = (parsed.scheme == "sanka" && parsed.host == "join") ||
            ((parsed.scheme == "http" || parsed.scheme == "https") && parsed.path.orEmpty().startsWith("/join/"))
        if (isJoin) {
            if (_state.value.isAuthenticated) {
                _state.update { it.copy(activeTab = SankaTab.GROUPS) }
                joinGroupFromScan(rawUri)
            } else {
                _state.update { it.copy(errorMessage = "Sign in first, then open or scan the group code again") }
            }
            return
        }
        val isInvite = (parsed.scheme == "sanka" && parsed.host == "invite") ||
            parsed.path.orEmpty().contains("/invite/")
        val token = if (isInvite) com.sanka.app.ui.components.extractInviteToken(rawUri) else ""
        val serverParam = parsed.getQueryParameter("server")
            ?: if (parsed.scheme == "http" || parsed.scheme == "https") {
                "${parsed.scheme}://${parsed.authority}"
            } else null

        if (token.isNotBlank()) {
            _state.update { it.copy(pendingInviteToken = token) }
        }
        if (!serverParam.isNullOrBlank() && !_state.value.isAuthenticated) {
            checkServer(serverParam)
        }
    }

    fun clearMessages() {
        _state.update { it.copy(errorMessage = null, bannerMessage = null) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun clearBanner() {
        _state.update { it.copy(bannerMessage = null) }
    }

    fun showError(message: String) {
        _state.update { it.copy(errorMessage = message) }
    }

    fun selectTab(tab: SankaTab) {
        openingChat?.cancel()
        val closingChat = _state.value.activeChatThreadId.takeIf { tab != SankaTab.INBOX }
        closingChat?.let { inbox.closeConversation(it) }
        _state.update {
            it.copy(
                activeTab = tab,
                openingChatUserId = null,
                showAdminConsole = false,
                activeChatThreadId = if (closingChat != null) null else it.activeChatThreadId
            )
        }
        when (tab) {
            SankaTab.MAP -> _state.value.selectedGroupId?.let { loadGroupLive(it, refreshTrigger = "map") }
            SankaTab.GROUPS -> {
                loadGroups()
                loadIncomingGroupInvites()
                loadBubbles()
            }
            SankaTab.INBOX -> {
                inbox.refreshThreads()
                inbox.refreshNotifications()
                loadIncomingGroupInvites()
            }
            SankaTab.BUBBLES -> {
                loadBubbles()
                loadBubbleEvents()
            }
            SankaTab.ADMIN -> loadAdminData()
            SankaTab.SETTINGS -> {
                refreshMe()
                loadBubbles()
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        repo.store.themeMode = mode
        _state.update { it.copy(themeMode = mode) }
    }

    fun setAccentColor(hex: String) {
        repo.store.accentColorHex = hex
        _state.update { it.copy(accentColorHex = hex) }
    }

    fun setTextSizePreference(pref: TextSizePreference) {
        repo.store.textSizePreference = pref
        _state.update { it.copy(textSizePreference = pref) }
    }

    fun setLiquidGlassEnabled(enabled: Boolean) {
        repo.store.liquidGlassEnabled = enabled
        _state.update { it.copy(liquidGlassEnabled = enabled) }
    }

    fun openSetupWizard(startAtTour: Boolean = false) {
        _state.update { it.copy(showSetupWizard = true, setupWizardInitialStep = if (startAtTour) 1 else 0) }
    }

    fun completeSetupWizard() {
        repo.store.setupWizardCompleted = true
        _state.update { it.copy(showSetupWizard = false, setupWizardInitialStep = 0) }
    }

    fun hasForegroundLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasAlwaysLocationPermission(): Boolean {
        if (!hasForegroundLocationPermission()) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    /** True once, on the user's first entry onto the Map without location permission yet. */
    fun consumeFirstMapLocationPrompt(): Boolean {
        if (hasForegroundLocationPermission() || repo.store.askedMapForegroundLocation) return false
        repo.store.askedMapForegroundLocation = true
        return true
    }

    /** Shows the contextual "Always" location modal when starting sharing without background permission. */
    fun requestStartSharing(groupName: String? = null) {
        if (hasAlwaysLocationPermission()) {
            setTrackingEnabled(true)
            return
        }
        _state.update {
            it.copy(
                showAlwaysLocationPrompt = true,
                alwaysLocationPromptGroupName = groupName
            )
        }
    }

    fun dismissAlwaysLocationPrompt() {
        _state.update {
            it.copy(
                showAlwaysLocationPrompt = false,
                alwaysLocationPromptGroupName = null
            )
        }
        if (hasForegroundLocationPermission() && !_state.value.trackingEnabled) {
            setTrackingEnabled(true)
        }
    }

    fun clearAlwaysLocationPrompt() {
        _state.update {
            it.copy(
                showAlwaysLocationPrompt = false,
                alwaysLocationPromptGroupName = null
            )
        }
    }

    fun dismissPlaceAlertNotificationPrompt() {
        repo.store.askedPlaceAlertNotifications = true
        _state.update {
            it.copy(
                showPlaceAlertNotificationPrompt = false,
                placeAlertNotificationPlaceName = ""
            )
        }
    }

    private fun maybePromptNotificationsForPlaceAlert(placeName: String) {
        if (repo.store.askedPlaceAlertNotifications) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            repo.store.askedPlaceAlertNotifications = true
            return
        }
        val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            repo.store.askedPlaceAlertNotifications = true
            return
        }
        _state.update {
            it.copy(
                showPlaceAlertNotificationPrompt = true,
                placeAlertNotificationPlaceName = placeName
            )
        }
        fetchOwnLocationOnce(centerCamera = true)
    }

    fun checkServer(rawUrl: String, preserveError: Boolean = false) {
        val normalized = repo.normalizeServerUrl(rawUrl)
        if (normalized.isBlank()) {
            _state.update { it.copy(errorMessage = "Please enter your Sanka server URL") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = if (preserveError) it.errorMessage else null) }
            runCatching {
                repo.apiFor(normalized).getSystemStatus()
            }.onSuccess { status ->
                repo.store.serverUrl = normalized
                _state.update {
                    it.copy(
                        isLoading = false,
                        serverUrl = normalized,
                        serverChecked = true,
                        serverInitialized = status.initialized,
                        serverVersion = status.version,
                        registrationMode = status.registrationMode,
                        passwordSignupEnabled = status.passwordSignupEnabled ?: (status.registrationMode != "open"),
                        billingEnabled = status.billingEnabled,
                        oauthProviders = status.oauthProviders,
                        googleClientId = status.googleClientId
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(isLoading = false, errorMessage = "Cannot reach server: ${err.apiMessage("Network error")}")
                }
            }
        }
    }

    fun bootstrapAdmin(username: String, displayName: String, password: String) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                repo.apiFor(_state.value.serverUrl).bootstrapAdmin(
                    BootstrapAdminRequest(username.trim(), displayName.trim(), password, repo.store.deviceId)
                )
            }.onSuccess { pair ->
                repo.persistAuth(_state.value.serverUrl, pair)
                _state.update {
                    it.copy(
                        isLoading = false,
                        isAuthenticated = true,
                        currentUser = pair.user,
                        serverInitialized = true,
                        showSetupWizard = false,
                        setupWizardInitialStep = 0
                    )
                }
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Admin setup failed")) }
            }
        }
    }

    fun setAuthError(message: String) {
        _state.update { it.copy(isLoading = false, errorMessage = message) }
    }

    fun signInWithOAuth(
        provider: String,
        idToken: String,
        displayName: String? = null,
        inviteToken: String? = null
    ) {
        val cleanInvite = inviteToken?.takeIf { it.isNotBlank() }?.let {
            com.sanka.app.ui.components.extractInviteToken(it)
        } ?: ""
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                repo.apiFor(_state.value.serverUrl).signInWithOAuth(
                    OAuthSignInRequest(
                        provider = provider,
                        idToken = idToken,
                        displayName = displayName.orEmpty().trim(),
                        inviteToken = cleanInvite,
                        deviceId = repo.store.deviceId
                    )
                )
            }.onSuccess { pair ->
                repo.persistAuth(_state.value.serverUrl, pair)
                _state.update {
                    it.copy(
                        isLoading = false,
                        isAuthenticated = true,
                        currentUser = pair.user,
                        pendingInviteToken = "",
                        showSetupWizard = false,
                        setupWizardInitialStep = 0
                    )
                }
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Sign-in failed")) }
            }
        }
    }

    fun registerOpen(username: String, displayName: String, password: String) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                repo.apiFor(_state.value.serverUrl).registerOpen(
                    RegisterOpenRequest(username.trim(), displayName.trim(), password, repo.store.deviceId)
                )
            }.onSuccess { pair ->
                repo.persistAuth(_state.value.serverUrl, pair)
                _state.update {
                    it.copy(
                        isLoading = false,
                        isAuthenticated = true,
                        currentUser = pair.user,
                        showSetupWizard = false,
                        setupWizardInitialStep = 0
                    )
                }
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Registration failed")) }
            }
        }
    }

    fun changeUsernameOnce(newUsername: String) {
        val cleaned = newUsername.trim()
        if (cleaned.isBlank()) {
            _state.update { it.copy(errorMessage = "Please enter a new username.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                repo.apiFor().changeUsername(ChangeUsernameRequest(cleaned))
            }.onSuccess { updated ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        currentUser = updated,
                        bannerMessage = "Username changed to @${updated.username}."
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Could not change username")) }
            }
        }
    }

    fun deleteAccount(password: String, confirm: String = "") {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                repo.apiFor().deleteAccount(DeleteAccountRequest(password = password, confirm = confirm))
            }.onSuccess {
                LocationForegroundService.stop(app)
                historyCache.clear()
                repo.endLocalSession()
                inbox.reset()
                val targetServer = repo.store.serverUrl.ifBlank { BuildConfig.SANKA_CLOUD_URL }
                _state.update {
                    SankaUiState(
                        serverUrl = repo.store.serverUrl,
                        serverChecked = false,
                        themeMode = repo.store.themeMode,
                        accentColorHex = repo.store.accentColorHex,
                        textSizePreference = repo.store.textSizePreference,
                        liquidGlassEnabled = repo.store.liquidGlassEnabled,
                        bannerMessage = "Your account and all data have been permanently deleted."
                    )
                }
                if (targetServer.isNotBlank()) checkServer(targetServer)
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Failed to delete account")) }
            }
        }
    }

    fun registerWithInvite(token: String, username: String, displayName: String, password: String) {
        val cleanToken = com.sanka.app.ui.components.extractInviteToken(token)
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                repo.apiFor(_state.value.serverUrl).registerWithInvite(
                    RegisterInviteRequest(cleanToken, username.trim(), displayName.trim(), password, repo.store.deviceId)
                )
            }.onSuccess { pair ->
                repo.persistAuth(_state.value.serverUrl, pair)
                _state.update {
                    it.copy(
                        isLoading = false,
                        isAuthenticated = true,
                        currentUser = pair.user,
                        pendingInviteToken = "",
                        showSetupWizard = false,
                        setupWizardInitialStep = 0
                    )
                }
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Invite registration failed")) }
            }
        }
    }

    fun login(username: String, password: String) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                repo.apiFor(_state.value.serverUrl).login(
                    LoginRequest(username.trim(), password, repo.store.deviceId)
                )
            }.onSuccess { pair ->
                repo.persistAuth(_state.value.serverUrl, pair)
                _state.update {
                    it.copy(
                        isLoading = false,
                        isAuthenticated = true,
                        currentUser = pair.user,
                        showSetupWizard = false,
                        setupWizardInitialStep = 0
                    )
                }
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Invalid credentials")) }
            }
        }
    }

    fun logout() {
        locationRefreshFollowUpJob?.cancel()
        LocationForegroundService.stop(app)
        historyCache.clear()
        clearDiskCaches()
        viewModelScope.launch {
            repo.logout()
            inbox.reset()
            val targetServer = repo.store.serverUrl.ifBlank { BuildConfig.SANKA_CLOUD_URL }
            _state.update {
                SankaUiState(
                    serverUrl = repo.store.serverUrl,
                    serverChecked = false,
                    themeMode = repo.store.themeMode,
                    accentColorHex = repo.store.accentColorHex,
                    textSizePreference = repo.store.textSizePreference,
                    liquidGlassEnabled = repo.store.liquidGlassEnabled
                )
            }
            if (targetServer.isNotBlank()) checkServer(targetServer)
        }
    }

    fun refreshAll() {
        refreshMe()
        inbox.catchUp(postAlerts = false)
        loadGroups()
        loadIncomingGroupInvites()
        loadBubbles()
        loadBubbleEvents()
        pushCurrentDeviceStatus()
        fetchOwnLocationOnce(centerCamera = false, uploadToServer = true)
        if ((repo.store.allowLocationRequests || !repo.store.locationRequestsOptedOut) && repo.canAnswerLocationRequests()) {
            viewModelScope.launch {
                val ok = repo.syncLocationRefreshRegistration(true)
                _state.update { it.copy(allowLocationRequests = ok) }
            }
        }
        if (_state.value.currentUser?.role == "admin") {
            loadAdminData()
        }
    }

    fun refreshMe() {
        viewModelScope.launch {
            runCatching { repo.apiFor().getMe() }.onSuccess { user ->
                repo.store.saveUser(user)
                _state.update { it.copy(currentUser = user) }
            }
        }
    }

    fun uploadAvatar(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            val jpegBytes = AvatarImageCache.encodeSquareAvatarJpeg(app, uri)
            if (jpegBytes == null) {
                _state.update { it.copy(isLoading = false, errorMessage = "Could not read selected image") }
                return@launch
            }
            runCatching {
                val body = jpegBytes.toRequestBody("image/jpeg".toMediaType())
                repo.apiFor().uploadAvatar(body)
            }.onSuccess { updated ->
                val fullUrl = AvatarImageCache.resolveFullUrl(_state.value.serverUrl, updated.avatarUrl)
                AvatarImageCache.put(fullUrl, jpegBytes)
                repo.store.saveUser(updated)
                _state.update {
                    it.copy(
                        isLoading = false,
                        currentUser = updated,
                        bannerMessage = "Profile picture updated — your PhotoPin is live!"
                    )
                }
                _state.value.selectedGroupId?.let { loadGroupLive(it) }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Failed to upload photo")) }
            }
        }
    }

    fun removeAvatar() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching { repo.apiFor().deleteAvatar() }
                .onSuccess { updated ->
                    repo.store.saveUser(updated)
                    _state.update {
                        it.copy(
                            isLoading = false,
                            currentUser = updated,
                            bannerMessage = "Profile picture removed"
                        )
                    }
                    _state.value.selectedGroupId?.let { loadGroupLive(it) }
                }
                .onFailure { err ->
                    _state.update { it.copy(isLoading = false, errorMessage = err.apiMessage("Failed to remove photo")) }
                }
        }
    }

    fun pushCurrentDeviceStatus() {
        val status = runCatching { DeviceInfoCollector.collect(app, repo.store.deviceId) }.getOrNull() ?: return
        _state.update { it.copy(ownDevice = status) }
        viewModelScope.launch {
            runCatching { repo.apiFor().updateDevice(status) }
                .onSuccess { updated ->
                    _state.update { cur ->
                        val merged = if (updated.appVersion.isBlank()) updated.copy(appVersion = status.appVersion) else updated
                        cur.copy(ownDevice = merged)
                    }
                }
        }
    }

    fun setTrackingEnabled(enabled: Boolean) {
        repo.store.trackingEnabled = enabled
        _state.update { it.copy(trackingEnabled = enabled) }
        if (enabled) {
            LocationForegroundService.start(app)
            fetchOwnLocationOnce(centerCamera = true, uploadToServer = true)
            pushCurrentDeviceStatus()
            if (!repo.store.locationRequestsOptedOut && repo.canAnswerLocationRequests()) {
                viewModelScope.launch {
                    val ok = repo.syncLocationRefreshRegistration(true)
                    _state.update { it.copy(allowLocationRequests = ok) }
                }
            }
        } else {
            LocationForegroundService.stop(app)
            if (_state.value.allowLocationRequests) {
                _state.update { it.copy(allowLocationRequests = false) }
                viewModelScope.launch { repo.syncLocationRefreshRegistration(false) }
            }
        }
    }

    fun canAnswerLocationRequests(): Boolean = repo.canAnswerLocationRequests()

    fun setAllowLocationRequests(enabled: Boolean) {
        if (!enabled) {
            repo.store.locationRequestsOptedOut = true
        } else if (!repo.canAnswerLocationRequests()) {
            _state.update {
                it.copy(
                    allowLocationRequests = false,
                    errorMessage = "Location requests need HTTPS, background tracking, and Allow all the time precise location."
                )
            }
            return
        } else {
            repo.store.locationRequestsOptedOut = false
        }
        _state.update { it.copy(allowLocationRequests = enabled) }
        viewModelScope.launch {
            val ok = repo.syncLocationRefreshRegistration(enabled)
            if (enabled && !ok) {
                _state.update {
                    it.copy(
                        allowLocationRequests = false,
                        errorMessage = "Could not register location requests right now."
                    )
                }
            }
        }
    }

    fun setHighPrecision(enabled: Boolean) {
        repo.store.highPrecisionTracking = enabled
        _state.update { it.copy(highPrecision = enabled) }
        if (_state.value.trackingEnabled) {
            LocationForegroundService.start(app)
        }
    }

    fun updateGlobalSharing(enabled: Boolean, pauseMinutes: Int? = null) {
        viewModelScope.launch {
            runCatching {
                repo.apiFor().updateGlobalSharing(UpdateGlobalSharingRequest(enabled, pauseMinutes))
            }.onSuccess { updated ->
                repo.store.saveUser(updated)
                val msg = when {
                    !enabled -> "Sharing paused in all groups"
                    pauseMinutes != null && pauseMinutes > 0 -> {
                        val hrs = pauseMinutes / 60
                        if (hrs >= 1) "Sharing paused for $hrs ${if (hrs == 1) "hour" else "hours"}" else "Sharing paused for $pauseMinutes min"
                    }
                    else -> "Location sharing resumed"
                }
                _state.update { it.copy(currentUser = updated, errorMessage = null, bannerMessage = msg) }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.apiMessage()) }
            }
        }
    }

    fun clearHistory(hoursAgo: Long? = null) {
        viewModelScope.launch {
            val beforeIso = hoursAgo?.let { Instant.now().minus(it, ChronoUnit.HOURS).toString() }
            runCatching { repo.apiFor().deleteOwnHistory(beforeIso) }
                .onSuccess { res ->
                    _state.update { it.copy(bannerMessage = "Cleared ${res.deletedPoints} recorded location points") }
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    // ---- Private Groups ----

    private var locationRefreshFollowUpJob: Job? = null
    private var memberCheckTimeoutJob: Job? = null
    private val memberCheckBaselines = mutableMapOf<String, String>()

    fun reconnectRealtime() {
        repo.connectRealtimeIfAuthenticated()
    }

    fun retryMemberCheck(member: GroupMemberLiveDto) {
        val gid = _state.value.selectedGroupId ?: return
        _state.update { it.copy(timedOutMemberIds = it.timedOutMemberIds - member.userId) }
        loadGroupLive(gid, refreshTrigger = "member", refreshMemberId = member.userId)
    }

    fun loadGroups() {
        viewModelScope.launch {
            runCatching { repo.apiFor().listGroups().groups }.onSuccess { list ->
                val currentSel = _state.value.selectedGroupId
                val nextSel = when {
                    currentSel != null && list.any { it.id == currentSel } -> currentSel
                    else -> list.firstOrNull()?.id
                }
                val previous = _state.value.groups
                previous.filter { old -> list.none { it.id == old.id } }.forEach { inbox.dropGroupChat(it.id) }
                if (previous != list) inbox.refreshThreads()
                val switchedOrFirst = nextSel != currentSel || _state.value.liveMembers.isEmpty()
                if (nextSel != currentSel) locationRefreshFollowUpJob?.cancel()
                _state.update { cur ->
                    cur.copy(
                        groups = list,
                        selectedGroupId = nextSel,
                        managingGroupDetail = cur.managingGroupDetail?.takeIf { detail -> list.any { it.id == detail.id } },
                        liveMembers = if (nextSel != currentSel) emptyList() else cur.liveMembers,
                        historyMember = if (nextSel != currentSel) null else cur.historyMember,
                        historyResponse = if (nextSel != currentSel) null else cur.historyResponse
                    )
                }
                if (nextSel != null) {
                    val trigger = if (switchedOrFirst && _state.value.activeTab == SankaTab.MAP) "map" else null
                    loadGroupLive(nextSel, refreshTrigger = trigger)
                }
            }
        }
    }

    fun selectGroup(groupId: String) {
        locationRefreshFollowUpJob?.cancel()
        memberCheckTimeoutJob?.cancel()
        memberCheckBaselines.clear()
        _state.update {
            it.copy(
                selectedGroupId = groupId,
                historyMember = null,
                historyResponse = null,
                groupLiveError = null,
                checkingMemberIds = emptySet(),
                timedOutMemberIds = emptySet()
            )
        }
        loadGroupLive(groupId, refreshTrigger = "map")
    }

    fun loadGroupLive(
        groupId: String,
        refreshTrigger: String? = null,
        refreshMemberId: String? = null,
        allowRetryOnEmpty: Boolean = true
    ) {
        if (_state.value.liveMembers.isEmpty()) {
            _state.update { it.copy(isLoadingGroupLive = true, groupLiveError = null) }
        }
        viewModelScope.launch {
            runCatching { repo.apiFor().getGroupLive(groupId) }.onSuccess { resp ->
                val firstLoc = resp.members.firstOrNull { it.location != null }?.location
                val viewerId = _state.value.currentUser?.id
                _state.update { cur ->
                    if (cur.selectedGroupId != groupId) return@update cur
                    val updatedIds = resp.members.filter { m ->
                        val base = memberCheckBaselines[m.userId]
                        base != null && m.location?.recordedAt != null && m.location.recordedAt != base
                    }.map { it.userId }.toSet()
                    updatedIds.forEach { memberCheckBaselines.remove(it) }
                    cur.copy(
                        liveMembers = resp.members,
                        isLoadingGroupLive = false,
                        groupLiveError = null,
                        checkingMemberIds = cur.checkingMemberIds - updatedIds,
                        timedOutMemberIds = cur.timedOutMemberIds - updatedIds,
                        cameraTarget = if (cur.cameraTarget == null && firstLoc != null) {
                            CameraTarget(firstLoc.latitude, firstLoc.longitude, 14.0)
                        } else cur.cameraTarget
                    )
                }
                if (_state.value.selectedGroupId != groupId) return@onSuccess
                val trigger = refreshTrigger ?: return@onSuccess
                val targetId = if (trigger == "member") refreshMemberId else null
                if (trigger == "member" && targetId == null) return@onSuccess
                val nowMs = System.currentTimeMillis()
                val targets = resp.members.filter {
                    needsLocationRefresh(it, viewerId, trigger, targetId, nowMs)
                }
                if (resp.supportsLocationRefresh && targets.isNotEmpty()) {
                    val targetIds = targets.map { it.userId }.toSet()
                    targets.forEach { memberCheckBaselines[it.userId] = it.location?.recordedAt.orEmpty() }
                    _state.update { cur ->
                        cur.copy(
                            checkingMemberIds = cur.checkingMemberIds + targetIds,
                            timedOutMemberIds = cur.timedOutMemberIds - targetIds
                        )
                    }
                    memberCheckTimeoutJob?.cancel()
                    memberCheckTimeoutJob = viewModelScope.launch {
                        delay(15_000L)
                        _state.update { cur ->
                            val stillPending = cur.checkingMemberIds.intersect(targetIds)
                            if (stillPending.isEmpty()) cur
                            else cur.copy(
                                checkingMemberIds = cur.checkingMemberIds - stillPending,
                                timedOutMemberIds = cur.timedOutMemberIds + stillPending
                            )
                        }
                    }
                    runCatching {
                        repo.apiFor().requestGroupRefresh(
                            groupId,
                            LocationRefreshRequest(trigger = trigger, memberId = targetId)
                        )
                    }.onSuccess {
                        scheduleRefreshFollowUp(groupId)
                    }.onFailure { err ->
                        _state.update { cur ->
                            cur.copy(
                                checkingMemberIds = cur.checkingMemberIds - targetIds,
                                timedOutMemberIds = cur.timedOutMemberIds + targetIds
                            )
                        }
                        if (trigger == "manual") {
                            val isRateLimit = (err as? retrofit2.HttpException)?.code() == 429
                            if (!isRateLimit) {
                                _state.update { it.copy(errorMessage = err.apiMessage("Couldn't refresh locations")) }
                            }
                        }
                    }
                }
            }.onFailure {
                _state.update { cur ->
                    if (cur.selectedGroupId != groupId) cur
                    else cur.copy(
                        isLoadingGroupLive = false,
                        groupLiveError = if (cur.liveMembers.isEmpty()) "Couldn't load your group's locations. Check your connection and try again." else cur.groupLiveError
                    )
                }
                if (allowRetryOnEmpty && _state.value.selectedGroupId == groupId && _state.value.liveMembers.isEmpty()) {
                    delay(2_500L)
                    if (_state.value.selectedGroupId == groupId && _state.value.liveMembers.isEmpty()) {
                        loadGroupLive(groupId, refreshTrigger, refreshMemberId, allowRetryOnEmpty = false)
                    }
                }
            }
        }
    }

    private fun scheduleRefreshFollowUp(groupId: String) {
        locationRefreshFollowUpJob?.cancel()
        locationRefreshFollowUpJob = viewModelScope.launch {
            delay(4_000L)
            if (_state.value.selectedGroupId != groupId) return@launch
            loadGroupLive(groupId)
            delay(6_000L)
            if (_state.value.selectedGroupId != groupId) return@launch
            loadGroupLive(groupId)
            delay(8_000L)
            if (_state.value.selectedGroupId != groupId) return@launch
            loadGroupLive(groupId)
        }
    }

    fun focusOnMember(member: GroupMemberLiveDto) {
        val loc = member.location ?: return
        _state.update { it.copy(cameraTarget = CameraTarget(loc.latitude, loc.longitude, 15.5), centeredOnMe = false) }
    }

    fun focusOnCoordinate(lat: Double, lng: Double, zoom: Double = 15.0) {
        _state.update { it.copy(cameraTarget = CameraTarget(lat, lng, zoom)) }
    }

    fun createGroup(name: String, icon: String, accentColor: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().createGroup(CreateGroupRequest(name.trim(), icon, accentColor)) }
                .onSuccess { created ->
                    _state.update { it.copy(bannerMessage = "Private group '${created.name}' created", selectedGroupId = created.id) }
                    loadGroups()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun toggleGroupSharing(groupId: String, enabled: Boolean) {
        val groupName = _state.value.groups.firstOrNull { it.id == groupId }?.name
        viewModelScope.launch {
            runCatching { repo.apiFor().updateMyGroupSharing(groupId, UpdateGroupSharingRequest(enabled)) }
                .onSuccess {
                    loadGroups()
                    _state.update {
                        it.copy(bannerMessage = if (enabled) "Sharing enabled for group" else "Sharing paused for group")
                    }
                    if (enabled) requestStartSharing(groupName)
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun inviteToGroup(groupId: String, username: String) {
        viewModelScope.launch {
            runCatching {
                repo.apiFor().inviteGroupMember(
                    groupId,
                    InviteGroupMemberRequest(
                        username = username.trim(),
                        ttlHours = 72,
                        maxUses = if (username.isBlank()) JOIN_CODE_MAX_USES else 1
                    )
                )
            }
                .onSuccess { inv ->
                    if (inv.joinCode.isNotBlank()) {
                        _state.update { it.copy(latestGroupJoinCode = inv.joinCode, bannerMessage = "Private join code ready") }
                    } else {
                        _state.update { it.copy(bannerMessage = "Invitation sent to @$username") }
                    }
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun clearLatestJoinCode() {
        _state.update { it.copy(latestGroupJoinCode = null) }
    }

    fun clearManagingGroupDetail() {
        _state.update { it.copy(managingGroupDetail = null, groupDetailError = null) }
    }

    fun loadGroupDetail(groupId: String) {
        _state.update { it.copy(groupDetailError = null) }
        viewModelScope.launch {
            runCatching { repo.apiFor().getGroupDetail(groupId) }
                .onSuccess { detail -> _state.update { it.copy(managingGroupDetail = detail, groupDetailError = null) } }
                .onFailure { err ->
                    val msg = err.apiMessage("Couldn't load group members.")
                    _state.update { it.copy(groupDetailError = msg, errorMessage = msg) }
                }
        }
    }

    fun updateGroup(groupId: String, name: String, icon: String, accentColor: String) {
        viewModelScope.launch {
            runCatching {
                repo.apiFor().updateGroup(groupId, UpdateGroupRequest(name.trim(), icon, accentColor))
            }.onSuccess { detail ->
                _state.update { it.copy(managingGroupDetail = detail, bannerMessage = "Group updated") }
                loadGroups()
            }.onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun removeGroupMember(groupId: String, userId: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().removeGroupMember(groupId, userId) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "Member removed") }
                    loadGroupDetail(groupId)
                    loadGroups()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun leaveGroup(groupId: String, onComplete: () -> Unit = {}) {
        val myId = _state.value.currentUser?.id ?: return
        viewModelScope.launch {
            runCatching { repo.apiFor().removeGroupMember(groupId, myId) }
                .onSuccess {
                    inbox.dropGroupChat(groupId)
                    _state.update { cur ->
                        cur.copy(
                            managingGroupDetail = null,
                            selectedGroupId = if (cur.selectedGroupId == groupId) null else cur.selectedGroupId,
                            historyMember = if (cur.selectedGroupId == groupId) null else cur.historyMember,
                            historyResponse = if (cur.selectedGroupId == groupId) null else cur.historyResponse,
                            liveMembers = if (cur.selectedGroupId == groupId) emptyList() else cur.liveMembers,
                            bannerMessage = "Left group"
                        )
                    }
                    loadGroups()
                    onComplete()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun deleteGroup(groupId: String, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repo.apiFor().deleteGroup(groupId) }
                .onSuccess {
                    inbox.dropGroupChat(groupId)
                    _state.update { cur ->
                        cur.copy(
                            managingGroupDetail = null,
                            selectedGroupId = if (cur.selectedGroupId == groupId) null else cur.selectedGroupId,
                            historyMember = if (cur.selectedGroupId == groupId) null else cur.historyMember,
                            historyResponse = if (cur.selectedGroupId == groupId) null else cur.historyResponse,
                            liveMembers = if (cur.selectedGroupId == groupId) emptyList() else cur.liveMembers,
                            bannerMessage = "Group deleted"
                        )
                    }
                    loadGroups()
                    onComplete()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun loadIncomingGroupInvites() {
        viewModelScope.launch {
            runCatching { repo.apiFor().listIncomingGroupInvites().invites }
                .onSuccess { list -> _state.update { it.copy(incomingGroupInvites = list) } }
        }
    }

    fun respondGroupInvite(inviteId: String, accept: Boolean, sharingEnabled: Boolean) {
        val groupName = _state.value.incomingGroupInvites.firstOrNull { it.id == inviteId }?.groupName
        viewModelScope.launch {
            runCatching { repo.apiFor().respondGroupInvite(inviteId, RespondGroupInviteRequest(accept, sharingEnabled)) }
                .onSuccess {
                    inbox.resolveInviteNotification(inviteId, if (accept) "accepted" else "declined")
                    loadIncomingGroupInvites()
                    loadGroups()
                    _state.update { it.copy(bannerMessage = if (accept) "Joined private group" else "Invitation declined") }
                    if (accept && sharingEnabled) requestStartSharing(groupName)
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun joinGroupByCode(code: String, sharingEnabled: Boolean, onResult: (String?) -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repo.apiFor().joinGroupByCode(JoinGroupCodeRequest(code.trim(), sharingEnabled)) }
                .onSuccess { joined ->
                    _state.update {
                        it.copy(
                            selectedGroupId = joined.id,
                            bannerMessage = "Joined ${joined.name.ifBlank { "private group" }}"
                        )
                    }
                    loadGroups()
                    onResult(null)
                }
                .onFailure { err -> onResult(err.apiMessage("Could not join group")) }
        }
    }

    /** Joins from a scanned QR / opened link; accepts sanka://join links, share text, or a bare code. */
    fun joinGroupFromScan(raw: String) {
        val code = com.sanka.app.ui.components.extractGroupJoinCode(raw)
        if (code == null) {
            _state.update { it.copy(errorMessage = "That QR code isn't a Sanka group code") }
            return
        }
        joinGroupByCode(code, sharingEnabled = true) { err ->
            if (err != null) _state.update { it.copy(errorMessage = err) }
        }
    }

    // ---- Path History ----

    private data class CachedHistory(val groupId: String, val atMs: Long, val history: MemberHistoryResponse)
    private val historyCache = HashMap<String, CachedHistory>()
    private val diskJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun historyDiskFile(userId: String): java.io.File {
        val dir = java.io.File(app.cacheDir, "sanka_history")
        dir.mkdirs()
        return java.io.File(dir, "$userId.json")
    }

    private fun loadDiskHistory(userId: String): MemberHistoryResponse? = runCatching {
        val f = historyDiskFile(userId)
        if (!f.exists()) return null
        diskJson.decodeFromString<MemberHistoryResponse>(f.readText())
    }.getOrNull()

    private fun saveDiskHistory(userId: String, hist: MemberHistoryResponse) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                historyDiskFile(userId).writeText(diskJson.encodeToString(MemberHistoryResponse.serializer(), hist))
            }
        }
    }

    private fun bubblesDiskFile(): java.io.File = java.io.File(app.cacheDir, "sanka_bubbles.json")

    private fun loadCachedBubblesIfEmpty() {
        if (_state.value.bubbles.isNotEmpty()) return
        runCatching {
            val f = bubblesDiskFile()
            if (!f.exists()) return
            val list = diskJson.decodeFromString<BubblesListResponse>(f.readText()).bubbles
            if (list.isNotEmpty()) _state.update { it.copy(bubbles = list) }
        }
    }

    private fun persistBubblesCache(list: List<BubbleDto>) {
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
    fun openMemberHistory(member: GroupMemberLiveDto) {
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
        if (cached != null && now - cached.atMs < 30_000L) return
        viewModelScope.launch {
            // Ask for everything: the server clamps it to the days it keeps.
            val to = Instant.now()
            val from = to.minus(HISTORY_REQUEST_DAYS, ChronoUnit.DAYS)
            runCatching {
                repo.apiFor().getMemberHistory(gid, member.userId, from.toString(), to.toString())
            }.onSuccess { hist ->
                historyCache[member.userId] = CachedHistory(gid, System.currentTimeMillis(), hist)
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

    private var placesRefreshJob: Job? = null

    /** The server is still naming places: fetch the same window again a few times to fill them in. */
    private fun refreshPendingPlaces(groupId: String, member: GroupMemberLiveDto, from: String, to: String) {
        placesRefreshJob?.cancel()
        placesRefreshJob = viewModelScope.launch {
            repeat(3) {
                delay(6_000L)
                if (_state.value.historyMember?.userId != member.userId) return@launch
                val fresh = runCatching { repo.apiFor().getMemberHistory(groupId, member.userId, from, to) }.getOrNull()
                    ?: return@repeat
                historyCache[member.userId] = CachedHistory(groupId, System.currentTimeMillis(), fresh)
                _state.update {
                    if (it.historyMember?.userId == member.userId) it.copy(historyResponse = fresh) else it
                }
                if (!fresh.placesPending) return@launch
            }
        }
    }

    /** Picks a journey: the map highlights its path and the list shows only it. */
    fun selectJourney(entry: TimelineEntryDto) {
        _state.update { it.copy(selectedJourneyId = entry.startedAt, journeyPlaces = emptyList()) }
        focusTimelineEntry(entry)
        loadJourneyPlaces(entry)
    }

    /** Back from a journey to the member's page: routes hide again and the map returns to them. */
    fun clearSelectedJourney() {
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

    private var journeyPlacesJob: Job? = null

    /**
     * Names points along a journey so the replay can say where it is. The server answers from its
     * cache right away and looks up the rest in the background, so ask again while it is pending.
     */
    private fun loadJourneyPlaces(entry: TimelineEntryDto) {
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
    fun focusTimelineEntry(entry: TimelineEntryDto) {
        val hist = _state.value.historyResponse ?: return
        _state.update { it.copy(cameraTarget = cameraToFit(entryPoints(hist, entry))) }
    }

    private fun entryPoints(hist: MemberHistoryResponse, entry: TimelineEntryDto): List<Pair<Double, Double>> = buildList {
        add(entry.startLat to entry.startLng)
        add(entry.endLat to entry.endLng)
        entry.segments.mapNotNull { hist.segments.getOrNull(it) }.forEach { seg ->
            seg.points.forEach { add(it.latitude to it.longitude) }
        }
    }

    fun closeMemberHistory() {
        placesRefreshJob?.cancel()
        journeyPlacesJob?.cancel()
        encountersJob?.cancel()
        etaJob?.cancel()
        _state.update {
            it.copy(
                historyMember = null, historyResponse = null, historyError = null, selectedJourneyId = null,
                journeyPlaces = emptyList(), encounters = null
            )
        }
    }

    private var encountersJob: Job? = null

    /** How often you and [member] were together or nearly met; asked again while places are being named. */
    private fun loadEncounters(groupId: String, member: GroupMemberLiveDto) {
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

    private var etaJob: Job? = null

    /**
     * Works out how long it takes to get to [member] from where you are: a walk when close, else a
     * drive from the server's router (a rough guess shows until it answers, or if it can't).
     */
    fun refreshMemberEta(member: GroupMemberLiveDto) {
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

    fun toggleBubblesOnMap() {
        _state.update { it.copy(showBubblesOnMap = !it.showBubblesOnMap) }
    }

    fun toggleBubbleRadius() {
        val next = !_state.value.showBubbleRadius
        repo.store.showBubbleRadius = next
        _state.update { it.copy(showBubbleRadius = next, showBubblesOnMap = true) }
    }


    fun loadBubbles() {
        viewModelScope.launch {
            runCatching { repo.apiFor().listBubbles().bubbles }
                .onSuccess { list ->
                    _state.update { it.copy(bubbles = list) }
                    persistBubblesCache(list)
                }
        }
    }

    fun loadBubbleEvents() {
        viewModelScope.launch {
            runCatching { repo.apiFor().listBubbleEvents(50).events }
                .onSuccess { list -> _state.update { it.copy(bubbleEvents = list) } }
        }
    }

    fun startBubbleStudio(
        centerLat: Double? = null,
        centerLng: Double? = null,
        scope: String? = null,
        groupId: String? = null
    ) {
        val fallback = _state.value.effectiveOwnLocation
            ?: _state.value.liveMembers.firstOrNull { it.location != null }?.location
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

    fun editBubble(bubble: BubbleDto) {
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

    fun updateBubbleDraft(transform: (BubbleDraft) -> BubbleDraft) {
        _state.update { it.copy(bubbleDraft = transform(it.bubbleDraft)) }
    }

    fun saveBubbleDraft() {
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
                _state.update { it.copy(errorMessage = err.apiMessage("Failed to save place alert")) }
            }
        }
    }

    fun deleteBubble(bubbleId: String) {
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

    fun toggleBubbleMute(bubble: BubbleDto) {
        viewModelScope.launch {
            runCatching {
                repo.apiFor().updateBubbleSubscription(
                    bubble.id,
                    BubbleSubscriptionRequest(bubble.triggerOnEnter, bubble.triggerOnExit, !bubble.muted)
                )
            }.onSuccess { loadBubbles() }
        }
    }

    // ---- Admin Console (Account & Invite Management Only) ----

    fun loadAdminData() {
        if (_state.value.currentUser?.role != "admin") return
        viewModelScope.launch {
            launch { runCatching { repo.apiFor().adminOverview() }.onSuccess { ov -> _state.update { it.copy(adminOverview = ov) } } }
            launch { runCatching { repo.apiFor().adminListInvites().invites }.onSuccess { list -> _state.update { it.copy(adminInvites = list) } } }
            launch { runCatching { repo.apiFor().adminListUsers().users }.onSuccess { list -> _state.update { it.copy(adminUsers = list) } } }
            launch { runCatching { repo.apiFor().adminListLogs(60).logs }.onSuccess { list -> _state.update { it.copy(adminLogs = list) } } }
            launch { runCatching { repo.apiFor().adminGetMyLocation() }.onSuccess { fl -> _state.update { it.copy(adminFakeLocation = fl) } } }
        }
    }

    fun startFakeLocationPicker(lat: Double? = null, lng: Double? = null) {
        val cur = _state.value
        if (cur.currentUser?.role != "admin") return
        val saved = cur.adminFakeLocation
        val fallback = cur.effectiveOwnLocation ?: cur.liveMembers.firstOrNull { it.location != null }?.location
        val cLat = lat ?: saved?.takeIf { it.hasSavedCoordinates }?.latitude ?: fallback?.latitude ?: 14.5995
        val cLng = lng ?: saved?.takeIf { it.hasSavedCoordinates }?.longitude ?: fallback?.longitude ?: 120.9842
        _state.update {
            it.copy(
                showAdminConsole = false,
                fakeLocationDraft = FakeLocationDraft(
                    active = true,
                    latitude = cLat,
                    longitude = cLng,
                    activityType = saved?.activityType?.takeIf { a -> a.isNotBlank() } ?: "stationary",
                    label = saved?.label ?: "",
                    durationMinutes = 0
                ),
                cameraTarget = CameraTarget(cLat, cLng, 15.2)
            )
        }
    }

    fun updateFakeLocationDraft(transform: (FakeLocationDraft) -> FakeLocationDraft) {
        _state.update { it.copy(fakeLocationDraft = transform(it.fakeLocationDraft)) }
    }

    fun saveFakeLocation() {
        val cur = _state.value
        if (cur.currentUser?.role != "admin") return
        val d = cur.fakeLocationDraft
        viewModelScope.launch {
            runCatching {
                repo.apiFor().adminSetMyLocation(
                    SetAdminFakeLocationRequest(
                        enabled = true,
                        latitude = d.latitude,
                        longitude = d.longitude,
                        activityType = d.activityType,
                        label = d.label.trim(),
                        durationMinutes = d.durationMinutes.takeIf { it > 0 }
                    )
                )
            }.onSuccess { saved ->
                _state.update {
                    it.copy(
                        adminFakeLocation = saved,
                        fakeLocationDraft = it.fakeLocationDraft.copy(active = false),
                        cameraTarget = CameraTarget(saved.latitude, saved.longitude, 15.4),
                        bannerMessage = "Fake location active"
                    )
                }
                refreshLiveNow()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.apiMessage()) }
            }
        }
    }

    fun reEnableLastFakeLocation() {
        val saved = _state.value.adminFakeLocation
        if (saved == null || !saved.hasSavedCoordinates) {
            startFakeLocationPicker()
            return
        }
        _state.update {
            it.copy(
                fakeLocationDraft = FakeLocationDraft(
                    active = false,
                    latitude = saved.latitude,
                    longitude = saved.longitude,
                    activityType = saved.activityType.ifBlank { "stationary" },
                    label = saved.label,
                    durationMinutes = 0
                )
            )
        }
        saveFakeLocation()
    }

    fun disableFakeLocation() {
        if (_state.value.currentUser?.role != "admin") return
        viewModelScope.launch {
            runCatching { repo.apiFor().adminDeleteMyLocation() }
                .onSuccess { res ->
                    _state.update {
                        it.copy(
                            adminFakeLocation = res,
                            fakeLocationDraft = it.fakeLocationDraft.copy(active = false),
                            bannerMessage = "Fake location turned off"
                        )
                    }
                    fetchOwnLocationOnce(centerCamera = false, uploadToServer = true)
                    refreshLiveNow()
                }
                .onFailure { err ->
                    _state.update { it.copy(errorMessage = err.apiMessage()) }
                }
        }
    }

    suspend fun searchPlaces(query: String, biasLat: Double? = null, biasLng: Double? = null): List<PlaceSearchResultDto> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()
        return runCatching {
            repo.apiFor().searchPlaces(query = trimmed, lat = biasLat, lng = biasLng, limit = 6).results
        }.getOrDefault(emptyList())
    }

    fun adminSetDisplayName(userId: String, displayName: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminSetUserActive(userId, SetUserActiveRequest(displayName = displayName.trim())) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "Display name updated") }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun adminCreateUser(username: String, displayName: String, password: String, role: String) {
        viewModelScope.launch {
            runCatching {
                repo.apiFor().adminCreateUser(AdminCreateUserRequest(username.trim(), displayName.trim(), password, role))
            }.onSuccess { u ->
                _state.update { it.copy(bannerMessage = "User @${u.username} created") }
                loadAdminData()
            }.onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun adminSetUserRole(userId: String, role: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminSetUserActive(userId, SetUserActiveRequest(role = role)) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = if (role == "admin") "Promoted to Admin" else "Changed to Member") }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun adminResetPassword(userId: String, newPassword: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminResetUserPassword(userId, AdminResetPasswordRequest(newPassword)) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "Password reset; active sessions signed out") }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun adminSetSubscription(userId: String, tier: String, durationDays: Int) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminSetUserSubscription(userId, AdminSetSubscriptionRequest(tier, durationDays)) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = if (tier == "free") "Manual plan revoked" else "Plan updated") }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun adminDeleteUser(userId: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminDeleteUser(userId) }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "User deleted and signed out") }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun adminUpdateSettings(
        allowPasswordSignup: Boolean? = null,
        allowUsernameChange: Boolean? = null,
        auditLogRetentionDays: Int? = null
    ) {
        viewModelScope.launch {
            runCatching {
                repo.apiFor().adminUpdateSettings(
                    AdminUpdateSettingsRequest(allowPasswordSignup, allowUsernameChange, auditLogRetentionDays)
                )
            }.onSuccess {
                _state.update { it.copy(bannerMessage = "Server setting updated") }
                loadAdminData()
            }.onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun adminClearLogs() {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminClearLogs() }
                .onSuccess {
                    _state.update { it.copy(bannerMessage = "Activity logs cleared") }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun createAdminInvite(label: String, ttlHours: Int, maxUses: Int) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminCreateInvite(CreateAdminInviteRequest(label.trim(), ttlHours, maxUses)) }
                .onSuccess { inv ->
                    _state.update { it.copy(latestCreatedInvite = inv, bannerMessage = "User creation link generated") }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun revokeAdminInvite(inviteId: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminRevokeInvite(inviteId) }
                .onSuccess {
                    loadAdminData()
                    _state.update { it.copy(bannerMessage = "Invite link revoked") }
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }

    fun deleteAdminInvite(inviteId: String) {
        val before = _state.value.adminInvites
        _state.update { s -> s.copy(adminInvites = s.adminInvites.filterNot { it.id == inviteId }) }
        viewModelScope.launch {
            runCatching { repo.apiFor().adminDeleteInvite(inviteId) }
                .onSuccess {
                    _state.update { s ->
                        s.copy(
                            bannerMessage = "Invite deleted",
                            latestCreatedInvite = s.latestCreatedInvite?.takeIf { it.id != inviteId }
                        )
                    }
                }
                .onFailure { err -> _state.update { it.copy(adminInvites = before, errorMessage = err.apiMessage("Couldn't delete invite")) } }
        }
    }

    /** onlyInactive=true removes used, expired and revoked links; false removes every link. */
    fun clearAdminInvites(onlyInactive: Boolean) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminClearInvites(if (onlyInactive) "inactive" else "all") }
                .onSuccess { res ->
                    val noun = if (res.deleted == 1) "invite" else "invites"
                    _state.update { s ->
                        s.copy(
                            bannerMessage = if (res.deleted == 0) "Nothing to clear" else "Cleared ${res.deleted} $noun",
                            latestCreatedInvite = if (onlyInactive) s.latestCreatedInvite else null
                        )
                    }
                    loadAdminData()
                }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage("Couldn't clear invites")) } }
        }
    }

    fun setUserActive(userId: String, isActive: Boolean) {
        viewModelScope.launch {
            runCatching { repo.apiFor().adminSetUserActive(userId, SetUserActiveRequest(isActive)) }
                .onSuccess { loadAdminData() }
                .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
        }
    }
}

/** Camera centred on [points] and zoomed so their extent fits the visible part of the map. */
/** Frames [points]; [minZoom] keeps journeys at city level, people anywhere may need a wider view. */
internal fun cameraToFit(points: List<Pair<Double, Double>>, minZoom: Double = 10.0): CameraTarget {
    if (points.isEmpty()) return CameraTarget(0.0, 0.0, 2.0)
    val minLat = points.minOf { it.first }
    val maxLat = points.maxOf { it.first }
    val minLng = points.minOf { it.second }
    val maxLng = points.maxOf { it.second }
    val lat = (minLat + maxLat) / 2
    val lng = (minLng + maxLng) / 2
    val cosLat = kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.01)
    val spanM = maxOf((maxLat - minLat) * 111_320.0, (maxLng - minLng) * 111_320.0 * cosLat)
    if (spanM < 60) return CameraTarget(lat, lng, 16.0)
    // MapLibre: 512 dp per world at zoom 0; leave the span about 240 dp wide above the history sheet.
    val zoom = kotlin.math.log2(40_075_016.0 * cosLat * 240.0 / (512.0 * spanM))
    return CameraTarget(lat, lng, zoom.coerceIn(minZoom, 16.5))
}
