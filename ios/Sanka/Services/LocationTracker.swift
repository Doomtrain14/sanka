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

/// Cleans fixes up before they are shared, without extra GPS time: late or repeated fixes and jumps
/// nobody could travel are dropped, a rough fix right after sharp ones isn't drawn into the path,
/// and while still the spot is the accuracy-weighted average of the fixes there, so the pin
/// doesn't wander. Free of Core Location so it can be unit tested.
struct FixFilter {
    struct Fix: Equatable {
        var lat: Double
        var lng: Double
        var accuracyM: Double
        var time: Date
    }

    /// Fixes this sharp come from GPS; rougher ones are skipped while sharp ones keep coming.
    static let preciseM = 35.0
    static let preciseWindow: TimeInterval = 20
    /// About 250 km/h: faster than anyone in a group is likely to travel on the ground.
    static let maxSpeedMPS = 70.0

    private var last: Fix?
    private var lastPreciseAt: Date?
    private var jumpStreak = 0
    private var sumLat = 0.0
    private var sumLng = 0.0
    private var weight = 0.0

    /// The fix to use (the averaged spot when `still`), or nil to skip this one.
    mutating func filter(_ fix: Fix, still: Bool) -> Fix? {
        if let last {
            if fix.time <= last.time { return nil }
            if Self.isJump(from: last, to: fix) {
                jumpStreak += 1
                // If the next fixes agree with the "jump", the old spot was the wrong one.
                if jumpStreak < 3 { return nil }
            }
        }
        jumpStreak = 0
        if fix.accuracyM <= Self.preciseM {
            lastPreciseAt = fix.time
        } else if !still, let sharp = lastPreciseAt, fix.time.timeIntervalSince(sharp) < Self.preciseWindow {
            return nil
        }
        last = fix
        guard still else {
            clearSpot()
            return fix
        }
        if let spot = spot(at: fix.time),
           MemberPresence.distanceMeters(spot.lat, spot.lng, fix.lat, fix.lng) > max(30, fix.accuracyM + spot.accuracyM) {
            // Far from the spot: probably leaving. Start over from here.
            clearSpot()
        }
        let w = 1 / pow(max(fix.accuracyM, 3), 2)
        sumLat += fix.lat * w
        sumLng += fix.lng * w
        weight += w
        return spot(at: fix.time)
    }

    private func spot(at time: Date) -> Fix? {
        guard weight > 0 else { return nil }
        return Fix(lat: sumLat / weight, lng: sumLng / weight, accuracyM: max(3, (1 / weight).squareRoot()), time: time)
    }

    private mutating func clearSpot() {
        sumLat = 0
        sumLng = 0
        weight = 0
    }

