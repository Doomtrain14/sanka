import CoreLocation
import CoreTelephony
import MapLibre
import SwiftUI
import UIKit
import XCTest
@testable import Sanka

final class SankaTests: XCTestCase {

    func testCameraInsetsKeepTargetInVisibleMapArea() {
        let same = SankaGeoMath.centerShowing(latitude: 14.6, longitude: 121.0, zoom: 15, insets: .zero)
        XCTAssertEqual(same.latitude, 14.6, accuracy: 1e-9)
        XCTAssertEqual(same.longitude, 121.0, accuracy: 1e-9)

        // A bottom sheet covering 300pt moves the center south so the target appears higher on screen.
        let shifted = SankaGeoMath.centerShowing(
            latitude: 14.6, longitude: 121.0, zoom: 15,
            insets: UIEdgeInsets(top: 0, left: 0, bottom: 300, right: 0)
        )
        XCTAssertLessThan(shifted.latitude, 14.6)
        XCTAssertEqual(shifted.longitude, 121.0, accuracy: 1e-9)

        // 150pt at zoom 15 (512pt tiles) ≈ 150 / (512 * 2^15) of the world height.
        let metersPerPoint = 40_075_016.686 * cos(14.6 * Double.pi / 180.0) / (512.0 * pow(2.0, 15.0))
        let expectedDeltaDeg = 150.0 * metersPerPoint / 111_320.0
        XCTAssertEqual(14.6 - shifted.latitude, expectedDeltaDeg, accuracy: expectedDeltaDeg * 0.05)
    }

    func testCellularRadioClassification() {
        XCTAssertEqual(DeviceMonitor.classifyRadio(CTRadioAccessTechnologyNR), "cellular_5g")
        XCTAssertEqual(DeviceMonitor.classifyRadio(CTRadioAccessTechnologyNRNSA), "cellular_5g")
        XCTAssertEqual(DeviceMonitor.classifyRadio(CTRadioAccessTechnologyLTE), "cellular_lte")
        XCTAssertEqual(DeviceMonitor.classifyRadio(CTRadioAccessTechnologyHSDPA), "cellular_3g")
        XCTAssertEqual(DeviceMonitor.classifyRadio(CTRadioAccessTechnologyEdge), "cellular_2g")
        XCTAssertEqual(DeviceMonitor.classifyRadio(nil), "cellular")
    }

    func testBubbleContainingPicksSmallestActiveBubble() {
        func bubble(_ id: String, radius: Double, active: Bool = true, lat: Double = 14.6) -> BubbleDto {
            BubbleDto(id: id, ownerUserId: "u", scope: "personal", groupId: nil, name: id, icon: "home", color: "#448AFF",
                      centerLat: lat, centerLng: 121.0, radiusM: radius, triggerOnEnter: true, triggerOnExit: true,
                      cooldownSec: 300, isActive: active, muted: false)
        }
        let bubbles = [bubble("Area", radius: 2000), bubble("Home", radius: 150), bubble("Off", radius: 50, active: false), bubble("Far", radius: 100, lat: 15.0)]
        XCTAssertEqual(MemberPresence.bubbleContaining(latitude: 14.6005, longitude: 121.0, bubbles: bubbles)?.name, "Home")
        XCTAssertEqual(MemberPresence.bubbleContaining(latitude: 14.605, longitude: 121.0, bubbles: bubbles)?.name, "Area")
        XCTAssertNil(MemberPresence.bubbleContaining(latitude: 14.7, longitude: 121.0, bubbles: bubbles))
    }

    func testTimelineLabelsPreferBubblesThenEstablishments() {
        let home = BubbleDto(id: "b1", ownerUserId: "u", scope: "personal", groupId: nil, name: "Home", icon: "home", color: "#448AFF",
                             centerLat: 14.6, centerLng: 121.0, radiusM: 120, triggerOnEnter: true, triggerOnExit: true,
                             cooldownSec: 120, isActive: true, muted: false)
        let place = PlaceDto(name: "Jollibee", kind: "fast_food", street: nil, area: "Loyola Heights", city: "Quezon City")
        let atHome = TimelineLabels.placeLabel(place, latitude: 14.6003, longitude: 121.0, bubbles: [home])
        XCTAssertEqual(atHome?.title, "Home")
        XCTAssertTrue(atHome?.inBubble ?? false)

        let away = TimelineLabels.placeLabel(place, latitude: 14.65, longitude: 121.0, bubbles: [home])
        XCTAssertEqual(away?.title, "Jollibee")
        XCTAssertEqual(away?.subtitle, "Loyola Heights, Quezon City")
        XCTAssertEqual(TimelineLabels.placeLabel(nil, latitude: 14.7, longitude: 121.0, bubbles: [], fallbackName: "Makati")?.title, "Makati")
        XCTAssertNil(TimelineLabels.placeLabel(PlaceDto(), latitude: 14.7, longitude: 121.0, bubbles: []))
    }

    func testJourneyTitlesReadFromAToB() {
        let a = PlaceLabel(title: "Home"), b = PlaceLabel(title: "SM North EDSA")
        XCTAssertEqual(TimelineLabels.journeyTitle(start: a, end: b, ongoing: false), "Home → SM North EDSA")
        XCTAssertEqual(TimelineLabels.journeyTitle(start: a, end: b, ongoing: true), "Home → now near SM North EDSA")
        XCTAssertEqual(TimelineLabels.journeyTitle(start: nil, end: nil, ongoing: false), "Journey")
    }

    func testActivitiesInsideAMallReadInItAndLandmarksAreNotSaidTwice() {
        func label(_ name: String, near: Bool = false, inside: Bool = false) -> PlaceLabel {
            TimelineLabels.placeLabel(PlaceDto(name: name, area: "Pasay", distM: near ? 200 : 0, inside: inside),
                                      latitude: 14.5, longitude: 121.0, bubbles: [])!
        }
        let mall = label("SM Aura", inside: true)
        XCTAssertEqual(TimelineLabels.segmentPlaceText(mall, stopped: false), "in SM Aura · Pasay")
        XCTAssertEqual(TimelineLabels.segmentPlaceText(mall, stopped: true), "at SM Aura · Pasay")
        let landmark = label("Jollibee", near: true)
        XCTAssertEqual(TimelineLabels.segmentPlaceText(landmark, stopped: true), "near Jollibee · Pasay")
        XCTAssertEqual(TimelineLabels.segmentPlaceText(landmark, stopped: false), "near Jollibee · Pasay")
    }

    func testCameraFitZoomsOutForLongerJourneys() {
        let short = SankaGeoMath.cameraToFit([(14.60, 121.0), (14.605, 121.0)])
        let long = SankaGeoMath.cameraToFit([(14.60, 121.0), (14.70, 121.0)])
        XCTAssertEqual(short.latitude, 14.6025, accuracy: 1e-6)
        XCTAssertGreaterThan(short.zoom, long.zoom)
        XCTAssertEqual(SankaGeoMath.cameraToFit([(14.6, 121.0)]).zoom, 16, accuracy: 1e-9)
    }

    func testShortPlaceNamePrefersNeighborhood() {
        XCTAssertEqual(MemberPresence.shortPlaceName(subLocality: "Diliman", locality: "Quezon City", subAdministrativeArea: nil, administrativeArea: "NCR"), "Diliman")
        XCTAssertEqual(MemberPresence.shortPlaceName(subLocality: " ", locality: "Makati", subAdministrativeArea: nil, administrativeArea: nil), "Makati")
        XCTAssertNil(MemberPresence.shortPlaceName(subLocality: nil, locality: nil, subAdministrativeArea: nil, administrativeArea: nil))
    }

