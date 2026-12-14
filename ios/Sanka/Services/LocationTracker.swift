import CoreLocation
import Foundation
import UIKit

final class LocationTracker: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let motion = MotionActivityService()
    private let iso = ISO8601DateFormatter()
    private var isTrackingActive = false
    private var lastHighPrecision = false
    private var liveBackground = false
    private var isInBackground = false
    private var lastEmitAt = Date.distantPast
    private var heartbeat: Timer?

    var onPointRecorded: ((PointInputDto) -> Void)?
    var authorizationStatus: CLAuthorizationStatus { manager.authorizationStatus }

    override init() {
        super.init()
        manager.delegate = self
        manager.activityType = .other
        manager.pausesLocationUpdatesAutomatically = true
        let nc = NotificationCenter.default
        nc.addObserver(self, selector: #selector(handleDidEnterBackground), name: UIApplication.didEnterBackgroundNotification, object: nil)
        nc.addObserver(self, selector: #selector(handleWillEnterForeground), name: UIApplication.willEnterForegroundNotification, object: nil)
        nc.addObserver(self, selector: #selector(handleWillTerminate), name: UIApplication.willTerminateNotification, object: nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    /// By default the app releases continuous GPS/Motion in the background and hands off to
    /// low-power significant-location monitoring (~500 m), so iOS can cleanly suspend/replace the
    /// app (avoids the Sideloadly/installd hang during updates and saves battery). With live
    /// background updates on, continuous updates keep running at a coarser filter instead.
    @objc private func handleDidEnterBackground() {
        isInBackground = true
        stopHeartbeat()
        guard isTrackingActive else { return }
        motion.stop()
        let always = manager.authorizationStatus == .authorizedAlways
        if liveBackground && always {
            manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
            manager.distanceFilter = 30
            manager.pausesLocationUpdatesAutomatically = true
            manager.allowsBackgroundLocationUpdates = true
            manager.showsBackgroundLocationIndicator = true
            manager.startUpdatingLocation()
        } else {
            manager.stopUpdatingLocation()
            manager.allowsBackgroundLocationUpdates = false
        }
        // Significant changes also resume updates after iOS auto-pauses them.
        if always {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    @objc private func handleWillEnterForeground() {
        isInBackground = false
        guard isTrackingActive else { return }
        manager.stopMonitoringSignificantLocationChanges()
        applyForegroundTracking(highPrecision: lastHighPrecision)
    }

    /// Keeps continuous background updates running while the app isn't in front (opt-in).
    func setLiveBackground(_ enabled: Bool) {
        liveBackground = enabled
        if isInBackground { handleDidEnterBackground() }
    }

    /// Moves are reported by the distance filter; the heartbeat refreshes "last updated" for a
    /// phone sitting still (every 2 min, or 1 min with high precision) while the app is open.
    private func startHeartbeat() {
        stopHeartbeat()
        let t = Timer(timeInterval: 30, repeats: true) { [weak self] _ in
            guard let self, self.isTrackingActive, !self.isInBackground else { return }
            let interval: TimeInterval = self.lastHighPrecision ? 60 : 120
            guard Date().timeIntervalSince(self.lastEmitAt) >= interval else { return }
            // Restarting updates makes Core Location deliver a fresh fix right away.
            self.manager.stopUpdatingLocation()
            self.manager.startUpdatingLocation()
        }
        RunLoop.main.add(t, forMode: .common)
        heartbeat = t
    }

    private func stopHeartbeat() {
        heartbeat?.invalidate()
        heartbeat = nil
    }

    @objc private func handleWillTerminate() {
        stop()
    }

    func start(highPrecision: Bool) {
        isTrackingActive = true
        lastHighPrecision = highPrecision
        if manager.authorizationStatus == .notDetermined {
            manager.requestAlwaysAuthorization()
        }
        applyForegroundTracking(highPrecision: highPrecision)
    }

    private func applyForegroundTracking(highPrecision: Bool) {
        manager.desiredAccuracy = highPrecision ? kCLLocationAccuracyBest : kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = highPrecision ? 8 : 15
        manager.pausesLocationUpdatesAutomatically = true
        manager.allowsBackgroundLocationUpdates = false
        motion.start()
        manager.startUpdatingLocation()
        startHeartbeat()
    }

    func stop() {
        isTrackingActive = false
        stopHeartbeat()
        motion.stop()
        manager.allowsBackgroundLocationUpdates = false
        manager.stopUpdatingLocation()
        manager.stopMonitoringSignificantLocationChanges()
    }

    func requestOneShotFix() {
        if manager.authorizationStatus == .notDetermined {
            manager.requestWhenInUseAuthorization()
        }
        if let cached = manager.location, cached.horizontalAccuracy >= 0, cached.horizontalAccuracy <= 120 {
            emitLocation(cached)
        }
        manager.requestLocation()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways {
            manager.requestLocation()
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // Ignore transient single-fix errors silently
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last, loc.horizontalAccuracy >= 0, loc.horizontalAccuracy <= 120 else { return }
        emitLocation(loc)
    }

    private func emitLocation(_ loc: CLLocation) {
        let speed = max(0, loc.speed)
        let activity = motion.currentActivity != "unknown"
            ? motion.currentActivity
            : MotionActivityService.classifyFromSpeed(speed)
        let confidence = motion.currentActivity != "unknown" ? motion.currentConfidence : "medium"

        let dto = PointInputDto(
            latitude: loc.coordinate.latitude,
            longitude: loc.coordinate.longitude,
            accuracyM: loc.horizontalAccuracy,
            altitudeM: loc.altitude,
            speedMPS: speed,
            headingDeg: max(0, loc.course),
            activityType: activity,
            activityConfidence: confidence,
            recordedAt: iso.string(from: loc.timestamp)
        )
        lastEmitAt = Date()
        onPointRecorded?(dto)
    }
}
