package com.sanka.app.ui

import com.sanka.app.BuildConfig
import com.sanka.app.data.model.*
import com.sanka.app.data.repo.parseServerInstant
import java.time.Instant
import com.sanka.app.ui.components.SankaPaidTier
import com.sanka.app.ui.components.isFreeIcon
import com.sanka.app.ui.theme.SankaAppIconPreset
import com.sanka.app.ui.theme.TextSizePreference
import com.sanka.app.ui.theme.ThemeMode

enum class SankaTab {
    MAP, GROUPS, INBOX, BUBBLES, ADMIN, SETTINGS;

    companion object {
        /** The 4 primary consumer navigation tabs (Place Alerts live on the Map & in Groups/Me; Admin lives inside Me). */
        val consumerTabs: List<SankaTab> = listOf(MAP, GROUPS, INBOX, SETTINGS)
    }
}

enum class InboxSegment { CHATS, ALERTS }

/** Path history asks for this far back; the server answers with the days its admin keeps. */
internal const val HISTORY_REQUEST_DAYS = 3650L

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

data class SankaUiState(
    val serverUrl: String = "",
    val serverChecked: Boolean = false,
    val serverInitialized: Boolean = true,
    val serverVersion: String = "",
    val registrationMode: String = "invite_only",
    val passwordSignupEnabled: Boolean = false,
    val billingEnabled: Boolean = false,
    val entitlements: EntitlementsDto? = null,
    val showPaywall: Boolean = false,
    val paywallFeaturePrompt: String? = null,
    val paywallPreferredPlan: SankaPaidTier = SankaPaidTier.PRO,
    val safetyAlertPrefs: SafetyAlertPrefsDto = SafetyAlertPrefsDto(),
    val sendingSOS: Boolean = false,
    val oauthProviders: List<String> = emptyList(),
    val googleClientId: String = "",
    val pendingInviteToken: String = "",
    val isAuthenticated: Boolean = false,
    val currentUser: UserDto? = null,
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val accentColorHex: String = "#448AFF",
    val appIconPreset: SankaAppIconPreset = SankaAppIconPreset.CORAL,
    val appIconAppearance: com.sanka.app.ui.theme.SankaAppIconAppearance = com.sanka.app.ui.theme.SankaAppIconAppearance.AUTO,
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
    /** Driving safety report for the open member (Sanka Pro). */
    val drivingSummary: DrivingSummaryDto? = null,
    val drivingSummaryLoading: Boolean = false,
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

    // ---- Subscription Entitlement Helpers (Free / Sanka Plus / Sanka Pro) ----

    val isBillingEnforced: Boolean
        get() = billingEnabled && (entitlements?.billingEnabled ?: true)

    val hasPlusOrHigher: Boolean
        get() = !isBillingEnforced || (entitlements?.hasPlusOrHigher ?: false)

    val hasFamilyPro: Boolean
        get() = !isBillingEnforced || (entitlements?.hasFamilyPro ?: false)

    val ownedBubblesCount: Int
        get() {
            val me = currentUser?.id ?: return bubbles.size
            return bubbles.count { it.ownerUserId == me }
        }

    val canCreateMoreGroups: Boolean
        get() {
            if (!isBillingEnforced) return true
            val limit = entitlements?.maxGroups ?: 1
            return limit == 0 || groups.size < limit
        }

    val canCreateMoreBubbles: Boolean
        get() {
            if (!isBillingEnforced) return true
            val limit = entitlements?.maxBubbles ?: 1
            return limit == 0 || ownedBubblesCount < limit
        }

    val requiredTierForMoreBubbles: SankaPaidTier
        get() = if (hasPlusOrHigher) SankaPaidTier.PRO else SankaPaidTier.PLUS

    val canUseBatteryAlerts: Boolean
        get() = !isBillingEnforced || (entitlements?.effectiveCanBatteryAlerts ?: false)

    val canUseDrivingReports: Boolean
        get() = !isBillingEnforced || (entitlements?.effectiveCanDrivingReports ?: false)

    val canUsePrioritySos: Boolean
        get() = !isBillingEnforced || (entitlements?.effectiveCanPrioritySos ?: false)

    fun canUseCustomIcon(preset: SankaAppIconPreset): Boolean =
        preset.isFreeIcon || !isBillingEnforced || (entitlements?.effectiveCanCustomIcons ?: false)

    fun canReplayJourney(isSelf: Boolean, startedAtIso: String?): Boolean {
        if (!isBillingEnforced) return true
        if (!isSelf && !(entitlements?.effectiveCanReplayFriends ?: false)) return false
        val maxDays = entitlements?.effectiveReplayDays ?: if (hasPlusOrHigher) 30 else 2
        val started = startedAtIso?.let { parseServerInstant(it) } ?: return true
        return Instant.now().epochSecond - started.epochSecond <= maxDays.toLong() * 86_400L + 3_600L
    }

    /** Effective location for the signed-in user. */
    val effectiveOwnLocation: LiveLocationDto?
        get() = ownLocation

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
