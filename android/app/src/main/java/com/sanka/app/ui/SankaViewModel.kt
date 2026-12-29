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
import com.sanka.app.data.billing.PlayBillingManager
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.*
import com.sanka.app.data.repo.InboxSignal
import com.sanka.app.data.repo.InboxState
import com.sanka.app.data.repo.SankaInbox
import com.sanka.app.data.repo.apiMessage
import com.sanka.app.data.repo.isUpgradeRequired
import com.sanka.app.data.repo.parseServerInstant
import com.sanka.app.ui.components.JOIN_CODE_MAX_USES
import com.sanka.app.ui.components.SankaFeatureFlags
import com.sanka.app.ui.components.SankaPaidTier
import com.sanka.app.service.DeviceInfoCollector
import com.sanka.app.service.LocationForegroundService
import com.sanka.app.ui.theme.SankaAppIconManager
import com.sanka.app.ui.theme.SankaAppIconPreset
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

class SankaViewModel(application: Application) : AndroidViewModel(application) {
    internal val app = application as SankaApplication
    internal val repo = app.repository
    val inbox: SankaInbox = app.inbox
    val inboxState: StateFlow<InboxState> = inbox.state
    val playBilling: PlayBillingManager = PlayBillingManager(application) { productId, token ->
        verifyGooglePurchase(productId, token)
    }

