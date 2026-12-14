import CoreLocation
import Foundation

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
        manager.pausesLocationUpdatesAutomatically = false
    }

    func start(highPrecision: Bool) {
        manager.desiredAccuracy = highPrecision ? kCLLocationAccuracyBest : kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = highPrecision ? 5 : 12

        if manager.authorizationStatus == .notDetermined {
            manager.requestAlwaysAuthorization()
        }
        if Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") != nil {
            manager.allowsBackgroundLocationUpdates = true
        }
        motion.start()
        manager.startUpdatingLocation()
    }

    func stop() {
        motion.stop()
        manager.stopUpdatingLocation()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus == .authorizedWhenInUse {
            manager.requestAlwaysAuthorization()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last, loc.horizontalAccuracy >= 0, loc.horizontalAccuracy <= 120 else { return }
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
