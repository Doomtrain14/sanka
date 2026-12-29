import Foundation

struct SystemStatusResponse: Codable {
    let initialized: Bool
    let version: String
    let registrationMode: String?
    let passwordSignupEnabled: Bool?
    let billingEnabled: Bool?
    let oauthProviders: [String]?
    let googleClientId: String?
    let privacyURL: String?
    let termsURL: String?
    let supportURL: String?

    enum CodingKeys: String, CodingKey {
        case initialized, version
        case registrationMode = "registration_mode"
        case passwordSignupEnabled = "password_signup_enabled"
        case billingEnabled = "billing_enabled"
        case oauthProviders = "oauth_providers"
        case googleClientId = "google_client_id"
        case privacyURL = "privacy_url"
        case termsURL = "terms_url"
        case supportURL = "support_url"
    }
}

struct EntitlementsDto: Codable {
    let billingEnabled: Bool
    let tier: String
    let tierDisplayName: String?
    let isPro: Bool
    let isPlus: Bool?
    let isFamilyPro: Bool?
    let productId: String?
    let status: String?
    let autoRenew: Bool?
    let expiresAt: String?
    let circleGroupId: String?
    let historyDays: Int
    let friendHistoryDays: Int?
    let maxGroups: Int
    let maxBubbles: Int
    let circleMaxMembers: Int
    let canReplayOwn: Bool?
    let canReplayFriends: Bool?
    let replayDays: Int?
    let canBatteryAlerts: Bool?
    let canDrivingReports: Bool?
    let canPrioritySOS: Bool?
    let canCustomIcons: Bool?

    enum CodingKeys: String, CodingKey {
        case tier, status
        case billingEnabled = "billing_enabled"
        case tierDisplayName = "tier_display_name"
        case isPro = "is_pro"
        case isPlus = "is_plus"
        case isFamilyPro = "is_family_pro"
        case productId = "product_id"
        case autoRenew = "auto_renew"
        case expiresAt = "expires_at"
        case circleGroupId = "circle_group_id"
        case historyDays = "history_days"
        case friendHistoryDays = "friend_history_days"
        case maxGroups = "max_groups"
        case maxBubbles = "max_bubbles"
        case circleMaxMembers = "circle_max_members"
        case canReplayOwn = "can_replay_own"
        case canReplayFriends = "can_replay_friends"
        case replayDays = "replay_days"
        case canBatteryAlerts = "can_battery_alerts"
        case canDrivingReports = "can_driving_reports"
        case canPrioritySOS = "can_priority_sos"
        case canCustomIcons = "can_custom_icons"
    }

    var resolvedDisplayName: String {
        if let n = tierDisplayName, !n.isEmpty { return n }
        switch tier {
        case "pro_circle": return "Sanka Pro"
        case "circle_member": return "Sanka Pro (Family)"
        case "pro_individual": return "Sanka Plus"
        case "unlimited": return "Unlimited"
        default: return "Free"
        }
    }

    var hasPlusOrHigher: Bool { !billingEnabled || (isPlus ?? isPro) }
    var hasFamilyPro: Bool { !billingEnabled || (isFamilyPro ?? (tier == "pro_circle" || tier == "circle_member" || tier == "unlimited")) }
    var effectiveFriendHistoryDays: Int { friendHistoryDays ?? (hasPlusOrHigher ? historyDays : 1) }
    var effectiveReplayDays: Int { replayDays ?? (hasPlusOrHigher ? 30 : historyDays) }
    var effectiveCanReplayFriends: Bool { !billingEnabled || (canReplayFriends ?? hasPlusOrHigher) }
    var effectiveCanBatteryAlerts: Bool { !billingEnabled || (canBatteryAlerts ?? hasPlusOrHigher) }
    var effectiveCanDrivingReports: Bool { !billingEnabled || (canDrivingReports ?? hasFamilyPro) }
    var effectiveCanPrioritySOS: Bool { !billingEnabled || (canPrioritySOS ?? hasPlusOrHigher) }
    var effectiveCanCustomIcons: Bool { !billingEnabled || (canCustomIcons ?? hasPlusOrHigher) }
}

struct SafetyAlertPrefsDto: Codable, Equatable {
    var lowBatteryEnabled: Bool
    var lowBatteryThreshold: Int
    var inactivityEnabled: Bool
    var inactivityHours: Int
    var highSpeedEnabled: Bool
    var highSpeedKMH: Int

