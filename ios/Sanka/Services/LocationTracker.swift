import CoreLocation
import Foundation
import UIKit

final class LocationTracker: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let motion = MotionActivityService()
    private let iso = ISO8601DateFormatter()

    var onPointRecorded: ((PointInputDto) -> Void)?
    var authorizationStatus: CLAuthorizationStatus { manager.authorizationStatus }

    override init() {
        super.init()
        manager.delegate = self
        manager.activityType = .other
        // Allow iOS to cleanly suspend/replace the app when stationary (prevents Sideloadly/installd hang)
        manager.pausesLocationUpdatesAutomatically = true
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleWillTerminate),
            name: UIApplication.willTerminateNotification,
            object: nil
        )
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    @objc private func handleWillTerminate() {
        stop()
    }

    func start(highPrecision: Bool) {
        manager.desiredAccuracy = highPrecision ? kCLLocationAccuracyBest : kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = highPrecision ? 8 : 15

        if manager.authorizationStatus == .notDetermined {
            manager.requestAlwaysAuthorization()
        }
        if Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") != nil,
           manager.authorizationStatus == .authorizedAlways {
            manager.allowsBackgroundLocationUpdates = true
        }
        motion.start()
        manager.startUpdatingLocation()
    }

    func stop() {
        motion.stop()
        manager.allowsBackgroundLocationUpdates = false
        manager.stopUpdatingLocation()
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