    internal val _state = MutableStateFlow(
        SankaUiState(
            serverUrl = if (SankaFeatureFlags.allowSelfHostedServer && repo.store.serverUrl.isNotBlank()) {
                repo.store.serverUrl
            } else {
                BuildConfig.SANKA_CLOUD_URL.trimEnd('/').also {
                    if (!SankaFeatureFlags.allowSelfHostedServer && repo.store.serverUrl != it) {
                        repo.store.serverUrl = it
                    }
                }
            },
            isAuthenticated = !repo.store.accessToken.isNullOrBlank() && repo.store.loadUser() != null,
            currentUser = repo.store.loadUser(),
            themeMode = repo.store.themeMode,
            accentColorHex = repo.store.accentColorHex,
            appIconPreset = repo.store.appIconPreset,
            appIconAppearance = repo.store.appIconAppearance,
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

    internal fun refreshLiveNow() {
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
                                cameraTarget = if (cur.cameraTarget == null) {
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
                    cameraTarget = if (centerCamera || cur.cameraTarget == null) {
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
        if (SankaFeatureFlags.allowSelfHostedServer && !serverParam.isNullOrBlank() && !_state.value.isAuthenticated) {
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

    fun setAppIconPreset(
        preset: SankaAppIconPreset,
        appearance: com.sanka.app.ui.theme.SankaAppIconAppearance = _state.value.appIconAppearance
    ) {
        if (!_state.value.canUseCustomIcon(preset)) {
            openPaywall(
                featurePrompt = "Unlock all 8 custom App Icon colors with Sanka Plus or Pro.",
                preferredPlan = SankaPaidTier.PLUS
            )
            return
        }
        if (_state.value.appIconPreset == preset && _state.value.appIconAppearance == appearance) return
        repo.store.appIconPreset = preset
        repo.store.appIconAppearance = appearance
        _state.update { it.copy(appIconPreset = preset, appIconAppearance = appearance) }
        SankaAppIconManager.applyLauncherIcon(app, preset, appearance)
    }

    fun openPaywall(featurePrompt: String? = null, preferredPlan: SankaPaidTier = SankaPaidTier.PRO) {
        _state.update {
            it.copy(
                showPaywall = true,
                paywallFeaturePrompt = featurePrompt,
                paywallPreferredPlan = preferredPlan
            )
        }
    }

    fun dismissPaywall() {
        _state.update { it.copy(showPaywall = false, paywallFeaturePrompt = null) }
    }

    fun loadEntitlements() {
        viewModelScope.launch {
            runCatching { repo.apiFor().getEntitlements() }
                .onSuccess { ent ->
                    _state.update { it.copy(entitlements = ent, billingEnabled = ent.billingEnabled) }
                }
        }
    }

    suspend fun verifyGooglePurchase(productId: String, purchaseToken: String) {
        val ent = repo.apiFor().verifyGooglePurchase(VerifyGooglePurchaseRequest(productId, purchaseToken))
        _state.update {
            it.copy(
                entitlements = ent,
                billingEnabled = ent.billingEnabled,
                showPaywall = false,
                paywallFeaturePrompt = null,
                bannerMessage = "Welcome to ${ent.resolvedDisplayName}!"
            )
        }
    }

    fun selectCircleGroup(groupId: String) {
        viewModelScope.launch {
            runCatching { repo.apiFor().setCircleGroup(SetCircleGroupRequest(groupId)) }
                .onSuccess { ent ->
                    _state.update { it.copy(entitlements = ent, bannerMessage = "Sanka Pro applied to group!") }
                }
                .onFailure { err ->
                    _state.update { it.copy(errorMessage = err.apiMessage("Failed to update covered group")) }
                }
        }
    }

    fun loadSafetyAlertPrefs() {
        viewModelScope.launch {
            runCatching { repo.apiFor().getSafetyAlertPrefs() }
                .onSuccess { prefs -> _state.update { it.copy(safetyAlertPrefs = prefs) } }
        }
    }

    fun updateSafetyAlertPrefs(prefs: SafetyAlertPrefsDto) {
        val prev = _state.value.safetyAlertPrefs
        _state.update { it.copy(safetyAlertPrefs = prefs) }
        viewModelScope.launch {
            runCatching { repo.apiFor().updateSafetyAlertPrefs(prefs) }
                .onSuccess { saved -> _state.update { it.copy(safetyAlertPrefs = saved) } }
                .onFailure { err ->
                    _state.update { it.copy(safetyAlertPrefs = prev) }
                    if (err.isUpgradeRequired()) {
                        val msg = err.apiMessage()
                        val tier = if (msg.contains("Sanka Pro", ignoreCase = true)) SankaPaidTier.PRO else SankaPaidTier.PLUS
                        openPaywall(featurePrompt = msg, preferredPlan = tier)
                    } else {
                        _state.update { it.copy(errorMessage = err.apiMessage("Failed to save alert settings")) }
                    }
                }
        }
    }

    fun triggerSOS(groupId: String? = null, message: String = "", onDone: (Boolean) -> Unit = {}) {
        if (_state.value.sendingSOS) return
        _state.update { it.copy(sendingSOS = true) }
        val loc = _state.value.effectiveOwnLocation ?: _state.value.ownLocation
        viewModelScope.launch {
            runCatching {
                repo.apiFor().triggerSOS(
                    TriggerSOSRequest(
                        groupId = groupId.orEmpty(),
                        latitude = loc?.latitude,
                        longitude = loc?.longitude,
                        message = message.trim()
                    )
                )
            }.onSuccess { ev ->
                val kind = if (ev.priority) "Priority SOS" else "SOS"
                val msg = if (ev.notifiedCount > 0) {
                    "$kind sent to ${ev.notifiedCount} member${if (ev.notifiedCount == 1) "" else "s"}"
                } else {
                    "$kind recorded (no other group members to notify)"
                }
                _state.update { it.copy(sendingSOS = false, bannerMessage = msg) }
                onDone(true)
            }.onFailure { err ->
                _state.update { it.copy(sendingSOS = false, errorMessage = err.apiMessage("Failed to send SOS")) }
                onDone(false)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        playBilling.endConnection()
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
        repo.store.markSetupWizardCompleted(_state.value.currentUser?.id)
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

    internal fun maybePromptNotificationsForPlaceAlert(placeName: String) {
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
        val effectiveRaw = if (SankaFeatureFlags.allowSelfHostedServer) rawUrl else BuildConfig.SANKA_CLOUD_URL
        val normalized = repo.normalizeServerUrl(effectiveRaw)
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
                        showSetupWizard = !repo.store.hasCompletedSetupWizard(pair.user.id),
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
                        showSetupWizard = !repo.store.hasCompletedSetupWizard(pair.user.id),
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
                        showSetupWizard = !repo.store.hasCompletedSetupWizard(pair.user.id),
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
                        appIconPreset = repo.store.appIconPreset,
                        appIconAppearance = repo.store.appIconAppearance,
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
                        showSetupWizard = !repo.store.hasCompletedSetupWizard(pair.user.id),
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
                        showSetupWizard = !repo.store.hasCompletedSetupWizard(pair.user.id),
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
                    appIconPreset = repo.store.appIconPreset,
                    appIconAppearance = repo.store.appIconAppearance,
                    textSizePreference = repo.store.textSizePreference,
                    liquidGlassEnabled = repo.store.liquidGlassEnabled
                )
            }
            if (targetServer.isNotBlank()) checkServer(targetServer)
        }
    }

    fun refreshAll() {
        refreshMe()
        loadEntitlements()
        loadSafetyAlertPrefs()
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
                .onFailure { err ->
                    if (err.isUpgradeRequired()) {
                        openPaywall(err.apiMessage(), SankaPaidTier.PLUS)
                    } else {
                        _state.update { it.copy(errorMessage = err.apiMessage()) }
                    }
                }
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
                .onFailure { err ->
                    if (err.isUpgradeRequired()) {
                        openPaywall(err.apiMessage(), SankaPaidTier.PLUS)
                    } else {
                        _state.update { it.copy(errorMessage = err.apiMessage()) }
                    }
                }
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
                .onFailure { err ->
                    val msg = err.apiMessage("Could not join group")
                    if (err.isUpgradeRequired()) {
                        openPaywall(msg, SankaPaidTier.PLUS)
                    }
                    onResult(msg)
                }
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


    // ---- Internal state shared with SankaViewModel extension files ----
    internal data class CachedHistory(val groupId: String, val atMs: Long, val history: MemberHistoryResponse)
    internal val historyCache = HashMap<String, CachedHistory>()
    internal val diskJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
    internal var placesRefreshJob: Job? = null
    internal var journeyPlacesJob: Job? = null
    internal var encountersJob: Job? = null
    internal var drivingSummaryJob: Job? = null
    internal var etaJob: Job? = null

    // ---- Delegating forwarders to SankaViewModelHistoryBubbles.kt & SankaViewModelAdmin.kt ----
    fun openMemberHistory(member: GroupMemberLiveDto) = openMemberHistoryImpl(member)
    fun selectJourney(entry: TimelineEntryDto) = selectJourneyImpl(entry)
    fun clearSelectedJourney() = clearSelectedJourneyImpl()
    fun focusTimelineEntry(entry: TimelineEntryDto) = focusTimelineEntryImpl(entry)
    fun closeMemberHistory() = closeMemberHistoryImpl()
    fun refreshMemberEta(member: GroupMemberLiveDto) = refreshMemberEtaImpl(member)
    fun toggleBubblesOnMap() = toggleBubblesOnMapImpl()
    fun toggleBubbleRadius() = toggleBubbleRadiusImpl()
    fun loadBubbles() = loadBubblesImpl()
    fun loadBubbleEvents() = loadBubbleEventsImpl()
    fun startBubbleStudio(
        centerLat: Double? = null,
        centerLng: Double? = null,
        scope: String? = null,
        groupId: String? = null
    ) = startBubbleStudioImpl(centerLat, centerLng, scope, groupId)
    fun editBubble(bubble: BubbleDto) = editBubbleImpl(bubble)
    fun updateBubbleDraft(transform: (BubbleDraft) -> BubbleDraft) = updateBubbleDraftImpl(transform)
    fun saveBubbleDraft() = saveBubbleDraftImpl()
    fun deleteBubble(bubbleId: String) = deleteBubbleImpl(bubbleId)
    fun toggleBubbleMute(bubble: BubbleDto) = toggleBubbleMuteImpl(bubble)
    fun loadAdminData() = loadAdminDataImpl()
    fun adminSetDisplayName(userId: String, displayName: String) = adminSetDisplayNameImpl(userId, displayName)
    fun adminCreateUser(username: String, displayName: String, password: String, role: String) = adminCreateUserImpl(username, displayName, password, role)
    fun adminSetUserRole(userId: String, role: String) = adminSetUserRoleImpl(userId, role)
    fun adminResetPassword(userId: String, newPassword: String) = adminResetPasswordImpl(userId, newPassword)
    fun adminSetSubscription(userId: String, tier: String, durationDays: Int) = adminSetSubscriptionImpl(userId, tier, durationDays)
    fun adminDeleteUser(userId: String) = adminDeleteUserImpl(userId)
    fun adminUpdateSettings(
        allowPasswordSignup: Boolean? = null,
        allowUsernameChange: Boolean? = null,
        auditLogRetentionDays: Int? = null
    ) = adminUpdateSettingsImpl(allowPasswordSignup, allowUsernameChange, auditLogRetentionDays)
    fun adminClearLogs() = adminClearLogsImpl()
    fun createAdminInvite(label: String, ttlHours: Int, maxUses: Int) = createAdminInviteImpl(label, ttlHours, maxUses)
    fun revokeAdminInvite(inviteId: String) = revokeAdminInviteImpl(inviteId)
    fun deleteAdminInvite(inviteId: String) = deleteAdminInviteImpl(inviteId)
    fun clearAdminInvites(onlyInactive: Boolean) = clearAdminInvitesImpl(onlyInactive)
    fun setUserActive(userId: String, isActive: Boolean) = setUserActiveImpl(userId, isActive)
}