    func testMotionSpeedFallbackClassification() {
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(0.1), "stationary")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(1.3), "walking")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(3.4), "running")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(6.2), "driving")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(14.5), "driving")
    }

    func testActivitiesCollapseToWalkRunDriveStop() {
        XCTAssertEqual(SankaColors.activityBucket("cycling"), "driving")
        XCTAssertEqual(SankaColors.activityBucket("transit"), "driving")
        XCTAssertEqual(SankaColors.activityBucket("unknown"), "stationary")
        XCTAssertEqual(SankaColors.activityLabel("stationary"), "Stopped")
        XCTAssertEqual(SankaColors.activityHex("cycling"), SankaColors.activityHex("driving"))
    }

    private func liveMember(_ id: String, _ lat: Double) -> GroupMemberLiveDto {
        GroupMemberLiveDto(
            userId: id, username: id, displayName: id, avatarColor: "#448AFF", avatarURL: nil, role: "member", sharingVisible: true,
            location: LiveLocationDto(latitude: lat, longitude: 121.0, accuracyM: 5, altitudeM: 0, speedMPS: 0, headingDeg: 0,
                                      activityType: "stationary", activityConfidence: "high", recordedAt: "2026-12-16T01:00:00Z"),
            device: nil
        )
    }

    func testRefreshTargetsOnlyStaleSharingPhones() throws {
        let original = liveMember("other", 14.6)
        let at = try XCTUnwrap(SankaFormatting.parseISO(original.location?.recordedAt))
        let device = DeviceStatus(userId: "other", deviceId: "phone", deviceModel: "iPhone", osName: "iOS", osVersion: "17",
                                  appVersion: "1", batteryLevel: 62, isCharging: false, lowPowerMode: false,
                                  networkType: "wifi", locationPermission: "always", updatedAt: "2026-12-16T01:01:59Z")
        func needs(_ trigger: MemberRefreshTrigger, _ age: TimeInterval, sharing: Bool = true, missing: Bool = false) -> Bool {
            let member = GroupMemberLiveDto(userId: "other", username: "other", displayName: "Other", avatarColor: "#448AFF",
                                            avatarURL: nil, role: "member", sharingVisible: sharing,
                                            location: missing ? nil : original.location, device: device)
            return trigger.needsReport(member, viewer: "self", now: at.addingTimeInterval(age))
        }
        XCTAssertFalse(needs(.map, 119))
        XCTAssertTrue(needs(.map, 120))
        XCTAssertTrue(needs(.map, 0, missing: true))
        XCTAssertFalse(needs(.manual, 29))
        XCTAssertTrue(needs(.manual, 30))
        XCTAssertFalse(needs(.member("other"), 29))
        XCTAssertTrue(needs(.member("other"), 30))
        XCTAssertFalse(needs(.member("someone-else"), 120))
        XCTAssertFalse(needs(.manual, 600, sharing: false))

        let androidAlways = DeviceStatus(userId: "other", deviceId: "droid", deviceModel: "Pixel", osName: "Android", osVersion: "15",
                                         appVersion: "1", batteryLevel: 80, isCharging: false, lowPowerMode: false,
                                         networkType: "wifi", locationPermission: "always", updatedAt: "2026-12-16T01:01:59Z")
        let androidMember = GroupMemberLiveDto(userId: "other", username: "other", displayName: "Other", avatarColor: "#448AFF",
                                               avatarURL: nil, role: "member", sharingVisible: true,
                                               location: original.location, device: androidAlways)
        XCTAssertTrue(MemberRefreshTrigger.manual.needsReport(androidMember, viewer: "self", now: at.addingTimeInterval(30)))
        let androidWhenInUse = DeviceStatus(userId: "other", deviceId: "droid", deviceModel: "Pixel", osName: "Android", osVersion: "15",
                                            appVersion: "1", batteryLevel: 80, isCharging: false, lowPowerMode: false,
                                            networkType: "wifi", locationPermission: "when_in_use", updatedAt: "2026-12-16T01:01:59Z")
        let androidLimited = GroupMemberLiveDto(userId: "other", username: "other", displayName: "Other", avatarColor: "#448AFF",
                                                avatarURL: nil, role: "member", sharingVisible: true,
                                                location: original.location, device: androidWhenInUse)
        XCTAssertFalse(MemberRefreshTrigger.manual.needsReport(androidLimited, viewer: "self", now: at.addingTimeInterval(120)))
    }

    func testRefreshTracksMemberAndBatteryClocksSeparately() throws {
        let at = try XCTUnwrap(SankaFormatting.parseISO("2026-12-16T01:00:00Z"))
        var device = DeviceStatus(userId: "other", deviceId: "phone", deviceModel: "iPhone", osName: "iOS", osVersion: "17",
                                  appVersion: "1", batteryLevel: 62, isCharging: false, lowPowerMode: false,
                                  networkType: "wifi", locationPermission: "always", updatedAt: "2026-12-16T01:00:00Z")
        let now = at.addingTimeInterval(120)
        XCTAssertTrue(device.batteryIsStale(at: now))
        device.batteryRecordedAt = "2026-12-16T01:01:58Z"
        XCTAssertFalse(device.batteryIsStale(at: now))
        let check = MemberCheck(batch: UUID(), baseline: at, deviceID: "phone", memberOnly: false)
        func pending(_ timestamp: String, visible: Bool = true) -> Bool {
            let location = LiveLocationDto(latitude: 14.6, longitude: 121, accuracyM: 5, altitudeM: 0, speedMPS: 0, headingDeg: 0,
                                           activityType: "stationary", activityConfidence: "medium", recordedAt: timestamp)
            return check.isPending(for: GroupMemberLiveDto(userId: "other", username: "other", displayName: "Other", avatarColor: "#448AFF",
                                                            avatarURL: nil, role: "member", sharingVisible: visible, location: location, device: device))
        }
        XCTAssertTrue(pending("2026-12-16T01:00:00Z"))
        XCTAssertFalse(pending("2026-12-16T01:00:00Z", visible: false))
        XCTAssertFalse(pending("2026-12-16T01:02:00Z"))
    }

    func testRequestedFixRejectsCachedCoordinatesAndUnknownSpeedIsNotAStop() {
        let now = Date()
        func fix(offset: TimeInterval) -> CLLocation {
            CLLocation(coordinate: CLLocationCoordinate2D(latitude: 14.6, longitude: 121), altitude: 0,
                       horizontalAccuracy: 5, verticalAccuracy: 5, timestamp: now.addingTimeInterval(offset))
        }
        // Accepts a fresh fix slightly before `since` or with minor clock skew, while rejecting stale/far-future fixes.
        XCTAssertTrue(LocationRefresh.valid(fix(offset: -5), since: now, now: now))
        XCTAssertTrue(LocationRefresh.valid(fix(offset: -10), since: now, now: now))
        XCTAssertTrue(LocationRefresh.valid(fix(offset: 4), since: now, now: now))
        XCTAssertFalse(LocationRefresh.valid(fix(offset: -11), since: now, now: now))
        XCTAssertFalse(LocationRefresh.valid(fix(offset: -60), since: now, now: now))
        XCTAssertFalse(LocationRefresh.valid(fix(offset: 10), since: now, now: now))
        XCTAssertEqual(LocationRefresh.activityType(motion: nil, speed: -1, accuracy: -1), "unknown")
        XCTAssertEqual(LocationRefresh.activityType(motion: nil, speed: 13, accuracy: 0.5), "driving")
        XCTAssertNotEqual(SankaColors.activityLabel("unknown"), "Stopped")
    }

    func testEveryMapLayerBuilds() {
        // A malformed style expression throws while the layer is built; the map builds these right
        // after its style loads, so this guards against crashing on launch.
        let ids = SankaMapLayers.validationLayerIdentifiers()
        XCTAssertTrue(ids.contains("sanka-replay-trail"))
        XCTAssertTrue(ids.contains("sanka-members-photopin"))
        XCTAssertTrue(ids.contains("sanka-badge-pulse"))
        XCTAssertEqual(Set(ids).count, ids.count)
    }

    func testMergeSpringOvershootsThenSettles() {
        XCTAssertEqual(PinClustering.spring(0), 0)
        let peak = stride(from: 0.0, through: 0.6, by: 0.01).map { PinClustering.spring($0) }.max() ?? 0
        XCTAssertGreaterThan(peak, 1.1, "the pin should bounce past its size")
        XCTAssertEqual(PinClustering.spring(0.8), 1, accuracy: 0.03)
        XCTAssertEqual(PinClustering.wobble(0.8, amplitude: 10), 0, accuracy: 0.2)
    }

    func testPinsMergeOnlyWhenTheyWouldTouchOnScreen() {
        func pin(_ id: String, _ x: CGFloat, _ y: CGFloat) -> ScreenPin { ScreenPin(id: id, x: x, y: y) }
        let groups = PinClustering.clusterOnScreen([pin("ana", 100, 100), pin("me", 130, 110), pin("ben", 400, 100), pin("cara", 100, 300)])
        XCTAssertEqual(groups, [["ana", "me"], ["ben"], ["cara"]])
        // Zoomed out, everyone is close on screen and shares one pin.
        XCTAssertEqual(PinClustering.clusterOnScreen([pin("ana", 100, 100), pin("me", 108, 103), pin("ben", 140, 100), pin("cara", 100, 150)]).count, 1)
        // Pins that were merged need a little more room before they split again.
        let apart = [pin("ana", 100, 100), pin("ben", 162, 100)]
        XCTAssertEqual(PinClustering.clusterOnScreen(apart).count, 2)
        XCTAssertEqual(PinClustering.clusterOnScreen(apart, previousGroupOf: ["ana": "ana|ben", "ben": "ana|ben"]).count, 1)
    }

    func testSpeedShowsOnlyForFreshMovement() {
        let now = SankaFormatting.parseISO("2026-12-16T01:05:00Z")!
        func loc(_ act: String, _ mps: Double, _ at: String = "2026-12-16T01:04:30Z") -> LiveLocationDto {
            LiveLocationDto(latitude: 14.6, longitude: 121, accuracyM: 5, altitudeM: 0, speedMPS: mps, headingDeg: 0,
                            activityType: act, activityConfidence: "high", recordedAt: at)
        }
        XCTAssertEqual(PinClustering.movingSpeedKmh(loc("driving", 12), now: now), 43)
        XCTAssertEqual(PinClustering.movingSpeedKmh(loc("cycling", 12), now: now), 43)
        XCTAssertNil(PinClustering.movingSpeedKmh(loc("stationary", 12), now: now))
        XCTAssertNil(PinClustering.movingSpeedKmh(loc("walking", 0.2), now: now))
        XCTAssertNil(PinClustering.movingSpeedKmh(loc("walking", 1.4, "2026-12-16T00:30:00Z"), now: now))
        var previous = loc("driving", 12)
        previous.activityRecordedAt = "2026-12-16T00:30:00Z"
        XCTAssertEqual(previous.displayActivity(at: now), "unknown")
        XCTAssertNil(PinClustering.movingSpeedKmh(previous, now: now))
        XCTAssertEqual(loc("walking", 1.4, "2026-12-16T01:03:00Z").displayActivity(at: now), "unknown")

        let moving = PhotoPinRenderer.renderPin(avatar: nil, displayName: "Ana", avatarColorHex: "#448AFF", activityType: "driving", speedKmh: 120)
        let still = PhotoPinRenderer.renderPin(avatar: nil, displayName: "Ana", avatarColorHex: "#448AFF", activityType: "driving")
        // The speed chip widens the pin on both sides so its anchor stays under the head.
        XCTAssertGreaterThan(moving.size.width, still.size.width)
        XCTAssertEqual(moving.size.height, still.size.height, accuracy: 0.01)
    }

    func testTogetherPinIsAsTallAsASinglePin() {
        let parts = [liveMember("me", 14.6), liveMember("ana", 14.6001), liveMember("cara", 14.6002)].map {
            PhotoPinRenderer.TogetherMember(avatar: nil, label: $0.displayName, displayName: $0.displayName, avatarColorHex: "#448AFF", activityType: "walking")
        }
        let pin = PhotoPinRenderer.renderTogetherPin(members: parts, containsSelf: true)
        // 114 x 86 pt design drawn at 112 pt tall, the same height as a single PhotoPin.
        XCTAssertEqual(Int(pin.size.height.rounded()), 112)
        XCTAssertEqual(pin.size.width, 148.5, accuracy: 0.6)
    }

    func testReplaySmoothsCornersAndSqueezesLongStops() {
        func pt(_ lat: Double, _ lng: Double, _ sec: Int64, _ act: String = "driving", _ seg: Int = 0) -> ReplayPoint {
            ReplayPoint(lat: lat, lng: lng, timeMs: sec * 1000, activity: act, speedMPS: 10, seg: seg)
        }
        // Drive north for 2 minutes, wait 30 minutes, then walk east for 2 minutes.
        let raw = [pt(14.60, 121.00, 0), pt(14.61, 121.00, 120), pt(14.61, 121.00, 1920, "walking", 1), pt(14.61, 121.01, 2040, "walking", 1)]
        let smooth = ReplayTrack.smooth(ReplayTrack.withVirtualTime(raw))
        XCTAssertGreaterThan(smooth.count, raw.count)
        let track = ReplayTrack(points: smooth)
        XCTAssertLessThan(track.virtualDuration, 600, "the 30 minute wait must be squeezed")
        XCTAssertEqual(track.lapseSeconds, 10, accuracy: 1e-9)
        XCTAssertEqual(track.frame(at: 0)?.lat ?? 0, 14.60, accuracy: 1e-9)
        XCTAssertEqual(track.frame(at: 1)?.lng ?? 0, 121.01, accuracy: 1e-9)
        XCTAssertEqual(track.segment(at: 0.05), 0)
        XCTAssertEqual(track.segment(at: 0.97), 1)
        // The covered path is colored per activity, and the runs join without a gap.
        let late = track.frame(at: 0.97)!
        XCTAssertEqual(late.trail.map(\.activity), ["driving", "walking"])
        XCTAssertEqual(late.trail[0].coordinates.last!.latitude, late.trail[1].coordinates.first!.latitude, accuracy: 1e-12)
        XCTAssertTrue(track.frame(at: 0.5, withTrail: false)!.trail.isEmpty)
    }

    func testDrawnPathsRoundTheirCornersButKeepTheirEnds() {
        let corner = [CLLocationCoordinate2D(latitude: 14.60, longitude: 121.00),
                      CLLocationCoordinate2D(latitude: 14.61, longitude: 121.00),
                      CLLocationCoordinate2D(latitude: 14.61, longitude: 121.01)]
        let smooth = PathSmoothing.smooth(corner)
        XCTAssertEqual(smooth.first!.latitude, 14.60, accuracy: 1e-12)
        XCTAssertEqual(smooth.last!.longitude, 121.01, accuracy: 1e-12)
        XCTAssertGreaterThan(smooth.count, corner.count * 2)
        XCTAssertFalse(smooth.contains { $0.latitude == 14.61 && $0.longitude == 121.00 }, "the sharp corner is cut off")
        XCTAssertEqual(PathSmoothing.smooth(Array(corner.prefix(2))).count, 2)
    }

    func testReplayDotSpeedComesFromGpsOrDistanceOverTime() {
        func pt(_ lat: Double, _ sec: Int64, _ act: String, _ mps: Double) -> ReplayPoint {
            ReplayPoint(lat: lat, lng: 121, timeMs: sec * 1000, activity: act, speedMPS: mps)
        }
        // No GPS speeds: ~111 m every 10 s is ~11.1 m/s.
        let drive = ReplayTrack.withDisplaySpeed((0...6).map { pt(14.60 + Double($0) * 0.001, Int64($0) * 10, "driving", 0) })
        XCTAssertEqual(drive[3].speedMPS, 11.1, accuracy: 0.3)
        let walk = ReplayTrack.withDisplaySpeed((0...6).map { pt(14.60 + Double($0) * 0.0001, Int64($0) * 10, "walking", 1.4) })
        XCTAssertEqual(walk[3].speedMPS, 1.4, accuracy: 1e-9)
        XCTAssertEqual(ReplayTrack.withDisplaySpeed([pt(14.6, 0, "stationary", 0.4), pt(14.6, 60, "stationary", 0.3)])[0].speedMPS, 0)
    }

    func testJourneysAreSampledEvenlyWithTheirEnds() {
        // ~5.5 km north in 100 points: samples every ~200 m, ends included, capped at 40.
        let path = (0..<100).map { JourneyPlace(lat: 14.60 + Double($0) * 0.0005, lng: 121, timeMs: Int64($0) * 1000, place: nil) }
        let samples = TimelineLabels.samplePath(path)
        XCTAssertEqual(samples.first, path.first)
        XCTAssertEqual(samples.last, path.last)
        XCTAssertTrue((20...30).contains(samples.count), "got \(samples.count)")
        let long = (0..<1000).map { JourneyPlace(lat: 14.60 + Double($0) * 0.0005, lng: 121, timeMs: Int64($0) * 1000, place: nil) }
        XCTAssertLessThanOrEqual(TimelineLabels.samplePath(long).count, 40)
    }

    func testReplayLocationPrefersBubblesThenSaysAtOrNear() throws {
        let home = BubbleDto(id: "b1", ownerUserId: "u", scope: "personal", groupId: nil, name: "Home", icon: "home", color: "#448AFF",
                             centerLat: 14.6, centerLng: 121.0, radiusM: 120, triggerOnEnter: true, triggerOnExit: true,
                             cooldownSec: 120, isActive: true, muted: false)
        let at = PlaceDto(name: "Jollibee", kind: "fast_food", street: "Katipunan Avenue", area: "Loyola Heights", city: nil)
        let near = try JSONDecoder().decode(PlaceDto.self, from: Data(#"{"name":"Jollibee","street":"Katipunan Avenue","area":"Loyola Heights","dist_m":180}"#.utf8))
        XCTAssertTrue(near.isNear)
        func label(_ p: PlaceDto?, _ lat: Double) -> String? {
            TimelineLabels.replayLocation(p, latitude: lat, longitude: 121, bubbles: [home])
        }
        XCTAssertEqual(label(at, 14.6002), "At Home")
        XCTAssertEqual(label(at, 14.65), "At Jollibee · Katipunan Avenue")
        XCTAssertEqual(label(near, 14.65), "Near Jollibee · Katipunan Avenue")
        XCTAssertEqual(label(PlaceDto(street: "Katipunan Avenue", area: "Loyola Heights"), 14.65), "Katipunan Avenue, Loyola Heights")
        XCTAssertNil(label(nil, 14.65))
        XCTAssertEqual(TimelineLabels.placeLabel(near, latitude: 14.65, longitude: 121, bubbles: [])?.title, "Near Jollibee")

        let samples = [
            JourneyPlace(lat: 14.600, lng: 121, timeMs: 0, place: PlaceDto(name: "A")),
            JourneyPlace(lat: 14.602, lng: 121, timeMs: 60_000, place: nil),
            JourneyPlace(lat: 14.604, lng: 121, timeMs: 120_000, place: PlaceDto(name: "B"))
        ]
        XCTAssertEqual(TimelineLabels.journeyPlace(at: samples, lat: 14.6005, lng: 121, timeMs: 10_000)?.name, "A")
        XCTAssertEqual(TimelineLabels.journeyPlace(at: samples, lat: 14.6035, lng: 121, timeMs: 100_000)?.name, "B")
    }

    func testStillnessSettlesAfterAQuietSpellButNotInTraffic() {
        let t0 = Date(timeIntervalSince1970: 1_800_000_000)
        var d = StillnessDetector()
        // ~1.1 m per 0.00001 degree of latitude
        func fix(_ secs: TimeInterval, metres: Double, motion: String = "unknown", speed: Double = 0) {
            d.record(lat: 14.6 + metres / 111_320, lng: 121.0, accuracyM: 10, speedMPS: speed, motion: motion, at: t0.addingTimeInterval(secs))
        }

        // Walk for a minute, then stand around within a few metres.
        for i in 0..<15 { fix(Double(i) * 4, metres: Double(i) * 6, motion: "walking", speed: 1.4) }
        fix(70, metres: 86)
        fix(120, metres: 90)
        XCTAssertFalse(d.isStill(now: t0.addingTimeInterval(150), motion: "unknown"), "only 1.5 min since the walk ended")
        XCTAssertTrue(d.isStill(now: t0.addingTimeInterval(160), motion: "stationary"), "motion confirms it after 90 s")
        XCTAssertTrue(d.isStill(now: t0.addingTimeInterval(250), motion: "unknown"), "3 quiet minutes")

        // Stuck at a light: the motion chip still says driving.
        XCTAssertFalse(d.isStill(now: t0.addingTimeInterval(600), motion: "driving"))

        // Leaving again resets the clock; a rough fix far away doesn't count as moving.
        d.record(lat: 14.7, lng: 121.0, accuracyM: 500, speedMPS: 0, motion: "unknown", at: t0.addingTimeInterval(300))
        XCTAssertTrue(d.isStill(now: t0.addingTimeInterval(310), motion: "unknown"))
        fix(320, metres: 200)
        XCTAssertFalse(d.isStill(now: t0.addingTimeInterval(330), motion: "unknown"))
    }

    func testFixFilterDropsJumpsAndAveragesTheStillSpot() {
        let t0 = Date(timeIntervalSince1970: 1_800_000_000)
        var f = FixFilter()
        func fix(_ secs: TimeInterval, metres: Double, acc: Double = 8) -> FixFilter.Fix {
            FixFilter.Fix(lat: 14.6 + metres / 111_320, lng: 121.0, accuracyM: acc, time: t0.addingTimeInterval(secs))
        }

        XCTAssertNotNil(f.filter(fix(0, metres: 0), still: false))
        XCTAssertNil(f.filter(fix(4, metres: 3_000, acc: 12), still: false), "3 km in 4 s is a bad fix")
        XCTAssertNotNil(f.filter(fix(8, metres: 11), still: false))
        XCTAssertNil(f.filter(fix(6, metres: 5), still: false), "an older cached fix arriving late")
        XCTAssertNil(f.filter(fix(12, metres: 50, acc: 70), still: false), "rough fix right after sharp ones")
        XCTAssertNotNil(f.filter(fix(40, metres: 60, acc: 70), still: false), "rough is better than nothing after a while")

        // Standing still with Wi-Fi fixes bouncing 20 m either side: the spot settles in the middle.
        var spot: FixFilter.Fix?
        for (i, off) in [-20.0, 20, -16, 16, -20, 20].enumerated() {
            spot = f.filter(fix(100 + Double(i) * 30, metres: 60 + off, acc: 20), still: true)
        }
        let offM = (spot!.lat - 14.6) * 111_320 - 60
        XCTAssertLessThan(abs(offM), 8, "the pin should settle near the middle, was \(Int(offM)) m off")
        XCTAssertLessThan(spot!.accuracyM, 10)
    }

    func testJourneyPreviewFitsTheRouteNorthUpAndCentered() {
        // A 1 km walk due north, then 500 m east.
        let north = [(14.60, 121.0), (14.609, 121.0)]
        let east = [(14.609, 121.0), (14.609, 121.00465)]
        let fitted = JourneyPathPreview.fit([north, east], in: CGSize(width: 100, height: 100), padding: 10)
        XCTAssertTrue(fitted.flatMap { $0 }.allSatisfy { (9.9...90.1).contains($0.x) && (9.9...90.1).contains($0.y) })
        let start = fitted[0][0], turn = fitted[0][1], end = fitted[1][1]
        XCTAssertLessThan(turn.y, start.y, "north is up")
        XCTAssertGreaterThan(end.x, turn.x, "east is right")
        XCTAssertEqual(start.y - turn.y, 80, accuracy: 0.5)
        XCTAssertEqual((start.x + end.x) / 2, 50, accuracy: 0.5)

        let tiny = JourneyPathPreview.fit([[(14.6, 121.0), (14.6, 121.0)]], in: CGSize(width: 60, height: 60), padding: 8)
        XCTAssertEqual(tiny[0][0].x, 30, accuracy: 0.01)
        XCTAssertEqual(tiny[0][0].y, 30, accuracy: 0.01)
    }

    func testMemberPageTodayTotalsAndSinceLabels() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "Asia/Manila")!
        func seg(_ start: String, _ act: String, _ dist: Double, stop: Bool = false) -> ActivitySegmentDto {
            ActivitySegmentDto(activityType: act, startedAt: start, endedAt: start, durationSec: 60, distanceM: dist, avgSpeedMPS: 0,
                               maxSpeedMPS: 0, isStop: stop, centerLat: 14.6, centerLng: 121, points: [], place: nil)
        }
        let now = SankaFormatting.parseISO("2026-12-18T05:00:00Z")!
        let totals = MemberPageMath.dayTotals([
            seg("2026-12-17T15:30:00Z", "walking", 900),   // 11:30 PM yesterday in Manila
            seg("2026-12-17T16:10:00Z", "walking", 400),   // 12:10 AM today
            seg("2026-12-18T01:00:00Z", "driving", 6000),
            seg("2026-12-18T02:00:00Z", "running", 1000),
            seg("2026-12-18T03:00:00Z", "stationary", 0, stop: true)
        ], day: now, calendar: cal)
        XCTAssertEqual(totals, MemberPageMath.DayTotals(onFootM: 1400, drivingM: 6000, stops: 1))

        func entry(_ kind: String, _ start: String, _ end: String) -> TimelineEntryDto {
            TimelineEntryDto(kind: kind, startedAt: start, endedAt: end, durationSec: 0, distanceM: 0, primaryActivity: "stationary",
                             activities: [], segments: [], startLat: 0, startLng: 0, endLat: 0, endLng: 0)
        }
        func hist(_ entries: [TimelineEntryDto]) -> MemberHistoryResponse {
            MemberHistoryResponse(userId: "u", from: "", to: "", summary: HistorySummaryDto(walkingDistanceM: 0, runningDistanceM: 0, cyclingDistanceM: 0,
                                  drivingDistanceM: 0, transitDistanceM: 0, totalDistanceM: 0, stopCount: 0), segments: [], timeline: entries)
        }
        let atOffice = entry("stay", "2026-12-18T01:30:00Z", "2026-12-18T04:55:00Z")
        XCTAssertEqual(MemberPageMath.stillSince(hist([atOffice]), now: now), "2026-12-18T01:30:00Z")
        XCTAssertNil(MemberPageMath.stillSince(hist([entry("stay", "2026-12-18T01:30:00Z", "2026-12-18T04:00:00Z")]), now: now))
        XCTAssertNil(MemberPageMath.stillSince(hist([atOffice, entry("journey", "2026-12-18T04:56:00Z", "2026-12-18T04:59:00Z")]), now: now))

        XCTAssertEqual(MemberPageMath.sinceLabel("2026-12-18T01:30:00Z", now: now, calendar: cal), "Since 9:30 AM")
        XCTAssertEqual(MemberPageMath.sinceLabel("2026-12-17T06:58:00Z", now: now, calendar: cal), "Since yesterday 2:58 PM")
        XCTAssertEqual(MemberPageMath.sinceLabel("2026-12-01T06:58:00Z", now: now, calendar: cal), "Since Dec 1")
    }

    func testOffscreenPeopleGetAChipOnTheEdgeTowardsThem() {
        let visible = CGRect(x: 0, y: 100, width: 1000, height: 1400)
        let chips = EdgeIndicators.place([("in", CGPoint(x: 400, y: 600)), ("east", CGPoint(x: 3000, y: 800)), ("north", CGPoint(x: 500, y: -1000))],
                                         visible: visible, inset: 30, mergeDistance: 40)
        XCTAssertEqual(Set(chips.flatMap(\.memberIds)), ["east", "north"])
        let east = chips.first { $0.key == "east" }!
        XCTAssertEqual(east.point.x, 970, accuracy: 0.01)
        XCTAssertEqual(east.point.y, 800, accuracy: 0.01)
        XCTAssertEqual(east.angle, 0, accuracy: 0.5)
        let north = chips.first { $0.key == "north" }!
        XCTAssertEqual(north.point.y, 130, accuracy: 0.01)
        XCTAssertEqual(north.angle, -90, accuracy: 0.5)

        // People in the same direction share a chip.
        let shared = EdgeIndicators.place([("ana", CGPoint(x: 3000, y: 820)), ("ben", CGPoint(x: 3000, y: 790))], visible: visible, inset: 30, mergeDistance: 40)
        XCTAssertEqual(shared.count, 1)
        XCTAssertEqual(shared[0].memberIds.sorted(), ["ana", "ben"])

        // Chips slide past floating buttons.
        let rail = CGRect(x: 900, y: 700, width: 100, height: 200)
        let moved = EdgeIndicators.place([("east", CGPoint(x: 3000, y: 800))], visible: visible, inset: 30, mergeDistance: 40, avoid: [rail])
        XCTAssertEqual(moved.first?.point.y ?? 0, 930, accuracy: 0.01)
    }

    func testGeodesicCircleRingClosesCleanly() {
        let ring = SankaGeoMath.geodesicCircleCoordinates(latDeg: 14.5995, lngDeg: 120.9842, radiusMeters: 250, vertices: 32)
        XCTAssertEqual(ring.count, 33)
        XCTAssertEqual(ring.first!.latitude, ring.last!.latitude, accuracy: 1e-6)
        XCTAssertEqual(ring.first!.longitude, ring.last!.longitude, accuracy: 1e-6)
    }

    func testFormattingHelpers() {
        XCTAssertEqual(SankaFormatting.distance(220), "220 m")
        XCTAssertEqual(SankaFormatting.distance(1500), "1.5 km")
        XCTAssertEqual(SankaFormatting.duration(900), "15 min")
        XCTAssertEqual(SankaFormatting.duration(5400), "1h 30m")
    }

    func testServerURLNormalization() {
        XCTAssertEqual(SankaAPIClient.normalizeServerURL("sanka.example.com/"), "https://sanka.example.com")
        XCTAssertEqual(SankaAPIClient.normalizeServerURL("http://192.168.1.5:8080/"), "http://192.168.1.5:8080")
    }

    func testAvatarURLResolutionAndPhotoPinRendering() {
        let resolved = AvatarImageCache.resolveFullURL(serverURL: "https://sanka.doomtrain.org/", avatarURL: "/api/v1/users/abc/avatar?v=42")
        XCTAssertEqual(resolved?.absoluteString, "https://sanka.doomtrain.org/api/v1/users/abc/avatar?v=42")
        XCTAssertNil(AvatarImageCache.resolveFullURL(serverURL: "https://sanka.doomtrain.org", avatarURL: nil))

        let pin = PhotoPinRenderer.renderPin(avatar: nil, displayName: "Alex Cruz", avatarColorHex: "#0D9488", activityType: "walking", isSelf: true)
        // 82 x 86 pt design drawn at 112 pt tall.
        XCTAssertEqual(Int(pin.size.width.rounded()), 107)
        XCTAssertEqual(Int(pin.size.height.rounded()), 112)

        XCTAssertEqual(SankaFormatting.shortDeviceModel("Samsung SM-S928B"), "SM-S928B")
        XCTAssertEqual(SankaFormatting.shortDeviceModel("Google Pixel 9"), "Pixel 9")

        // Auto-hyphen code formatting & invite link token extraction
        XCTAssertEqual(SankaFormatting.formatAutoHyphenCode("snkabcd1234"), "SNK-ABCD-1234")
        XCTAssertEqual(SankaFormatting.formatAutoHyphenCode("grp9876wxyz", allowLinks: false), "GRP-9876-WXYZ")
        XCTAssertEqual(SankaFormatting.extractInviteToken("https://sanka.doomtrain.org/invite/tok99?x=1"), "tok99")
        XCTAssertEqual(SankaFormatting.extractInviteToken("sanka://invite/tok99?server=https://sanka.doomtrain.org"), "tok99")

        // Typing "GRP" then "1" keeps the caret after the 1 (it used to land at GRP-|1 and scramble input)
        var typed = SankaFormatting.formatCodeKeepingCaret("GRP1", caret: 4, allowLinks: false)
        XCTAssertEqual(typed.text, "GRP-1")
        XCTAssertEqual(typed.caret, 5)
        for ch in "2345678" {
            typed = SankaFormatting.formatCodeKeepingCaret(typed.text + String(ch), caret: typed.text.utf16.count + 1, allowLinks: false)
        }
        XCTAssertEqual(typed.text, "GRP-1234-5678")
        XCTAssertEqual(typed.caret, 13)
        let backspace = SankaFormatting.formatCodeKeepingCaret("GRP-", caret: 4, allowLinks: false)
        XCTAssertEqual(backspace.text, "GRP")
        XCTAssertEqual(backspace.caret, 3)

        // Scanned QR links, pasted share messages, and bare codes all resolve to the same join code
        let share = "Join my private Sanka group 'Family' using code: GRP-ABCD-2345"
        XCTAssertEqual(SankaFormatting.extractGroupJoinCode(SankaFormatting.groupJoinDeepLink("GRP-ABCD-2345")), "GRP-ABCD-2345")
        XCTAssertEqual(SankaFormatting.extractGroupJoinCode(share), "GRP-ABCD-2345")
        XCTAssertEqual(SankaFormatting.extractGroupJoinCode("abcd2345"), "GRP-ABCD-2345")
        XCTAssertNil(SankaFormatting.extractGroupJoinCode("https://example.com/other/qr"))
        XCTAssertEqual(SankaFormatting.formatAutoHyphenCode(share, allowLinks: false), "GRP-ABCD-2345")
        XCTAssertEqual(SankaFormatting.extractInviteToken("Create your account:\nhttps://sanka.doomtrain.org/invite/tok99\n\nOr enter code: SNK-AAAA-BBBB"), "tok99")

        let badge = PhotoPinRenderer.renderBubbleBadge(iconName: "home", name: "Home", colorHex: "#448AFF")
        XCTAssertEqual(Int(badge.size.width), 72)
        XCTAssertEqual(Int(badge.size.height), 48)
    }

    private func chatMessage(_ id: String, _ at: String, sender: String = "a") -> ChatMessageDto {
        ChatMessageDto(id: id, threadId: "t", senderId: sender, body: id, clientId: nil, createdAt: at)
    }

    func testChatPreviewsSupportLegacyDirectAndNamedGroupMessages() throws {
        let data = Data("""
        {"threads":[
          {"id":"dm","peer":{"user_id":"a","username":"alex"},
           "last_message":{"id":"1","thread_id":"dm","sender_id":"a","body":"Hi","created_at":"now"}},
          {"id":"t","group_id":"g","muted":true,"peer":{"user_id":"g","display_name":"Family"},
           "last_message":{"id":"2","thread_id":"t","sender_id":"a","sender_name":"Alex","body":"Hi","created_at":"now"}}
        ]}
        """.utf8)
        let threads = try JSONDecoder().decode(ChatThreadsResponse.self, from: data).threads
        let dm = try XCTUnwrap(threads.first)
        XCTAssertFalse(dm.isGroup)
        XCTAssertFalse(dm.muted)
        XCTAssertEqual(ChatLogic.preview(dm, myId: "me"), "Hi")
        let group = try XCTUnwrap(threads.last)
        XCTAssertTrue(group.muted)
        XCTAssertEqual(ChatLogic.preview(group, myId: "me"), "Alex: Hi")
        XCTAssertEqual(ChatLogic.preview(group, myId: "a"), "You: Hi")
    }

    func testChatReactionsCountSelectSwitchAndRemove() throws {
        let data = Data("""
        {"id":"m","thread_id":"t","sender_id":"a","body":"Hi","created_at":"now",
         "reactions":[{"user_id":"me","emoji":"❤️"},{"user_id":"a","emoji":"👍"},{"user_id":"b","emoji":"❤️"}]}
        """.utf8)
        let message = try JSONDecoder().decode(ChatMessageDto.self, from: data)
        XCTAssertEqual(ChatLogic.reactionChips(message.reactions, myId: "me"), [
            .init(emoji: "👍", count: 1, selected: false),
            .init(emoji: "❤️", count: 2, selected: true)
        ])
        XCTAssertEqual(ChatLogic.reactionValue("❤️", on: message, myId: "me"), "")
        XCTAssertEqual(ChatLogic.reactionValue("👍", on: message, myId: "me"), "👍")
        XCTAssertEqual(ChatLogic.reactionValue("😂", on: message, myId: "other"), "😂")
    }

    @MainActor
    func testMutedGroupEventsRetainUnreadAndClearOnlyPersonalHistory() async throws {
        let store = SankaInboxStore(api: SankaAPIClient(store: SessionStore()), currentUserId: { "me" }, isSignedIn: { true })
        store.connected = true
        let group = try JSONDecoder().decode(ChatThreadDto.self, from: Data(
            #"{"id":"t","group_id":"g","peer":{"user_id":"g","display_name":"Family"}}"#.utf8
        ))
        store.applyThreads([group])
        XCTAssertEqual(store.visibleThreads.map(\.id), ["t"])
        let delivery = SankaRealtimeEvent(type: "chat.message", payload: [
            "thread_id": "t", "group_id": "g", "group_name": "Family", "muted": true,
            "sender": ["user_id": "a", "display_name": "Alex"],
            "message": ["id": "m", "thread_id": "t", "sender_id": "a", "body": "Hi", "created_at": "now"]
        ])
        store.handle(delivery)
        XCTAssertEqual(store.thread("t")?.muted, true)
        XCTAssertEqual(store.conversation("t").messages.first?.senderName, "Alex")
        store.handle(SankaRealtimeEvent(type: "chat.read", payload: ["thread_id": "t", "user_id": "a", "read_at": "now"]))
        XCTAssertNil(store.conversation("t").peerLastReadAt)
        store.handle(SankaRealtimeEvent(type: "chat.reaction", payload: [
            "thread_id": "t", "message_id": "m", "reactions": [["user_id": "a", "emoji": "👍"]]
        ]))
        XCTAssertEqual(store.conversation("t").messages.first?.reactions?.first?.emoji, "👍")
        store.handle(SankaRealtimeEvent(type: "chat.muted", payload: ["thread_id": "t", "muted": false]))
        XCTAssertEqual(store.thread("t")?.muted, false)
        XCTAssertEqual(store.unreadChats, 1)
        store.handle(SankaRealtimeEvent(type: "chat.cleared", payload: ["thread_id": "t"]))
        XCTAssertEqual(store.unreadChats, 0)
        XCTAssertTrue(store.conversation("t").messages.isEmpty)
        XCTAssertEqual(store.visibleThreads.map(\.id), ["t"])
        XCTAssertNil(store.thread("t")?.lastMessage)

        var closed: String?
        store.onThreadUnavailable = { id, _ in closed = id }
        store.visibleThreadId = "t"
        store.applyThreads([])
        store.handle(delivery)
        XCTAssertEqual(closed, "t")
        XCTAssertNil(store.visibleThreadId)
        XCTAssertNil(store.conversations["t"])
        XCTAssertNil(store.thread("t"))
    }

    func testChatMessagesMergeChronologicallyDespiteTrimmedFractions() {
        // Lexically "…05.1Z" sorts after "…05.12Z"; merge must compare real dates and drop duplicates.
        let existing = [chatMessage("m2", "2026-12-14T10:00:05.12Z")]
        let merged = ChatLogic.merge(existing, [chatMessage("m1", "2026-12-14T10:00:05.1Z"), chatMessage("m2", "2026-12-14T10:00:05.12Z")])
        XCTAssertEqual(merged.map(\.id), ["m1", "m2"])
    }

    func testChatClustersReceiptsAndDayLabels() {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        let a = chatMessage("a", "2026-12-14T10:00:00Z")
        let b = chatMessage("b", "2026-12-14T10:03:00Z")
        let c = chatMessage("c", "2026-12-14T10:30:00Z")
        let nextDay = chatMessage("d", "2026-12-15T08:00:00Z")
        XCTAssertTrue(ChatLogic.sameCluster(a, b))
        XCTAssertFalse(ChatLogic.sameCluster(b, c))
        XCTAssertFalse(ChatLogic.sameCluster(a, chatMessage("x", "2026-12-14T10:01:00Z", sender: "b")))
        XCTAssertTrue(ChatLogic.needsDaySeparator(nil, a, calendar: utc))
        XCTAssertFalse(ChatLogic.needsDaySeparator(a, c, calendar: utc))
        XCTAssertTrue(ChatLogic.needsDaySeparator(c, nextDay, calendar: utc))
        XCTAssertTrue(ChatLogic.isSeen(b, peerLastReadAt: "2026-12-14T10:03:00.5Z"))
        XCTAssertFalse(ChatLogic.isSeen(c, peerLastReadAt: "2026-12-14T10:03:00Z"))
        XCTAssertFalse(ChatLogic.isSeen(c, peerLastReadAt: nil))
        let now = ChatLogic.date("2026-12-15T12:00:00Z")!
        XCTAssertEqual(ChatLogic.dayLabel(ChatLogic.date("2026-12-15T01:00:00Z")!, now: now, calendar: utc), "Today")
        XCTAssertEqual(ChatLogic.dayLabel(ChatLogic.date("2026-12-14T23:00:00Z")!, now: now, calendar: utc), "Yesterday")
    }

    func testPreviewCameraFitsTheRouteAndProjectsBackOntoIt() {
        let route = [(14.5560, 121.0230), (14.5500, 121.0400), (14.5454, 121.0537)]
        let size = CGSize(width: 68, height: 68)
        let cam = JourneyMapSnapshots.camera(fitting: route, size: size, padding: 10)!
        let pts = JourneyMapSnapshots.project(route, camera: cam, size: size)
        for p in pts {
            XCTAssertTrue((9.9...58.1).contains(p.x) && (9.9...58.1).contains(p.y), "\(p) inside")
        }
        let span = max(pts.map(\.x).max()! - pts.map(\.x).min()!, pts.map(\.y).max()! - pts.map(\.y).min()!)
        XCTAssertEqual(span, 48, accuracy: 0.5)
        XCTAssertTrue(pts[0].y < pts[2].y && pts[0].x < pts[2].x, "north up, east right")
        let tiny = JourneyMapSnapshots.camera(fitting: [(14.556, 121.023), (14.5561, 121.0231)], size: size, padding: 10)!
        XCTAssertEqual(tiny.zoom, 16.5, accuracy: 1e-9)
    }

    func testTravelTimesAndNavigationLinks() {
        XCTAssertEqual(TravelTime.label(20), "1 min")
        XCTAssertEqual(TravelTime.label(725), "12 min")
        XCTAssertEqual(TravelTime.label(3_900), "1 h 5 min")
        XCTAssertEqual(TravelTime.googleMapsURL(lat: 14.5454, lng: 121.0537, walking: true).absoluteString,
                       "https://www.google.com/maps/dir/?api=1&destination=14.545400,121.053700&travelmode=walking")
        XCTAssertEqual(TravelTime.wazeURL(lat: 14.5454, lng: 121.0537).absoluteString, "https://waze.com/ul?ll=14.545400,121.053700&navigate=yes")
        let eta = MemberEta(userId: "u", seconds: 600, walking: false, estimated: true, fromLat: 0, fromLng: 0, toLat: 0, toLng: 0, at: Date())
        XCTAssertEqual(eta.label, "~10 min drive")
    }

    func testEncounterWording() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "Asia/Manila")!
        let now = SankaFormatting.parseISO("2026-12-18T08:00:00Z")!
        XCTAssertEqual(MemberPageMath.encounterWhen("2026-12-18T07:10:00Z", now: now, calendar: cal), "today 3:10 PM")
        XCTAssertEqual(MemberPageMath.encounterWhen("2026-12-17T07:10:00Z", now: now, calendar: cal), "yesterday")
        XCTAssertEqual(MemberPageMath.encounterWhen("2026-12-01T07:10:00Z", now: now, calendar: cal), "Dec 1")
        let jollibee = PlaceDto(name: "Jollibee")
        XCTAssertEqual(MemberPageMath.nearMissText(EncounterDto(startedAt: "", distanceM: 180, place: jollibee)), "180 m apart near Jollibee")
        XCTAssertEqual(MemberPageMath.nearMissText(EncounterDto(startedAt: "", minutesApart: 12, place: PlaceDto(name: "SM Aura"))), "Missed by 12 min at SM Aura")
    }

    func testActivityClassifierKeepsDrivingOnSlowdownsAndDetectsRealSteps() {
        let t0 = Date(timeIntervalSince1970: 1_800_000_000)
        var c = ActivityClassifier()
        // Cruising at 50 km/h (14 m/s), then slowing down in traffic to 12 km/h (3.3 m/s) and 6 km/h (1.7 m/s)
        // with CoreMotion dropping to "unknown": must stay "driving", never flip to "running" or "walking".
        XCTAssertEqual(c.resolve(at: t0, motion: "driving", confidence: "high", speedMPS: 14.0, stepCountingAvailable: true), "driving")
        XCTAssertEqual(c.resolve(at: t0.addingTimeInterval(10), motion: "unknown", speedMPS: 3.3, stepCountingAvailable: true), "driving")
        XCTAssertEqual(c.resolve(at: t0.addingTimeInterval(20), motion: "unknown", speedMPS: 1.7, stepCountingAvailable: true), "driving")
        // Stopped at a red light, then accelerating through 3.0 m/s while CoreMotion still reports "stationary".
        XCTAssertEqual(c.resolve(at: t0.addingTimeInterval(30), motion: "stationary", confidence: "medium", speedMPS: 0.0, stepCountingAvailable: true), "stationary")
        XCTAssertEqual(c.resolve(at: t0.addingTimeInterval(40), motion: "stationary", confidence: "medium", speedMPS: 3.0, stepCountingAvailable: true), "driving")

        // Park and actually walk into the mall (pedometer counts real footsteps).
        XCTAssertEqual(
            c.resolve(at: t0.addingTimeInterval(55), motion: "walking", confidence: "high", speedMPS: 1.3, stepsInWindow: 8, cadenceSPS: 1.6, stepCountingAvailable: true),
            "walking"
        )
        // Break into a real run (high cadence + steps).
        XCTAssertEqual(
            c.resolve(at: t0.addingTimeInterval(70), motion: "running", confidence: "high", speedMPS: 3.1, stepsInWindow: 14, cadenceSPS: 2.6, stepCountingAvailable: true),
            "running"
        )
    }

    func testFreshInstallDefaultsToLightThemeAndUncompletedWizard() {
        let defaults = UserDefaults.standard
        let savedTheme = defaults.object(forKey: "sanka_theme_mode")
        let savedWizard = defaults.object(forKey: "sanka_setup_wizard_completed")
        defer {
            if let savedTheme { defaults.set(savedTheme, forKey: "sanka_theme_mode") } else { defaults.removeObject(forKey: "sanka_theme_mode") }
            if let savedWizard { defaults.set(savedWizard, forKey: "sanka_setup_wizard_completed") } else { defaults.removeObject(forKey: "sanka_setup_wizard_completed") }
        }
        defaults.removeObject(forKey: "sanka_theme_mode")
        defaults.removeObject(forKey: "sanka_setup_wizard_completed")

        let store = SessionStore()
        XCTAssertEqual(store.themeMode, .light)
        XCTAssertFalse(store.setupWizardCompleted)

        store.themeMode = .dark
        store.setupWizardCompleted = true
        XCTAssertEqual(store.themeMode, .dark)
        XCTAssertTrue(store.setupWizardCompleted)
    }

    @MainActor
    func testChatMessageSenderAvatarDecodingAndRealtimeFallback() throws {
        let withAvatar = try JSONDecoder().decode(ChatMessageDto.self, from: Data("""
        {"id":"m1","thread_id":"t","sender_id":"u1","sender_name":"Ana",
         "sender_avatar_color":"#0D9488","sender_avatar_url":"/api/v1/users/u1/avatar?v=3",
         "body":"Hey","created_at":"2026-12-20T10:00:00Z"}
        """.utf8))
        XCTAssertEqual(withAvatar.senderAvatarColor, "#0D9488")
        XCTAssertEqual(withAvatar.senderAvatarURL, "/api/v1/users/u1/avatar?v=3")

        let legacy = try JSONDecoder().decode(ChatMessageDto.self, from: Data("""
        {"id":"m0","thread_id":"t","sender_id":"u1","body":"Old","created_at":"2026-12-20T09:59:00Z"}
        """.utf8))
        XCTAssertNil(legacy.senderAvatarColor)
        XCTAssertNil(legacy.senderAvatarURL)

        let store = SankaInboxStore(api: SankaAPIClient(store: SessionStore()), currentUserId: { "me" }, isSignedIn: { true })
        store.connected = true
        let group = try JSONDecoder().decode(ChatThreadDto.self, from: Data(
            #"{"id":"t","group_id":"g","peer":{"user_id":"g","display_name":"Family"}}"#.utf8
        ))
        store.applyThreads([group])

        store.handle(SankaRealtimeEvent(type: "chat.message", payload: [
            "thread_id": "t", "group_id": "g", "group_name": "Family",
            "sender": [
                "user_id": "a", "display_name": "Alex",
                "avatar_color": "#10B981", "avatar_url": "/api/v1/users/a/avatar?v=2"
            ],
            "message": [
                "id": "m2", "thread_id": "t", "sender_id": "a",
                "body": "From WS", "created_at": "2026-12-20T10:01:00Z"
            ]
        ]))
        let fallbackMsg = try XCTUnwrap(store.conversation("t").messages.first { $0.id == "m2" })
        XCTAssertEqual(fallbackMsg.senderAvatarColor, "#10B981")
        XCTAssertEqual(fallbackMsg.senderAvatarURL, "/api/v1/users/a/avatar?v=2")

        store.handle(SankaRealtimeEvent(type: "chat.message", payload: [
            "thread_id": "t", "group_id": "g", "group_name": "Family",
            "sender": [
                "user_id": "b", "display_name": "Bea",
                "avatar_color": "#10B981", "avatar_url": "/api/v1/users/b/avatar?v=1"
            ],
            "message": [
                "id": "m3", "thread_id": "t", "sender_id": "b",
                "sender_avatar_color": "#7C3AED", "sender_avatar_url": "/api/v1/users/b/avatar?v=9",
                "body": "Explicit", "created_at": "2026-12-20T10:02:00Z"
            ]
        ]))
        let explicitMsg = try XCTUnwrap(store.conversation("t").messages.first { $0.id == "m3" })
        XCTAssertEqual(explicitMsg.senderAvatarColor, "#7C3AED")
        XCTAssertEqual(explicitMsg.senderAvatarURL, "/api/v1/users/b/avatar?v=9")
    }

    func testGroupMemberLiveResolvedAppVersion() throws {
        let paused = try JSONDecoder().decode(GroupMemberLiveDto.self, from: Data("""
        {"user_id":"u1","username":"ana","display_name":"Ana","avatar_color":"#0D9488",
         "role":"member","sharing_visible":false,"app_version":"0.1.54"}
        """.utf8))
        XCTAssertEqual(paused.appVersion, "0.1.54")
        XCTAssertNil(paused.device)
        XCTAssertEqual(paused.resolvedAppVersion, "0.1.54")

        let legacyDeviceOnly = try JSONDecoder().decode(GroupMemberLiveDto.self, from: Data("""
        {"user_id":"u2","username":"ben","display_name":"Ben","avatar_color":"#448AFF",
         "role":"member","sharing_visible":true,
         "device":{"device_id":"d1","device_model":"iPhone","os_name":"iOS","os_version":"18.0",
                   "app_version":"0.1.52","battery_level":80,"is_charging":false,
                   "low_power_mode":false,"network_type":"wifi","location_permission":"always"}}
        """.utf8))
        XCTAssertNil(legacyDeviceOnly.appVersion)
        XCTAssertEqual(legacyDeviceOnly.resolvedAppVersion, "0.1.52")

        let blankTopLevel = try JSONDecoder().decode(GroupMemberLiveDto.self, from: Data("""
        {"user_id":"u3","username":"cara","display_name":"Cara","avatar_color":"#F59E0B",
         "role":"member","sharing_visible":true,"app_version":"   ",
         "device":{"device_id":"d2","device_model":"iPhone","os_name":"iOS","os_version":"18.0",
                   "app_version":"0.1.53","battery_level":55,"is_charging":true,
                   "low_power_mode":false,"network_type":"wifi","location_permission":"always"}}
        """.utf8))
        XCTAssertEqual(blankTopLevel.resolvedAppVersion, "0.1.53")

        let none = try JSONDecoder().decode(GroupMemberLiveDto.self, from: Data("""
        {"user_id":"u4","username":"dan","display_name":"Dan","avatar_color":"#7C3AED",
         "role":"member","sharing_visible":false}
        """.utf8))
        XCTAssertNil(none.resolvedAppVersion)
    }

    func testAppVersionFormattingBadgesAndLabels() {
        XCTAssertEqual(SankaFormatting.appVersionBadge("0.1.54"), "v0.1.54")
        XCTAssertEqual(SankaFormatting.appVersionBadge("v0.1.54"), "v0.1.54")
        XCTAssertEqual(SankaFormatting.appVersionBadge(" V0.1.54 "), "v0.1.54")
        XCTAssertNil(SankaFormatting.appVersionBadge("v"))
        XCTAssertNil(SankaFormatting.appVersionBadge("   "))
        XCTAssertNil(SankaFormatting.appVersionBadge(nil))

        XCTAssertEqual(SankaFormatting.appVersionLabel("0.1.54"), "Sanka v0.1.54")
        XCTAssertEqual(SankaFormatting.appVersionLabel("v0.1.54"), "Sanka v0.1.54")
        XCTAssertNil(SankaFormatting.appVersionLabel(""))
    }

    func testChatMessageReplyAndLocationDecodingAndPreviews() throws {
        let withReplyAndLocation = try JSONDecoder().decode(ChatMessageDto.self, from: Data("""
        {"id":"m10","thread_id":"t1","sender_id":"u2","sender_name":"Alex","body":"",
         "created_at":"2026-12-21T08:00:00Z",
         "reply_to_id":"m9",
         "reply_to":{"id":"m9","sender_id":"u1","sender_name":"Sam","body":"","has_location":true},
         "location":{"latitude":14.5494,"longitude":121.0545,"label":"SM Aura"}}
        """.utf8))
        XCTAssertEqual(withReplyAndLocation.replyToId, "m9")
        XCTAssertEqual(withReplyAndLocation.replyTo?.id, "m9")
        XCTAssertEqual(withReplyAndLocation.replyTo?.senderId, "u1")
        XCTAssertEqual(withReplyAndLocation.replyTo?.senderName, "Sam")
        XCTAssertEqual(withReplyAndLocation.replyTo?.hasLocation, true)
        XCTAssertEqual(ChatLogic.replyPreviewSummary(try XCTUnwrap(withReplyAndLocation.replyTo)), "📍 Shared location")
        XCTAssertEqual(withReplyAndLocation.location?.latitude ?? 0, 14.5494, accuracy: 1e-6)
        XCTAssertEqual(withReplyAndLocation.location?.longitude ?? 0, 121.0545, accuracy: 1e-6)
        XCTAssertEqual(withReplyAndLocation.location?.label, "SM Aura")

        let legacy = try JSONDecoder().decode(ChatMessageDto.self, from: Data("""
        {"id":"m1","thread_id":"t1","sender_id":"u2","body":"Plain","created_at":"2026-12-21T07:59:00Z"}
        """.utf8))
        XCTAssertNil(legacy.replyToId)
        XCTAssertNil(legacy.replyTo)
        XCTAssertNil(legacy.location)

        let unlabeledLoc = ChatMessageDto(
            id: "m11", threadId: "dm", senderId: "u2", body: "   ", clientId: nil,
            createdAt: "2026-12-21T08:01:00Z", senderName: "Alex",
            location: ChatLocationDto(latitude: 14.6, longitude: 121.0, label: nil)
        )
        let peer = ChatPeerDto(userId: "u2", username: "alex", displayName: "Alex", avatarColor: "#448AFF", avatarURL: nil)
        let dmUnlabeled = ChatThreadDto(id: "dm", peer: peer, lastMessage: unlabeledLoc, unreadCount: 0, peerLastReadAt: nil, canSend: true, updatedAt: "")
        XCTAssertEqual(ChatLogic.preview(dmUnlabeled, myId: "me"), "📍 Shared location")
        XCTAssertEqual(ChatLogic.preview(dmUnlabeled, myId: "u2"), "You: 📍 Shared location")

        let groupLabeled = ChatThreadDto(id: "grp", peer: peer, lastMessage: withReplyAndLocation, unreadCount: 0, peerLastReadAt: nil, canSend: true, updatedAt: "", groupId: "g1")
        XCTAssertEqual(ChatLogic.preview(groupLabeled, myId: "me"), "Alex: 📍 SM Aura")
        XCTAssertEqual(ChatLogic.preview(groupLabeled, myId: "u2"), "You: 📍 SM Aura")

        let captioned = ChatMessageDto(
            id: "m12", threadId: "grp", senderId: "u2", body: "Meet here!", clientId: nil,
            createdAt: "2026-12-21T08:02:00Z", senderName: "Alex", location: withReplyAndLocation.location
        )
        let groupCaptioned = ChatThreadDto(id: "grp", peer: peer, lastMessage: captioned, unreadCount: 0, peerLastReadAt: nil, canSend: true, updatedAt: "", groupId: "g1")
        XCTAssertEqual(ChatLogic.preview(groupCaptioned, myId: "me"), "Alex: Meet here!")
    }

    func testChatActionPanelLayoutAnchorsBelowAndFlipsAbove() {
        let bounds = CGRect(x: 0, y: 0, width: 390, height: 600)
        let panel = CGSize(width: 268, height: 196)

        // Incoming bubble with room below: placed 12pt below, aligned to leading edge.
        let midPeer = CGRect(x: 46, y: 150, width: 160, height: 40)
        let midOrigin = ChatActionPanelLayout.origin(anchor: midPeer, panelSize: panel, in: bounds, alignTrailing: false)
        XCTAssertEqual(midOrigin, CGPoint(x: 46, y: 202))

        // Outgoing bubble near bottom: flips 12pt above bubble, aligned to trailing edge.
        let bottomMine = CGRect(x: 210, y: 500, width: 168, height: 40)
        let bottomOrigin = ChatActionPanelLayout.origin(anchor: bottomMine, panelSize: panel, in: bounds, alignTrailing: true)
        XCTAssertEqual(bottomOrigin, CGPoint(x: 110, y: 292))

        // Incoming bubble near right edge: clamped inside horizontal 12pt margin.
        let farRight = CGRect(x: 260, y: 100, width: 110, height: 40)
        let clampedOrigin = ChatActionPanelLayout.origin(anchor: farRight, panelSize: panel, in: bounds, alignTrailing: false)
        XCTAssertEqual(clampedOrigin, CGPoint(x: 110, y: 152))
    }

    func testMemberCheckClearsOnLocationOrBatteryUpdateAndWallClockExpiry() throws {
        let t0 = SankaFormatting.parseISO("2026-12-23T00:00:00Z")!
        let check = MemberCheck(
            batch: UUID(),
            baseline: t0,
            batteryBaseline: t0,
            expiresAt: t0.addingTimeInterval(MemberCheck.spinnerTimeout),
            deviceID: "ios-1",
            memberOnly: false
        )
        let baseMember = try JSONDecoder().decode(GroupMemberLiveDto.self, from: Data("""
        {"user_id":"u2","username":"ben","display_name":"Ben","avatar_color":"#448AFF",
         "role":"member","sharing_visible":true,
         "location":{"latitude":14.6,"longitude":121.0,"accuracy_m":8,"altitude_m":0,"speed_mps":0,
                     "heading_deg":0,"activity_type":"stationary","activity_confidence":"high",
                     "recorded_at":"2026-12-23T00:00:00Z"},
         "device":{"device_id":"ios-1","device_model":"iPhone","os_name":"iOS","os_version":"18.2",
                   "app_version":"0.1.48","battery_level":75,"is_charging":false,
                   "low_power_mode":false,"network_type":"wifi","location_permission":"always",
                   "battery_recorded_at":"2026-12-23T00:00:00Z"}}
        """.utf8))
        XCTAssertTrue(check.isPending(for: baseMember, now: t0.addingTimeInterval(3)))
        // Wall-clock deadline clears stuck spinner even with unchanged timestamps.
        XCTAssertFalse(check.isPending(for: baseMember, now: t0.addingTimeInterval(MemberCheck.spinnerTimeout)))

        // Battery-only refresh response also clears the spinner right away.
        let batteryUpdated = try JSONDecoder().decode(GroupMemberLiveDto.self, from: Data("""
        {"user_id":"u2","username":"ben","display_name":"Ben","avatar_color":"#448AFF",
         "role":"member","sharing_visible":true,
         "location":{"latitude":14.6,"longitude":121.0,"accuracy_m":8,"altitude_m":0,"speed_mps":0,
                     "heading_deg":0,"activity_type":"stationary","activity_confidence":"high",
                     "recorded_at":"2026-12-23T00:00:00Z"},
         "device":{"device_id":"ios-1","device_model":"iPhone","os_name":"iOS","os_version":"18.2",
                   "app_version":"0.1.48","battery_level":74,"is_charging":false,
                   "low_power_mode":false,"network_type":"wifi","location_permission":"always",
                   "battery_recorded_at":"2026-12-23T00:00:04Z"}}
        """.utf8))
        XCTAssertFalse(check.isPending(for: batteryUpdated, now: t0.addingTimeInterval(4)))
    }

    @MainActor
    func testJourneyReplayIntroOverviewAndPinchZoomPreservation() {
        let seg = ActivitySegmentDto(
            activityType: "walking",
            startedAt: "2026-12-23T01:00:00Z",
            endedAt: "2026-12-23T01:08:00Z",
            durationSec: 480,
            distanceM: 600,
            avgSpeedMPS: 1.25,
            maxSpeedMPS: 1.5,
            isStop: false,
            centerLat: 14.555,
            centerLng: 121.025,
            points: [
                PathCoordinateDto(latitude: 14.554, longitude: 121.024, speedMPS: 1.2, recordedAt: "2026-12-23T01:00:00Z"),
                PathCoordinateDto(latitude: 14.555, longitude: 121.025, speedMPS: 1.3, recordedAt: "2026-12-23T01:04:00Z"),
                PathCoordinateDto(latitude: 14.556, longitude: 121.026, speedMPS: 1.2, recordedAt: "2026-12-23T01:08:00Z")
            ],
            place: nil
        )
        let replay = JourneyReplayController()
        let track = try! XCTUnwrap(ReplayTrack.fromSegments([seg]))
        replay.load(track)
        XCTAssertFalse(replay.active)
        XCTAssertEqual(replay.introStage, .idle)
        XCTAssertFalse(replay.isInIntro)

        // 200 m radius (400 m diameter) fills the visible map width in points.
        let z200 = SankaGeoMath.zoomForRadiusWidth(latitude: 14.555, radiusMeters: 200, mapWidthPoints: 390)
        let cosLat = cos(14.555 * .pi / 180)
        let metersAcrossMap = (40_075_016.686 * cosLat / (512.0 * pow(2.0, z200))) * 390.0
        XCTAssertEqual(metersAcrossMap, 400.0, accuracy: 0.2)

        // Overview zooms out to show a multi-kilometre route before zooming in to follow.
        let wideOverview = SankaGeoMath.overviewCamera(
            [(14.540, 121.010), (14.585, 121.055)],
            mapSize: CGSize(width: 390, height: 844),
            insets: UIEdgeInsets(top: 100, left: 0, bottom: 176, right: 0),
            maxZoom: z200 - 0.7
        )
        XCTAssertLessThan(wideOverview.zoom, z200 - 1.5)

        // End-to-end Coordinator verification with non-nil optional `replay` (guards against Optional.none regressions).
        final class SpyCameraDriver: MapCameraControlling {
            var currentCenter = CLLocationCoordinate2D(latitude: 0, longitude: 0)
            var currentZoomLevel: Double = 10
            var currentDirection: CLLocationDirection = 0
            var viewSize = CGSize(width: 390, height: 844)
            var moveCount = 0

            func setCamera(
                center: CLLocationCoordinate2D,
                zoomLevel: Double,
                direction: CLLocationDirection,
                animated: Bool,
                completion: (() -> Void)?
            ) {
                currentCenter = center
                currentZoomLevel = zoomLevel
                currentDirection = direction
                moveCount += 1
                completion?()
            }
        }

        let driver = SpyCameraDriver()
        var userMovedCount = 0
        let coordinator = MapLibreView.Coordinator(onCameraIdleCenter: nil)
        coordinator.replay = replay
        coordinator.cameraInsets = UIEdgeInsets(top: 100, left: 0, bottom: 176, right: 0)
        coordinator.onUserMoving = { if $0 { userMovedCount += 1 } }

        // 1. Show Me, Show All, Member tap, and Off-screen indicator tap must all move the camera when replay is idle.
        let showMe = CameraTarget(latitude: 14.5995, longitude: 120.9842, zoom: 15.8)
        coordinator.applyCameraTarget(showMe, driver: driver)
        XCTAssertEqual(driver.moveCount, 1)
        XCTAssertEqual(driver.currentZoomLevel, 15.8, accuracy: 1e-6)
        XCTAssertEqual(driver.currentCenter.longitude, 120.9842, accuracy: 1e-6)

        // Stale MapLibre gesture bit on a programmatic move must NOT trigger onUserMoving (preserves centeredOnMe for Show All).
        coordinator.handleCameraWillChange(reason: [.gesturePan, .programmatic], activeContinuousGesture: false)
        XCTAssertEqual(userMovedCount, 0)

        let showAll = CameraTarget(latitude: 14.5700, longitude: 121.0200, zoom: 12.4)
        coordinator.applyCameraTarget(showAll, driver: driver)
        XCTAssertEqual(driver.moveCount, 2)
        XCTAssertEqual(driver.currentZoomLevel, 12.4, accuracy: 1e-6)

        let focusMember = CameraTarget(latitude: 14.5540, longitude: 121.0240, zoom: 15.5)
        coordinator.applyCameraTarget(focusMember, driver: driver)
        XCTAssertEqual(driver.moveCount, 3)
        XCTAssertEqual(driver.currentZoomLevel, 15.5, accuracy: 1e-6)

        // 2. Starting replay runs overview -> zoomInToStart -> per-frame auto-follow at 200 m-radius width zoom.
        replay.cameraSink = { [weak coordinator] cmd, trk in
            coordinator?.applyReplayCamera(command: cmd, track: trk, driver: driver)
        }
        replay.togglePlay()
        XCTAssertTrue(replay.playing)
        XCTAssertTrue(replay.active)
        XCTAssertTrue(replay.follow)
        XCTAssertEqual(replay.introStage, .overview)
        XCTAssertTrue(replay.isInIntro)

        let tPlay = replay.followActivatedAt
        XCTAssertGreaterThan(tPlay, 0)

        coordinator.applyReplayCamera(command: .overview, track: track, driver: driver)
        XCTAssertLessThan(driver.currentZoomLevel, z200 - 0.5)
        coordinator.applyReplayCamera(command: .zoomInToStart, track: track, driver: driver)
        XCTAssertEqual(driver.currentZoomLevel, SankaGeoMath.zoomForRadiusWidth(latitude: 14.554, radiusMeters: 200, mapWidthPoints: 390), accuracy: 1e-4)

        // Exit intro and verify per-frame auto-follow tracks the moving member along the route.
        replay.seek(0.0)
        XCTAssertFalse(replay.isInIntro)
        XCTAssertTrue(replay.follow)
        let fStart = try! XCTUnwrap(track.frame(at: 0.0))
        let fMid = try! XCTUnwrap(track.frame(at: 0.5))
        let fEnd = try! XCTUnwrap(track.frame(at: 1.0))

        coordinator.applyReplayFollowFrame(fStart, driver: driver)
        let lon0 = driver.currentCenter.longitude
        coordinator.applyReplayFollowFrame(fMid, driver: driver)
        let lonMid = driver.currentCenter.longitude
        XCTAssertGreaterThan(lonMid, lon0, "per-frame auto-follow must move the camera east with the member")

        // 3. Manual pan/zoom cancels auto-follow; frames stop moving the camera until Auto-Follow is pressed again.
        Thread.sleep(forTimeInterval: 0.005)
        coordinator.lastMapTouchAt = CACurrentMediaTime()
        coordinator.handleCameraWillChange(reason: [.gesturePinch], activeContinuousGesture: true)
        XCTAssertFalse(replay.follow)

        let movesBeforeManualPause = driver.moveCount
        coordinator.applyReplayFollowFrame(fEnd, driver: driver)
        XCTAssertEqual(driver.moveCount, movesBeforeManualPause, "camera must stay put while auto-follow is cancelled")

        // 4. Pressing Auto-Follow re-centers at 200 m radius and resumes per-frame tracking.
        Thread.sleep(forTimeInterval: 0.005)
        replay.seek(0.5)
        replay.enableFollow()
        XCTAssertTrue(replay.follow)
        XCTAssertGreaterThan(replay.followActivatedAt, coordinator.lastMapTouchAt)
        XCTAssertEqual(driver.currentCenter.longitude, 121.025, accuracy: 1e-3)

        // Leftover coasting inertia from before enableFollow() must NOT cancel follow.
        coordinator.handleCameraWillChange(reason: [.gesturePan, .programmatic], activeContinuousGesture: false)
        XCTAssertTrue(replay.follow)

        coordinator.applyReplayFollowFrame(fEnd, driver: driver)
        XCTAssertEqual(driver.currentCenter.longitude, 121.026, accuracy: 1e-3)

        replay.stop()
        XCTAssertFalse(replay.playing)
        XCTAssertFalse(replay.active)
        XCTAssertTrue(replay.follow)
    }

    func testLocationMapPreviewCacheKeyConsistency() {
        let size = CGSize(width: 68, height: 68)
        let lightA = LocationMapPreview.cacheKey(latitude: 14.554701, longitude: 121.024401, size: size, dark: false)
        let lightB = LocationMapPreview.cacheKey(latitude: 14.554704, longitude: 121.024404, size: size, dark: false)
        let dark = LocationMapPreview.cacheKey(latitude: 14.554701, longitude: 121.024401, size: size, dark: true)
        XCTAssertEqual(lightA, "pin|14.55470,121.02440|68x68|l")
        XCTAssertEqual(lightA, lightB)
        XCTAssertNotEqual(lightA, dark)
    }

    func testLocationRefreshIndoorFallbackAndOptOutPersistence() {
        let now = Date()
        let indoorStill = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 14.5547, longitude: 121.0244),
            altitude: 10,
            horizontalAccuracy: 165,
            verticalAccuracy: 20,
            course: 0,
            speed: 0.2,
            timestamp: now.addingTimeInterval(-2)
        )
        let indoorFast = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 14.5547, longitude: 121.0244),
            altitude: 10,
            horizontalAccuracy: 165,
            verticalAccuracy: 20,
            course: 0,
            speed: 5.0,
            timestamp: now.addingTimeInterval(-2)
        )
        let tooCoarse = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 14.5547, longitude: 121.0244),
            altitude: 10,
            horizontalAccuracy: 240,
            verticalAccuracy: 20,
            course: 0,
            speed: 0,
            timestamp: now.addingTimeInterval(-2)
        )
        XCTAssertFalse(LocationRefresh.valid(indoorStill, since: now, now: now))
        XCTAssertTrue(LocationRefresh.validIndoorFallback(indoorStill, since: now, now: now))
        XCTAssertFalse(LocationRefresh.validIndoorFallback(indoorFast, since: now, now: now))
        XCTAssertFalse(LocationRefresh.validIndoorFallback(tooCoarse, since: now, now: now))

        let defaults = UserDefaults.standard
        let savedOptOut = defaults.object(forKey: "sanka_location_requests_opted_out")
        defer {
            if let savedOptOut {
                defaults.set(savedOptOut, forKey: "sanka_location_requests_opted_out")
            } else {
                defaults.removeObject(forKey: "sanka_location_requests_opted_out")
            }
        }
        defaults.removeObject(forKey: "sanka_location_requests_opted_out")
        let store = SessionStore(keychainService: "com.sanka.tests.optout.\(UUID().uuidString)")
        XCTAssertFalse(store.locationRequestsOptedOut)
        store.locationRequestsOptedOut = true
        XCTAssertTrue(store.locationRequestsOptedOut)
        store.clearSession()
        XCTAssertFalse(store.locationRequestsOptedOut)
    }

    func testStagedLoaderReadableTimesAndUnknownActivityReasons() {
        XCTAssertEqual(SankaLoadingStage.resolve(elapsed: 0), .spinner)
        XCTAssertEqual(SankaLoadingStage.resolve(elapsed: 7), .spinner)
        XCTAssertEqual(SankaLoadingStage.resolve(elapsed: 8), .stillTrying)
        XCTAssertEqual(SankaLoadingStage.resolve(elapsed: 14), .stillTrying)
        XCTAssertEqual(SankaLoadingStage.resolve(elapsed: 15), .timedOut)

        let now = SankaFormatting.parseISO("2026-12-26T09:17:00Z")!
        XCTAssertEqual(SankaFormatting.relativeTime("2026-12-26T09:16:50Z", now: now), "Just now")
        XCTAssertEqual(SankaFormatting.relativeTime("2026-12-26T09:12:00Z", now: now), "5 min ago")
        XCTAssertEqual(SankaFormatting.updatedRelativeTime("2026-12-26T09:12:00Z", now: now), "Updated 5 min ago")
        XCTAssertEqual(SankaFormatting.updatedRelativeTime("2026-12-26T09:16:50Z", now: now), "Updated just now")
        XCTAssertNotEqual(SankaColors.activitySymbol("unknown"), "questionmark.circle")
        XCTAssertNotEqual(SankaColors.activityGlyph("unknown"), "questionmark")

        let noCheckIn = SankaLoadingCopy.memberNoCheckInReason(displayName: "Ana Cruz", lastRecordedISO: nil)
        XCTAssertEqual(noCheckIn, "Ana's phone hasn't checked in yet.")
        let timedCheckIn = SankaLoadingCopy.memberNoCheckInReason(displayName: "Ana Cruz", lastRecordedISO: "2026-12-26T09:12:00Z")
        XCTAssertTrue(timedCheckIn.hasPrefix("Ana's phone hasn't checked in since "))

        let staleLoc = LiveLocationDto(
            latitude: 14.6, longitude: 121.0, accuracyM: 5, altitudeM: 0, speedMPS: 0, headingDeg: 0,
            activityType: "walking", activityConfidence: "high", recordedAt: "2026-12-26T09:12:00Z"
        )
        XCTAssertTrue(SankaFormatting.unknownActivityReason(displayName: "Ana Cruz", location: staleLoc, now: now).contains("5 min ago"))
    }

    func testSharingStatusHierarchyAndLivePauseCountdownFormatting() {
        let now = SankaFormatting.parseISO("2026-12-26T10:00:00Z")!
        let futurePause = "2026-12-26T11:30:45Z"
        let expiredPause = "2026-12-26T09:55:00Z"
        func makeUser(global: Bool, until: String?) -> UserDto {
            UserDto(
                id: "u1", username: "ana", displayName: "Ana", avatarColor: "#0D9488", avatarURL: nil,
                role: "member", isActive: true, hasPassword: true, usernameChanged: false,
                globalSharingEnabled: global, sharingPausedUntil: until, createdAt: ""
            )
        }
        let groups = [
            GroupDto(id: "g1", name: "Family", icon: "people", accentColor: "#0D9488", myRole: "owner", mySharingEnabled: true, memberCount: 3, createdAt: ""),
            GroupDto(id: "g2", name: "Friends", icon: "people", accentColor: "#448AFF", myRole: "member", mySharingEnabled: false, memberCount: 2, createdAt: "")
        ]
        let allOffGroups = [
            GroupDto(id: "g1", name: "Family", icon: "people", accentColor: "#0D9488", myRole: "owner", mySharingEnabled: false, memberCount: 3, createdAt: "")
        ]

        // 1. Indefinite global pause overrides timed pause, GPS, and group switches.
        let sIndef = SharingStatusHelper.resolve(user: makeUser(global: false, until: futurePause), trackingEnabled: true, groups: groups, now: now)
        XCTAssertEqual(sIndef, .pausedIndefinitely)
        XCTAssertTrue(sIndef.isGloballyPaused)
        XCTAssertEqual(SharingStatusHelper.mapPillTitle(for: sIndef), "Paused")

        // 2. Active timed pause overrides GPS and group switches and computes exact remaining seconds.
        let sTemp = SharingStatusHelper.resolve(user: makeUser(global: true, until: futurePause), trackingEnabled: false, groups: groups, now: now)
        XCTAssertEqual(sTemp.remainingPauseSeconds, 5445)
        XCTAssertEqual(SharingStatusHelper.mapPillTitle(for: sTemp), "Paused · 1h 30m")

        // 3. Expired pause falls through to GPS off.
        let activeUser = makeUser(global: true, until: expiredPause)
        let sGpsOff = SharingStatusHelper.resolve(user: activeUser, trackingEnabled: false, groups: groups, now: now)
        XCTAssertEqual(sGpsOff, .gpsOff(enabledGroups: 1, totalGroups: 2))
        XCTAssertEqual(SharingStatusHelper.mapPillTitle(for: sGpsOff), "GPS off")

        // 4. GPS on but every group switch off -> noGroupsEnabled.
        let sNoGroups = SharingStatusHelper.resolve(user: activeUser, trackingEnabled: true, groups: allOffGroups, now: now)
        XCTAssertEqual(sNoGroups, .noGroupsEnabled(totalGroups: 1))
        XCTAssertEqual(SharingStatusHelper.mapPillTitle(for: sNoGroups), "Not shared")

        // 5. Everything enabled -> sharingLive.
        let sLive = SharingStatusHelper.resolve(user: activeUser, trackingEnabled: true, groups: groups, now: now)
        XCTAssertEqual(sLive, .sharingLive(enabledGroups: 1, totalGroups: 2))
        XCTAssertEqual(SharingStatusHelper.mapPillTitle(for: sLive), "Sharing")

        // Countdown formatters
        XCTAssertEqual(SharingStatusHelper.detailedCountdown(14400), "4h")
        XCTAssertEqual(SharingStatusHelper.detailedCountdown(14340), "3h 59m")
        XCTAssertEqual(SharingStatusHelper.detailedCountdown(3485), "58m 05s")
        XCTAssertEqual(SharingStatusHelper.detailedCountdown(42), "42s")
        XCTAssertEqual(SharingStatusHelper.compactCountdown(3485), "58m")
        XCTAssertEqual(SharingStatusHelper.compactCountdown(42), "<1m")

        // 4-tab layout excludes standalone Bubbles & Admin tabs
        XCTAssertEqual(SankaTab.consumerTabs, [.map, .groups, .inbox, .settings])
        XCTAssertEqual(SankaTab.settings.rawValue, "Me")
    }

    func testMemberSheetScrollAutoExpanderExpandsOnDownwardScrollWithoutFightingDragBack() {
        var expander = MemberSheetScrollAutoExpander(expandThreshold: 14, collapseOverscrollThreshold: -48)

        // Fresh open at .mid: fast single-callback scroll from 0 -> 24 expands immediately.
        XCTAssertEqual(expander.update(oldScrollY: 0, newScrollY: 24, isExpanded: false, isDraggingSheet: false, isUserInteracting: true), .expand)

        // Gradual scroll from 0 -> 5 -> 10 -> 15 expands once crossing threshold.
        expander.reset()
        XCTAssertEqual(expander.update(oldScrollY: 0, newScrollY: 5, isExpanded: false, isDraggingSheet: false, isUserInteracting: true), .none)
        XCTAssertEqual(expander.update(oldScrollY: 5, newScrollY: 10, isExpanded: false, isDraggingSheet: false, isUserInteracting: true), .none)
        XCTAssertEqual(expander.update(oldScrollY: 10, newScrollY: 15, isExpanded: false, isDraggingSheet: false, isUserInteracting: true), .expand)

        // While already expanded, scrolling further down never re-triggers expand; momentum overscroll at top does not collapse.
        XCTAssertEqual(expander.update(oldScrollY: 15, newScrollY: 200, isExpanded: true, isDraggingSheet: false, isUserInteracting: true), .none)
        XCTAssertEqual(expander.update(oldScrollY: -20, newScrollY: -60, isExpanded: true, isDraggingSheet: false, isUserInteracting: false), .none)

        // Pulling down past the top while actively interacting collapses back to .mid.
        XCTAssertEqual(expander.update(oldScrollY: -30, newScrollY: -52, isExpanded: true, isDraggingSheet: false, isUserInteracting: true), .collapseToMid)

        // Bounce-back from -52 -> 0 after collapsing to .mid must NOT falsely re-expand.
        expander.reset()
        XCTAssertEqual(expander.update(oldScrollY: -52, newScrollY: -20, isExpanded: false, isDraggingSheet: false, isUserInteracting: false), .none)
        XCTAssertEqual(expander.update(oldScrollY: -20, newScrollY: 0, isExpanded: false, isDraggingSheet: false, isUserInteracting: false), .none)

        // User drags sheet back down to .mid while scrolled at 240: minor jitter does not re-expand, deliberate scroll down does.
        XCTAssertEqual(expander.update(oldScrollY: 240, newScrollY: 240, isExpanded: false, isDraggingSheet: true, isUserInteracting: false), .none)
        XCTAssertEqual(expander.update(oldScrollY: 240, newScrollY: 245, isExpanded: false, isDraggingSheet: false, isUserInteracting: false), .none)
        XCTAssertEqual(expander.update(oldScrollY: 245, newScrollY: 256, isExpanded: false, isDraggingSheet: false, isUserInteracting: true), .expand)

        // Programmatic scroll (allowExpand: false, e.g. replay activeSegment tracking) must not auto-expand.
        expander.reset()
        XCTAssertEqual(expander.update(oldScrollY: 0, newScrollY: 80, isExpanded: false, isDraggingSheet: false, isUserInteracting: false, allowExpand: false), .none)
    }

    @MainActor
    func testMemberScrollAutoExpandModifierFiresOnRealScrollView() {
        var expanded = false
        let bridge = MemberSheetBridge()
        bridge.isExpanded = false
        bridge.isDraggingSheet = false
        bridge.onExpand = { expanded = true }

        let host = UIHostingController(rootView:
            ScrollView {
                VStack(spacing: 12) {
                    ForEach(0..<30, id: \.self) { idx in
                        Text("Journey \(idx)")
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                }
            }
            .modifier(MemberScrollAutoExpandModifier(
                sheetBridge: bridge,
                isReplayPlaying: false
            ))
            .frame(width: 360, height: 340)
        )

        let window: UIWindow
        if let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first {
            window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        } else {
            window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        }
        window.rootViewController = host
        window.makeKeyAndVisible()
        host.view.setNeedsLayout()
        host.view.layoutIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(0.15))

        func findScrollView(in view: UIView) -> UIScrollView? {
            if let sv = view as? UIScrollView { return sv }
            for sub in view.subviews {
                if let found = findScrollView(in: sub) { return found }
            }
            return nil
        }

        let scrollView = findScrollView(in: host.view)
        XCTAssertNotNil(scrollView, "SwiftUI ScrollView should expose a backing UIScrollView")
        scrollView?.setContentOffset(CGPoint(x: 0, y: 48), animated: false)
        scrollView?.layoutIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(0.15))

        XCTAssertTrue(expanded, "Scrolling down inside MemberScrollAutoExpandModifier must trigger onExpand on iOS")
        window.isHidden = true
    }

    @MainActor
    func testDynamicTypeTextStyleMappingPersistenceAndLargestAccessibilityLayout() {
        XCTAssertEqual(Font.sankaTextStyle(for: 10), .caption2)
        XCTAssertEqual(Font.sankaTextStyle(for: 12), .caption)
        XCTAssertEqual(Font.sankaTextStyle(for: 13), .footnote)
        XCTAssertEqual(Font.sankaTextStyle(for: 14), .subheadline)
        XCTAssertEqual(Font.sankaTextStyle(for: 15), .body)
        XCTAssertEqual(Font.sankaTextStyle(for: 16), .headline)
        XCTAssertEqual(Font.sankaTextStyle(for: 18), .title3)
        XCTAssertEqual(Font.sankaTextStyle(for: 22), .title2)
        XCTAssertEqual(Font.sankaTextStyle(for: 26), .title)
        XCTAssertEqual(Font.sankaTextStyle(for: 32), .largeTitle)

        let defaults = UserDefaults.standard
        let savedPref = defaults.object(forKey: "sanka_text_size_preference")
        let savedLegacy = defaults.object(forKey: "sanka_dynamic_type_enabled")
        defer {
            if let savedPref { defaults.set(savedPref, forKey: "sanka_text_size_preference") }
            else { defaults.removeObject(forKey: "sanka_text_size_preference") }
            if let savedLegacy { defaults.set(savedLegacy, forKey: "sanka_dynamic_type_enabled") }
            else { defaults.removeObject(forKey: "sanka_dynamic_type_enabled") }
        }
        defaults.removeObject(forKey: "sanka_text_size_preference")
        defaults.removeObject(forKey: "sanka_dynamic_type_enabled")
        let store = SessionStore(keychainService: "com.sanka.tests.dynamictype.\(UUID().uuidString)")
        XCTAssertEqual(store.textSizePreference, .system)
        XCTAssertEqual(SankaTextSizePreference.system.resolved(system: .xxxLarge), .xxxLarge)
        XCTAssertEqual(SankaTextSizePreference.compact.resolved(system: .xxxLarge), .large)
        XCTAssertEqual(SankaTextSizePreference.large.resolved(system: .large), .xxLarge)
        XCTAssertEqual(SankaTextSizePreference.extraLarge.resolved(system: .large), .accessibility2)
        store.textSizePreference = .large
        XCTAssertEqual(store.textSizePreference, .large)
        store.textSizePreference = .compact
        XCTAssertEqual(store.textSizePreference, .compact)
        store.textSizePreference = .system
        XCTAssertEqual(store.textSizePreference, .system)

        // All primary & secondary buttons should match the 48pt Change Photo reference height at default text size.
        let primaryBtn = UIHostingController(rootView:
            Button("Sign Out") {}
                .buttonStyle(SankaPrimaryButtonStyle())
                .environment(\.dynamicTypeSize, .large)
        )
        let secondaryBtn = UIHostingController(rootView:
            Button("Remove") {}
                .buttonStyle(SankaSecondaryButtonStyle())
                .environment(\.dynamicTypeSize, .large)
        )
        XCTAssertEqual(primaryBtn.sizeThatFits(in: CGSize(width: 300, height: 200)).height, SankaButtonMetrics.height, accuracy: 1.0)
        XCTAssertEqual(secondaryBtn.sizeThatFits(in: CGSize(width: 300, height: 200)).height, SankaButtonMetrics.height, accuracy: 1.0)

        // Groups (2-line subtitle) and Inbox (1-line subtitle) hero banners must render at identical height.
        let groupsBanner = UIHostingController(rootView:
            SankaRadarHeroCard(
                title: "Private Groups",
                subtitle: "Invite-only circles with independent location & device sharing controls",
                symbol: "person.3.fill",
                badge: "2 groups"
            )
            .environment(\.dynamicTypeSize, .large)
        )
        let inboxBanner = UIHostingController(rootView:
            SankaRadarHeroCard(
                title: "Inbox",
                subtitle: "Group chats, direct messages, invites and alerts",
                symbol: "bubble.left.and.bubble.right.fill",
                badge: "3 new"
            )
            .environment(\.dynamicTypeSize, .large)
        )
        let groupsH = groupsBanner.sizeThatFits(in: CGSize(width: 358, height: 300)).height
        let inboxH = inboxBanner.sizeThatFits(in: CGSize(width: 358, height: 300)).height
        XCTAssertEqual(groupsH, SankaRadarHeroCard.minBannerHeight, accuracy: 1.0)
        XCTAssertEqual(inboxH, groupsH, accuracy: 1.0, "Groups and Inbox banners must have identical height")

        // All journeys start collapsed by default; only explicit toggle or selection expands them.
        XCTAssertFalse(JourneyTimelineView.isJourneyExpanded(entryId: "journey-2026-12-27T08:00:00Z", startedAt: "2026-12-27T08:00:00Z", selectedJourneyId: nil, toggled: []))
        XCTAssertTrue(JourneyTimelineView.isJourneyExpanded(entryId: "journey-2026-12-27T08:00:00Z", startedAt: "2026-12-27T08:00:00Z", selectedJourneyId: nil, toggled: ["journey-2026-12-27T08:00:00Z"]))
        XCTAssertTrue(JourneyTimelineView.isJourneyExpanded(entryId: "journey-2026-12-27T08:00:00Z", startedAt: "2026-12-27T08:00:00Z", selectedJourneyId: "2026-12-27T08:00:00Z", toggled: []))

        // Specific "no location" reasons distinguish permission, GPS off, paused, while-using, offline, and never-opened.
        let mkMember: (Bool, DeviceStatus?) -> GroupMemberLiveDto = { visible, dev in
            GroupMemberLiveDto(
                userId: "u2", username: "ana", displayName: "Ana Cruz", avatarColor: "#448AFF",
                avatarURL: nil, role: "member", sharingVisible: visible, location: nil, device: dev
            )
        }
        let mkDev: (String, String) -> DeviceStatus = { perm, net in
            DeviceStatus(
                userId: "u2", deviceId: "d1", deviceModel: "iPhone", osName: "iOS", osVersion: "18",
                appVersion: "0.1.69", batteryLevel: 80, isCharging: false, lowPowerMode: false,
                networkType: net, locationPermission: perm, updatedAt: nil
            )
        }
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(false, nil)), "Sharing paused")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, nil), isSelf: true, selfTrackingEnabled: false), "This phone's GPS is off")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, nil), isSelf: true, selfPermissionDenied: true), "Location permission is off")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, nil), isSelf: true, selfGloballyPaused: true), "Your sharing is paused")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, nil), isSelf: true), "Waiting for GPS fix…")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, nil)), "Ana hasn't opened Sanka yet")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, mkDev("denied", "wifi"))), "Location access off on Ana's phone")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, mkDev("when_in_use", "wifi"))), "Ana only shares while app is open")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, mkDev("always", "offline"))), "Ana's phone is offline")
        XCTAssertEqual(MemberPresence.noLocationReason(member: mkMember(true, mkDev("always", "wifi"))), "Waiting for GPS from Ana's phone")

        // Verify presence & split-line views wrap and expand cleanly at the largest accessibility text size (AX5).
        let loc = LiveLocationDto(
            latitude: 14.5547, longitude: 121.0244, accuracyM: 8, altitudeM: 0,
            speedMPS: 1.4, headingDeg: 0, activityType: "walking", activityConfidence: "high",
            recordedAt: "2026-12-26T09:12:00Z",
            place: PlaceDto(name: "SM Aura Premier", kind: "mall", street: nil, area: "Taguig", city: "Taguig", distM: 10, inside: true)
        )
        let device = DeviceStatus(
            userId: "u1", deviceId: "d1", deviceModel: "iPhone 16 Pro Max", osName: "iOS", osVersion: "18.2",
            appVersion: "0.1.62", batteryLevel: 84, isCharging: false, lowPowerMode: false,
            networkType: "cellular_5g", locationPermission: "always", updatedAt: "2026-12-26T09:12:00Z"
        )
        let member = GroupMemberLiveDto(
            userId: "u1", username: "ana", displayName: "Ana Marie Cruz", avatarColor: "#0D9488", avatarURL: nil,
            role: "member", sharingVisible: true, location: loc, device: device
        )

        func measureHeight(_ size: DynamicTypeSize) -> CGFloat {
            let view = VStack(alignment: .leading, spacing: 8) {
                SplitLine {
                    Text(member.displayName).font(.sanka(.headline, weight: .semibold))
                } trailing: {
                    MemberActivityPlace(member: member, bubbles: [])
                }
                MemberDeviceLine(device: device)
            }
            .padding(12)
            .frame(width: 340, alignment: .leading)
            .environment(\.dynamicTypeSize, size)

            let host = UIHostingController(rootView: view)
            let fitted = host.sizeThatFits(in: CGSize(width: 340, height: 2000))
            return fitted.height
        }

        let defaultHeight = measureHeight(.large)
        let ax5Height = measureHeight(.accessibility5)
        XCTAssertGreaterThan(defaultHeight, 40)
        XCTAssertGreaterThan(ax5Height, defaultHeight * 1.4, "Presence layout should wrap and expand vertically at AX5 instead of clipping to single lines")
    }

    func testAppIconPresetDefaultCoralAndAlternateIconRoundTrip() {
        XCTAssertNil(SankaAppIconPreset.coral.iosAlternateIconName)
        XCTAssertEqual(SankaAppIconPreset.coral.iosAlternateIconName(for: .light), "AppIconCoralLight")
        XCTAssertEqual(SankaAppIconPreset.coral.iosAlternateIconName(for: .dark), "AppIconCoralDark")
        XCTAssertEqual(SankaAppIconPreset.from(alternateIconName: nil), .coral)
        XCTAssertEqual(SankaAppIconPreset.from(alternateIconName: "UnknownIcon"), .coral)
        for preset in SankaAppIconPreset.allCases {
            for mode in SankaAppIconAppearance.allCases {
                let alt = preset.iosAlternateIconName(for: mode)
                XCTAssertEqual(SankaAppIconPreset.from(alternateIconName: alt), preset)
                XCTAssertEqual(SankaAppIconAppearance.from(alternateIconName: alt), mode)
            }
        }

        let defaults = UserDefaults.standard
        let saved = defaults.object(forKey: "sanka_app_icon_preset")
        let savedMode = defaults.object(forKey: "sanka_app_icon_appearance")
        let savedUsers = defaults.object(forKey: "sanka_setup_wizard_users")
        let savedWiz = defaults.object(forKey: "sanka_setup_wizard_completed")
        defer {
            if let saved { defaults.set(saved, forKey: "sanka_app_icon_preset") }
            else { defaults.removeObject(forKey: "sanka_app_icon_preset") }
            if let savedMode { defaults.set(savedMode, forKey: "sanka_app_icon_appearance") }
            else { defaults.removeObject(forKey: "sanka_app_icon_appearance") }
            if let savedUsers { defaults.set(savedUsers, forKey: "sanka_setup_wizard_users") }
            else { defaults.removeObject(forKey: "sanka_setup_wizard_users") }
            if let savedWiz { defaults.set(savedWiz, forKey: "sanka_setup_wizard_completed") }
            else { defaults.removeObject(forKey: "sanka_setup_wizard_completed") }
        }
        defaults.removeObject(forKey: "sanka_app_icon_preset")
        defaults.removeObject(forKey: "sanka_app_icon_appearance")
        defaults.removeObject(forKey: "sanka_setup_wizard_users")
        defaults.removeObject(forKey: "sanka_setup_wizard_completed")
        let store = SessionStore(keychainService: "com.sanka.tests.icon.\(UUID().uuidString)")
        XCTAssertEqual(store.appIconPreset, .coral)
        XCTAssertEqual(store.appIconAppearance, .auto)
        store.appIconPreset = .green
        store.appIconAppearance = .dark
        XCTAssertEqual(store.appIconPreset, .green)
        XCTAssertEqual(store.appIconAppearance, .dark)

        // Per-account Quick Tour tracking shows tour for each new account (Google/Apple/password)
        XCTAssertFalse(store.hasCompletedSetupWizard(for: "google-user-1"))
        store.markSetupWizardCompleted(for: "google-user-1")
        XCTAssertTrue(store.hasCompletedSetupWizard(for: "google-user-1"))
        XCTAssertFalse(store.hasCompletedSetupWizard(for: "google-user-2"))
    }

    func testSubscriptionTierEntitlementsAndSelfHostedDefaultFlag() throws {
        // Default build disables self-hosted server switcher cleanly until re-enabled.
        XCTAssertFalse(SankaFeatureFlags.allowSelfHostedServer)
        XCTAssertTrue(SankaAppIconPreset.coral.isFreeIcon)
        XCTAssertTrue(SankaAppIconPreset.green.isFreeIcon)
        XCTAssertFalse(SankaAppIconPreset.blue.isFreeIcon)

        let freeJson = Data("""
        {
          "billing_enabled": true, "tier": "free", "tier_display_name": "Free",
          "is_pro": false, "is_plus": false, "is_family_pro": false,
          "history_days": 2, "friend_history_days": 1,
          "max_groups": 1, "max_bubbles": 1, "circle_max_members": 10,
          "can_replay_own": true, "can_replay_friends": false, "replay_days": 2,
          "can_battery_alerts": false, "can_driving_reports": false,
          "can_priority_sos": false, "can_custom_icons": false
        }
        """.utf8)
        let free = try JSONDecoder().decode(EntitlementsDto.self, from: freeJson)
        XCTAssertEqual(free.resolvedDisplayName, "Free")
        XCTAssertFalse(free.hasPlusOrHigher)
        XCTAssertFalse(free.effectiveCanReplayFriends)
        XCTAssertEqual(free.effectiveFriendHistoryDays, 1)

        let plusJson = Data("""
        {
          "billing_enabled": true, "tier": "pro_individual", "tier_display_name": "Sanka Plus",
          "is_pro": true, "is_plus": true, "is_family_pro": false,
          "history_days": 30, "friend_history_days": 30,
          "max_groups": 0, "max_bubbles": 5, "circle_max_members": 10,
          "can_replay_own": true, "can_replay_friends": true, "replay_days": 30,
          "can_battery_alerts": true, "can_driving_reports": false,
          "can_priority_sos": true, "can_custom_icons": true
        }
        """.utf8)
        let plus = try JSONDecoder().decode(EntitlementsDto.self, from: plusJson)
        XCTAssertEqual(plus.resolvedDisplayName, "Sanka Plus")
        XCTAssertTrue(plus.hasPlusOrHigher)
        XCTAssertFalse(plus.hasFamilyPro)
        XCTAssertEqual(plus.maxBubbles, 5)
        XCTAssertFalse(plus.effectiveCanDrivingReports)

        let proJson = Data("""
        {
          "billing_enabled": true, "tier": "pro_circle", "tier_display_name": "Sanka Pro",
          "is_pro": true, "is_plus": true, "is_family_pro": true,
          "history_days": 90, "friend_history_days": 90,
          "max_groups": 0, "max_bubbles": 0, "circle_max_members": 10,
          "can_replay_own": true, "can_replay_friends": true, "replay_days": 30,
          "can_battery_alerts": true, "can_driving_reports": true,
          "can_priority_sos": true, "can_custom_icons": true
        }
        """.utf8)
        let pro = try JSONDecoder().decode(EntitlementsDto.self, from: proJson)
        XCTAssertEqual(pro.resolvedDisplayName, "Sanka Pro")
        XCTAssertTrue(pro.hasFamilyPro)
        XCTAssertEqual(pro.circleMaxMembers, 10)
        XCTAssertTrue(pro.effectiveCanDrivingReports)
    }
}