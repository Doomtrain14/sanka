import CoreLocation
import CoreMotion
import Foundation
import UIKit

/// The extension never receives an account token or an upload URL from a push.
struct RefreshRegistration: Codable, Equatable {
    let server: String
    let userID: String
    let deviceID: String
    let credential: String

    static var group: String? {
        Bundle.main.object(forInfoDictionaryKey: "SankaRefreshGroup") as? String
    }

    private static func file() throws -> URL {
        let files = FileManager.default
        let base: URL
        if let group {
            guard let container = files.containerURL(forSecurityApplicationGroupIdentifier: group) else {
                throw CocoaError(.fileReadNoPermission)
            }
            base = container
        } else {
            base = try files.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        }
        return base.appendingPathComponent("location-refresh.json")
    }

    static func load() throws -> Self? {
        let url = try file()
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        return try JSONDecoder().decode(Self.self, from: Data(contentsOf: url))
    }

    static func clear() throws {
        let url = try file()
        if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
    }

    func save() throws {
        var url = try Self.file()
        try JSONEncoder().encode(self).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try url.setResourceValues(values)
    }
}

@MainActor
final class LocationRefresh: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let motion = CMMotionActivityManager()
    private var activity: CMMotionActivity?
    private var pending: CheckedContinuation<CLLocation?, Never>?
    private var timeout: Task<Void, Never>?
    private var samplingSince = Date.distantFuture
    private var bestFallbackFix: CLLocation?
    private var session: AnyObject?

    struct Point: Encodable {
        let latitude, longitude, accuracy_m, altitude_m, speed_mps, heading_deg: Double
        let activity_type, activity_confidence, recorded_at: String
    }

    struct Battery: Encodable {
        let battery_level: Int
        let is_charging: Bool
        let recorded_at: String
    }

    private struct Report: Encodable {
        let request_id: String
        var point: Point?
        var battery: Battery?
    }

    private var allowed: Bool {
        manager.authorizationStatus == .authorizedAlways && manager.accuracyAuthorization == .fullAccuracy
    }

    nonisolated static func valid(_ location: CLLocation, since: Date, now: Date) -> Bool {
        CLLocationCoordinate2DIsValid(location.coordinate) && location.horizontalAccuracy > 0 &&
            location.horizontalAccuracy <= 120 &&
            location.timestamp >= since.addingTimeInterval(-10) &&
            location.timestamp <= now.addingTimeInterval(5)
    }

    nonisolated static func validIndoorFallback(_ location: CLLocation, since: Date, now: Date) -> Bool {
        CLLocationCoordinate2DIsValid(location.coordinate) && location.horizontalAccuracy > 0 &&
            location.horizontalAccuracy <= 200 &&
            max(0, location.speed) < 1.5 &&
            location.timestamp >= since.addingTimeInterval(-10) &&
            location.timestamp <= now.addingTimeInterval(5)
    }

    nonisolated static func activityType(motion: CMMotionActivity?, speed: Double, accuracy: Double) -> String {
        if let motion, motion.confidence != .low {
            if motion.automotive || motion.cycling { return "driving" }
            if motion.running { return "running" }
            if motion.walking { return "walking" }
            if motion.stationary && speed < 1 { return "stationary" }
        }
        guard speed >= 0, accuracy >= 0, accuracy <= 2 else { return "unknown" }
        return MotionActivityService.classifyFromSpeed(speed)
    }

    @discardableResult
    func respond(to id: String) async throws -> Bool {
        guard UUID(uuidString: id) != nil, allowed, let registration = try RefreshRegistration.load() else { return false }
        // Always hold a CLServiceSession on iOS 18+ even when the appex App Group is absent,
        // otherwise locationd withholds background GNSS fixes on silent APNs wakes.
        if #available(iOS 18, *) { session = CLServiceSession(authorization: .always) }
        defer { session = nil }
        var report = Report(request_id: id)
        try await send(report, to: registration, check: true)
        try Task.checkCancellation()
        guard allowed, try RefreshRegistration.load() == registration else { return false }
        let dev = UIDevice.current
        let monitoring = dev.isBatteryMonitoringEnabled
        dev.isBatteryMonitoringEnabled = true
        defer { dev.isBatteryMonitoringEnabled = monitoring }
        let iso = ISO8601DateFormatter()
        iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let fix = await sample() {
            if activity == nil {
                activity = await queryRecentActivity(around: fix.timestamp)
            }
            let motion = activity?.confidence == .low ? nil : activity
            let type = Self.activityType(motion: motion, speed: fix.speed, accuracy: fix.speedAccuracy)
            report.point = Point(latitude: fix.coordinate.latitude, longitude: fix.coordinate.longitude,
                                 accuracy_m: fix.horizontalAccuracy, altitude_m: fix.altitude,
                                 speed_mps: max(0, fix.speed), heading_deg: max(0, fix.course),
                                 activity_type: type, activity_confidence: motion == nil || type == "unknown" ? "low" : "medium",
                                 recorded_at: iso.string(from: fix.timestamp))
        }
        try Task.checkCancellation()
        guard allowed, try RefreshRegistration.load() == registration else { return false }
        let state = dev.batteryState
        let level = dev.batteryLevel
        if state != .unknown, level >= 0 {
            report.battery = Battery(battery_level: Int((level * 100).rounded()), is_charging: state == .charging || state == .full,
                                     recorded_at: iso.string(from: Date()))
        }
        if report.point != nil || report.battery != nil {
            try await send(report, to: registration, check: false)
            return true
        }
        return false
    }

    private func send(_ report: Report, to registration: RefreshRegistration, check: Bool) async throws {
        let action = check ? "check" : "respond"
        guard let url = URL(string: registration.server + "/api/v1/location-refresh/" + action),
              url.scheme == "https", url.host != nil else { throw URLError(.badURL) }
        var request = URLRequest(url: url, timeoutInterval: 8)
        request.httpMethod = "POST"
        request.setValue("Bearer " + registration.credential, forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(report)
        let (_, response) = try await URLSession.shared.data(for: request, delegate: NoRefreshRedirect())
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
    }

    /// Reads recent M-series motion coprocessor samples so quick background wakes still report
    /// stationary/walking/driving instead of "unknown" when Motion & Fitness is authorized.
    private func queryRecentActivity(around time: Date) async -> CMMotionActivity? {
        guard CMMotionActivityManager.authorizationStatus() == .authorized,
              CMMotionActivityManager.isActivityAvailable() else { return nil }
        let end = max(time, Date())
        let start = end.addingTimeInterval(-45)
        return await withCheckedContinuation { continuation in
            let lock = NSLock()
            var finished = false
            func complete(_ value: CMMotionActivity?) {
                lock.lock()
                guard !finished else { lock.unlock(); return }
                finished = true
                lock.unlock()
                continuation.resume(returning: value)
            }
            motion.queryActivityStarting(from: start, to: end, to: .main) { activities, _ in
                let recent = activities?.last { item in
                    item.confidence != .low && (item.stationary || item.walking || item.running || item.automotive || item.cycling)
                }
                complete(recent)
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                complete(nil)
            }
        }
    }

    private func sample() async -> CLLocation? {
        samplingSince = Date()
        bestFallbackFix = nil
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        if !Bundle.main.bundlePath.hasSuffix(".appex") {
            manager.allowsBackgroundLocationUpdates = (manager.authorizationStatus == .authorizedAlways)
        }
        if let existing = manager.location, Self.valid(existing, since: samplingSince, now: Date()) {
            return existing
        }
        if let existing = manager.location, Self.validIndoorFallback(existing, since: samplingSince, now: Date()) {
            bestFallbackFix = existing
        }
        if CMMotionActivityManager.authorizationStatus() == .authorized && CMMotionActivityManager.isActivityAvailable() {
            motion.startActivityUpdates(to: .main) { [weak self] activity in
                Task { @MainActor in self?.activity = activity }
            }
        }
        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                pending = continuation
                timeout = Task { [weak self] in
                    try? await Task.sleep(for: .seconds(9))
                    guard let self, !Task.isCancelled else { return }
                    self.finish(self.bestFallbackFix)
                }
                // Request both continuous updates and an immediate Wi-Fi/cell fix for indoor wakes.
                manager.startUpdatingLocation()
                manager.requestLocation()
            }
        } onCancel: {
            Task { @MainActor in self.finish(nil) }
        }
    }

    private func finish(_ fix: CLLocation?) {
        guard let continuation = pending else { return }
        pending = nil
        bestFallbackFix = nil
        timeout?.cancel()
        manager.stopUpdatingLocation()
        motion.stopActivityUpdates()
        continuation.resume(returning: fix)
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        let now = Date()
        if let fix = locations.last(where: { Self.valid($0, since: samplingSince, now: now) }) {
            finish(fix)
            return
        }
        for candidate in locations where Self.validIndoorFallback(candidate, since: samplingSince, now: now) {
            if let prev = bestFallbackFix {
                if candidate.horizontalAccuracy <= prev.horizontalAccuracy || candidate.timestamp > prev.timestamp {
                    bestFallbackFix = candidate
                }
            } else {
                bestFallbackFix = candidate
            }
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        if (error as? CLError)?.code == .locationUnknown { return }
        NSLog("Location refresh: Core Location error %ld", (error as NSError).code)
        finish(nil)
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if !allowed { finish(nil) }
    }
}

private final class NoRefreshRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}