    enum CodingKeys: String, CodingKey {
        case lowBatteryEnabled = "low_battery_enabled"
        case lowBatteryThreshold = "low_battery_threshold"
        case inactivityEnabled = "inactivity_enabled"
        case inactivityHours = "inactivity_hours"
        case highSpeedEnabled = "high_speed_enabled"
        case highSpeedKMH = "high_speed_kmh"
    }

    static let defaults = SafetyAlertPrefsDto(
        lowBatteryEnabled: true,
        lowBatteryThreshold: 15,
        inactivityEnabled: true,
        inactivityHours: 12,
        highSpeedEnabled: true,
        highSpeedKMH: 120
    )
}

struct SOSEventDto: Codable, Equatable {
    let id: String
    let userId: String
    let groupId: String?
    let latitude: Double?
    let longitude: Double?
    let message: String?
    let priority: Bool
    let notifiedCount: Int
    let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id, latitude, longitude, message, priority
        case userId = "user_id"
        case groupId = "group_id"
        case notifiedCount = "notified_count"
        case createdAt = "created_at"
    }
}

struct DrivingTripSummaryDto: Codable, Identifiable, Equatable {
    var id: String { "\(startedAt)-\(endedAt)" }
    let startedAt: String
    let endedAt: String
    let durationSec: Int64
    let distanceM: Double
    let avgSpeedKMH: Double
    let topSpeedKMH: Double
    let highSpeedHit: Bool
    let hardBrakes: Int
    let hardAccels: Int

    enum CodingKeys: String, CodingKey {
        case startedAt = "started_at"
        case endedAt = "ended_at"
        case durationSec = "duration_sec"
        case distanceM = "distance_m"
        case avgSpeedKMH = "avg_speed_kmh"
        case topSpeedKMH = "top_speed_kmh"
        case highSpeedHit = "high_speed_hit"
        case hardBrakes = "hard_brakes"
        case hardAccels = "hard_accels"
    }
}

struct DrivingSummaryDto: Codable, Equatable {
    let days: Int
    let speedLimitKMH: Int
    let tripCount: Int
    let totalDistanceM: Double
    let totalDurationSec: Int64
    let avgSpeedKMH: Double
    let topSpeedKMH: Double
    let highSpeedEvents: Int
    let hardBrakeEvents: Int
    let hardAccelEvents: Int
    let score: Int
    let recentTrips: [DrivingTripSummaryDto]

    enum CodingKeys: String, CodingKey {
        case days, score
        case speedLimitKMH = "speed_limit_kmh"
        case tripCount = "trip_count"
        case totalDistanceM = "total_distance_m"
        case totalDurationSec = "total_duration_sec"
        case avgSpeedKMH = "avg_speed_kmh"
        case topSpeedKMH = "top_speed_kmh"
        case highSpeedEvents = "high_speed_events"
        case hardBrakeEvents = "hard_brake_events"
        case hardAccelEvents = "hard_accel_events"
        case recentTrips = "recent_trips"
    }
}

struct UserDto: Codable, Identifiable {
    let id: String
    let username: String
    let displayName: String
    let avatarColor: String
    let avatarURL: String?
    let role: String
    let isActive: Bool
    let hasPassword: Bool?
    let usernameChanged: Bool?
    let globalSharingEnabled: Bool
    let sharingPausedUntil: String?
    let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id, username, role
        case displayName = "display_name"
        case avatarColor = "avatar_color"
        case avatarURL = "avatar_url"
        case isActive = "is_active"
        case hasPassword = "has_password"
        case usernameChanged = "username_changed"
        case globalSharingEnabled = "global_sharing_enabled"
        case sharingPausedUntil = "sharing_paused_until"
        case createdAt = "created_at"
    }
}

struct TokenPairResponse: Codable {
    let accessToken: String
    let refreshToken: String
    let expiresAt: String
    let user: UserDto

    enum CodingKeys: String, CodingKey {
        case accessToken = "access_token"
        case refreshToken = "refresh_token"
        case expiresAt = "expires_at"
        case user
    }
}

struct AdminInviteDto: Codable, Identifiable {
    let id: String
    let shortCode: String
    let label: String
    let maxUses: Int
    let useCount: Int
    let expiresAt: String
    let revokedAt: String?
    let createdAt: String?
    let inviteURL: String?
    let deepLink: String?
    let token: String?

    enum CodingKeys: String, CodingKey {
        case id, label, token
        case shortCode = "short_code"
        case maxUses = "max_uses"
        case useCount = "use_count"
        case expiresAt = "expires_at"
        case revokedAt = "revoked_at"
        case createdAt = "created_at"
        case inviteURL = "invite_url"
        case deepLink = "deep_link"
    }
}

