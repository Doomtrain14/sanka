import CoreLocation
import Foundation
import UIKit

/// Decides when the phone has settled somewhere. Free of Core Location so it can be unit tested.
struct StillnessDetector {
    private(set) var anchorLat: Double?
    private(set) var anchorLng: Double?
    private(set) var lastMoveAt: Date?

    /// Not having gone anywhere for this long means the phone is still...
    static let stillAfter: TimeInterval = 180
    /// ...or this long when the motion coprocessor agrees.
    static let stillAfterConfirmed: TimeInterval = 90
    /// Getting this far from the last spot (or moving faster than a stroll) counts as going somewhere.
    static let moveStepM: Double = 40

    private static let movingActivities: Set<String> = ["walking", "running", "driving"]

    /// Starts counting again from now (e.g. right after leaving a place).
    mutating func restart(at date: Date) {
        anchorLat = nil
        anchorLng = nil
        lastMoveAt = date
    }

    mutating func record(lat: Double, lng: Double, accuracyM: Double, speedMPS: Double, motion: String, at date: Date) {
        // A car waiting at a light is still driving.
        if Self.movingActivities.contains(motion) { lastMoveAt = date }
        guard accuracyM >= 0, accuracyM <= 100 else { return }
        guard let aLat = anchorLat, let aLng = anchorLng else {
            anchorLat = lat
            anchorLng = lng
            if lastMoveAt == nil { lastMoveAt = date }
            return
        }
        let moved = MemberPresence.distanceMeters(aLat, aLng, lat, lng)
        if moved >= max(Self.moveStepM, accuracyM) || speedMPS >= 1.0 {
            anchorLat = lat
            anchorLng = lng
            lastMoveAt = date
        }
    }

    func isStill(now: Date, motion: String) -> Bool {
        if Self.movingActivities.contains(motion) { return false }
        guard let last = lastMoveAt, anchorLat != nil else { return false }
        let quiet = now.timeIntervalSince(last)
        return quiet >= Self.stillAfter || (motion == "stationary" && quiet >= Self.stillAfterConfirmed)
    }
}

/// Shares the phone's location, in the background too, much like Android's location service:
///
/// - On the move, continuous updates keep friends' maps live (with "Always" access and live
///   background updates on).
/// - Once the phone has settled for a few minutes, GPS goes off and a ~100 m fence is put around
///   the spot. iOS can then suspend Sanka, which saves battery and lets reinstalls (Sideloadly)
///   replace it. Walking out of the fence, or a significant location change, wakes it again.
/// - While the app is open, a heartbeat keeps "last updated" fresh for a phone sitting still.
final class LocationTracker: NSObject, CLLocationManagerDelegate {
    enum BackgroundMode { case moving, still }

    private let manager = CLLocationManager()
    private let motion = MotionActivityService()
    private let iso = ISO8601DateFormatter()
    private var isTrackingActive = false
    private var lastHighPrecision = false
    private var liveBackground = true
    private var isInBackground = false
    private var lastEmitAt = Date.distantPast
    private var lastEmitted: CLLocation?
    private var lastActivity: String?
    private var oneShotPending = false
    private var heartbeat: Timer?
    private var stillCheck: Timer?
    private var stillness = StillnessDetector()
    private(set) var backgroundMode: BackgroundMode = .moving
    private static let stillRegionId = "sanka.still"

    /// A point to upload; urgent ones (activity changes, arriving somewhere, one-off fixes) go out
    /// right away, the rest can be batched.
    var onPointRecorded: ((PointInputDto, Bool) -> Void)?
    /// In the background: true when Sanka follows a move, false when it settles and is about to rest.
    var onBackgroundMovingChange: ((Bool) -> Void)?
    var authorizationStatus: CLAuthorizationStatus { manager.authorizationStatus }

    /// Sanka keeps following moves in the background (it then stays running while you move).
    var followsMovesInBackground: Bool { isTrackingActive && canFollowInBackground }

    private var canFollowInBackground: Bool {
        liveBackground && manager.authorizationStatus == .authorizedAlways
    }

