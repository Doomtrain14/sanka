package com.sanka.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SystemStatusResponse(
    val initialized: Boolean,
    val version: String = "",
    @SerialName("registration_mode") val registrationMode: String = "invite_only",
    @SerialName("password_signup_enabled") val passwordSignupEnabled: Boolean? = null,
    @SerialName("billing_enabled") val billingEnabled: Boolean = false,
    @SerialName("oauth_providers") val oauthProviders: List<String> = emptyList(),
    @SerialName("google_client_id") val googleClientId: String = "",
    @SerialName("privacy_url") val privacyUrl: String = "",
    @SerialName("terms_url") val termsUrl: String = "",
    @SerialName("support_url") val supportUrl: String = ""
)

@Serializable
data class DeleteAccountRequest(
    val password: String = "",
    val confirm: String = ""
)

@Serializable
data class ChangeUsernameRequest(
    val username: String
)

@Serializable
data class OAuthSignInRequest(
    val provider: String,
    @SerialName("id_token") val idToken: String,
    val nonce: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("invite_token") val inviteToken: String = "",
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class RegisterOpenRequest(
    val username: String,
    @SerialName("display_name") val displayName: String,
    val password: String,
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class UserDto(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_color") val avatarColor: String = "#0D9488",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val role: String = "member",
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("has_password") val hasPassword: Boolean = true,
    @SerialName("username_changed") val usernameChanged: Boolean = false,
    @SerialName("global_sharing_enabled") val globalSharingEnabled: Boolean = true,
    @SerialName("sharing_paused_until") val sharingPausedUntil: String? = null,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class TokenPairResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_at") val expiresAt: String,
    val user: UserDto
)

@Serializable
data class BootstrapAdminRequest(
    val username: String,
    @SerialName("display_name") val displayName: String,
    val password: String,
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class RegisterInviteRequest(
    val token: String,
    val username: String,
    @SerialName("display_name") val displayName: String,
    val password: String,
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class RefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class InvitePreviewResponse(
    val valid: Boolean,
    val label: String = "",
    @SerialName("expires_at") val expiresAt: String = "",
    @SerialName("remaining_uses") val remainingUses: Int = 0
)

@Serializable
data class AdminInviteDto(
    val id: String,
    @SerialName("short_code") val shortCode: String,
    val label: String = "",
    @SerialName("max_uses") val maxUses: Int = 1,
    @SerialName("use_count") val useCount: Int = 0,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("revoked_at") val revokedAt: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("invite_url") val inviteUrl: String = "",
    @SerialName("deep_link") val deepLink: String = "",
    val token: String = ""
)

@Serializable
data class AdminInvitesListResponse(val invites: List<AdminInviteDto> = emptyList())

@Serializable
data class CreateAdminInviteRequest(
    val label: String,
    @SerialName("ttl_hours") val ttlHours: Int = 72,
    @SerialName("max_uses") val maxUses: Int = 1
)

@Serializable
data class AdminUserDto(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_color") val avatarColor: String = "#0D9488",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val role: String,
    @SerialName("is_active") val isActive: Boolean,
    @SerialName("auth_providers") val authProviders: List<String> = emptyList(),
    @SerialName("subscription_tier") val subscriptionTier: String = "free",
    @SerialName("subscription_provider") val subscriptionProvider: String = "",
    @SerialName("subscription_expires_at") val subscriptionExpiresAt: String? = null,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class AdminUsersListResponse(val users: List<AdminUserDto> = emptyList())

@Serializable
data class SetUserActiveRequest(
    @SerialName("is_active") val isActive: Boolean? = null,
    val role: String? = null,
    @SerialName("display_name") val displayName: String? = null
)

@Serializable
data class AdminCreateUserRequest(
    val username: String,
    @SerialName("display_name") val displayName: String,
    val password: String,
    val role: String = "member"
)

@Serializable
data class AdminResetPasswordRequest(val password: String)

@Serializable
data class AdminSetSubscriptionRequest(
    val tier: String,
    @SerialName("duration_days") val durationDays: Int
)

@Serializable
data class AdminUpdateSettingsRequest(
    @SerialName("allow_password_signup") val allowPasswordSignup: Boolean? = null,
    @SerialName("allow_username_change") val allowUsernameChange: Boolean? = null,
    @SerialName("audit_log_retention_days") val auditLogRetentionDays: Int? = null
)

@Serializable
data class AdminOverviewStatsDto(
    @SerialName("total_users") val totalUsers: Int = 0,
    @SerialName("active_users") val activeUsers: Int = 0,
    @SerialName("disabled_users") val disabledUsers: Int = 0,
    @SerialName("admin_users") val adminUsers: Int = 0,
    @SerialName("new_users_7d") val newUsers7d: Int = 0,
    @SerialName("pro_individual_subs") val proIndividualSubs: Int = 0,
    @SerialName("pro_circle_subs") val proCircleSubs: Int = 0,
    @SerialName("total_active_subs") val totalActiveSubs: Int = 0,
    @SerialName("total_groups") val totalGroups: Int = 0,
    @SerialName("total_bubbles") val totalBubbles: Int = 0,
    @SerialName("active_invites") val activeInvites: Int = 0
)

@Serializable
data class AdminOverviewResponse(
    val version: String = "",
    @SerialName("registration_mode") val registrationMode: String = "invite_only",
    @SerialName("allow_password_signup") val allowPasswordSignup: Boolean = true,
    @SerialName("allow_username_change") val allowUsernameChange: Boolean = true,
    @SerialName("billing_enabled") val billingEnabled: Boolean = false,
    @SerialName("oauth_providers") val oauthProviders: List<String> = emptyList(),
    @SerialName("apns_enabled") val apnsEnabled: Boolean = false,
    @SerialName("fcm_enabled") val fcmEnabled: Boolean = false,
    @SerialName("redis_connected") val redisConnected: Boolean = false,
    @SerialName("online_ws_users") val onlineWsUsers: Int = 0,
    @SerialName("audit_log_retention_days") val auditLogRetentionDays: Int = 30,
    val stats: AdminOverviewStatsDto = AdminOverviewStatsDto()
)

@Serializable
data class AdminAuditLogDto(
    val id: String,
    @SerialName("actor_username") val actorUsername: String = "system",
    val action: String,
    @SerialName("target_label") val targetLabel: String = "",
    val details: String = "",
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class AdminLogsResponse(
    val logs: List<AdminAuditLogDto> = emptyList(),
    @SerialName("audit_log_retention_days") val auditLogRetentionDays: Int = 30
)

@Serializable
data class UpdateGlobalSharingRequest(
    @SerialName("global_sharing_enabled") val globalSharingEnabled: Boolean,
    @SerialName("pause_minutes") val pauseMinutes: Int? = null
)

@Serializable
data class GroupDto(
    val id: String,
    val name: String,
    val icon: String = "people",
    @SerialName("accent_color") val accentColor: String = "#0D9488",
    @SerialName("my_role") val myRole: String = "member",
    @SerialName("my_sharing_enabled") val mySharingEnabled: Boolean = true,
    @SerialName("member_count") val memberCount: Int = 1,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class GroupsListResponse(val groups: List<GroupDto> = emptyList())

@Serializable
data class GroupMemberDto(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_color") val avatarColor: String = "#0D9488",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val role: String = "member",
    @SerialName("sharing_enabled") val sharingEnabled: Boolean = true,
    @SerialName("joined_at") val joinedAt: String = "",
    @SerialName("app_version") val appVersion: String? = null
)

@Serializable
data class GroupDetailDto(
    val id: String,
    val name: String,
    val icon: String = "people",
    @SerialName("accent_color") val accentColor: String = "#0D9488",
    @SerialName("my_role") val myRole: String = "member",
    @SerialName("my_sharing_enabled") val mySharingEnabled: Boolean = true,
    @SerialName("member_count") val memberCount: Int = 1,
    @SerialName("created_at") val createdAt: String = "",
    val members: List<GroupMemberDto> = emptyList()
)

@Serializable
data class UpdateGroupRequest(
    val name: String,
    val icon: String,
    @SerialName("accent_color") val accentColor: String
)

@Serializable
data class CreateGroupRequest(
    val name: String,
    val icon: String = "people",
    @SerialName("accent_color") val accentColor: String = "#0D9488"
)

@Serializable
data class GroupInviteDto(
    val id: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("group_name") val groupName: String = "",
    @SerialName("group_icon") val groupIcon: String = "people",
    @SerialName("group_accent_color") val groupAccentColor: String = "#0D9488",
    @SerialName("invited_by_name") val invitedByName: String = "",
    @SerialName("join_code") val joinCode: String = "",
    val status: String = "pending",
    @SerialName("expires_at") val expiresAt: String = ""
)

@Serializable
data class GroupInvitesListResponse(val invites: List<GroupInviteDto> = emptyList())

@Serializable
data class InviteGroupMemberRequest(
    val username: String = "",
    @SerialName("ttl_hours") val ttlHours: Int = 72,
    @SerialName("max_uses") val maxUses: Int = 1
)

@Serializable
data class RespondGroupInviteRequest(
    val accept: Boolean,
    @SerialName("sharing_enabled") val sharingEnabled: Boolean = true
)

@Serializable
data class JoinGroupCodeRequest(
    @SerialName("join_code") val joinCode: String,
    @SerialName("sharing_enabled") val sharingEnabled: Boolean = true
)

@Serializable
data class UpdateGroupSharingRequest(@SerialName("sharing_enabled") val sharingEnabled: Boolean)

@Serializable
data class DeviceStatus(
    @SerialName("user_id") val userId: String? = null,
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_model") val deviceModel: String = "",
    @SerialName("os_name") val osName: String = "Android",
    @SerialName("os_version") val osVersion: String = "",
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("battery_level") val batteryLevel: Int = -1,
    @SerialName("is_charging") val isCharging: Boolean = false,
    @SerialName("low_power_mode") val lowPowerMode: Boolean = false,
    @SerialName("network_type") val networkType: String = "unknown",
    @SerialName("location_permission") val locationPermission: String = "unknown",
    @SerialName("updated_at") val updatedAt: String? = null
)

@Serializable
data class LiveLocationDto(
    val latitude: Double,
    val longitude: Double,
    @SerialName("accuracy_m") val accuracyM: Double = 0.0,
    @SerialName("altitude_m") val altitudeM: Double = 0.0,
    @SerialName("speed_mps") val speedMps: Double = 0.0,
    @SerialName("heading_deg") val headingDeg: Double = 0.0,
    @SerialName("activity_type") val activityType: String = "unknown",
    @SerialName("activity_confidence") val activityConfidence: String = "low",
    @SerialName("recorded_at") val recordedAt: String = "",
    val place: PlaceDto? = null,
    @SerialName("activity_recorded_at") val activityRecordedAt: String? = null
) {
    /** Matches iOS: activity is unknown when not reported or older than 2 minutes. */
    fun displayActivity(nowMs: Long = System.currentTimeMillis()): String {
        if (activityType.equals("unknown", ignoreCase = true) || activityRecordedAt != null) return "unknown"
        val recordedMs = runCatching { java.time.Instant.parse(recordedAt).toEpochMilli() }.getOrNull() ?: return "unknown"
        if (nowMs - recordedMs >= 120_000L) return "unknown"
        return when (activityType.lowercase()) {
            "walking", "on_foot" -> "walking"
            "running" -> "running"
            "driving", "cycling", "transit", "in_vehicle", "automotive" -> "driving"
            else -> "stationary"
        }
    }
}

@Serializable
data class GroupMemberLiveDto(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_color") val avatarColor: String = "#0D9488",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val role: String = "member",
    @SerialName("sharing_visible") val sharingVisible: Boolean = false,
    @SerialName("app_version") val appVersion: String? = null,
    val location: LiveLocationDto? = null,
    val device: DeviceStatus? = null
) {
    val resolvedAppVersion: String?
        get() = appVersion?.takeIf { it.isNotBlank() } ?: device?.appVersion?.takeIf { it.isNotBlank() }
}

@Serializable
data class GroupLiveResponse(
    @SerialName("group_id") val groupId: String,
    val members: List<GroupMemberLiveDto> = emptyList(),
    @SerialName("supports_location_refresh") val supportsLocationRefresh: Boolean = false
)

@Serializable
data class LocationRefreshRequest(
    val trigger: String,
    @SerialName("member_id") val memberId: String? = null
)

@Serializable
data class PointInputDto(
    val latitude: Double,
    val longitude: Double,
    @SerialName("accuracy_m") val accuracyM: Double = 0.0,
    @SerialName("altitude_m") val altitudeM: Double = 0.0,
    @SerialName("speed_mps") val speedMps: Double = 0.0,
    @SerialName("heading_deg") val headingDeg: Double = 0.0,
    @SerialName("activity_type") val activityType: String = "unknown",
    @SerialName("activity_confidence") val activityConfidence: String = "low",
    @SerialName("recorded_at") val recordedAt: String
)

@Serializable
data class LocationBatchRequest(
    val points: List<PointInputDto>,
    val device: DeviceStatus? = null
)

@Serializable
data class LocationBatchResponse(
    val accepted: Int = 0,
    @SerialName("bubbles_notified") val bubblesNotified: Int = 0
)

@Serializable
data class PathCoordinateDto(
    val latitude: Double,
    val longitude: Double,
    @SerialName("speed_mps") val speedMps: Double = 0.0,
    @SerialName("recorded_at") val recordedAt: String = ""
)

@Serializable
data class ActivitySegmentDto(
    @SerialName("activity_type") val activityType: String,
    @SerialName("started_at") val startedAt: String,
    @SerialName("ended_at") val endedAt: String,
    @SerialName("duration_sec") val durationSec: Long = 0,
    @SerialName("distance_m") val distanceM: Double = 0.0,
    @SerialName("avg_speed_mps") val avgSpeedMps: Double = 0.0,
    @SerialName("max_speed_mps") val maxSpeedMps: Double = 0.0,
    @SerialName("is_stop") val isStop: Boolean = false,
    @SerialName("center_lat") val centerLat: Double = 0.0,
    @SerialName("center_lng") val centerLng: Double = 0.0,
    val points: List<PathCoordinateDto> = emptyList(),
    val place: PlaceDto? = null
)

/** Reverse-geocoded place from the server: a nearby establishment plus its area. */
@Serializable
data class PlaceDto(
    val name: String? = null,
    val kind: String? = null,
    val street: String? = null,
    val area: String? = null,
    val city: String? = null,
    /** How far the establishment [name] is, in meters; 0 when the point is at or inside it. */
    @SerialName("dist_m") val distM: Int = 0,
    /** The point is within the establishment's area (a mall, campus, park). */
    val inside: Boolean = false
) {
    /** The establishment is a landmark nearby rather than where the point is. */
    val isNear: Boolean get() = distM > NEAR_THRESHOLD_M

    companion object {
        const val NEAR_THRESHOLD_M = 90
    }
}

@Serializable
data class LatLngDto(val lat: Double, val lng: Double)

@Serializable
data class PlaceLookupRequest(val points: List<LatLngDto>)

/** One entry per requested point, null while unknown; [pending] while the server is still looking. */
@Serializable
data class PlaceLookupResponse(val places: List<PlaceDto?> = emptyList(), val pending: Boolean = false)

/** A stay at one place, or a journey from one place to another made of activity segments. */
@Serializable
data class TimelineEntryDto(
    val kind: String,
    @SerialName("started_at") val startedAt: String,
    @SerialName("ended_at") val endedAt: String,
    @SerialName("duration_sec") val durationSec: Long = 0,
    @SerialName("distance_m") val distanceM: Double = 0.0,
    @SerialName("primary_activity") val primaryActivity: String = "stationary",
    val activities: List<String> = emptyList(),
    val segments: List<Int> = emptyList(),
    @SerialName("start_lat") val startLat: Double = 0.0,
    @SerialName("start_lng") val startLng: Double = 0.0,
    @SerialName("end_lat") val endLat: Double = 0.0,
    @SerialName("end_lng") val endLng: Double = 0.0,
    @SerialName("start_place") val startPlace: PlaceDto? = null,
    @SerialName("end_place") val endPlace: PlaceDto? = null,
    val ongoing: Boolean = false
) {
    val isJourney: Boolean get() = kind == "journey"
}

@Serializable
data class HistorySummaryDto(
    @SerialName("walking_distance_m") val walkingDistanceM: Double = 0.0,
    @SerialName("running_distance_m") val runningDistanceM: Double = 0.0,
    @SerialName("cycling_distance_m") val cyclingDistanceM: Double = 0.0,
    @SerialName("driving_distance_m") val drivingDistanceM: Double = 0.0,
    @SerialName("transit_distance_m") val transitDistanceM: Double = 0.0,
    @SerialName("total_distance_m") val totalDistanceM: Double = 0.0,
    @SerialName("stop_count") val stopCount: Int = 0
)

@Serializable
data class MemberHistoryResponse(
    @SerialName("user_id") val userId: String,
    val from: String = "",
    val to: String = "",
    val summary: HistorySummaryDto = HistorySummaryDto(),
    val segments: List<ActivitySegmentDto> = emptyList(),
    /** Null when the server predates journeys (0.1.18 and older). */
    val timeline: List<TimelineEntryDto>? = null,
    @SerialName("places_pending") val placesPending: Boolean = false,
    /** How far back this server keeps history (0 from servers before 0.1.27). */
    @SerialName("history_days") val historyDays: Int = 0
) {
    val timelineOrEmpty: List<TimelineEntryDto> get() = timeline.orEmpty()

    /** Days this history covers: the server's setting, or the range it answered with. */
    val coveredDays: Int
        get() = historyDays.takeIf { it > 0 } ?: runCatching {
            val span = java.time.Duration.between(java.time.Instant.parse(from), java.time.Instant.parse(to))
            ((span.toHours() + 12) / 24).toInt().coerceAtLeast(1)
        }.getOrDefault(0)
}

/** One hangout or near miss with the person whose page is open. */
@Serializable
data class EncounterDto(
    @SerialName("started_at") val startedAt: String,
    @SerialName("ended_at") val endedAt: String = "",
    @SerialName("duration_sec") val durationSec: Long = 0,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    /** Near misses: how close they came at the same moment, or... */
    @SerialName("distance_m") val distanceM: Int = 0,
    /** ...how many minutes apart they were at the same spot. */
    @SerialName("minutes_apart") val minutesApart: Int = 0,
    val place: PlaceDto? = null
)

/** How often you and someone were together ("hangouts") or nearly met, over the history period. */
@Serializable
data class EncounterStatsDto(
    val days: Int = 0,
    @SerialName("together_count") val togetherCount: Int = 0,
    @SerialName("together_sec") val togetherSec: Long = 0,
    @SerialName("near_miss_count") val nearMissCount: Int = 0,
    @SerialName("last_together") val lastTogether: EncounterDto? = null,
    @SerialName("last_near_miss") val lastNearMiss: EncounterDto? = null,
    @SerialName("places_pending") val placesPending: Boolean = false
)

/** A drive between two points from the server's router (no traffic). */
@Serializable
data class RouteEtaDto(
    @SerialName("distance_m") val distanceM: Double = 0.0,
    @SerialName("duration_sec") val durationSec: Double = 0.0,
    val source: String = ""
)

@Serializable
data class BubbleDto(
    val id: String,
    @SerialName("owner_user_id") val ownerUserId: String,
    val scope: String,
    @SerialName("group_id") val groupId: String? = null,
    val name: String,
    val icon: String = "pin",
    val color: String = "#0D9488",
    @SerialName("center_lat") val centerLat: Double,
    @SerialName("center_lng") val centerLng: Double,
    @SerialName("radius_m") val radiusM: Double,
    @SerialName("trigger_on_enter") val triggerOnEnter: Boolean = true,
    @SerialName("trigger_on_exit") val triggerOnExit: Boolean = true,
    @SerialName("cooldown_sec") val cooldownSec: Int = 120,
    @SerialName("is_active") val isActive: Boolean = true,
    val muted: Boolean = false
)

@Serializable
data class BubblesListResponse(val bubbles: List<BubbleDto> = emptyList())

@Serializable
data class CreateBubbleRequest(
    val scope: String = "personal",
    @SerialName("group_id") val groupId: String? = null,
    val name: String,
    val icon: String = "pin",
    val color: String = "#0D9488",
    @SerialName("center_lat") val centerLat: Double,
    @SerialName("center_lng") val centerLng: Double,
    @SerialName("radius_m") val radiusM: Double,
    @SerialName("trigger_on_enter") val triggerOnEnter: Boolean = true,
    @SerialName("trigger_on_exit") val triggerOnExit: Boolean = true,
    @SerialName("cooldown_sec") val cooldownSec: Int = 120
)

@Serializable
data class UpdateBubbleRequest(
    /** "personal" or "group" to change who sees the bubble (owner only); null leaves it. */
    val scope: String? = null,
    @SerialName("group_id") val groupId: String? = null,
    val name: String,
    val icon: String,
    val color: String,
    @SerialName("center_lat") val centerLat: Double,
    @SerialName("center_lng") val centerLng: Double,
    @SerialName("radius_m") val radiusM: Double,
    @SerialName("trigger_on_enter") val triggerOnEnter: Boolean,
    @SerialName("trigger_on_exit") val triggerOnExit: Boolean
)

@Serializable
data class BubbleSubscriptionRequest(
    @SerialName("notify_on_enter") val notifyOnEnter: Boolean,
    @SerialName("notify_on_exit") val notifyOnExit: Boolean,
    val muted: Boolean
)

@Serializable
data class BubbleEventDto(
    val id: Long,
    @SerialName("bubble_id") val bubbleId: String,
    @SerialName("bubble_name") val bubbleName: String,
    @SerialName("bubble_icon") val bubbleIcon: String = "pin",
    @SerialName("bubble_color") val bubbleColor: String = "#0D9488",
    @SerialName("subject_user_id") val subjectUserId: String,
    @SerialName("subject_name") val subjectName: String,
    @SerialName("event_type") val eventType: String,
    val latitude: Double,
    val longitude: Double,
    @SerialName("triggered_at") val triggeredAt: String
)

@Serializable
data class BubbleEventsResponse(val events: List<BubbleEventDto> = emptyList())

@Serializable
data class PushTokenRequest(
    @SerialName("device_id") val deviceId: String,
    val platform: String = "android",
    val token: String
)

@Serializable
data class StatusResponse(val status: String = "ok")

@Serializable
data class DeleteHistoryResponse(@SerialName("deleted_points") val deletedPoints: Long = 0)

@Serializable
data class ClearInvitesResponse(val deleted: Int = 0)

// Notification inbox
@Serializable
data class NotificationActorDto(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("avatar_color") val avatarColor: String = "#448AFF",
    @SerialName("avatar_url") val avatarUrl: String? = null
)

@Serializable
data class NotificationDto(
    val id: String,
    val type: String,
    val title: String = "",
    val body: String = "",
    val data: Map<String, String> = emptyMap(),
    val actor: NotificationActorDto? = null,
    val read: Boolean = false,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class NotificationsListResponse(
    val notifications: List<NotificationDto> = emptyList(),
    @SerialName("unread_count") val unreadCount: Int = 0
)

@Serializable
data class MarkNotificationsReadRequest(val ids: List<String> = emptyList())

@Serializable
data class UnreadCountResponse(
    @SerialName("unread_count") val unreadCount: Int = 0,
    val deleted: Int = 0
)

// Direct and group chats
@Serializable
data class ChatPeerDto(
    @SerialName("user_id") val userId: String,
    val username: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("avatar_color") val avatarColor: String = "#448AFF",
    @SerialName("avatar_url") val avatarUrl: String? = null
)

@Serializable
data class ChatReplyPreviewDto(
    val id: String,
    @SerialName("sender_id") val senderId: String = "",
    @SerialName("sender_name") val senderName: String? = null,
    val body: String = "",
    @SerialName("has_location") val hasLocation: Boolean = false
)

@Serializable
data class ChatLocationDto(
    val latitude: Double,
    val longitude: Double,
    val label: String = ""
)

@Serializable
data class ChatMessageDto(
    val id: String,
    @SerialName("thread_id") val threadId: String,
    @SerialName("sender_id") val senderId: String,
    val body: String = "",
    @SerialName("client_id") val clientId: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("sender_name") val senderName: String? = null,
    @SerialName("sender_avatar_color") val senderAvatarColor: String? = null,
    @SerialName("sender_avatar_url") val senderAvatarUrl: String? = null,
    val reactions: List<ChatReactionDto>? = null,
    @SerialName("reply_to_id") val replyToId: String? = null,
    @SerialName("reply_to") val replyTo: ChatReplyPreviewDto? = null,
    val location: ChatLocationDto? = null
)

@Serializable
data class ChatReactionDto(@SerialName("user_id") val userId: String, val emoji: String)

@Serializable
data class ChatThreadDto(
    val id: String,
    val peer: ChatPeerDto,
    @SerialName("last_message") val lastMessage: ChatMessageDto? = null,
    @SerialName("unread_count") val unreadCount: Int = 0,
    @SerialName("peer_last_read_at") val peerLastReadAt: String? = null,
    @SerialName("can_send") val canSend: Boolean = true,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("group_id") val groupId: String? = null,
    val muted: Boolean = false
) {
    val isGroup: Boolean get() = !groupId.isNullOrBlank()
}

@Serializable
data class EntitlementsDto(
    @SerialName("billing_enabled") val billingEnabled: Boolean = false,
    val tier: String = "free",
    @SerialName("tier_display_name") val tierDisplayName: String = "",
    @SerialName("is_pro") val isPro: Boolean = false,
    @SerialName("is_plus") val isPlus: Boolean? = null,
    @SerialName("is_family_pro") val isFamilyPro: Boolean? = null,
    @SerialName("product_id") val productId: String? = null,
    val status: String? = null,
    @SerialName("auto_renew") val autoRenew: Boolean = false,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("circle_group_id") val circleGroupId: String? = null,
    @SerialName("history_days") val historyDays: Int = 2,
    @SerialName("friend_history_days") val friendHistoryDays: Int? = null,
    @SerialName("max_groups") val maxGroups: Int = 1,
    @SerialName("max_bubbles") val maxBubbles: Int = 1,
    @SerialName("circle_max_members") val circleMaxMembers: Int = 10,
    @SerialName("can_replay_own") val canReplayOwn: Boolean? = null,
    @SerialName("can_replay_friends") val canReplayFriends: Boolean? = null,
    @SerialName("replay_days") val replayDays: Int? = null,
    @SerialName("can_battery_alerts") val canBatteryAlerts: Boolean? = null,
    @SerialName("can_driving_reports") val canDrivingReports: Boolean? = null,
    @SerialName("can_priority_sos") val canPrioritySos: Boolean? = null,
    @SerialName("can_custom_icons") val canCustomIcons: Boolean? = null
) {
    val resolvedDisplayName: String
        get() = tierDisplayName.ifBlank {
            when (tier) {
                "pro_circle" -> "Sanka Pro"
                "circle_member" -> "Sanka Pro (Family)"
                "pro_individual" -> "Sanka Plus"
                "unlimited" -> "Unlimited"
                else -> "Free"
            }
        }

    val hasPlusOrHigher: Boolean get() = !billingEnabled || (isPlus ?: isPro)
    val hasFamilyPro: Boolean get() = !billingEnabled || (isFamilyPro ?: (tier == "pro_circle" || tier == "circle_member" || tier == "unlimited"))
    val effectiveFriendHistoryDays: Int get() = friendHistoryDays ?: if (hasPlusOrHigher) historyDays else 1
    val effectiveReplayDays: Int get() = replayDays ?: if (hasPlusOrHigher) 30 else historyDays
    val effectiveCanReplayFriends: Boolean get() = !billingEnabled || (canReplayFriends ?: hasPlusOrHigher)
    val effectiveCanBatteryAlerts: Boolean get() = !billingEnabled || (canBatteryAlerts ?: hasPlusOrHigher)
    val effectiveCanDrivingReports: Boolean get() = !billingEnabled || (canDrivingReports ?: hasFamilyPro)
    val effectiveCanPrioritySos: Boolean get() = !billingEnabled || (canPrioritySos ?: hasPlusOrHigher)
    val effectiveCanCustomIcons: Boolean get() = !billingEnabled || (canCustomIcons ?: hasPlusOrHigher)
}

@Serializable
data class VerifyGooglePurchaseRequest(
    @SerialName("product_id") val productId: String,
    @SerialName("purchase_token") val purchaseToken: String
)

@Serializable
data class SetCircleGroupRequest(
    @SerialName("group_id") val groupId: String
)

@Serializable
data class SafetyAlertPrefsDto(
    @SerialName("low_battery_enabled") val lowBatteryEnabled: Boolean = true,
    @SerialName("low_battery_threshold") val lowBatteryThreshold: Int = 15,
    @SerialName("inactivity_enabled") val inactivityEnabled: Boolean = true,
    @SerialName("inactivity_hours") val inactivityHours: Int = 12,
    @SerialName("high_speed_enabled") val highSpeedEnabled: Boolean = true,
    @SerialName("high_speed_kmh") val highSpeedKmh: Int = 120
)

@Serializable
data class TriggerSOSRequest(
    @SerialName("group_id") val groupId: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val message: String = ""
)

@Serializable
data class SOSEventDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("group_id") val groupId: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val message: String = "",
    val priority: Boolean = false,
    @SerialName("notified_count") val notifiedCount: Int = 0,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class DrivingTripSummaryDto(
    @SerialName("started_at") val startedAt: String,
    @SerialName("ended_at") val endedAt: String,
    @SerialName("duration_sec") val durationSec: Long = 0,
    @SerialName("distance_m") val distanceM: Double = 0.0,
    @SerialName("avg_speed_kmh") val avgSpeedKmh: Double = 0.0,
    @SerialName("top_speed_kmh") val topSpeedKmh: Double = 0.0,
    @SerialName("high_speed_hit") val highSpeedHit: Boolean = false,
    @SerialName("hard_brakes") val hardBrakes: Int = 0,
    @SerialName("hard_accels") val hardAccels: Int = 0
)

@Serializable
data class DrivingSummaryDto(
    val days: Int = 90,
    @SerialName("speed_limit_kmh") val speedLimitKmh: Int = 120,
    @SerialName("trip_count") val tripCount: Int = 0,
    @SerialName("total_distance_m") val totalDistanceM: Double = 0.0,
    @SerialName("total_duration_sec") val totalDurationSec: Long = 0,
    @SerialName("avg_speed_kmh") val avgSpeedKmh: Double = 0.0,
    @SerialName("top_speed_kmh") val topSpeedKmh: Double = 0.0,
    @SerialName("high_speed_events") val highSpeedEvents: Int = 0,
    @SerialName("hard_brake_events") val hardBrakeEvents: Int = 0,
    @SerialName("hard_accel_events") val hardAccelEvents: Int = 0,
    val score: Int = 100,
    @SerialName("recent_trips") val recentTrips: List<DrivingTripSummaryDto> = emptyList()
)

@Serializable
data class ChatThreadsResponse(
    val threads: List<ChatThreadDto> = emptyList(),
    @SerialName("unread_total") val unreadTotal: Int = 0
)

@Serializable
data class ChatContactsResponse(val contacts: List<ChatPeerDto> = emptyList())

@Serializable
data class ChatMessagesResponse(
    val messages: List<ChatMessageDto> = emptyList(),
    @SerialName("peer_last_read_at") val peerLastReadAt: String? = null,
    @SerialName("can_send") val canSend: Boolean = true
)

@Serializable
data class OpenChatRequest(
    @SerialName("user_id") val userId: String? = null,
    @SerialName("group_id") val groupId: String? = null
)

@Serializable
data class ChatReactionRequest(val emoji: String)

@Serializable
data class ChatReactionEvent(
    @SerialName("thread_id") val threadId: String,
    @SerialName("message_id") val messageId: String,
    val reactions: List<ChatReactionDto>? = null
)

@Serializable
data class ChatMuteRequest(val muted: Boolean)

@Serializable
data class ChatMutedEvent(@SerialName("thread_id") val threadId: String, val muted: Boolean)

@Serializable
data class SendChatMessageRequest(
    val body: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("reply_to_id") val replyToId: String? = null,
    val location: ChatLocationDto? = null
)

@Serializable
data class ChatTypingRequest(val typing: Boolean)

@Serializable
data class ChatReadResponse(@SerialName("read_at") val readAt: String = "")

@Serializable
data class ChatMessageEvent(
    @SerialName("thread_id") val threadId: String,
    val message: ChatMessageDto,
    val sender: ChatPeerDto,
    val muted: Boolean? = null,
    @SerialName("group_id") val groupId: String? = null,
    @SerialName("group_name") val groupName: String? = null
)

@Serializable
data class ChatReadEvent(
    @SerialName("thread_id") val threadId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("read_at") val readAt: String = ""
)

@Serializable
data class ChatTypingEvent(
    @SerialName("thread_id") val threadId: String,
    @SerialName("user_id") val userId: String,
    val typing: Boolean = true
)

@Serializable
data class ChatDeletedEvent(
    @SerialName("thread_id") val threadId: String,
    @SerialName("message_id") val messageId: String
)