struct AdminInvitesListResponse: Codable {
    let invites: [AdminInviteDto]
}

struct AdminUserDto: Codable, Identifiable {
    let id: String
    let username: String
    let displayName: String
    let avatarColor: String
    let avatarURL: String?
    let role: String
    let isActive: Bool
    let authProviders: [String]?
    let subscriptionTier: String?
    let subscriptionProvider: String?
    let subscriptionExpiresAt: String?
    let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id, username, role
        case displayName = "display_name"
        case avatarColor = "avatar_color"
        case avatarURL = "avatar_url"
        case isActive = "is_active"
        case authProviders = "auth_providers"
        case subscriptionTier = "subscription_tier"
        case subscriptionProvider = "subscription_provider"
        case subscriptionExpiresAt = "subscription_expires_at"
        case createdAt = "created_at"
    }
}

struct AdminUsersListResponse: Codable {
    let users: [AdminUserDto]
}

struct AdminOverviewStatsDto: Codable {
    let totalUsers: Int
    let activeUsers: Int
    let disabledUsers: Int
    let adminUsers: Int
    let newUsers7d: Int
    let proIndividualSubs: Int
    let proCircleSubs: Int
    let totalActiveSubs: Int
    let totalGroups: Int
    let totalBubbles: Int
    let activeInvites: Int

    enum CodingKeys: String, CodingKey {
        case totalUsers = "total_users"
        case activeUsers = "active_users"
        case disabledUsers = "disabled_users"
        case adminUsers = "admin_users"
        case newUsers7d = "new_users_7d"
        case proIndividualSubs = "pro_individual_subs"
        case proCircleSubs = "pro_circle_subs"
        case totalActiveSubs = "total_active_subs"
        case totalGroups = "total_groups"
        case totalBubbles = "total_bubbles"
        case activeInvites = "active_invites"
    }
}

struct AdminOverviewResponse: Codable {
    let version: String
    let registrationMode: String
    let allowPasswordSignup: Bool
    let allowUsernameChange: Bool
    let billingEnabled: Bool
    let oauthProviders: [String]
    let apnsEnabled: Bool
    let fcmEnabled: Bool
    let redisConnected: Bool
    let onlineWsUsers: Int
    let auditLogRetentionDays: Int
    let stats: AdminOverviewStatsDto

    enum CodingKeys: String, CodingKey {
        case version, stats
        case registrationMode = "registration_mode"
        case allowPasswordSignup = "allow_password_signup"
        case allowUsernameChange = "allow_username_change"
        case billingEnabled = "billing_enabled"
        case oauthProviders = "oauth_providers"
        case apnsEnabled = "apns_enabled"
        case fcmEnabled = "fcm_enabled"
        case redisConnected = "redis_connected"
        case onlineWsUsers = "online_ws_users"
        case auditLogRetentionDays = "audit_log_retention_days"
    }
}

struct AdminAuditLogDto: Codable, Identifiable {
    let id: String
    let actorUsername: String
    let action: String
    let targetLabel: String?
    let details: String?
    let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id, action, details
        case actorUsername = "actor_username"
        case targetLabel = "target_label"
        case createdAt = "created_at"
    }
}

struct AdminLogsResponse: Codable {
    let logs: [AdminAuditLogDto]
    let auditLogRetentionDays: Int?

    enum CodingKeys: String, CodingKey {
        case logs
        case auditLogRetentionDays = "audit_log_retention_days"
    }
}

struct GroupDto: Codable, Identifiable, Hashable {
    let id: String
    let name: String
    let icon: String
    let accentColor: String
    let myRole: String
    let mySharingEnabled: Bool
    let memberCount: Int
    let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id, name, icon
        case accentColor = "accent_color"
        case myRole = "my_role"
        case mySharingEnabled = "my_sharing_enabled"
        case memberCount = "member_count"
        case createdAt = "created_at"
    }
}

struct GroupsListResponse: Codable {
    let groups: [GroupDto]
}

struct GroupMemberDto: Codable, Identifiable, Hashable {
    let userId: String
    let username: String
    let displayName: String
    let avatarColor: String
    let avatarURL: String?
    let role: String
    let sharingEnabled: Bool
    let joinedAt: String
    let appVersion: String?

    var id: String { userId }

    enum CodingKeys: String, CodingKey {
        case username, role
        case userId = "user_id"
        case displayName = "display_name"
        case avatarColor = "avatar_color"
        case avatarURL = "avatar_url"
        case sharingEnabled = "sharing_enabled"
        case joinedAt = "joined_at"
        case appVersion = "app_version"
    }
}

