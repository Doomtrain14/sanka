import CoreMotion
import Foundation

final class MotionActivityService {
    private let manager = CMMotionActivityManager()
    private let queue = OperationQueue()

    private(set) var currentActivity: String = "unknown"
    private(set) var currentConfidence: String = "low"

    func start() {
        guard CMMotionActivityManager.isActivityAvailable() else { return }
        manager.startActivityUpdates(to: queue) { [weak self] activity in
            guard let self, let activity else { return }
            if activity.automotive {
                self.currentActivity = "driving"
            } else if activity.cycling {
                self.currentActivity = "cycling"
            } else if activity.running {
                self.currentActivity = "running"
            } else if activity.walking {
                self.currentActivity = "walking"
            } else if activity.stationary {
                self.currentActivity = "stationary"
            } else {
                self.currentActivity = "unknown"
            }

            switch activity.confidence {
            case .high: self.currentConfidence = "high"
            case .medium: self.currentConfidence = "medium"
            default: self.currentConfidence = "low"
            }
        }
    }

    func stop() {
        manager.stopActivityUpdates()
    }

    static func classifyFromSpeed(_ speedMPS: Double) -> String {
        if speedMPS < 0.4 { return "stationary" }
        if speedMPS < 2.4 { return "walking" }
        if speedMPS < 4.8 { return "running" }
        if speedMPS < 8.5 { return "cycling" }
        return "driving"
    }
}
