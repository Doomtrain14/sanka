import Foundation
import UIKit

enum SankaTab: String, CaseIterable, Identifiable {
    case map = "Map"
    case groups = "Groups"
    case inbox = "Inbox"
    case bubbles = "Places"
    case admin = "Admin"
    case settings = "Me"

    /// The 4 primary consumer navigation tabs (Place Alerts live on the Map & in Groups/Me; Admin lives inside Me).
    static let consumerTabs: [SankaTab] = [.map, .groups, .inbox, .settings]

    var id: String { rawValue }

    var symbol: String {
        switch self {
        case .map: return "map.fill"
        case .groups: return "person.3.fill"
        case .inbox: return "bubble.left.and.bubble.right.fill"
        case .bubbles: return "dot.radiowaves.left.and.right"
        case .admin: return "shield.checkered"
        case .settings: return "person.crop.circle.fill"
        }
    }

    var outlinedSymbol: String {
        switch self {
        case .map: return "map"
        case .groups: return "person.3"
        case .inbox: return "bubble.left.and.bubble.right"
        case .bubbles: return "dot.radiowaves.left.and.right"
        case .admin: return "shield"
        case .settings: return "person.crop.circle"
        }
    }
}

enum InboxSegment: String, CaseIterable, Identifiable {
    case chats = "Chats"
    case alerts = "Alerts"

    var id: String { rawValue }
}

struct CameraTarget: Equatable {
    let latitude: Double
    let longitude: Double
    let zoom: Double
    let seq: UUID = UUID()
}

struct BubbleDraft: Equatable {
    var active: Bool = false
    var editingBubbleId: String? = nil
    var name: String = ""
    var scope: String = "personal"
    var groupId: String? = nil
    var icon: String = "home"
    var color: String = "#448AFF"
    var centerLat: Double = 14.5995
    var centerLng: Double = 120.9842
    var radiusM: Double = 200.0
    var triggerOnEnter: Bool = true
    var triggerOnExit: Bool = true
    /// Only a bubble's owner may change who sees it.
    var canChangeSharing: Bool = true
}

struct FakeLocationDraft: Equatable {
    var active: Bool = false
    var latitude: Double = 14.5995
    var longitude: Double = 120.9842
    var activityType: String = "stationary"
    var label: String = ""
    /// 0 = active until turned off manually.
    var durationMinutes: Int = 0
}

struct FakeJourneyDraft: Equatable {
    var active: Bool = false
    var fromLatitude: Double = 14.5995
    var fromLongitude: Double = 120.9842
    var fromLabel: String = ""
    var toLatitude: Double = 14.5547
    var toLongitude: Double = 121.0244
    var toLabel: String = ""
    var toPicked: Bool = false
    var activityType: String = "driving"
    var avgSpeedKMH: Double = 40.0
    var holdAtDestination: Bool = true
}

/// Keeps the app awake until a short piece of work (a location wake or upload) finishes in the
/// background. Thread-safe so UIKit's expiration callback can run from any queue without trapping.
final class BackgroundWork: @unchecked Sendable {
    private let lock = NSLock()
    private var id: UIBackgroundTaskIdentifier = .invalid

    init(name: String, maxSeconds: TimeInterval? = nil) {
        let start = { [weak self] in
            guard let self else { return }
            let taskId = UIApplication.shared.beginBackgroundTask(withName: name) { [weak self] in
                self?.end()
            }
            self.lock.lock()
            if self.id == .invalid {
                self.id = taskId
                self.lock.unlock()
            } else {
                self.lock.unlock()
                if taskId != .invalid {
                    UIApplication.shared.endBackgroundTask(taskId)
                }
            }
        }
        if Thread.isMainThread {
            start()
        } else {
            DispatchQueue.main.sync(execute: start)
        }
        if let maxSeconds, maxSeconds > 0 {
            DispatchQueue.main.asyncAfter(deadline: .now() + maxSeconds) { [weak self] in
                self?.end()
            }
        }
    }

    func end() {
        lock.lock()
        let taskId = id
        id = .invalid
        lock.unlock()
        guard taskId != .invalid else { return }
        if Thread.isMainThread {
            UIApplication.shared.endBackgroundTask(taskId)
        } else {
            DispatchQueue.main.async {
                UIApplication.shared.endBackgroundTask(taskId)
            }
        }
    }
}
