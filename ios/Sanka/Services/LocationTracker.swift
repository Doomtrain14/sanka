import CoreLocation
import Foundation
import UIKit

final class LocationTracker: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let motion = MotionActivityService()
    private let iso = ISO8601DateFormatter()
    private var isTrackingActive = false
    private var lastHighPrecision = false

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

    /// Releases continuous GPS/Motion assertions in the background and hands off to
    /// low-power significant-location monitoring so iOS can cleanly suspend/replace
    /// the app (fixes Sideloadly/installd hang during updates and saves battery).
    @objc private func handleDidEnterBackground() {
        guard isTrackingActive else { return }
        motion.stop()
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        if manager.authorizationStatus == .authorizedAlways {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    @objc private func handleWillEnterForeground() {
        guard isTrackingActive else { return }
        manager.stopMonitoringSignificantLocationChanges()
        applyForegroundTracking(highPrecision: lastHighPrecision)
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
        manager.allowsBackgroundLocationUpdates = false
        motion.start()
        manager.startUpdatingLocation()
    }

    func stop() {
        isTrackingActive = false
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
        onPointRecorded?(dto)
    }
}