struct GroupDetailDto: Codable, Identifiable {
    let id: String
    let name: String
    let icon: String
    let accentColor: String
    let myRole: String
    let mySharingEnabled: Bool
    let memberCount: Int
    let createdAt: String
    let members: [GroupMemberDto]

    enum CodingKeys: String, CodingKey {
        case id, name, icon, members
        case accentColor = "accent_color"
        case myRole = "my_role"
        case mySharingEnabled = "my_sharing_enabled"
        case memberCount = "member_count"
        case createdAt = "created_at"
    }
}

struct GroupInviteDto: Codable, Identifiable {
    let id: String
    let groupId: String
    let groupName: String?
    let groupIcon: String?
    let groupAccentColor: String?
    let invitedByName: String?
    let joinCode: String?
    let status: String
    let expiresAt: String

    enum CodingKeys: String, CodingKey {
        case id, status
        case groupId = "group_id"
        case groupName = "group_name"
        case groupIcon = "group_icon"
        case groupAccentColor = "group_accent_color"
        case invitedByName = "invited_by_name"
        case joinCode = "join_code"
        case expiresAt = "expires_at"
    }
}

struct GroupInvitesListResponse: Codable {
    let invites: [GroupInviteDto]
}

struct DeviceStatus: Codable {
    let userId: String?
    let deviceId: String
    var deviceModel: String
    let osName: String
    let osVersion: String
    let appVersion: String
    let batteryLevel: Int
    let isCharging: Bool
    let lowPowerMode: Bool
    let networkType: String
    let locationPermission: String
    let updatedAt: String?
    var batteryRecordedAt: String? = nil

    enum CodingKeys: String, CodingKey {
        case userId = "user_id"
        case deviceId = "device_id"
        case deviceModel = "device_model"
        case osName = "os_name"
        case osVersion = "os_version"
        case appVersion = "app_version"
        case batteryLevel = "battery_level"
        case isCharging = "is_charging"
        case lowPowerMode = "low_power_mode"
        case networkType = "network_type"
        case locationPermission = "location_permission"
        case batteryRecordedAt = "battery_recorded_at"
        case updatedAt = "updated_at"
    }
}

struct LiveLocationDto: Codable {
    let latitude: Double
    let longitude: Double
    let accuracyM: Double
    let altitudeM: Double
    let speedMPS: Double
    let headingDeg: Double
    let activityType: String
    let activityConfidence: String
    let recordedAt: String
    /// Server-side name of where the member is (e.g. a nearby establishment); absent while driving.
    var place: PlaceDto? = nil
    var activityRecordedAt: String? = nil

    enum CodingKeys: String, CodingKey {
        case latitude, longitude, place
        case accuracyM = "accuracy_m"
        case altitudeM = "altitude_m"
        case speedMPS = "speed_mps"
        case headingDeg = "heading_deg"
        case activityType = "activity_type"
        case activityConfidence = "activity_confidence"
        case recordedAt = "recorded_at"
        case activityRecordedAt = "activity_recorded_at"
    }
}

extension DeviceStatus {
    var batteryAge: String { SankaFormatting.compactRelativeTime(batteryRecordedAt ?? updatedAt) }
    var batteryIsStale: Bool { batteryIsStale(at: Date()) }

    func batteryIsStale(at now: Date) -> Bool {
        guard let at = SankaFormatting.parseISO(batteryRecordedAt ?? updatedAt) else { return userId != nil }
        return now.timeIntervalSince(at) >= 120
    }
}

extension LiveLocationDto {
    var displayActivity: String { displayActivity(at: Date()) }

    func displayActivity(at now: Date) -> String {
        guard activityType != "unknown", activityRecordedAt == nil,
              let at = SankaFormatting.parseISO(recordedAt), now.timeIntervalSince(at) < 120 else { return "unknown" }
        return SankaColors.activityBucket(activityType)
    }
}

struct GroupMemberLiveDto: Codable, Identifiable {
    var id: String { userId }
    let userId: String
    let username: String
    let displayName: String
    let avatarColor: String
    let avatarURL: String?
    let role: String
    let sharingVisible: Bool
    let location: LiveLocationDto?
    let device: DeviceStatus?
    var appVersion: String? = nil

    var resolvedAppVersion: String? {
        if let v = appVersion?.trimmingCharacters(in: .whitespacesAndNewlines), !v.isEmpty {
            return v
        }
        if let v = device?.appVersion.trimmingCharacters(in: .whitespacesAndNewlines), !v.isEmpty {
            return v
        }
        return nil
    }