    private static func isJump(from a: Fix, to b: Fix) -> Bool {
        let dt = b.time.timeIntervalSince(a.time)
        guard dt > 0, dt <= 120 else { return false }
        let gap = MemberPresence.distanceMeters(a.lat, a.lng, b.lat, b.lng) - (a.accuracyM + b.accuracyM)
        return gap > 0 && gap / dt > maxSpeedMPS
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
    private var fixFilter = FixFilter()
    private var classifier = ActivityClassifier()
    private var backgroundSession: CLBackgroundActivitySession?
    private var wakeWork: BackgroundWork?
    private var wakeFallbackTimer: Timer?
    private var pendingWakeLocation: CLLocation?
    private var lastFenceCenter: CLLocation?
    private var startedAt = Date.distantPast
    private var wantsAlwaysUpgrade = false
    private var askedForPrecise = false
    private(set) var backgroundMode: BackgroundMode = .moving
    private static let stillRegionId = "sanka.still"
    private static let wakeNearRegionId = "sanka.wake.near"
    private static let wakeFarRegionId = "sanka.wake.far"
    private static let wakeRegionIds: Set<String> = [stillRegionId, wakeNearRegionId, wakeFarRegionId]
    private static let askedAlwaysKey = "sanka_asked_always_upgrade"
    private static let lastLatKey = "sanka_last_lat"
    private static let lastLngKey = "sanka_last_lng"
    private static let lastAccKey = "sanka_last_acc"

    /// A point to upload; urgent ones (activity changes, arriving somewhere, one-off fixes) go out
    /// right away, the rest can be batched.
    var onPointRecorded: ((PointInputDto, Bool) -> Void)?
    /// In the background: true when Sanka follows a move, false when it settles and is about to rest.
    var onBackgroundMovingChange: ((Bool) -> Void)?
    /// Location access or its precision changed.
    var onAuthorizationChange: (() -> Void)?
    var authorizationStatus: CLAuthorizationStatus { manager.authorizationStatus }

    /// True while iOS can still show an in-app "Change to Always Allow" prompt (before its one-time
    /// upgrade prompt has been consumed). Afterwards iOS requires opening Settings.
    var canPromptForAlwaysInApp: Bool {
        let status = manager.authorizationStatus
        return status == .notDetermined ||
            (status == .authorizedWhenInUse && !UserDefaults.standard.bool(forKey: Self.askedAlwaysKey))
    }

    /// Location is allowed but only approximately (iOS "Precise Location" off): fixes are kilometres
    /// wide and can't be shared.
    var isApproximateOnly: Bool {
        let status = manager.authorizationStatus
        return (status == .authorizedAlways || status == .authorizedWhenInUse) && manager.accuracyAuthorization == .reducedAccuracy
    }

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
        applyForegroundTracking()
    }

    @objc private func handleWillTerminate() {
        prepareForTermination()
    }

    /// Ensures locationd keeps concentric exit fences, Significant Location Changes, and Visit
    /// monitoring armed when Sanka is swiped from Recents or terminated by the OS.
    func prepareForTermination() {
        stopHeartbeat()
        stopStillCheck()
        stopWakeFallback()
        motion.stop()
        guard isTrackingActive, manager.authorizationStatus == .authorizedAlways else {
            stop()
            return
        }
        armWakeMonitors()
        if let spot = lastEmitted ?? manager.location ?? loadPersistedSpot() {
            updateWakeFences(around: spot, force: true)
        }
    }

    /// Requests only "While Using" location (used on first map open before the user turns on sharing).
    func requestWhenInUseAccess() {
        guard manager.authorizationStatus == .notDetermined else { return }
        wantsAlwaysUpgrade = false
        manager.requestWhenInUseAuthorization()
    }

    /// Requests "Always" location using iOS's two-step flow: When-In-Use first if undetermined,
    /// then the in-app "Change to Always Allow" upgrade as soon as When-In-Use is granted.
    func requestAlwaysAccess() {
        switch manager.authorizationStatus {
        case .notDetermined:
            wantsAlwaysUpgrade = true
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse:
            wantsAlwaysUpgrade = false
            UserDefaults.standard.set(true, forKey: Self.askedAlwaysKey)
            manager.requestAlwaysAuthorization()
        default:
            wantsAlwaysUpgrade = false
        }
    }

    func start(highPrecision: Bool) {
        isTrackingActive = true
        lastHighPrecision = highPrecision
        startedAt = Date()
        if manager.authorizationStatus == .notDetermined {
            manager.requestWhenInUseAuthorization()
        }
        // iOS can start Sanka in the background for a location event (no window yet).
        isInBackground = UIApplication.shared.applicationState == .background
        if isInBackground {
            holdWakeAssertion()
            backgroundMode = .still
            enterBackgroundTracking(resuming: true)
            if manager.authorizationStatus == .authorizedAlways {
                manager.requestLocation()
            }
        } else {
            applyForegroundTracking()
        }
    }

    func stop() {
        isTrackingActive = false
        wantsAlwaysUpgrade = false
        backgroundSession?.invalidate()
        backgroundSession = nil
        stopHeartbeat()
        stopStillCheck()
        stopWakeFallback()
        releaseWakeAssertion()
        stopWakeRegions()
        motion.stop()
        manager.allowsBackgroundLocationUpdates = false
        manager.stopUpdatingLocation()
        manager.stopMonitoringSignificantLocationChanges()
        manager.stopMonitoringVisits()
    }

