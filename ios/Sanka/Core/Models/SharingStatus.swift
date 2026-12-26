import Foundation

/// Single source of truth for effective sharing visibility vs. device GPS state.
///
/// Hierarchy (highest priority first):
/// 1. Global Pause (indefinite or timed) — hides you in ALL groups, overriding per-group switches.
/// 2. This Phone's GPS (`trackingEnabled`) — controls whether this phone records/sends fixes.
/// 3. Per-group switches — control which specific groups see you while global sharing & GPS are on.
enum SharingEffectiveState: Equatable {
    case pausedIndefinitely
    case pausedTemporarily(until: Date, remainingSeconds: Int)
    case gpsOff(enabledGroups: Int, totalGroups: Int)
    case noGroupsEnabled(totalGroups: Int)
    case sharingLive(enabledGroups: Int, totalGroups: Int)

    var isGloballyPaused: Bool {
        switch self {
        case .pausedIndefinitely, .pausedTemporarily:
            return true
        default:
            return false
        }
    }

    var timedPauseUntil: Date? {
        if case .pausedTemporarily(let until, _) = self { return until }
        return nil
    }

    var remainingPauseSeconds: Int? {
        if case .pausedTemporarily(_, let secs) = self { return secs }
        return nil
    }
}

enum SharingStatusHelper {
    static func resolve(
        user: UserDto?,
        trackingEnabled: Bool,
        groups: [GroupDto],
        now: Date = Date()
    ) -> SharingEffectiveState {
        if let user {
            if !user.globalSharingEnabled {
                return .pausedIndefinitely
            }
            if let until = SankaFormatting.parseISO(user.sharingPausedUntil), until > now {
                let remaining = max(1, Int(ceil(until.timeIntervalSince(now))))
                return .pausedTemporarily(until: until, remainingSeconds: remaining)
            }
        }
        let enabledCount = groups.filter(\.mySharingEnabled).count
        if !trackingEnabled {
            return .gpsOff(enabledGroups: enabledCount, totalGroups: groups.count)
        }
        if !groups.isEmpty && enabledCount == 0 {
            return .noGroupsEnabled(totalGroups: groups.count)
        }
        return .sharingLive(enabledGroups: enabledCount, totalGroups: groups.count)
    }

    /// Detailed live countdown for Settings / Groups banner (e.g. "3h 59m", "58m 12s", "42s").
    static func detailedCountdown(_ remainingSeconds: Int) -> String {
        let secs = max(0, remainingSeconds)
        let hours = secs / 3600
        let mins = (secs % 3600) / 60
        let remSecs = secs % 60
        if hours > 0 {
            return mins > 0 ? "\(hours)h \(mins)m" : "\(hours)h"
        }
        if mins > 0 {
            return String(format: "%dm %02ds", mins, remSecs)
        }
        return "\(remSecs)s"
    }

    /// Compact countdown for the Map status pill (e.g. "3h 59m", "58m", "<1m").
    static func compactCountdown(_ remainingSeconds: Int) -> String {
        let secs = max(0, remainingSeconds)
        let hours = secs / 3600
        let mins = (secs % 3600) / 60
        if hours > 0 {
            return mins > 0 ? "\(hours)h \(mins)m" : "\(hours)h"
        }
        if mins > 0 {
            return "\(mins)m"
        }
        return "<1m"
    }

    private static let shortClock: DateFormatter = {
        let f = DateFormatter()
        f.timeStyle = .short
        return f
    }()

    static func shortTime(_ date: Date) -> String {
        shortClock.string(from: date)
    }

    static func mapPillTitle(for state: SharingEffectiveState) -> String {
        switch state {
        case .pausedIndefinitely:
            return "Paused"
        case .pausedTemporarily(_, let secs):
            return "Paused · \(compactCountdown(secs))"
        case .gpsOff:
            return "GPS off"
        case .noGroupsEnabled:
            return "Not shared"
        case .sharingLive:
            return "Sharing"
        }
    }

    static func statusSummary(for state: SharingEffectiveState) -> (title: String, detail: String) {
        switch state {
        case .pausedIndefinitely:
            return (
                "Sharing paused in all groups",
                "Global pause overrides every group switch until you resume."
            )
        case .pausedTemporarily(let until, let secs):
            return (
                "Paused · \(detailedCountdown(secs)) left",
                "Resumes automatically at \(shortTime(until)). Overrides all group switches."
            )
        case .gpsOff(let enabled, let total):
            let groupNote = total == 0
                ? "Turn on GPS on this phone when you're ready to share."
                : "Visibility is on for \(enabled) of \(total) groups, but this phone's GPS is off so your pin won't update."
            return ("This phone's GPS is off", groupNote)
        case .noGroupsEnabled(let total):
            return (
                "Not visible to any group",
                "GPS is on, but sharing is switched off in all \(total) \(total == 1 ? "group" : "groups"). Enable a group in Groups."
            )
        case .sharingLive(let enabled, let total):
            if total == 0 {
                return ("GPS active on this phone", "Join or create a private group to start sharing your location.")
            }
            return (
                "Sharing live to \(enabled) of \(total) \(total == 1 ? "group" : "groups")",
                "This phone's GPS is on and global visibility is active."
            )
        }
    }
}