    enum CodingKeys: String, CodingKey {
        case username, role, location, device
        case userId = "user_id"
        case displayName = "display_name"
        case avatarColor = "avatar_color"
        case avatarURL = "avatar_url"
        case sharingVisible = "sharing_visible"
        case appVersion = "app_version"
    }
}

struct GroupLiveResponse: Codable {
    let groupId: String
    let members: [GroupMemberLiveDto]
    var supportsLocationRefresh: Bool? = nil

    enum CodingKeys: String, CodingKey {
        case groupId = "group_id"
        case members
        case supportsLocationRefresh = "supports_location_refresh"
    }
}

struct PointInputDto: Codable {
    let latitude: Double
    let longitude: Double
    let accuracyM: Double
    let altitudeM: Double
    let speedMPS: Double
    let headingDeg: Double
    let activityType: String
    let activityConfidence: String
    let recordedAt: String
    /// Server-side name of where the member is (e.g. a nearby establishment); absent while driving.
    var place: PlaceDto? = nil

    enum CodingKeys: String, CodingKey {
        case latitude, longitude, place
        case accuracyM = "accuracy_m"
        case altitudeM = "altitude_m"
        case speedMPS = "speed_mps"
        case headingDeg = "heading_deg"
        case activityType = "activity_type"
        case activityConfidence = "activity_confidence"
        case recordedAt = "recorded_at"
    }
}

struct LocationBatchResponse: Codable {
    let accepted: Int
    let bubblesNotified: Int

    enum CodingKeys: String, CodingKey {
        case accepted
        case bubblesNotified = "bubbles_notified"
    }
}

struct PathCoordinateDto: Codable {
    let latitude: Double
    let longitude: Double
    let speedMPS: Double
    let recordedAt: String

    enum CodingKeys: String, CodingKey {
        case latitude, longitude
        case speedMPS = "speed_mps"
        case recordedAt = "recorded_at"
    }
}

struct ActivitySegmentDto: Codable, Identifiable {
    var id: String { "\(startedAt)-\(activityType)" }
    let activityType: String
    let startedAt: String
    let endedAt: String
    let durationSec: Int64
    let distanceM: Double
    let avgSpeedMPS: Double
    let maxSpeedMPS: Double
    let isStop: Bool
    let centerLat: Double
    let centerLng: Double
    let points: [PathCoordinateDto]
    var place: PlaceDto?

    enum CodingKeys: String, CodingKey {
        case points, place
        case activityType = "activity_type"
        case startedAt = "started_at"
        case endedAt = "ended_at"
        case durationSec = "duration_sec"
        case distanceM = "distance_m"
        case avgSpeedMPS = "avg_speed_mps"
        case maxSpeedMPS = "max_speed_mps"
        case isStop = "is_stop"
        case centerLat = "center_lat"
        case centerLng = "center_lng"
    }
}

struct HistorySummaryDto: Codable {
    let walkingDistanceM: Double
    let runningDistanceM: Double
    let cyclingDistanceM: Double
    let drivingDistanceM: Double
    let transitDistanceM: Double
    let totalDistanceM: Double
    let stopCount: Int

    enum CodingKeys: String, CodingKey {
        case walkingDistanceM = "walking_distance_m"
        case runningDistanceM = "running_distance_m"
        case cyclingDistanceM = "cycling_distance_m"
        case drivingDistanceM = "driving_distance_m"
        case transitDistanceM = "transit_distance_m"
        case totalDistanceM = "total_distance_m"
        case stopCount = "stop_count"
    }
}

/// Reverse-geocoded place from the server: a nearby establishment plus its area.
struct PlaceDto: Codable, Equatable {
    var name: String?
    var kind: String?
    var street: String?
    var area: String?
    var city: String?
    /// How far the establishment `name` is, in meters; 0 when the point is at or inside it.
    var distM: Int? = nil
    /// The point is within the establishment's area (a mall, campus, park).
    var inside: Bool? = nil

    enum CodingKeys: String, CodingKey {
        case name, kind, street, area, city, inside
        case distM = "dist_m"
    }

    static let nearThresholdM = 90

    /// The establishment is a landmark nearby rather than where the point is.
    var isNear: Bool { (distM ?? 0) > Self.nearThresholdM }

    var isEmpty: Bool {
        [name, street, area, city].allSatisfy { ($0 ?? "").trimmingCharacters(in: .whitespaces).isEmpty }
    }
}

