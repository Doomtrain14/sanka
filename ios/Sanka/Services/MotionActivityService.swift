import CoreMotion
import Foundation

/// Distinguishes real walking/running (physical footsteps or sustained on-foot recognition) from
/// a car slowing down in traffic, turning a corner, or pulling away from a red light.
struct ActivityClassifier {
    static let minConfirmedSteps = 4
    static let drivingHoldSeconds: TimeInterval = 180
    static let footConfirmAfterDriveSeconds: TimeInterval = 20

    private var lastDrivingAt: Date?
    private var footMotionSince: Date?

    mutating func resolve(
        at now: Date,
        motion: String,
        confidence: String = "medium",
        speedMPS: Double,
        stepsInWindow: Int = 0,
        cadenceSPS: Double = 0,
        stepCountingAvailable: Bool = false
    ) -> String {
        let hasSteps = stepsInWindow >= Self.minConfirmedSteps
        if (motion == "walking" || motion == "running") && confidence != "low" {
            if footMotionSince == nil { footMotionSince = now }
        } else {
            footMotionSince = nil
        }

        // Physical footsteps at human speed prove the person is on foot, even right after parking.
        if hasSteps && speedMPS <= 6.2 {
            lastDrivingAt = nil
            if motion == "running" || cadenceSPS >= 2.2 || (motion != "walking" && speedMPS >= 2.6) {
                return "running"
            }
            return "walking"
        }

        if motion == "driving" || motion == "cycling" || speedMPS >= 5.5 {
            lastDrivingAt = now
            footMotionSince = nil
            return "driving"
        }

        // Recently driving (within 3 min): slowing down in traffic or accelerating from a stop stays
        // "driving" unless CoreMotion has consistently reported confident on-foot motion for >= 20 s.
        if let lastDrive = lastDrivingAt, now.timeIntervalSince(lastDrive) <= Self.drivingHoldSeconds {
            if (motion == "walking" || motion == "running"),
               let since = footMotionSince,
               now.timeIntervalSince(since) >= Self.footConfirmAfterDriveSeconds,
               speedMPS <= 4.2 {
                lastDrivingAt = nil
                return motion
            }
            return (speedMPS < 0.4 && motion == "stationary") ? "stationary" : "driving"
        }

        // Without footsteps, moving >= 2.4 m/s while CoreMotion says "stationary" (or with an active
        // pedometer reporting zero steps) is a vehicle starting up, not a sudden sprint.
        if !hasSteps && speedMPS >= 2.4 && (motion == "stationary" || (motion == "unknown" && stepCountingAvailable)) {
            lastDrivingAt = now
            return "driving"
        }

        switch motion {
        case "walking": return speedMPS > 4.5 ? "driving" : "walking"
        case "running": return speedMPS > 6.5 ? "driving" : "running"
        case "stationary": return speedMPS >= 2.4 ? "driving" : "stationary"
        default: return MotionActivityService.classifyFromSpeed(speedMPS)
        }
    }
}

final class MotionActivityService {
    private let manager = CMMotionActivityManager()
    private let pedometer = CMPedometer()
    private let queue = OperationQueue()
    private let lock = NSLock()

    private struct StepSample {
        let time: Date
        let totalSteps: Int
        let cadence: Double
    }

    private var _currentActivity: String = "unknown"
    private var _currentConfidence: String = "low"
    private var lastConfidentAt: Date = .distantPast
    private var stepSamples: [StepSample] = []
    private var pedometerRunning = false

    var currentActivity: String {
        lock.lock(); defer { lock.unlock() }
        return _currentActivity
    }

    var currentConfidence: String {
        lock.lock(); defer { lock.unlock() }
        return _currentConfidence
    }

    var isStepCountingAvailable: Bool {
        CMPedometer.isStepCountingAvailable()
    }

    func start() {
        if CMMotionActivityManager.isActivityAvailable() {
            manager.startActivityUpdates(to: queue) { [weak self] activity in
                guard let self, let activity else { return }
                let detected: String
                // Bikes count as driving: Sanka shows walk, run, drive and stop.
                if activity.automotive || activity.cycling {
                    detected = "driving"
                } else if activity.running {
                    detected = "running"
                } else if activity.walking {
                    detected = "walking"
                } else if activity.stationary {
                    detected = "stationary"
                } else {
                    detected = "unknown"
                }

                let conf: String
                switch activity.confidence {
                case .high: conf = "high"
                case .medium: conf = "medium"
                default: conf = "low"
                }

                let now = Date()
                self.lock.lock()
                defer { self.lock.unlock() }
                // CoreMotion often emits brief unclassified/low-confidence bumps in a slowing car;
                // keep the recent confident state rather than wiping it back to "unknown".
                if detected == "unknown" && now.timeIntervalSince(self.lastConfidentAt) < 120 {
                    return
                }
                if conf == "low" && detected != "driving" && self._currentActivity != "unknown" &&
                    now.timeIntervalSince(self.lastConfidentAt) < 120 {
                    return
                }
                self._currentActivity = detected
                self._currentConfidence = conf
                if conf != "low" && detected != "unknown" {
                    self.lastConfidentAt = now
                }
            }
        }

        if CMPedometer.isStepCountingAvailable() {
            lock.lock()
            let already = pedometerRunning
            if !already {
                pedometerRunning = true
                stepSamples = [StepSample(time: Date(), totalSteps: 0, cadence: 0)]
            }
            lock.unlock()
            if !already {
                pedometer.startUpdates(from: Date()) { [weak self] data, _ in
                    guard let self, let data else { return }
                    let sample = StepSample(
                        time: data.endDate,
                        totalSteps: data.numberOfSteps.intValue,
                        cadence: data.currentCadence?.doubleValue ?? 0
                    )
                    self.lock.lock()
                    self.stepSamples.append(sample)
                    let cutoff = sample.time.addingTimeInterval(-30)
                    if self.stepSamples.count > 2 {
                        self.stepSamples.removeAll { $0.time < cutoff }
                    }
                    self.lock.unlock()
                }
            }
        }
    }

    func stop() {
        manager.stopActivityUpdates()
        if CMPedometer.isStepCountingAvailable() {
            pedometer.stopUpdates()
        }
        lock.lock()
        pedometerRunning = false
        stepSamples.removeAll()
        lock.unlock()
    }

    /// Physical footsteps counted by the M-series pedometer in the last `window` seconds.
    func recentSteps(at now: Date = Date(), window: TimeInterval = 12) -> (count: Int, cadence: Double) {
        lock.lock(); defer { lock.unlock() }
        guard let latest = stepSamples.last, now.timeIntervalSince(latest.time) <= window else {
            return (0, 0)
        }
        let cutoff = now.addingTimeInterval(-window)
        let baseline = stepSamples.last(where: { $0.time <= cutoff }) ?? stepSamples.first!
        let delta = max(0, latest.totalSteps - baseline.totalSteps)
        if latest.cadence > 0 {
            return (delta, latest.cadence)
        }
        let span = max(1, latest.time.timeIntervalSince(baseline.time))
        return (delta, delta > 1 ? Double(delta) / span : 0)
    }

    static func classifyFromSpeed(_ speedMPS: Double) -> String {
        if speedMPS < 0.4 { return "stationary" }
        if speedMPS < 2.4 { return "walking" }
        if speedMPS < 4.8 { return "running" }
        return "driving"
    }
}