    /// Live background updates (on by default) follow your moves while Sanka is closed.
    func setLiveBackground(_ enabled: Bool) {
        liveBackground = enabled
        guard isTrackingActive else { return }
        if enabled {
            requestAlwaysAccess()
        } else {
            backgroundSession?.invalidate()
            backgroundSession = nil
        }
        if isInBackground {
            enterBackgroundTracking()
        } else {
            manager.allowsBackgroundLocationUpdates = manager.authorizationStatus == .authorizedAlways
            if manager.authorizationStatus == .authorizedAlways {
                if canFollowInBackground { ensureBackgroundSession() }
                armWakeMonitors()
                if let spot = lastEmitted ?? manager.location ?? loadPersistedSpot() {
                    updateWakeFences(around: spot, force: true)
                }
            }
        }
    }

    func requestOneShotFix() {
        if manager.authorizationStatus == .notDetermined {
            manager.requestWhenInUseAuthorization()
        }
        let sinceEmit = lastEmitAt
        if let cached = manager.location, cached.horizontalAccuracy >= 0, cached.horizontalAccuracy <= 120 {
            record(cached, urgent: true)
        }
        oneShotPending = true
        manager.requestLocation()
        // If stationary indoors and CoreLocation re-delivers a cached fix with an unchanged timestamp,
        // still refresh "last updated" after 4 s when due so the user's own status stays current.
        if !isInBackground && Date().timeIntervalSince(sinceEmit) >= 60 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in
                guard let self, !self.isInBackground,
                      Date().timeIntervalSince(self.lastEmitAt) >= 60,
                      let spot = self.lastEmitted ?? self.manager.location,
                      spot.horizontalAccuracy >= 0, spot.horizontalAccuracy <= 180 else { return }
                let motionNow = self.motion.currentActivity
                let activity = motionNow != "unknown" ? motionNow : (self.lastActivity ?? "stationary")
                self.emit(spot, activity: activity, confidence: "high", speed: 0, at: Date(), urgent: true)
            }
        }
    }

    // MARK: - Foreground

    private func applyForegroundTracking() {
        stopStillCheck()
        backgroundMode = .moving
        applyTracking(for: lastActivity ?? "walking")
        askForPreciseIfNeeded()
        // Set while still in front, so a trip carries on seamlessly when Sanka is put away, and
        // keep wake fences armed in locationd even if Sanka is swiped away from Recents.
        manager.allowsBackgroundLocationUpdates = manager.authorizationStatus == .authorizedAlways
        manager.showsBackgroundLocationIndicator = false
        if manager.authorizationStatus == .authorizedAlways {
            if canFollowInBackground { ensureBackgroundSession() }
            armWakeMonitors()
            if let spot = lastEmitted ?? manager.location ?? loadPersistedSpot() {
                updateWakeFences(around: spot)
            }
        }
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
            let checkSince = self.lastEmitAt
            self.oneShotPending = true
            self.manager.requestLocation()
            DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in
                guard let self, self.isTrackingActive, !self.isInBackground,
                      self.lastEmitAt == checkSince,
                      let spot = self.lastEmitted ?? self.manager.location,
                      spot.horizontalAccuracy >= 0, spot.horizontalAccuracy <= 180 else { return }
                let motionNow = self.motion.currentActivity
                let activity = motionNow != "unknown" ? motionNow : (self.lastActivity ?? "stationary")
                self.emit(spot, activity: activity, confidence: "high", speed: 0, at: Date(), urgent: true)
            }
        }
        RunLoop.main.add(t, forMode: .common)
        heartbeat = t
    }

    private func stopHeartbeat() {
        heartbeat?.invalidate()
        heartbeat = nil
    }

    // MARK: - Background

    private func ensureBackgroundSession() {
        guard canFollowInBackground else { return }
        if backgroundSession == nil {
            backgroundSession = CLBackgroundActivitySession()
        }
    }

    private func holdWakeAssertion() {
        guard wakeWork == nil else { return }
        wakeWork = BackgroundWork(name: "sanka-location-wake", maxSeconds: 22)
    }

    private func releaseWakeAssertion() {
        wakeWork?.end()
        wakeWork = nil
    }

    private func armWakeMonitors() {
        guard manager.authorizationStatus == .authorizedAlways else { return }
        manager.startMonitoringSignificantLocationChanges()
        manager.startMonitoringVisits()
    }

    /// Keeps two concentric exit geofences (~65–140 m near + 320 m backup) around the user's
    /// latest position in locationd at all times. Even if Sanka is swiped from Recents while
    /// suspended (where willTerminate never fires) or while driving fast, crossing either ring
    /// relaunches Sanka in the background within seconds.
    private func updateWakeFences(around spot: CLLocation, force: Bool = false) {
        guard manager.authorizationStatus == .authorizedAlways,
              CLLocationManager.isMonitoringAvailable(for: CLCircularRegion.self) else { return }
        if !force, let center = lastFenceCenter, spot.distance(from: center) < 45 {
            return
        }
        lastFenceCenter = spot
        for region in manager.monitoredRegions where region.identifier == Self.stillRegionId {
            manager.stopMonitoring(for: region)
        }
        let acc = spot.horizontalAccuracy > 0 ? spot.horizontalAccuracy : 35
        let speedPad = max(0, spot.speed) * 3.5
        let nearRadius = min(max(65, acc * 1.4 + speedPad), 150)
        let near = CLCircularRegion(center: spot.coordinate, radius: nearRadius, identifier: Self.wakeNearRegionId)
        near.notifyOnEntry = false
        near.notifyOnExit = true
        manager.startMonitoring(for: near)

        let far = CLCircularRegion(center: spot.coordinate, radius: 320, identifier: Self.wakeFarRegionId)
        far.notifyOnEntry = false
        far.notifyOnExit = true
        manager.startMonitoring(for: far)
    }

    private func persistSpot(_ loc: CLLocation) {
        let d = UserDefaults.standard
        d.set(loc.coordinate.latitude, forKey: Self.lastLatKey)
        d.set(loc.coordinate.longitude, forKey: Self.lastLngKey)
        d.set(max(5, loc.horizontalAccuracy), forKey: Self.lastAccKey)
    }

    private func loadPersistedSpot() -> CLLocation? {
        let d = UserDefaults.standard
        guard d.object(forKey: Self.lastLatKey) != nil, d.object(forKey: Self.lastLngKey) != nil else { return nil }
        let lat = d.double(forKey: Self.lastLatKey)
        let lng = d.double(forKey: Self.lastLngKey)
        let acc = max(10, d.double(forKey: Self.lastAccKey))
        return CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: lat, longitude: lng),
            altitude: 0,
            horizontalAccuracy: acc,
            verticalAccuracy: -1,
            timestamp: Date.distantPast
        )
    }

    private func enterBackgroundTracking(resuming: Bool = false) {
        guard canFollowInBackground else {
            // Without "Always" (or with live updates off) wake monitors still report moves.
            stopStillCheck()
            motion.stop()
            backgroundSession?.invalidate()
            backgroundSession = nil
            manager.stopUpdatingLocation()
            manager.allowsBackgroundLocationUpdates = manager.authorizationStatus == .authorizedAlways
            armWakeMonitors()
            if let spot = lastEmitted ?? manager.location ?? loadPersistedSpot() {
                updateWakeFences(around: spot, force: true)
            }
            return
        }
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = false
        ensureBackgroundSession()
        // Brings Sanka back even if iOS ends it while it rests or it is swiped from Recents.
        armWakeMonitors()
        if let spot = lastEmitted ?? manager.location ?? loadPersistedSpot() {
            updateWakeFences(around: spot)
        }
        let freshSpot = Date().timeIntervalSince(lastEmitAt) < 45 && lastEmitted != nil
        if !resuming && freshSpot && stillness.isStill(now: Date(), motion: motion.currentActivity) {
            settle()
        } else {
            followMoves()
        }
    }

    /// On the move in the background: continuous updates and motion, so the trip shows up live.
    private func followMoves() {
        if backgroundMode == .still {
            stillness.restart(at: Date())
        }
        backgroundMode = .moving
        manager.allowsBackgroundLocationUpdates = manager.authorizationStatus == .authorizedAlways
        ensureBackgroundSession()
        armWakeMonitors()
        applyTracking(for: lastActivity ?? "walking")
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
        backgroundSession?.invalidate()
        backgroundSession = nil
        if let spot = lastEmitted ?? manager.location ?? loadPersistedSpot() {
            if spot.timestamp != Date.distantPast {
                emit(spot, activity: "stationary", confidence: "high", speed: 0, at: Date(), urgent: true)
            }
            let settledSpot = CLLocation(
                coordinate: spot.coordinate,
                altitude: spot.altitude,
                horizontalAccuracy: spot.horizontalAccuracy,
                verticalAccuracy: spot.verticalAccuracy,
                course: 0,
                speed: 0,
                timestamp: Date()
            )
            updateWakeFences(around: settledSpot, force: true)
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

    private func stopWakeRegions() {
        lastFenceCenter = nil
        for region in manager.monitoredRegions where Self.wakeRegionIds.contains(region.identifier) {
            manager.stopMonitoring(for: region)
        }
    }

    private func scheduleWakeFallback(_ loc: CLLocation) {
        pendingWakeLocation = loc
        guard wakeFallbackTimer == nil else { return }
        holdWakeAssertion()
        let t = Timer(timeInterval: 8, repeats: false) { [weak self] _ in
            guard let self else { return }
            self.wakeFallbackTimer = nil
            guard let fallback = self.pendingWakeLocation else {
                self.releaseWakeAssertion()
                return
            }
            self.pendingWakeLocation = nil
            // No sharp GNSS fix arrived within 8 s (indoors, underground, or brief cell wake):
            // send the best wake fix so the server and group still get updated.
            let at = max(fallback.timestamp, Date().addingTimeInterval(-30))
            let activity = self.motion.currentActivity != "unknown" ? self.motion.currentActivity : "stationary"
            self.emit(fallback, activity: activity, confidence: "low", speed: max(0, fallback.speed), at: at, urgent: true)
            self.updateWakeFences(around: fallback)
            self.releaseWakeAssertion()
        }
        RunLoop.main.add(t, forMode: .common)
        wakeFallbackTimer = t
    }

    private func stopWakeFallback() {
        wakeFallbackTimer?.invalidate()
        wakeFallbackTimer = nil
        pendingWakeLocation = nil
    }

    // MARK: - CLLocationManagerDelegate

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        if status == .authorizedWhenInUse &&
            (wantsAlwaysUpgrade || (isTrackingActive && liveBackground && !UserDefaults.standard.bool(forKey: Self.askedAlwaysKey))) {
            wantsAlwaysUpgrade = false
            UserDefaults.standard.set(true, forKey: Self.askedAlwaysKey)
            manager.requestAlwaysAuthorization()
        } else if status == .authorizedAlways {
            wantsAlwaysUpgrade = false
        }
        if status == .authorizedWhenInUse || status == .authorizedAlways {
            manager.requestLocation()
        }
        if isTrackingActive {
            if isInBackground {
                enterBackgroundTracking()
            } else {
                manager.allowsBackgroundLocationUpdates = status == .authorizedAlways
                if status == .authorizedAlways {
                    if canFollowInBackground { ensureBackgroundSession() }
                    armWakeMonitors()
                    if let spot = lastEmitted ?? manager.location ?? loadPersistedSpot() {
                        updateWakeFences(around: spot, force: true)
                    }
                }
                askForPreciseIfNeeded()
            }
        }
        onAuthorizationChange?()
    }

    /// With approximate location only, ask iOS for precise location for this session (Settings
    /// explains how to turn it on for good).
    private func askForPreciseIfNeeded() {
        guard isApproximateOnly, !askedForPrecise else { return }
        askedForPrecise = true
        manager.requestTemporaryFullAccuracyAuthorization(withPurposeKey: "SharePreciseLocation")
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // Ignore transient single-fix errors silently
    }

    func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        guard Self.wakeRegionIds.contains(region.identifier), isTrackingActive else { return }
        holdWakeAssertion()
        if canFollowInBackground {
            followMoves()
        } else {
            armWakeMonitors()
        }
        oneShotPending = true
        manager.requestLocation()
    }

    func locationManager(_ manager: CLLocationManager, didVisit visit: CLVisit) {
        guard isTrackingActive else { return }
        holdWakeAssertion()
        if visit.departureDate != .distantFuture {
            if canFollowInBackground {
                followMoves()
            }
            oneShotPending = true
            manager.requestLocation()
            return
        }
        // Arrived at a place (e.g. a mall): check in even if GPS indoors is rough.
        guard visit.horizontalAccuracy > 0, visit.horizontalAccuracy <= 200,
              Date().timeIntervalSince(lastEmitAt) >= 45 else {
            releaseWakeAssertion()
            return
        }
        let at = visit.arrivalDate == .distantPast ? Date() : visit.arrivalDate
        let loc = CLLocation(
            coordinate: visit.coordinate,
            altitude: 0,
            horizontalAccuracy: visit.horizontalAccuracy,
            verticalAccuracy: -1,
            timestamp: at
        )
        emit(loc, activity: "stationary", confidence: "high", speed: 0, at: at, urgent: true)
        updateWakeFences(around: loc, force: true)
        releaseWakeAssertion()
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard !locations.isEmpty else { return }
        var wokeFromRest = false
        // Wake GPS from rest BEFORE filtering out coarse cell-tower fixes, otherwise a 200 m
        // significant-change wake is dropped without ever restarting GPS!
        if isInBackground, backgroundMode == .still, let wake = locations.last, wake.horizontalAccuracy >= 0 {
            let anchor = lastEmitted ?? loadPersistedSpot()
            let movedFar = anchor.map { $0.distance(from: wake) > max(65, wake.horizontalAccuracy * 0.75) } ?? true
            if movedFar && isTrackingActive {
                wokeFromRest = true
                holdWakeAssertion()
                if canFollowInBackground {
                    followMoves()
                } else {
                    oneShotPending = true
                    manager.requestLocation()
                }
            }
        }

        let urgent = oneShotPending || wokeFromRest || lastEmitted == nil || Date().timeIntervalSince(lastEmitAt) >= 90
        oneShotPending = false
        let motionNow = motion.currentActivity
        var recordedAny = false
        var bestCoarseWake: CLLocation?

        // Process every fix in the batch so road curves in background bursts stay on the road.
        for (idx, loc) in locations.enumerated() {
            guard loc.horizontalAccuracy >= 0 else { continue }
            // On a cold background relaunch, locationd delivers the fix that triggered the launch
            // (recorded 10–120 s earlier while the process spun up): never discard it!
            let maxAge: TimeInterval = lastEmitted == nil ? 300 : 15
            if loc.timestamp < startedAt.addingTimeInterval(-maxAge) && Date().timeIntervalSince(loc.timestamp) > 300 {
                continue
            }
            let still = stillness.isStill(now: loc.timestamp, motion: motionNow)
            let maxAcc: Double = still ? 180 : 55
            if loc.horizontalAccuracy <= maxAcc {
                stopWakeFallback()
                record(loc, urgent: urgent && idx == locations.count - 1)
                recordedAny = true
            } else if loc.horizontalAccuracy <= 220 {
                bestCoarseWake = loc
            }
        }

        if recordedAny {
            releaseWakeAssertion()
            if isInBackground && backgroundMode == .moving && !wokeFromRest &&
                stillness.isStill(now: Date(), motion: motionNow) {
                settle()
            }
        } else if let coarse = bestCoarseWake,
                  isInBackground || lastEmitted == nil || Date().timeIntervalSince(lastEmitAt) >= 120 {
            // Only a coarse Wi-Fi/cell wake fix arrived so far: ask GPS for a sharp fix and fall
            // back to this one in 8 s if indoors without satellite lock.
            manager.requestLocation()
            scheduleWakeFallback(coarse)
        }
    }

    // MARK: - Points

    private func record(_ raw: CLLocation, urgent: Bool) {
        let motionNow = motion.currentActivity
        let motionConf = motion.currentConfidence
        let still = stillness.isStill(now: raw.timestamp, motion: motionNow)
        let input = FixFilter.Fix(lat: raw.coordinate.latitude, lng: raw.coordinate.longitude, accuracyM: raw.horizontalAccuracy, time: raw.timestamp)
        guard let clean = fixFilter.filter(input, still: still) else { return }
        let speed = still ? 0 : max(0, raw.speed)
        let loc = clean == input ? raw : CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: clean.lat, longitude: clean.lng),
            altitude: raw.altitude,
            horizontalAccuracy: clean.accuracyM,
            verticalAccuracy: raw.verticalAccuracy,
            course: raw.course,
            speed: speed,
            timestamp: raw.timestamp
        )
        let steps = motion.recentSteps(at: loc.timestamp)
        let activity = still ? "stationary" : classifier.resolve(
            at: loc.timestamp,
            motion: motionNow,
            confidence: motionConf,
            speedMPS: speed,
            stepsInWindow: steps.count,
            cadenceSPS: steps.cadence,
            stepCountingAvailable: motion.isStepCountingAvailable
        )
        let hasSteps = steps.count >= ActivityClassifier.minConfirmedSteps
        let confidence: String
        if hasSteps {
            confidence = "high"
        } else if motionNow != "unknown" {
            confidence = motionConf
        } else {
            confidence = "medium"
        }
        stillness.record(
            lat: clean.lat, lng: clean.lng,
            accuracyM: clean.accuracyM, speedMPS: speed, motion: motionNow, at: loc.timestamp
        )
        applyTracking(for: activity)
        emit(loc, activity: activity, confidence: confidence, speed: speed, at: loc.timestamp, urgent: urgent || activity != lastActivity)
    }

    private func emit(_ loc: CLLocation, activity: String, confidence: String, speed: Double, at date: Date, urgent: Bool) {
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
        persistSpot(loc)
        updateWakeFences(around: loc)
        onPointRecorded?(dto, urgent)
    }

    /// Tunes Core Location to how you move. Driving uses kCLLocationAccuracyBest with
    /// .automotiveNavigation so iOS road-matches the path instead of drifting onto Wi-Fi APs.
    private func applyTracking(for activity: String) {
        let hp = lastHighPrecision
        let filter: CLLocationDistance
        let type: CLActivityType
        let accuracy: CLLocationAccuracy
        switch activity {
        case "driving":
            filter = hp ? 10 : 18
            type = .automotiveNavigation
            accuracy = hp ? kCLLocationAccuracyBestForNavigation : kCLLocationAccuracyBest
        case "running":
            filter = hp ? 6 : 12
            type = .fitness
            accuracy = kCLLocationAccuracyBest
        case "walking":
            filter = hp ? 5 : 10
            type = .fitness
            accuracy = kCLLocationAccuracyBest
        default:
            filter = hp ? 10 : 20
            type = .other
            accuracy = kCLLocationAccuracyBest
        }
        if manager.distanceFilter != filter { manager.distanceFilter = filter }
        if manager.activityType != type { manager.activityType = type }
        if manager.desiredAccuracy != accuracy { manager.desiredAccuracy = accuracy }
    }
}