/// One hangout or near miss with the person whose page is open.
struct EncounterDto: Codable, Equatable {
    var startedAt: String
    var endedAt: String?
    var durationSec: Int64?
    var lat: Double?
    var lng: Double?
    /// Near misses: how close they came at the same moment, or...
    var distanceM: Int?
    /// ...how many minutes apart they were at the same spot.
    var minutesApart: Int?
    var place: PlaceDto?

    enum CodingKeys: String, CodingKey {
        case startedAt = "started_at"
        case endedAt = "ended_at"
        case durationSec = "duration_sec"
        case lat, lng, place
        case distanceM = "distance_m"
        case minutesApart = "minutes_apart"
    }
}

/// How often you and someone were together ("hangouts") or nearly met, over the history period.
struct EncounterStatsDto: Codable, Equatable {
    var days: Int?
    var togetherCount: Int?
    var togetherSec: Int64?
    var nearMissCount: Int?
    var lastTogether: EncounterDto?
    var lastNearMiss: EncounterDto?
    var placesPending: Bool?

    enum CodingKeys: String, CodingKey {
        case days
        case togetherCount = "together_count"
        case togetherSec = "together_sec"
        case nearMissCount = "near_miss_count"
        case lastTogether = "last_together"
        case lastNearMiss = "last_near_miss"
        case placesPending = "places_pending"
    }
}

/// A drive between two points from the server's router (no traffic).
struct RouteEtaDto: Codable, Equatable {
    var distanceM: Double
    var durationSec: Double

    enum CodingKeys: String, CodingKey {
        case distanceM = "distance_m"
        case durationSec = "duration_sec"
    }
}

struct LatLngDto: Codable, Equatable {
    let lat: Double
    let lng: Double
}

struct PlaceLookupRequest: Codable {
    let points: [LatLngDto]
}

/// One entry per requested point (nil while unknown); `pending` while the server is still looking.
struct PlaceLookupResponse: Codable {
    var places: [PlaceDto?]
    var pending: Bool
}

/// A stay at one place, or a journey from one place to another made of activity segments
/// (indexes into `MemberHistoryResponse.segments`).
struct TimelineEntryDto: Codable, Identifiable {
    var id: String { "\(kind)-\(startedAt)" }
    let kind: String
    let startedAt: String
    let endedAt: String
    let durationSec: Int64
    let distanceM: Double
    let primaryActivity: String
    let activities: [String]
    let segments: [Int]
    let startLat: Double
    let startLng: Double
    let endLat: Double
    let endLng: Double
    var startPlace: PlaceDto?
    var endPlace: PlaceDto?
    var ongoing: Bool?

    var isJourney: Bool { kind == "journey" }
    var isOngoing: Bool { ongoing ?? false }

    enum CodingKeys: String, CodingKey {
        case kind, activities, segments, ongoing
        case startedAt = "started_at"
        case endedAt = "ended_at"
        case durationSec = "duration_sec"
        case distanceM = "distance_m"
        case primaryActivity = "primary_activity"
        case startLat = "start_lat"
        case startLng = "start_lng"
        case endLat = "end_lat"
        case endLng = "end_lng"
        case startPlace = "start_place"
        case endPlace = "end_place"
    }
}

struct MemberHistoryResponse: Codable {
    let userId: String
    let from: String
    let to: String
    let summary: HistorySummaryDto
    let segments: [ActivitySegmentDto]
    /// Nil when the server predates journeys (0.1.18 and older).
    var timeline: [TimelineEntryDto]?
    var placesPending: Bool?
    /// How far back this server keeps history (nil from servers before 0.1.27).
    var historyDays: Int?

    enum CodingKeys: String, CodingKey {
        case from, to, summary, segments, timeline
        case userId = "user_id"
        case placesPending = "places_pending"
        case historyDays = "history_days"
    }

    /// Days this history covers: the server's setting, or the range it answered with.
    var coveredDays: Int {
        if let days = historyDays, days > 0 { return days }
        guard let start = SankaFormatting.parseISO(from), let end = SankaFormatting.parseISO(to) else { return 0 }
        return max(1, Int((end.timeIntervalSince(start) / 86400).rounded()))
    }

    /// "24 hours", "30 days".
    static func daysLabel(_ days: Int) -> String {
        days <= 1 ? "24 hours" : "\(days) days"
    }
}

struct BubbleDto: Codable, Identifiable {
    let id: String
    let ownerUserId: String
    let scope: String
    let groupId: String?
    let name: String
    let icon: String
    let color: String
    let centerLat: Double
    let centerLng: Double
    let radiusM: Double
    let triggerOnEnter: Bool
    let triggerOnExit: Bool
    let cooldownSec: Int
    let isActive: Bool
    let muted: Bool

