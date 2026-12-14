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

    func testMotionSpeedFallbackClassification() {
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(0.1), "stationary")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(1.3), "walking")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(3.4), "running")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(6.2), "cycling")
        XCTAssertEqual(MotionActivityService.classifyFromSpeed(14.5), "driving")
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

        let pin = PhotoPinRenderer.renderPin(avatar: nil, displayName: "Alex Cruz", avatarColorHex: "#0D9488", activityColorHex: "#10B981", isSelf: true)
        XCTAssertEqual(Int(pin.size.width), 82)
        XCTAssertEqual(Int(pin.size.height), 86)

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
}