    override init() {
        super.init()
        manager.delegate = self
        manager.activityType = .other
        // Sanka decides when you have settled; iOS's own auto-pause never resumes in the background.
        manager.pausesLocationUpdatesAutomatically = false
        let nc = NotificationCenter.default
        nc.addObserver(self, selector: #selector(handleDidEnterBackground), name: UIApplication.didEnterBackgroundNotification, object: nil)
        nc.addObserver(self, selector: #selector(handleWillEnterForeground), name: UIApplication.willEnterForegroundNotification, object: nil)
        nc.addObserver(self, selector: #selector(handleWillTerminate), name: UIApplication.willTerminateNotification, object: nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    // MARK: - Lifecycle

    @objc private func handleDidEnterBackground() {
        isInBackground = true
        stopHeartbeat()
        guard isTrackingActive else { return }
        enterBackgroundTracking()
    }

    @objc private func handleWillEnterForeground() {
        isInBackground = false
        guard isTrackingActive else { return }
        manager.stopMonitoringSignificantLocationChanges()
        applyForegroundTracking()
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
        // iOS can start Sanka in the background for a location event (no window yet).
        isInBackground = UIApplication.shared.applicationState == .background
        if isInBackground {
            backgroundMode = .still
            enterBackgroundTracking(resuming: true)
        } else {
            applyForegroundTracking()
        }
    }

    func stop() {
        isTrackingActive = false
        stopHeartbeat()
        stopStillCheck()
        stopStillRegion()
        motion.stop()
        manager.allowsBackgroundLocationUpdates = false
        manager.stopUpdatingLocation()
        manager.stopMonitoringSignificantLocationChanges()
    }

    /// Live background updates (on by default) follow your moves while Sanka is closed.
    func setLiveBackground(_ enabled: Bool) {
        liveBackground = enabled
        guard isTrackingActive else { return }
        if isInBackground {
            enterBackgroundTracking()
        } else {
            manager.allowsBackgroundLocationUpdates = canFollowInBackground
        }
    }

    func requestOneShotFix() {
        if manager.authorizationStatus == .notDetermined {
            manager.requestWhenInUseAuthorization()
        }
        if let cached = manager.location, cached.horizontalAccuracy >= 0, cached.horizontalAccuracy <= 120 {
            record(cached, urgent: true)
        }
        oneShotPending = true
        manager.requestLocation()
    }

    // MARK: - Foreground

    private func applyForegroundTracking() {
        stopStillCheck()
        stopStillRegion()
        backgroundMode = .moving
        manager.desiredAccuracy = lastHighPrecision ? kCLLocationAccuracyBest : kCLLocationAccuracyNearestTenMeters
        applyDistanceFilter(for: lastActivity ?? "walking")
        // Set while still in front, so a trip carries on seamlessly when Sanka is put away.
        manager.allowsBackgroundLocationUpdates = canFollowInBackground
        manager.showsBackgroundLocationIndicator = false
        motion.start()
        manager.startUpdatingLocation()
        startHeartbeat()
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

    // MARK: - Background

    private func enterBackgroundTracking(resuming: Bool = false) {
        guard canFollowInBackground else {
            // Without "Always" (or with live updates off) only larger moves wake Sanka.
            stopStillCheck()
            motion.stop()
            manager.stopUpdatingLocation()
            manager.allowsBackgroundLocationUpdates = false
            if manager.authorizationStatus == .authorizedAlways {
                manager.startMonitoringSignificantLocationChanges()
            }
            return
        }
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = false
        // Brings Sanka back even if iOS ends it while it rests.
        manager.startMonitoringSignificantLocationChanges()
        if !resuming && stillness.isStill(now: Date(), motion: motion.currentActivity) {
            settle()
        } else {
            followMoves()
        }
    }

    /// On the move in the background: continuous updates and motion, so the trip shows up live.
    private func followMoves() {
        if backgroundMode == .still {
            stopStillRegion()
            stillness.restart(at: Date())
        }
        backgroundMode = .moving
        manager.desiredAccuracy = lastHighPrecision ? kCLLocationAccuracyBest : kCLLocationAccuracyNearestTenMeters
        applyDistanceFilter(for: lastActivity ?? "walking")
        motion.start()
        manager.startUpdatingLocation()
        startStillCheck()
        onBackgroundMovingChange?(true)
    }

    /// Settled in the background: tell the group, turn GPS off and fence the spot.
    private func settle() {
        backgroundMode = .still
        stopStillCheck()
        motion.stop()
        manager.stopUpdatingLocation()
        if let spot = lastEmitted ?? manager.location {
            emit(spot, activity: "stationary", speed: 0, at: Date(), urgent: true)
            if CLLocationManager.isMonitoringAvailable(for: CLCircularRegion.self) {
                let radius = min(max(100, spot.horizontalAccuracy * 2), 250)
                let fence = CLCircularRegion(center: spot.coordinate, radius: radius, identifier: Self.stillRegionId)
                fence.notifyOnEntry = false
                fence.notifyOnExit = true
                manager.startMonitoring(for: fence)
            }
        }
        onBackgroundMovingChange?(false)
    }

    private func startStillCheck() {
        stopStillCheck()
        let t = Timer(timeInterval: 30, repeats: true) { [weak self] _ in
            guard let self, self.isTrackingActive, self.isInBackground, self.backgroundMode == .moving else { return }
            if self.stillness.isStill(now: Date(), motion: self.motion.currentActivity) { self.settle() }
        }
        RunLoop.main.add(t, forMode: .common)
        stillCheck = t
    }

    private func stopStillCheck() {
        stillCheck?.invalidate()
        stillCheck = nil
    }

    private func stopStillRegion() {
        for region in manager.monitoredRegions where region.identifier == Self.stillRegionId {
            manager.stopMonitoring(for: region)
        }
    }

    // MARK: - CLLocationManagerDelegate

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        if status == .authorizedWhenInUse || status == .authorizedAlways {
            manager.requestLocation()
        }
        if isTrackingActive && !isInBackground {
            manager.allowsBackgroundLocationUpdates = canFollowInBackground
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // Ignore transient single-fix errors silently
    }

    func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        guard region.identifier == Self.stillRegionId else { return }
        stopStillRegion()
        if isTrackingActive && isInBackground && canFollowInBackground {
            followMoves()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last, loc.horizontalAccuracy >= 0, loc.horizontalAccuracy <= 120 else { return }
        let urgent = oneShotPending
        oneShotPending = false
        if isInBackground && backgroundMode == .still {
            // A significant-change wake while resting: only a real move restarts tracking.
            if let spot = lastEmitted, spot.distance(from: loc) <= max(150, loc.horizontalAccuracy) {
                return
            }
            if isTrackingActive && canFollowInBackground {
                followMoves()
            }
        }
        record(loc, urgent: urgent)
    }

    // MARK: - Points

    private func record(_ loc: CLLocation, urgent: Bool) {
        let speed = max(0, loc.speed)
        let motionNow = motion.currentActivity
        let activity = motionNow != "unknown" ? motionNow : MotionActivityService.classifyFromSpeed(speed)
        stillness.record(
            lat: loc.coordinate.latitude, lng: loc.coordinate.longitude,
            accuracyM: loc.horizontalAccuracy, speedMPS: speed, motion: motionNow, at: loc.timestamp
        )
        applyDistanceFilter(for: activity)
        emit(loc, activity: activity, speed: speed, at: loc.timestamp, urgent: urgent || activity != lastActivity)
    }

    private func emit(_ loc: CLLocation, activity: String, speed: Double, at date: Date, urgent: Bool) {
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
            recordedAt: iso.string(from: date)
        )
        lastEmitAt = Date()
        lastEmitted = loc
        lastActivity = activity
        onPointRecorded?(dto, urgent)
    }

    /// Fewer fixes where they add little: a drive is drawn well with a point every ~35 m, a walk
    /// needs ~12 m for its corners (about half with high precision).
    private func applyDistanceFilter(for activity: String) {
        let filter: CLLocationDistance
        switch activity {
        case "driving": filter = lastHighPrecision ? 20 : 35
        case "running": filter = lastHighPrecision ? 8 : 15
        default: filter = lastHighPrecision ? 6 : 12
        }
        if manager.distanceFilter != filter { manager.distanceFilter = filter }
    }
}