    enum CodingKeys: String, CodingKey {
        case id, scope, name, icon, color, muted
        case ownerUserId = "owner_user_id"
        case groupId = "group_id"
        case centerLat = "center_lat"
        case centerLng = "center_lng"
        case radiusM = "radius_m"
        case triggerOnEnter = "trigger_on_enter"
        case triggerOnExit = "trigger_on_exit"
        case cooldownSec = "cooldown_sec"
        case isActive = "is_active"
    }
}

struct BubblesListResponse: Codable {
    let bubbles: [BubbleDto]
}

struct BubbleEventDto: Codable, Identifiable {
    let id: Int64
    let bubbleId: String
    let bubbleName: String
    let bubbleIcon: String
    let bubbleColor: String
    let subjectUserId: String
    let subjectName: String
    let eventType: String
    let latitude: Double
    let longitude: Double
    let triggeredAt: String

    enum CodingKeys: String, CodingKey {
        case id, latitude, longitude
        case bubbleId = "bubble_id"
        case bubbleName = "bubble_name"
        case bubbleIcon = "bubble_icon"
        case bubbleColor = "bubble_color"
        case subjectUserId = "subject_user_id"
        case subjectName = "subject_name"
        case eventType = "event_type"
        case triggeredAt = "triggered_at"
    }
}

struct BubbleEventsResponse: Codable {
    let events: [BubbleEventDto]
}

struct DeleteHistoryResponse: Codable {
    let deletedPoints: Int64

    enum CodingKeys: String, CodingKey {
        case deletedPoints = "deleted_points"
    }
}

struct APIErrorPayload: Codable {
    let error: String
    let code: String?
}

struct ClearInvitesResponse: Codable {
    let deleted: Int
}

// MARK: - Notification inbox

struct NotificationActorDto: Codable, Hashable {
    let userId: String
    let displayName: String
    let avatarColor: String
    let avatarURL: String?

    enum CodingKeys: String, CodingKey {
        case userId = "user_id"
        case displayName = "display_name"
        case avatarColor = "avatar_color"
        case avatarURL = "avatar_url"
    }
}

extension NotificationActorDto {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        userId = try c.decode(String.self, forKey: .userId)
        displayName = try c.decodeIfPresent(String.self, forKey: .displayName) ?? ""
        avatarColor = try c.decodeIfPresent(String.self, forKey: .avatarColor) ?? "#448AFF"
        avatarURL = try c.decodeIfPresent(String.self, forKey: .avatarURL)
    }
}

struct NotificationDto: Codable, Identifiable, Hashable {
    let id: String
    let type: String
    let title: String
    let body: String
    var data: [String: String]
    let actor: NotificationActorDto?
    var read: Bool
    let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id, type, title, body, data, actor, read
        case createdAt = "created_at"
    }
}

extension NotificationDto {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        type = try c.decode(String.self, forKey: .type)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        body = try c.decodeIfPresent(String.self, forKey: .body) ?? ""
        data = (try? c.decodeIfPresent([String: String].self, forKey: .data)) ?? [:]
        actor = try c.decodeIfPresent(NotificationActorDto.self, forKey: .actor)
        read = try c.decodeIfPresent(Bool.self, forKey: .read) ?? false
        createdAt = try c.decodeIfPresent(String.self, forKey: .createdAt) ?? ""
    }
}

struct NotificationsListResponse: Codable {
    let notifications: [NotificationDto]
    let unreadCount: Int

    enum CodingKeys: String, CodingKey {
        case notifications
        case unreadCount = "unread_count"
    }
}

struct UnreadCountResponse: Codable {
    let unreadCount: Int

    enum CodingKeys: String, CodingKey {
        case unreadCount = "unread_count"
    }
}

// MARK: - Member chat

struct ChatPeerDto: Codable, Hashable, Identifiable {
    let userId: String
    let username: String
    let displayName: String
    let avatarColor: String
    let avatarURL: String?

    var id: String { userId }

    enum CodingKeys: String, CodingKey {
        case username
        case userId = "user_id"
        case displayName = "display_name"
        case avatarColor = "avatar_color"
        case avatarURL = "avatar_url"
    }
}

extension ChatPeerDto {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        userId = try c.decode(String.self, forKey: .userId)
        username = try c.decodeIfPresent(String.self, forKey: .username) ?? ""
        displayName = try c.decodeIfPresent(String.self, forKey: .displayName) ?? ""
        avatarColor = try c.decodeIfPresent(String.self, forKey: .avatarColor) ?? "#448AFF"
        avatarURL = try c.decodeIfPresent(String.self, forKey: .avatarURL)
    }

    var nameOrUsername: String { displayName.isEmpty ? username : displayName }
}

struct ChatReplyPreviewDto: Codable, Hashable {
    let id: String
    let senderId: String
    let senderName: String?
    let body: String
    let hasLocation: Bool?

    enum CodingKeys: String, CodingKey {
        case id, body
        case senderId = "sender_id"
        case senderName = "sender_name"
        case hasLocation = "has_location"
    }
}

struct ChatLocationDto: Codable, Hashable {
    let latitude: Double
    let longitude: Double
    let label: String?
}

struct ChatMessageDto: Codable, Hashable, Identifiable {
    let id: String
    let threadId: String
    let senderId: String
    let body: String
    let clientId: String?
    let createdAt: String
    var senderName: String? = nil
    var senderAvatarColor: String? = nil
    var senderAvatarURL: String? = nil
    var reactions: [ChatReactionDto]? = nil
    var replyToId: String? = nil
    var replyTo: ChatReplyPreviewDto? = nil
    var location: ChatLocationDto? = nil

    enum CodingKeys: String, CodingKey {
        case id, body, reactions, location
        case threadId = "thread_id"
        case senderId = "sender_id"
        case senderName = "sender_name"
        case senderAvatarColor = "sender_avatar_color"
        case senderAvatarURL = "sender_avatar_url"
        case clientId = "client_id"
        case createdAt = "created_at"
        case replyToId = "reply_to_id"
        case replyTo = "reply_to"
    }
}

struct ChatReactionDto: Codable, Hashable {
    let userId: String
    let emoji: String

    enum CodingKeys: String, CodingKey {
        case userId = "user_id"
        case emoji
    }
}

struct ChatReactionEvent: Decodable {
    let threadId: String
    let messageId: String
    let reactions: [ChatReactionDto]?

    enum CodingKeys: String, CodingKey {
        case threadId = "thread_id"
        case messageId = "message_id"
        case reactions
    }
}

struct ChatMuteEvent: Decodable {
    let threadId: String
    let muted: Bool

    enum CodingKeys: String, CodingKey {
        case threadId = "thread_id"
        case muted
    }
}

struct ChatThreadDto: Codable, Hashable, Identifiable {
    let id: String
    let peer: ChatPeerDto
    var lastMessage: ChatMessageDto?
    var unreadCount: Int
    var peerLastReadAt: String?
    var canSend: Bool
    var updatedAt: String
    var groupId: String? = nil
    var muted = false

    var isGroup: Bool { groupId != nil }

    enum CodingKeys: String, CodingKey {
        case id, peer, muted
        case groupId = "group_id"
        case lastMessage = "last_message"
        case unreadCount = "unread_count"
        case peerLastReadAt = "peer_last_read_at"
        case canSend = "can_send"
        case updatedAt = "updated_at"
    }
}

extension ChatThreadDto {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        peer = try c.decode(ChatPeerDto.self, forKey: .peer)
        lastMessage = try c.decodeIfPresent(ChatMessageDto.self, forKey: .lastMessage)
        unreadCount = try c.decodeIfPresent(Int.self, forKey: .unreadCount) ?? 0
        peerLastReadAt = try c.decodeIfPresent(String.self, forKey: .peerLastReadAt)
        canSend = try c.decodeIfPresent(Bool.self, forKey: .canSend) ?? true
        updatedAt = try c.decodeIfPresent(String.self, forKey: .updatedAt) ?? ""
        groupId = try c.decodeIfPresent(String.self, forKey: .groupId)
        muted = try c.decodeIfPresent(Bool.self, forKey: .muted) ?? false
    }
}

struct ChatThreadsResponse: Codable {
    let threads: [ChatThreadDto]
}

struct ChatContactsResponse: Codable {
    let contacts: [ChatPeerDto]
}

struct ChatMessagesResponse: Codable {
    let messages: [ChatMessageDto]
    let peerLastReadAt: String?
    let canSend: Bool?

    enum CodingKeys: String, CodingKey {
        case messages
        case peerLastReadAt = "peer_last_read_at"
        case canSend = "can_send"
    }
}

/// Payload of the `chat.message` realtime event.
struct ChatMessageEvent: Codable {
    let threadId: String
    let message: ChatMessageDto
    let sender: ChatPeerDto
    let groupId: String?
    let groupName: String?
    let muted: Bool?

    enum CodingKeys: String, CodingKey {
        case message, sender, muted
        case threadId = "thread_id"
        case groupId = "group_id"
        case groupName = "group_name"
    }
}