import CoreLocation
import MapLibre
import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

/// Abstracts camera mutations so Coordinator camera & replay follow behavior can be unit tested deterministically.
protocol MapCameraControlling: AnyObject {
    var currentCenter: CLLocationCoordinate2D { get }
    var currentZoomLevel: Double { get }
    var currentDirection: CLLocationDirection { get }
    var viewSize: CGSize { get }
    func setCamera(
        center: CLLocationCoordinate2D,
        zoomLevel: Double,
        direction: CLLocationDirection,
        animated: Bool,
        completion: (() -> Void)?
    )
}

extension MLNMapView: MapCameraControlling {
    var currentCenter: CLLocationCoordinate2D { centerCoordinate }
    var currentZoomLevel: Double { zoomLevel }
    var currentDirection: CLLocationDirection { direction }
    var viewSize: CGSize { bounds.size }
    func setCamera(
        center: CLLocationCoordinate2D,
        zoomLevel: Double,
        direction: CLLocationDirection,
        animated: Bool,
        completion: (() -> Void)?
    ) {
        setCenter(center, zoomLevel: zoomLevel, direction: direction, animated: animated, completionHandler: completion)
    }
}

/// Passive touch timestamp observer that never consumes or delays MLNMapView gestures.
private final class MapTouchObserver: UIGestureRecognizer {
    var onTouchBegan: (() -> Void)?

    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        onTouchBegan?()
        state = .failed
    }
}

enum SankaGeoMath {
    static func geodesicCircleCoordinates(latDeg: Double, lngDeg: Double, radiusMeters: Double, vertices: Int = 64) -> [CLLocationCoordinate2D] {
        let earthR = 6_371_000.0
        let lat1 = latDeg * .pi / 180.0
        let lng1 = lngDeg * .pi / 180.0
        let dByR = radiusMeters / earthR

        var ring: [CLLocationCoordinate2D] = []
        ring.reserveCapacity(vertices + 1)
        for i in 0...vertices {
            let bearing = (2.0 * .pi * Double(i)) / Double(vertices)
            let lat2 = asin(sin(lat1) * cos(dByR) + cos(lat1) * sin(dByR) * cos(bearing))
            let lng2 = lng1 + atan2(
                sin(bearing) * sin(dByR) * cos(lat1),
                cos(dByR) - sin(lat1) * sin(lat2)
            )
            ring.append(CLLocationCoordinate2D(latitude: lat2 * 180.0 / .pi, longitude: lng2 * 180.0 / .pi))
        }
        return ring
    }

    /// Map center that places (latitude, longitude) in the middle of the area left uncovered by `insets`
    /// at the given zoom (Web Mercator with MapLibre's 512-point world tiles).
    static func centerShowing(latitude: Double, longitude: Double, zoom: Double, insets: UIEdgeInsets) -> CLLocationCoordinate2D {
        let dx = Double(insets.right - insets.left) / 2.0
        let dy = Double(insets.bottom - insets.top) / 2.0
        if abs(dx) < 0.5 && abs(dy) < 0.5 {
            return CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
        }
        let worldSize = 512.0 * pow(2.0, zoom)
        let clampedLat = max(-85.05, min(85.05, latitude)) * .pi / 180.0
        let x = (longitude + 180.0) / 360.0 * worldSize + dx
        let y = (0.5 - log(tan(.pi / 4.0 + clampedLat / 2.0)) / (2.0 * .pi)) * worldSize + dy
        let lng = x / worldSize * 360.0 - 180.0
        let lat = (2.0 * atan(exp((0.5 - y / worldSize) * 2.0 * .pi)) - .pi / 2.0) * 180.0 / .pi
        return CLLocationCoordinate2D(latitude: lat, longitude: lng)
    }

    /// Center and zoom that fit all `points` into roughly 240 points of the visible map.
    /// Frames `points`; `minZoom` keeps journeys at city level, people anywhere may need a wider view.
    static func cameraToFit(_ points: [(Double, Double)], minZoom: Double = 10) -> (latitude: Double, longitude: Double, zoom: Double) {
        guard let first = points.first else { return (0, 0, 2) }
        var minLat = first.0, maxLat = first.0, minLng = first.1, maxLng = first.1
        for p in points {
            minLat = min(minLat, p.0); maxLat = max(maxLat, p.0)
            minLng = min(minLng, p.1); maxLng = max(maxLng, p.1)
        }
        let lat = (minLat + maxLat) / 2
        let lng = (minLng + maxLng) / 2
        let cosLat = max(0.01, cos(lat * .pi / 180))
        let spanM = max((maxLat - minLat) * 111_320, (maxLng - minLng) * 111_320 * cosLat)
        if spanM < 60 { return (lat, lng, 16) }
        let zoom = log2(40_075_016 * cosLat * 240 / (512 * spanM))
        return (lat, lng, min(16.5, max(minZoom, zoom)))
    }

    /// MapLibre zoom level where a circle of `radiusMeters` (`2 * radiusMeters` diameter) fills `mapWidthPoints` horizontally.
    static func zoomForRadiusWidth(latitude: Double, radiusMeters: Double = 200.0, mapWidthPoints: Double) -> Double {
        let width = max(120.0, mapWidthPoints)
        let diameter = max(10.0, radiusMeters * 2.0)
        let cosLat = max(0.01, cos(latitude * .pi / 180.0))
        let z = log2(40_075_016.686 * cosLat * width / (512.0 * diameter))
        return min(20.0, max(2.0, z))
    }

    /// Overview camera that fits every point of a journey inside the uncovered map area (`mapSize` minus `insets` and `margin`).
    static func overviewCamera(
        _ points: [(Double, Double)],
        mapSize: CGSize,
        insets: UIEdgeInsets,
        margin: CGFloat = 40,
        maxZoom: Double = 15.6
    ) -> (center: CLLocationCoordinate2D, zoom: Double) {
        guard let first = points.first else {
            return (CLLocationCoordinate2D(latitude: 0, longitude: 0), 2)
        }
        var minLat = first.0, maxLat = first.0, minLng = first.1, maxLng = first.1
        for p in points {
            minLat = min(minLat, p.0); maxLat = max(maxLat, p.0)
            minLng = min(minLng, p.1); maxLng = max(maxLng, p.1)
        }
        func mercX(_ lng: Double) -> Double { (lng + 180.0) / 360.0 * 512.0 }
        func mercY(_ lat: Double) -> Double {
            let r = max(-85.05, min(85.05, lat)) * .pi / 180.0
            return (0.5 - log(tan(.pi / 4.0 + r / 2.0)) / (2.0 * .pi)) * 512.0
        }
        let x1 = mercX(minLng), x2 = mercX(maxLng)
        let y1 = mercY(maxLat), y2 = mercY(minLat)
        let mx = (x1 + x2) / 2.0
        let my = (y1 + y2) / 2.0
        let midLng = mx / 512.0 * 360.0 - 180.0
        let midLat = (2.0 * atan(exp((0.5 - my / 512.0) * 2.0 * .pi)) - .pi / 2.0) * 180.0 / .pi

        let availW = max(90.0, Double(mapSize.width - insets.left - insets.right - margin * 2))
        let availH = max(90.0, Double(mapSize.height - insets.top - insets.bottom - margin * 2))
        let dx = abs(x2 - x1)
        let dy = abs(y2 - y1)
        let fitZoom: Double
        if dx < 1e-7 && dy < 1e-7 {
            fitZoom = maxZoom
        } else {
            let zx = dx > 1e-7 ? log2(availW / dx) : 20.0
            let zy = dy > 1e-7 ? log2(availH / dy) : 20.0
            fitZoom = min(zx, zy)
        }
        let zoom = min(maxZoom, max(2.5, fitZoom))
        let center = centerShowing(latitude: midLat, longitude: midLng, zoom: zoom, insets: insets)
        return (center, zoom)
    }
}

extension UIColor {
    convenience init(hexString: String) {
        let cleaned = hexString.trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
        var int: UInt64 = 0
        Scanner(string: cleaned).scanHexInt64(&int)
        let r = CGFloat((int >> 16) & 0xFF) / 255.0
        let g = CGFloat((int >> 8) & 0xFF) / 255.0
        let b = CGFloat(int & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b, alpha: 1.0)
    }
}

enum PhotoPinRenderer {
    static let pinCoralRedHex = "#EA4335"

    /// Design units to points: pins are designed 86 units tall and shown 112 pt tall.
    static let pinScale: CGFloat = 112.0 / 86.0
    /// Center of the activity badge relative to the pin's anchor (bottom center), in points.
    static let badgeOffset = CGVector(dx: 23.0 * 0.70 * pinScale, dy: (45.0 + 23.0 * 0.58 - 86.0) * pinScale)
    private static let badgeRadius: CGFloat = 6.4

    private static let speedNumberFont = UIFont.systemFont(ofSize: 8.4, weight: .bold)
    private static let speedUnitFont = UIFont.systemFont(ofSize: 6.2, weight: .bold)

    /// A single PhotoPin. With `speedKmh` (the person is moving) the pin gets a "42 km/h" chip next
    /// to the badge and leaves the badge itself out: the map draws it on its own animated layer.
    /// Without `showBadge` there is neither (the replay pin draws its own).
    static func renderPin(
        avatar: UIImage?,
        displayName: String,
        avatarColorHex: String,
        activityType: String,
        isSelf: Bool = false,
        speedKmh: Int? = nil,
        showBadge: Bool = true
    ) -> UIImage {
        // Exact logo pin ratio: outerR = 23.0, spanY = 23.0 * 1.52 = 35.0 (matches logo's 1.529 ratio 1:1!)
        // Designed on an 82 x 86 pt canvas and drawn larger (112 pt tall) so pins read easily.
        // Moving pins are wider on both sides (same anchor and head position) to fit the speed chip.
        let pinScale = Self.pinScale
        let chipRight = speedKmh.map { 41.0 + 23.0 * 0.70 + speedChipWidth($0) } ?? 0
        let size = CGSize(width: max(82, (chipRight - 41.0 + 2.0) * 2), height: 86)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3.0
        format.opaque = false

        let renderer = UIGraphicsImageRenderer(size: CGSize(width: size.width * pinScale, height: size.height * pinScale), format: format)
        return renderer.image { ctx in
            let cg = ctx.cgContext
            cg.scaleBy(x: pinScale, y: pinScale)
            let cx: CGFloat = size.width / 2.0
            let cy: CGFloat = 45.0
            let outerR: CGFloat = 23.0
            let innerWhiteR: CGFloat = 18.8
            let photoR: CGFloat = 16.5
            let tipY: CGFloat = cy + outerR * 1.52 // 80.0 — exact logo silhouette, never long/pointy!

            let pinRed = UIColor(hexString: pinCoralRedHex)
            let avatarColor = UIColor(hexString: avatarColorHex)

            // 1. Floating name pill above the PhotoPin (baked into bitmap — zero glyph dependency)
            let rawLabel = isSelf ? "You" : (displayName.trimmingCharacters(in: .whitespaces).isEmpty ? "Friend" : displayName.trimmingCharacters(in: .whitespaces))
            let shortLabel = rawLabel.count > 13 ? String(rawLabel.prefix(12)) + "…" : rawLabel
            let labelAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 9.5, weight: .bold),
                .foregroundColor: UIColor.white
            ]
            let labelSize = shortLabel.size(withAttributes: labelAttrs)
            let pillW = max(30.0, min(76.0, labelSize.width + 12.0))
            let pillH: CGFloat = 15.5
            let pillRect = CGRect(x: cx - pillW / 2.0, y: 2.5, width: pillW, height: pillH)

            let pillPath = UIBezierPath(roundedRect: pillRect, cornerRadius: 7.5)
            (isSelf ? pinRed.withAlphaComponent(0.95) : UIColor(hexString: "#21252B").withAlphaComponent(0.94)).setFill()
            pillPath.fill()
            UIColor.white.withAlphaComponent(isSelf ? 0.55 : 0.35).setStroke()
            pillPath.lineWidth = 1.0
            pillPath.stroke()

            let labelOrigin = CGPoint(x: pillRect.midX - labelSize.width / 2.0, y: pillRect.midY - labelSize.height / 2.0)
            shortLabel.draw(at: labelOrigin, withAttributes: labelAttrs)

            // 2. Soft ground shadow under pin tip
            cg.saveGState()
            cg.setFillColor(pinRed.withAlphaComponent(0.28).cgColor)
            cg.fillEllipse(in: CGRect(x: cx - 10, y: tipY - 2.0, width: 20, height: 5.5))
            cg.restoreGState()

            // 3. Exact logo-proportioned Coral-Red (#EA4335) pin body
            let outerPath = makeIconPinPath(cx: cx, cy: cy, radius: outerR, tipY: tipY)
            pinRed.setFill()
            outerPath.fill()

            // 4. Crisp white circular ring framing the photo inside the red pin head
            let whiteRing = UIBezierPath(ovalIn: CGRect(x: cx - innerWhiteR, y: cy - innerWhiteR, width: innerWhiteR * 2, height: innerWhiteR * 2))
            UIColor.white.setFill()
            whiteRing.fill()

            // 5. Circular-clipped profile photo OR initials fallback
            let photoRect = CGRect(x: cx - photoR, y: cy - photoR, width: photoR * 2, height: photoR * 2)
            cg.saveGState()
            UIBezierPath(ovalIn: photoRect).addClip()
            if let avatar {
                let side = min(avatar.size.width, avatar.size.height)
                let scale = photoRect.width / max(1, side)
                let drawW = avatar.size.width * scale
                let drawH = avatar.size.height * scale
                let drawRect = CGRect(
                    x: photoRect.midX - drawW / 2.0,
                    y: photoRect.midY - drawH / 2.0,
                    width: drawW,
                    height: drawH
                )
                avatar.draw(in: drawRect)
            } else {
                avatarColor.setFill()
                cg.fill(photoRect)

                let initials = displayName
                    .split(separator: " ")
                    .prefix(2)
                    .compactMap { $0.first.map { String($0).uppercased() } }
                    .joined()
                let text = initials.isEmpty ? "?" : initials
                let attrs: [NSAttributedString.Key: Any] = [
                    .font: UIFont.systemFont(ofSize: 13.0, weight: .bold),
                    .foregroundColor: UIColor.white
                ]
                let textSize = text.size(withAttributes: attrs)
                let textPoint = CGPoint(x: cx - textSize.width / 2.0, y: cy - textSize.height / 2.0)
                text.draw(at: textPoint, withAttributes: attrs)
            }
            cg.restoreGState()

            // 6. Activity badge (walk / run / drive / stop glyph) on the bottom-right rim of the pin head,
            //    or, while moving, a speed chip that the separately drawn animated badge sits on.
            let badgeCenter = CGPoint(x: cx + outerR * 0.70, y: cy + outerR * 0.58)
            if let speedKmh {
                drawSpeedChip(cg, badgeCenter: badgeCenter, speedKmh: speedKmh)
            } else if showBadge {
                drawActivityBadge(at: badgeCenter, radius: badgeRadius, activityType: activityType)
            }
        }
    }

    /// Width of the speed chip from the badge center to its right end, in design units.
    private static func speedChipWidth(_ speedKmh: Int) -> CGFloat {
        let number = "\(speedKmh)".size(withAttributes: [.font: speedNumberFont]).width
        let unit = " km/h".size(withAttributes: [.font: speedUnitFont]).width
        return badgeRadius + 1.5 + 1.8 + number + unit + 4.2
    }

    /// Dark "42 km/h" capsule starting under the badge and running to the right.
    private static func drawSpeedChip(_ cg: CGContext, badgeCenter: CGPoint, speedKmh: Int) {
        let h: CGFloat = 11.6
        let rect = CGRect(x: badgeCenter.x, y: badgeCenter.y - h / 2, width: speedChipWidth(speedKmh), height: h)
        let chip = UIBezierPath(roundedRect: rect, cornerRadius: h / 2)
        cg.saveGState()
        cg.setShadow(offset: CGSize(width: 0, height: 1), blur: 2, color: UIColor(red: 0.06, green: 0.07, blue: 0.10, alpha: 0.3).cgColor)
        UIColor(hexString: "#21252B").withAlphaComponent(0.94).setFill()
        chip.fill()
        cg.restoreGState()
        UIColor.white.withAlphaComponent(0.43).setStroke()
        chip.lineWidth = 0.7
        chip.stroke()
        let numberText = "\(speedKmh)"
        let numberAttrs: [NSAttributedString.Key: Any] = [.font: speedNumberFont, .foregroundColor: UIColor.white]
        let unitAttrs: [NSAttributedString.Key: Any] = [.font: speedUnitFont, .foregroundColor: UIColor.white.withAlphaComponent(0.84)]
        let numberSize = numberText.size(withAttributes: numberAttrs)
        let x = badgeCenter.x + badgeRadius + 1.5 + 1.8
        numberText.draw(at: CGPoint(x: x, y: rect.midY - numberSize.height / 2), withAttributes: numberAttrs)
        // Line the unit up with the number's baseline.
        let baselineShift = speedNumberFont.ascender - speedUnitFont.ascender
        " km/h".draw(at: CGPoint(x: x + numberSize.width, y: rect.midY - numberSize.height / 2 + baselineShift), withAttributes: unitAttrs)
    }

    /// Just the activity badge, drawn on its own map layer so it can bob and pulse while the person
    /// moves. Same scale as the PhotoPin, so it lines up with the pin.
    static func renderActivityBadge(_ activityType: String) -> UIImage {
        let half = badgeRadius + 1.5 + 0.5
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3.0
        format.opaque = false
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: half * 2 * pinScale, height: half * 2 * pinScale), format: format)
        return renderer.image { ctx in
            ctx.cgContext.scaleBy(x: pinScale, y: pinScale)
            drawActivityBadge(at: CGPoint(x: half, y: half), radius: badgeRadius, activityType: activityType)
        }
    }

    /// One person in a "together" pin.
    struct TogetherMember {
        let avatar: UIImage?
        let label: String
        let displayName: String
        let avatarColorHex: String
        let activityType: String
    }

    /// Pin for people who are together: the first two photos overlap inside one wide coral pin,
    /// each with its activity badge, and "+N" counts anyone else at the same spot.
    static func renderTogetherPin(members: [TogetherMember], containsSelf: Bool, speedKmh: Int? = nil) -> UIImage {
        let pinScale: CGFloat = 112.0 / 86.0
        let size = CGSize(width: 114, height: 86)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3.0
        format.opaque = false

        let renderer = UIGraphicsImageRenderer(size: CGSize(width: size.width * pinScale, height: size.height * pinScale), format: format)
        return renderer.image { ctx in
            let cg = ctx.cgContext
            cg.scaleBy(x: pinScale, y: pinScale)
            let cx = size.width / 2
            let cy: CGFloat = 46.2
            let headR: CGFloat = 20.3
            let ringR: CGFloat = 17.0
            let photoR: CGFloat = 15.0
            let spread: CGFloat = 13.4
            let tipY = cy + headR * 1.52
            let shown = Array(members.prefix(2))
            let extra = members.count - shown.count
            let pinRed = UIColor(hexString: pinCoralRedHex)

            // Name label: "Ana & Ben", "You & Ana +2", or "You & Ana · 42 km/h" while they travel together
            var names = shown.map(\.label).joined(separator: " & ") + (extra > 0 ? " +\(extra)" : "")
            let speedText = speedKmh.map { " · \($0) km/h" } ?? ""
            let labelAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 9.3, weight: .bold),
                .foregroundColor: UIColor.white
            ]
            while (names + speedText).size(withAttributes: labelAttrs).width > size.width - 16, names.count > 4 {
                names = String(names.dropLast(2)) + "…"
            }
            let label = names + speedText
            let labelSize = label.size(withAttributes: labelAttrs)
            let pillW = max(36, labelSize.width + 12)
            let pillRect = CGRect(x: cx - pillW / 2, y: 3.2, width: pillW, height: 14.6)
            let pill = UIBezierPath(roundedRect: pillRect, cornerRadius: 6.5)
            cg.saveGState()
            cg.setShadow(offset: CGSize(width: 0, height: 1.2), blur: 2.4, color: UIColor(red: 0.06, green: 0.07, blue: 0.10, alpha: 0.32).cgColor)
            (containsSelf ? pinRed.withAlphaComponent(0.95) : UIColor(hexString: "#21252B").withAlphaComponent(0.94)).setFill()
            pill.fill()
            cg.restoreGState()
            UIColor.white.withAlphaComponent(0.47).setStroke()
            pill.lineWidth = 0.9
            pill.stroke()
            label.draw(at: CGPoint(x: pillRect.midX - labelSize.width / 2, y: pillRect.midY - labelSize.height / 2), withAttributes: labelAttrs)

            // Soft glow so the pair reads as one group, then the ground shadow
            let capsuleRect = CGRect(x: cx - spread - headR, y: cy - headR, width: (spread + headR) * 2, height: headR * 2)
            let capsule = UIBezierPath(roundedRect: capsuleRect, cornerRadius: headR)
            cg.saveGState()
            cg.setShadow(offset: .zero, blur: 4.5, color: pinRed.withAlphaComponent(0.45).cgColor)
            pinRed.setFill()
            capsule.fill()
            cg.restoreGState()
            cg.saveGState()
            cg.setFillColor(pinRed.withAlphaComponent(0.28).cgColor)
            cg.fillEllipse(in: CGRect(x: cx - 10.5, y: tipY - 2.0, width: 21, height: 5.5))
            cg.restoreGState()

            // Coral body: a capsule around both heads with the logo-style tip under the middle
            pinRed.setFill()
            capsule.fill()
            makeIconPinPath(cx: cx, cy: cy, radius: headR * 0.92, tipY: tipY).fill()

            // Right person first so the left one overlaps it, like two people side by side.
            for (i, m) in shown.enumerated().reversed() {
                let px = shown.count == 1 ? cx : (i == 0 ? cx - spread : cx + spread)
                UIColor.white.setFill()
                UIBezierPath(ovalIn: CGRect(x: px - ringR, y: cy - ringR, width: ringR * 2, height: ringR * 2)).fill()
                drawAvatarCircle(cg, avatar: m.avatar, displayName: m.displayName, colorHex: m.avatarColorHex, center: CGPoint(x: px, y: cy), radius: photoR)
            }
            for (i, m) in shown.enumerated() {
                let px = i == 0 ? cx - spread - ringR * 0.62 : cx + spread + ringR * 0.62
                drawActivityBadge(at: CGPoint(x: px, y: cy + ringR * 0.72), radius: 5.3, activityType: m.activityType)
            }

            if extra > 0 {
                let bc = CGPoint(x: capsuleRect.maxX - 2.4, y: capsuleRect.minY + 2.4)
                UIColor.white.setFill()
                UIBezierPath(ovalIn: CGRect(x: bc.x - 8.1, y: bc.y - 8.1, width: 16.2, height: 16.2)).fill()
                UIColor(hexString: "#21252B").setFill()
                UIBezierPath(ovalIn: CGRect(x: bc.x - 6.7, y: bc.y - 6.7, width: 13.4, height: 13.4)).fill()
                let plus = "+\(extra)"
                let plusAttrs: [NSAttributedString.Key: Any] = [
                    .font: UIFont.systemFont(ofSize: extra > 9 ? 6.1 : 7.3, weight: .bold),
                    .foregroundColor: UIColor.white
                ]
                let ps = plus.size(withAttributes: plusAttrs)
                plus.draw(at: CGPoint(x: bc.x - ps.width / 2, y: bc.y - ps.height / 2), withAttributes: plusAttrs)
            }
        }
    }

    private static func drawAvatarCircle(_ cg: CGContext, avatar: UIImage?, displayName: String, colorHex: String, center: CGPoint, radius r: CGFloat) {
        let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
        cg.saveGState()
        UIBezierPath(ovalIn: rect).addClip()
        if let avatar {
            let side = min(avatar.size.width, avatar.size.height)
            let scale = rect.width / max(1, side)
            let w = avatar.size.width * scale, h = avatar.size.height * scale
            avatar.draw(in: CGRect(x: rect.midX - w / 2, y: rect.midY - h / 2, width: w, height: h))
        } else {
            UIColor(hexString: colorHex).setFill()
            cg.fill(rect)
            let initials = displayName.split(separator: " ").prefix(2).compactMap { $0.first.map { String($0).uppercased() } }.joined()
            let text = initials.isEmpty ? "?" : initials
            let attrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: r * 0.8, weight: .bold),
                .foregroundColor: UIColor.white
            ]
            let ts = text.size(withAttributes: attrs)
            text.draw(at: CGPoint(x: center.x - ts.width / 2, y: center.y - ts.height / 2), withAttributes: attrs)
        }
        cg.restoreGState()
    }

    /// White-ringed activity-colored disc with the activity's glyph, readable without color.
    /// Unknown activity omits the badge rather than showing a confusing bare "?".
    private static func drawActivityBadge(at center: CGPoint, radius r: CGFloat, activityType: String) {
        guard activityType != "unknown" else { return }
        UIColor.white.setFill()
        UIBezierPath(ovalIn: CGRect(x: center.x - r - 1.5, y: center.y - r - 1.5, width: (r + 1.5) * 2, height: (r + 1.5) * 2)).fill()
        UIColor(hexString: SankaColors.activityHex(activityType)).setFill()
        UIBezierPath(ovalIn: CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)).fill()
        let cfg = UIImage.SymbolConfiguration(pointSize: r * 1.1, weight: .bold)
        guard let sym = UIImage(systemName: SankaColors.activityGlyph(activityType), withConfiguration: cfg)?
            .withTintColor(.white, renderingMode: .alwaysOriginal) else { return }
        let fit = min(1, (r * 1.25) / max(sym.size.width, sym.size.height))
        let w = sym.size.width * fit, h = sym.size.height * fit
        sym.draw(in: CGRect(x: center.x - w / 2, y: center.y - h / 2, width: w, height: h))
    }

    /// Exact 1:1 Bezier geometry of the Sanka app icon pin (r=242, tip span=370 -> 1.52x).
    private static func makeIconPinPath(cx: CGFloat, cy: CGFloat, radius r: CGFloat, tipY: CGFloat) -> UIBezierPath {
        let k = 0.55228475 * r
        let topY = cy - r
        let spanY = tipY - cy
        let tipHalfW = max(1.6, r * 0.055)
        let tipShoulderY = tipY - max(1.2, r * 0.045)

        let path = UIBezierPath()
        path.move(to: CGPoint(x: cx, y: topY))
        // Top -> Left quarter circle
        path.addCurve(
            to: CGPoint(x: cx - r, y: cy),
            controlPoint1: CGPoint(x: cx - k, y: topY),
            controlPoint2: CGPoint(x: cx - r, y: cy - k)
        )
        // Left -> Rounded tip shoulder (exact logo Bezier proportions: 0.41*spanY, 0.82*spanY)
        path.addCurve(
            to: CGPoint(x: cx - tipHalfW, y: tipShoulderY),
            controlPoint1: CGPoint(x: cx - r, y: cy + spanY * 0.41),
            controlPoint2: CGPoint(x: cx - r * 0.39, y: cy + spanY * 0.82)
        )
        // Smooth rounded tip
        path.addQuadCurve(
            to: CGPoint(x: cx + tipHalfW, y: tipShoulderY),
            controlPoint: CGPoint(x: cx, y: tipY + 0.6)
        )
        // Tip shoulder -> Right
        path.addCurve(
            to: CGPoint(x: cx + r, y: cy),
            controlPoint1: CGPoint(x: cx + r * 0.39, y: cy + spanY * 0.82),
            controlPoint2: CGPoint(x: cx + r, y: cy + spanY * 0.41)
        )
        // Right -> Top quarter circle
        path.addCurve(
            to: CGPoint(x: cx, y: topY),
            controlPoint1: CGPoint(x: cx + r, y: cy - k),
            controlPoint2: CGPoint(x: cx + k, y: topY)
        )
        path.close()
        return path
    }

    /// Renders a crisp circular Bubble Map Space center icon badge (using native SF Symbols)
    /// plus a compact name pill underneath — zero MapLibre glyph dependency.
    static func renderBubbleBadge(iconName: String, name: String, colorHex: String) -> UIImage {
        let size = CGSize(width: 72, height: 48)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3.0
        format.opaque = false

        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        return renderer.image { ctx in
            let cg = ctx.cgContext
            let cx: CGFloat = size.width / 2.0
            let cy: CGFloat = 15.5
            let r: CGFloat = 12.5
            let fillColor = UIColor(hexString: colorHex)

            // Soft shadow
            cg.saveGState()
            cg.setFillColor(UIColor.black.withAlphaComponent(0.24).cgColor)
            cg.fillEllipse(in: CGRect(x: cx - r, y: cy - r + 1.5, width: r * 2, height: r * 2))
            cg.restoreGState()

            // Colored circle + white rim
            let circleRect = CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2)
            let circle = UIBezierPath(ovalIn: circleRect)
            fillColor.setFill()
            circle.fill()
            UIColor.white.setStroke()
            circle.lineWidth = 2.0
            circle.stroke()

            // Crisp white SF Symbol centered inside badge
            let symName = SankaIconCatalog.bubbleSymbol(iconName)
            let cfg = UIImage.SymbolConfiguration(pointSize: 11.5, weight: .bold)
            if let sym = UIImage(systemName: symName, withConfiguration: cfg)?.withTintColor(.white, renderingMode: .alwaysOriginal) {
                let sSize = sym.size
                sym.draw(in: CGRect(x: cx - sSize.width / 2.0, y: cy - sSize.height / 2.0, width: sSize.width, height: sSize.height))
            }

            // Frosted name pill below badge
            let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
            let short = trimmed.isEmpty ? "Bubble" : (trimmed.count > 12 ? String(trimmed.prefix(11)) + "…" : trimmed)
            let attrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 8.5, weight: .bold),
                .foregroundColor: UIColor.white
            ]
            let tSize = short.size(withAttributes: attrs)
            let pw = max(26.0, min(size.width - 4.0, tSize.width + 10.0))
            let ph: CGFloat = 13.5
            let pillRect = CGRect(x: cx - pw / 2.0, y: 31.5, width: pw, height: ph)
            let pillPath = UIBezierPath(roundedRect: pillRect, cornerRadius: 6.5)
            UIColor(hexString: "#21252B").withAlphaComponent(0.90).setFill()
            pillPath.fill()
            UIColor.white.withAlphaComponent(0.40).setStroke()
            pillPath.lineWidth = 0.8
            pillPath.stroke()
            short.draw(at: CGPoint(x: pillRect.midX - tSize.width / 2.0, y: pillRect.midY - tSize.height / 2.0), withAttributes: attrs)
        }
    }
}

struct MapLibreView: UIViewRepresentable {
    var serverURL: String = ""
    var currentUserId: String? = nil
    let members: [GroupMemberLiveDto]
    let bubbles: [BubbleDto]
    let showBubbles: Bool
    let historySegments: [ActivitySegmentDto]
    let bubbleDraft: BubbleDraft?
    let cameraTarget: CameraTarget?
    let isDark: Bool
    var onCameraIdleCenter: ((Double, Double) -> Void)? = nil
    /// Screen areas covered by floating UI; camera moves center targets inside the remaining visible map.
    var cameraInsets: UIEdgeInsets = .zero
    var attributionMargins: CGPoint? = nil
    var onMemberTap: ((String) -> Void)? = nil
    /// Called with (lat, lng) when the user taps an empty spot on the map.
    var onMapTap: ((Double, Double) -> Void)? = nil
    /// Called with (lat, lng) when the user long-presses an empty spot on the map (to create a place alert).
    var onMapLongPress: ((Double, Double) -> Void)? = nil
    /// Called with (lat, lng, screenPointInMapView) on long-press so callers can anchor a menu where the finger pressed.
    var onMapLongPressAt: ((Double, Double, CGPoint) -> Void)? = nil
    /// Draw the bubble circles (the center icons always show while bubbles are on).
    var showBubbleRadius: Bool = true
    /// Indexes of history segments to draw, highlighted (a selected journey); the rest stays hidden.
    var highlightedSegments: Set<Int>? = nil
    var replay: JourneyReplayController? = nil
    /// Whose journey is replayed: the moving marker is their PhotoPin.
    var replayMember: GroupMemberLiveDto? = nil
    /// Told about every camera change (for views over the map).
    var viewport: MapViewportModel? = nil
    /// Called with true when the user starts moving the map by hand, false once it settles.
    var onUserMoving: ((Bool) -> Void)? = nil

    private static let lightStyleURL = URL(string: "https://tiles.openfreemap.org/styles/liberty")!
    private static let darkStyleURL = URL(string: "https://tiles.openfreemap.org/styles/fiord")!

    func makeCoordinator() -> Coordinator {
        Coordinator(onCameraIdleCenter: onCameraIdleCenter)
    }

    func makeUIView(context: Context) -> MLNMapView {
        let mapView = MLNMapView(frame: .zero, styleURL: isDark ? Self.darkStyleURL : Self.lightStyleURL)
        mapView.delegate = context.coordinator
        mapView.compassView.isHidden = true
        mapView.logoView.isHidden = true
        if let margins = attributionMargins {
            mapView.attributionButtonPosition = .topLeft
            mapView.attributionButtonMargins = margins
        }
        mapView.setCenter(CLLocationCoordinate2D(latitude: 14.5995, longitude: 120.9842), zoomLevel: 12, animated: false)
        context.coordinator.lastDark = isDark
        context.coordinator.mapView = mapView
        viewport?.mapView = mapView
        // Views over the map: pins while they merge or split, then the journey replay marker.
        context.coordinator.pins.attach(to: mapView)
        context.coordinator.attachReplayMarker(to: mapView)

        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleMapTap(_:)))
        for recognizer in mapView.gestureRecognizers ?? [] where recognizer is UITapGestureRecognizer {
            tap.require(toFail: recognizer)
        }
        context.coordinator.singleTapRecognizer = tap
        mapView.addGestureRecognizer(tap)

        let longPress = UILongPressGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleMapLongPress(_:)))
        longPress.minimumPressDuration = 0.5
        longPress.allowableMovement = 14
        longPress.delegate = context.coordinator
        context.coordinator.longPressRecognizer = longPress
        mapView.addGestureRecognizer(longPress)

        let touchObserver = MapTouchObserver(target: nil, action: nil)
        touchObserver.delegate = context.coordinator
        touchObserver.onTouchBegan = { [weak coordinator = context.coordinator] in
            coordinator?.lastMapTouchAt = CACurrentMediaTime()
        }
        context.coordinator.touchObserver = touchObserver
        mapView.addGestureRecognizer(touchObserver)
        return mapView
    }

    func updateUIView(_ mapView: MLNMapView, context: Context) {
        context.coordinator.onCameraIdleCenter = onCameraIdleCenter
        context.coordinator.onMemberTap = onMemberTap
        context.coordinator.onMapTap = onMapTap
        context.coordinator.onMapLongPress = onMapLongPress
        context.coordinator.onMapLongPressAt = onMapLongPressAt
        context.coordinator.cameraInsets = cameraInsets
        context.coordinator.historySegments = historySegments
        context.coordinator.replay = replay
        context.coordinator.viewport = viewport
        context.coordinator.onUserMoving = onUserMoving
        if viewport?.mapView !== mapView { viewport?.mapView = mapView }
        if let replay {
            replay.frameSink = { [weak coordinator = context.coordinator, weak mapView] frame in
                guard let coordinator, coordinator.styleLoaded, let mapView, let style = mapView.style else { return }
                coordinator.applyReplay(frame, style: style, mapView: mapView)
            }
            replay.cameraSink = { [weak coordinator = context.coordinator, weak mapView] command, track in
                guard let coordinator, let mapView else { return }
                coordinator.applyReplayCamera(command: command, track: track, driver: mapView)
            }
        }

        applyReplayMember(context.coordinator)

        if context.coordinator.lastDark != isDark {
            context.coordinator.lastDark = isDark
            context.coordinator.styleLoaded = false
            context.coordinator.layersInstalled = false
            context.coordinator.registeredPins.removeAll()
            context.coordinator.pins.reset()
            context.coordinator.memberSignature = nil
            mapView.styleURL = isDark ? Self.darkStyleURL : Self.lightStyleURL
        }

        context.coordinator.pendingUpdate = { style in
            self.applyData(to: style, coordinator: context.coordinator)
        }
        if context.coordinator.styleLoaded, let style = mapView.style {
            applyData(to: style, coordinator: context.coordinator)
        }

        context.coordinator.applyCameraTarget(cameraTarget, driver: mapView)
    }

    /// The replay marker shows the replayed person's PhotoPin (their photo once it has loaded).
    private func applyReplayMember(_ coordinator: Coordinator) {
        let selfId = currentUserId
        let sig = replayMember.map { "\($0.userId)|\($0.displayName)|\($0.avatarColor)|\($0.avatarURL ?? "")|\(serverURL)|\(selfId ?? "")" }
        guard sig != coordinator.replayPinSignature else { return }
        coordinator.replayPinSignature = sig
        guard let m = replayMember else {
            coordinator.setReplayPin(nil)
            return
        }
        func render(_ photo: UIImage?) -> UIImage {
            PhotoPinRenderer.renderPin(avatar: photo, displayName: m.displayName, avatarColorHex: m.avatarColor,
                                       activityType: "stationary", isSelf: m.userId == selfId, showBadge: false)
        }
        let url = AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: m.avatarURL)
        let cached = AvatarImageCache.shared.cachedImage(for: url)
        coordinator.setReplayPin(render(cached))
        if let url, cached == nil {
            Task { [weak coordinator] in
                guard let photo = await AvatarImageCache.shared.loadImage(from: url),
                      let coordinator, coordinator.replayPinSignature == sig else { return }
                coordinator.setReplayPin(render(photo))
            }
        }
    }

    private func applyData(to style: MLNStyle, coordinator: Coordinator) {
        ensureLayers(style, coordinator: coordinator)
        // SwiftUI calls this on nearly every change (each location fix, each member refresh), so
        // bubbles and paths are only rebuilt when they changed: a month of paths takes a while.
        let bubbleSig = Self.bubbleSignature(bubbles, show: showBubbles, radius: showBubbleRadius)
        if bubbleSig != coordinator.bubbleSignature {
            coordinator.bubbleSignature = bubbleSig
            applyBubbles(to: style, coordinator: coordinator)
        }
        let draft = bubbleDraft?.active == true ? bubbleDraft : nil
        if draft != coordinator.drawnDraft || !coordinator.draftDrawn {
            coordinator.drawnDraft = draft
            coordinator.draftDrawn = true
            applyDraft(draft, to: style)
        }
        let historySig = Self.historySignature(historySegments, highlighted: highlightedSegments)
        let historyChanged = historySig != coordinator.historySignature
        if historyChanged {
            coordinator.historySignature = historySig
            applyPaths(to: style, coordinator: coordinator)
        }
        applyMembers(to: style, coordinator: coordinator)
        // Keep an active journey replay drawn after the paths were redrawn.
        if historyChanged, let mapView = coordinator.mapView {
            coordinator.applyReplay(replay?.currentFrame, style: style, mapView: mapView)
        }
    }

    /// Bubble circles (optional) and their center icon badges.
    private func applyBubbles(to style: MLNStyle, coordinator: Coordinator) {
        var bubbleShapes: [MLNPolygonFeature] = []
        var bubbleIconPts: [MLNPointFeature] = []
        if showBubbles {
            for b in bubbles where b.isActive {
                if showBubbleRadius {
                    var coords = SankaGeoMath.geodesicCircleCoordinates(latDeg: b.centerLat, lngDeg: b.centerLng, radiusMeters: b.radiusM)
                    let poly = MLNPolygonFeature(coordinates: &coords, count: UInt(coords.count))
                    poly.attributes = ["name": b.name]
                    bubbleShapes.append(poly)
                }

                let badgeId = "sanka-bub-\(b.id)-\(b.icon)-\(b.color)-\(b.name.hashValue)"
                if !coordinator.registeredPins.contains(badgeId) {
                    let img = PhotoPinRenderer.renderBubbleBadge(iconName: b.icon, name: b.name, colorHex: b.color)
                    style.setImage(img, forName: badgeId)
                    coordinator.registeredPins.insert(badgeId)
                }
                let pt = MLNPointFeature()
                pt.coordinate = CLLocationCoordinate2D(latitude: b.centerLat, longitude: b.centerLng)
                pt.attributes = ["bubble_icon": badgeId]
                bubbleIconPts.append(pt)
            }
        }
        (style.source(withIdentifier: "sanka-bubbles-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: bubbleShapes)
        (style.source(withIdentifier: "sanka-bubble-icons-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: bubbleIconPts)
    }

    /// The bubble being placed or edited.
    private func applyDraft(_ draft: BubbleDraft?, to style: MLNStyle) {
        var draftShapes: [MLNPolygonFeature] = []
        if let draft {
            var coords = SankaGeoMath.geodesicCircleCoordinates(latDeg: draft.centerLat, lngDeg: draft.centerLng, radiusMeters: draft.radiusM)
            let poly = MLNPolygonFeature(coordinates: &coords, count: UInt(coords.count))
            draftShapes.append(poly)
            let draftColor = UIColor(hexString: draft.color)
            (style.layer(withIdentifier: "sanka-draft-fill") as? MLNFillStyleLayer)?.fillColor = NSExpression(forConstantValue: draftColor)
            (style.layer(withIdentifier: "sanka-draft-stroke") as? MLNLineStyleLayer)?.lineColor = NSExpression(forConstantValue: draftColor)
        }
        (style.source(withIdentifier: "sanka-draft-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: draftShapes)
    }

    /// Walk / run / drive paths + stops. With `highlightedSegments` set, only those are drawn (glowing).
    private func applyPaths(to style: MLNStyle, coordinator: Coordinator) {
        if let highlighted = highlightedSegments, highlighted.isEmpty {
            // Opening a member's overview draws no routes until a journey is picked — skip smoothing 30 days of GPS points.
            (style.source(withIdentifier: "sanka-dim-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: [])
            (style.source(withIdentifier: "sanka-glow-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: [])
            (style.source(withIdentifier: "sanka-walk-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: [])
            (style.source(withIdentifier: "sanka-drive-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: [])
            (style.source(withIdentifier: "sanka-other-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: [])
            (style.source(withIdentifier: "sanka-stops-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: [])
            return
        }

        // Smooth each visible segment lazily once per history instead of eagerly smoothing every segment in 30 days.
        let linesKey = Self.historySignature(historySegments, highlighted: nil)
        if coordinator.smoothedKey != linesKey {
            coordinator.smoothedKey = linesKey
            coordinator.smoothedLines.removeAll(keepingCapacity: true)
        }
        var walkLines: [MLNPolylineFeature] = []
        var driveLines: [MLNPolylineFeature] = []
        var runLines: [MLNPolylineFeature] = []
        var glowLines: [MLNPolylineFeature] = []
        var stopPts: [MLNPointFeature] = []

        for (i, seg) in historySegments.enumerated() {
            if let highlighted = highlightedSegments, !highlighted.contains(i) { continue }
            if seg.isStop {
                let pt = MLNPointFeature()
                pt.coordinate = CLLocationCoordinate2D(latitude: seg.centerLat, longitude: seg.centerLng)
                stopPts.append(pt)
                continue
            }
            guard seg.points.count >= 2 else { continue }
            var coords: [CLLocationCoordinate2D]
            if let cached = coordinator.smoothedLines[i] {
                coords = cached
            } else {
                coords = PathSmoothing.smooth(seg.points.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) })
                coordinator.smoothedLines[i] = coords
            }
            if highlightedSegments != nil {
                glowLines.append(MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count)))
            }
            let line = MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count))
            switch SankaColors.activityBucket(seg.activityType) {
            case "driving": driveLines.append(line)
            case "running": runLines.append(line)
            default: walkLines.append(line)
            }
        }
        (style.source(withIdentifier: "sanka-dim-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: [])
        (style.source(withIdentifier: "sanka-glow-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: glowLines)
        (style.source(withIdentifier: "sanka-walk-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: walkLines)
        (style.source(withIdentifier: "sanka-drive-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: driveLines)
        (style.source(withIdentifier: "sanka-other-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: runLines)
        (style.source(withIdentifier: "sanka-stops-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: stopPts)
    }

    /// Live members: PhotoPins merge where they'd touch on screen (zooming merges and splits them).
    private func applyMembers(to style: MLNStyle, coordinator: Coordinator) {
        if let mapView = coordinator.mapView {
            let signature = Self.memberSignature(members, serverURL: serverURL, selfId: currentUserId)
            if signature != coordinator.memberSignature {
                coordinator.memberSignature = signature
                let missing = coordinator.pins.update(mapView: mapView, style: style, members: members, serverURL: serverURL, selfId: currentUserId)
                if !missing.isEmpty {
                    let capturedMembers = members
                    let capturedServerURL = serverURL
                    let capturedSelfId = currentUserId
                    Task { [weak coordinator, weak mapView, weak style] in
                        var loadedAny = false
                        for url in Set(missing) {
                            if await AvatarImageCache.shared.loadImage(from: url) != nil { loadedAny = true }
                        }
                        guard loadedAny, let coordinator, let mapView, let style else { return }
                        _ = coordinator.pins.update(mapView: mapView, style: style, members: capturedMembers, serverURL: capturedServerURL, selfId: capturedSelfId)
                    }
                }
            }
        }
    }

    private static func bubbleSignature(_ bubbles: [BubbleDto], show: Bool, radius: Bool) -> Int {
        var h = Hasher()
        h.combine(show)
        h.combine(radius)
        for b in bubbles {
            h.combine(b.id)
            h.combine(b.isActive)
            h.combine(b.centerLat)
            h.combine(b.centerLng)
            h.combine(b.radiusM)
            h.combine(b.icon)
            h.combine(b.color)
            h.combine(b.name)
        }
        return h.finalize()
    }

    private static func historySignature(_ segments: [ActivitySegmentDto], highlighted: Set<Int>?) -> Int {
        if let highlighted, highlighted.isEmpty { return 0 }
        var h = Hasher()
        h.combine(segments.count)
        for s in segments {
            h.combine(s.startedAt)
            h.combine(s.points.count)
        }
        h.combine(highlighted.map { $0.sorted() })
        return h.finalize()
    }

    /// What the pins show; SwiftUI calls updateUIView often, so pins only rebuild when this changes.
    private static func memberSignature(_ members: [GroupMemberLiveDto], serverURL: String, selfId: String?) -> String {
        var s = "\(serverURL)|\(selfId ?? "")"
        for m in members {
            s += "#\(m.userId),\(m.displayName),\(m.avatarColor),\(m.avatarURL ?? "")"
            if let l = m.location {
                s += ",\(l.latitude),\(l.longitude),\(l.displayActivity),\(l.speedMPS),\(l.recordedAt)"
            }
        }
        return s
    }

    private func ensureLayers(_ style: MLNStyle, coordinator: Coordinator) {
        guard !coordinator.layersInstalled else { return }
        for id in SankaMapLayers.sourceIDs where style.source(withIdentifier: id) == nil {
            style.addSource(MLNShapeSource(identifier: id, features: [], options: nil))
        }
        SankaMapLayers.registerImages(style)
        for layer in SankaMapLayers.makeLayers(dark: coordinator.lastDark, source: { style.source(withIdentifier: $0) })
        where style.layer(withIdentifier: layer.identifier) == nil {
            style.addLayer(layer)
        }
        coordinator.layersInstalled = true
    }
    final class Coordinator: NSObject, MLNMapViewDelegate, UIGestureRecognizerDelegate {
        var lastDark: Bool = false
        var styleLoaded: Bool = false
        var lastCameraSeq: UUID?
        var registeredPins: Set<String> = []
        var pendingUpdate: ((MLNStyle) -> Void)?
        var onCameraIdleCenter: ((Double, Double) -> Void)?
        var onMemberTap: ((String) -> Void)?
        var onMapTap: ((Double, Double) -> Void)?
        var onMapLongPress: ((Double, Double) -> Void)?
        var onMapLongPressAt: ((Double, Double, CGPoint) -> Void)?
        weak var mapView: MLNMapView?
        weak var replay: JourneyReplayController?
        weak var viewport: MapViewportModel?
        weak var singleTapRecognizer: UITapGestureRecognizer?
        weak var longPressRecognizer: UILongPressGestureRecognizer?
        weak var touchObserver: UIGestureRecognizer?
        var onUserMoving: ((Bool) -> Void)?
        var cameraInsets: UIEdgeInsets = .zero
        var historySegments: [ActivitySegmentDto] = []
        let pins = MemberPinsController()
        var memberSignature: String?
        /// What the bubble, draft and path sources hold; cleared whenever the style (re)loads.
        var bubbleSignature: Int?
        var historySignature: Int?
        var smoothedKey: Int?
        var smoothedLines: [Int: [CLLocationCoordinate2D]] = [:]
        var drawnDraft: BubbleDraft?
        var draftDrawn = false
        var layersInstalled = false
        private var replaySegment: Int?
        private var ghosted = false
        private var replayMarker: ReplayMarkerView?
        /// Where the replay marker is, so it follows the map when the camera moves by hand.
        private var replayAt: CLLocationCoordinate2D?
        /// Where the replay last was, for letting the other pins out of it once it stops.
        private var lastReplayAt: CLLocationCoordinate2D?
        /// Who the replay marker currently shows.
        var replayPinSignature: String?
        /// Brief window while re-enabling auto-follow animates back to the moving target.
        var recenterUntil: CFTimeInterval = 0
        /// Monotonic timestamp of the most recent physical touch on MLNMapView.
        var lastMapTouchAt: CFTimeInterval = 0
        /// Monotonic timestamp of the most recent programmatic camera command, to filter stale MLNMapView gesture bits.
        var lastProgrammaticCameraAt: CFTimeInterval = 0

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
            true
        }

        func setReplayPin(_ image: UIImage?) {
            MainActor.assumeIsolated { replayMarker?.setPin(image) }
        }

        func attachReplayMarker(to mapView: MLNMapView) {
            MainActor.assumeIsolated {
                guard replayMarker == nil else { return }
                let marker = ReplayMarkerView(frame: .zero)
                marker.isHidden = true
                mapView.addSubview(marker)
                replayMarker = marker
            }
        }

        private func placeReplayMarker(_ mapView: MLNMapView) {
            guard let at = replayAt else { return }
            let point = mapView.convert(at, toPointTo: mapView)
            MainActor.assumeIsolated { replayMarker?.center = point }
        }

        /// While a replay plays the journey's own lines turn a quiet gray and lose their halo, so
        /// only the trail behind the dot is in color.
        private func setGhost(_ on: Bool, style: MLNStyle) {
            guard on != ghosted else { return }
            ghosted = on
            for entry in SankaMapLayers.pathLayerColors {
                guard let line = style.layer(withIdentifier: entry.id) as? MLNLineStyleLayer else { continue }
                line.lineColor = NSExpression(forConstantValue: on ? SankaMapLayers.ghostColor(dark: lastDark) : UIColor(hexString: entry.hex))
                line.lineOpacity = NSExpression(forConstantValue: on ? 0.6 : 1.0)
            }
            style.layer(withIdentifier: "sanka-glow-outer")?.isVisible = !on
            style.layer(withIdentifier: "sanka-glow-line")?.isVisible = !on
        }

        init(onCameraIdleCenter: ((Double, Double) -> Void)?) {
            self.onCameraIdleCenter = onCameraIdleCenter
        }

        /// Draws (or clears) the replay trail and the glow on the activity being replayed, and moves
        /// the marker view; while following, the camera keeps the marker centered.
        func applyReplay(_ frame: ReplayFrame?, style: MLNStyle, mapView: MLNMapView) {
            let trailSrc = style.source(withIdentifier: "sanka-replay-trail-src") as? MLNShapeSource
            let currentSrc = style.source(withIdentifier: "sanka-replay-current-src") as? MLNShapeSource
            setGhost(frame != nil, style: style)
            // While it plays everyone else's pins hide in the replay pin; pausing or stopping lets them out.
            let playing = MainActor.assumeIsolated { replay?.playing == true }
            if let frame {
                lastReplayAt = CLLocationCoordinate2D(latitude: frame.lat, longitude: frame.lng)
            }
            if playing, let at = lastReplayAt, frame != nil {
                pins.gather(mapView: mapView, style: style, at: at)
            } else if !playing {
                pins.release(mapView: mapView, style: style, at: lastReplayAt)
            }
            if let frame {
                let runs: [MLNPolylineFeature] = frame.trail.compactMap { run in
                    guard run.coordinates.count >= 2 else { return nil }
                    var coords = run.coordinates
                    let line = MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count))
                    line.attributes = ["act": SankaColors.activityBucket(run.activity)]
                    return line
                }
                trailSrc?.shape = MLNShapeCollectionFeature(shapes: runs)
                if frame.seg != replaySegment {
                    replaySegment = frame.seg
                    if historySegments.indices.contains(frame.seg), !historySegments[frame.seg].isStop, historySegments[frame.seg].points.count >= 2 {
                        let seg = historySegments[frame.seg]
                        var coords = PathSmoothing.smooth(seg.points.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) })
                        currentSrc?.shape = MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count))
                    } else {
                        currentSrc?.shape = nil
                    }
                }
                replayAt = CLLocationCoordinate2D(latitude: frame.lat, longitude: frame.lng)
                applyReplayFollowFrame(frame, driver: mapView)
                let bucket = SankaColors.activityBucket(frame.activity)
                let kmh = Int((frame.speedMPS * 3.6).rounded())
                MainActor.assumeIsolated {
                    replayMarker?.setActivity(bucket, speedKmh: kmh)
                    replayMarker?.isHidden = false
                }
                placeReplayMarker(mapView)
            } else {
                trailSrc?.shape = nil
                currentSrc?.shape = nil
                replaySegment = nil
                replayAt = nil
                MainActor.assumeIsolated { replayMarker?.isHidden = true }
            }
        }

        @objc func handleMapTap(_ gesture: UITapGestureRecognizer) {
            guard gesture.state == .ended,
                  let mapView = gesture.view as? MLNMapView else { return }
            let point = gesture.location(in: mapView)
            if let hit = mapView.visibleFeatures(at: point, styleLayerIdentifiers: ["sanka-members-photopin"]).first {
                if let encoded = hit.attribute(forKey: "zoom_to") as? String, !encoded.isEmpty {
                    // People merged only because the map is zoomed out: zoom in until they split.
                    zoomToSplit(mapView, encoded)
                    return
                }
                if let uid = hit.attribute(forKey: "user_id") as? String, let onMemberTap {
                    onMemberTap(uid)
                    return
                }
            }
            if let onMapTap {
                let coord = mapView.convert(point, toCoordinateFrom: mapView)
                onMapTap(coord.latitude, coord.longitude)
            }
        }

        @objc func handleMapLongPress(_ gesture: UILongPressGestureRecognizer) {
            guard gesture.state == .began,
                  (onMapLongPress != nil || onMapLongPressAt != nil),
                  let mapView = gesture.view as? MLNMapView else { return }
            let point = gesture.location(in: mapView)
            let coord = mapView.convert(point, toCoordinateFrom: mapView)
            onMapLongPressAt?(coord.latitude, coord.longitude, point)
            onMapLongPress?(coord.latitude, coord.longitude)
        }

        private func zoomToSplit(_ mapView: MLNMapView, _ encoded: String) {
            let coords = encoded.split(separator: ";").compactMap { pair -> CLLocationCoordinate2D? in
                let parts = pair.split(separator: ",")
                guard parts.count == 2, let lat = Double(parts[0]), let lng = Double(parts[1]) else { return nil }
                return CLLocationCoordinate2D(latitude: lat, longitude: lng)
            }
            guard coords.count >= 2 else { return }
            var sw = coords[0], ne = coords[0]
            for c in coords {
                sw.latitude = min(sw.latitude, c.latitude); sw.longitude = min(sw.longitude, c.longitude)
                ne.latitude = max(ne.latitude, c.latitude); ne.longitude = max(ne.longitude, c.longitude)
            }
            let margin: CGFloat = 80
            let padding = UIEdgeInsets(top: cameraInsets.top + margin, left: cameraInsets.left + margin,
                                       bottom: cameraInsets.bottom + margin, right: cameraInsets.right + margin)
            let camera = mapView.cameraThatFitsCoordinateBounds(MLNCoordinateBounds(sw: sw, ne: ne), edgePadding: padding)
            MainActor.assumeIsolated { SankaHaptics.tap() }
            mapView.fly(to: camera, withDuration: 0.65, completionHandler: nil)
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            styleLoaded = true
            layersInstalled = false
            bubbleSignature = nil
            historySignature = nil
            draftDrawn = false
            replaySegment = nil
            ghosted = false
            pendingUpdate?(style)
        }

        func applyCameraTarget(_ target: CameraTarget?, driver: MapCameraControlling) {
            guard let target, lastCameraSeq != target.seq else { return }
            lastCameraSeq = target.seq
            if let replay {
                MainActor.assumeIsolated {
                    if replay.active && (replay.follow || replay.isInIntro) {
                        replay.cancelFollowFromUserGesture()
                    }
                }
            }
            recenterUntil = 0
            lastProgrammaticCameraAt = CACurrentMediaTime()
            let center = SankaGeoMath.centerShowing(
                latitude: target.latitude,
                longitude: target.longitude,
                zoom: target.zoom,
                insets: cameraInsets
            )
            driver.setCamera(center: center, zoomLevel: target.zoom, direction: driver.currentDirection, animated: true, completion: nil)
        }

        func applyReplayFollowFrame(_ frame: ReplayFrame, driver: MapCameraControlling) {
            let (following, inIntro) = MainActor.assumeIsolated {
                (replay?.follow == true, replay?.isInIntro == true)
            }
            guard following && !inIntro && CACurrentMediaTime() >= recenterUntil else { return }
            let rawWidth = driver.viewSize.width > 0 ? driver.viewSize.width : UIScreen.main.bounds.width
            let visibleWidth = Double(max(120, rawWidth - cameraInsets.left - cameraInsets.right))
            let followZoom = SankaGeoMath.zoomForRadiusWidth(
                latitude: frame.lat,
                radiusMeters: JourneyReplayController.followRadiusMeters,
                mapWidthPoints: visibleWidth
            )
            let center = SankaGeoMath.centerShowing(latitude: frame.lat, longitude: frame.lng, zoom: followZoom, insets: cameraInsets)
            lastProgrammaticCameraAt = CACurrentMediaTime()
            driver.setCamera(center: center, zoomLevel: followZoom, direction: driver.currentDirection, animated: false, completion: nil)
        }

        func applyReplayCamera(command: ReplayCameraCommand, track: ReplayTrack, driver: MapCameraControlling) {
            guard !track.points.isEmpty else { return }
            let mapSize = driver.viewSize.width > 0 && driver.viewSize.height > 0 ? driver.viewSize : UIScreen.main.bounds.size
            let visibleWidth = Double(max(120, mapSize.width - cameraInsets.left - cameraInsets.right))
            switch command {
            case .overview:
                recenterUntil = 0
                let startLat = track.points.first?.lat ?? 0
                let followZoom = SankaGeoMath.zoomForRadiusWidth(
                    latitude: startLat,
                    radiusMeters: JourneyReplayController.followRadiusMeters,
                    mapWidthPoints: visibleWidth
                )
                let overview = SankaGeoMath.overviewCamera(
                    track.points.map { ($0.lat, $0.lng) },
                    mapSize: mapSize,
                    insets: cameraInsets,
                    margin: 40,
                    maxZoom: max(3.0, followZoom - 0.7)
                )
                lastProgrammaticCameraAt = CACurrentMediaTime()
                driver.setCamera(center: overview.center, zoomLevel: overview.zoom, direction: driver.currentDirection, animated: true, completion: nil)

            case .zoomInToStart:
                recenterUntil = 0
                guard let first = track.frame(at: 0, withTrail: false) else { return }
                let zoom = SankaGeoMath.zoomForRadiusWidth(
                    latitude: first.lat,
                    radiusMeters: JourneyReplayController.followRadiusMeters,
                    mapWidthPoints: visibleWidth
                )
                let center = SankaGeoMath.centerShowing(latitude: first.lat, longitude: first.lng, zoom: zoom, insets: cameraInsets)
                lastProgrammaticCameraAt = CACurrentMediaTime()
                driver.setCamera(center: center, zoomLevel: zoom, direction: driver.currentDirection, animated: true, completion: nil)

            case .recenterFollow:
                let progress = MainActor.assumeIsolated { replay?.progress ?? 0 }
                guard let cur = track.frame(at: progress, withTrail: false) else { return }
                let zoom = SankaGeoMath.zoomForRadiusWidth(
                    latitude: cur.lat,
                    radiusMeters: JourneyReplayController.followRadiusMeters,
                    mapWidthPoints: visibleWidth
                )
                let center = SankaGeoMath.centerShowing(latitude: cur.lat, longitude: cur.lng, zoom: zoom, insets: cameraInsets)
                lastProgrammaticCameraAt = CACurrentMediaTime()
                recenterUntil = lastProgrammaticCameraAt + 0.34
                driver.setCamera(center: center, zoomLevel: zoom, direction: driver.currentDirection, animated: true) { [weak self] in
                    guard let self else { return }
                    self.recenterUntil = 0
                    MainActor.assumeIsolated {
                        if let r = self.replay, r.active, r.follow, !r.isInIntro {
                            r.push()
                        }
                    }
                }
            }
        }

        private func hasActiveContinuousGesture(_ mapView: MLNMapView) -> Bool {
            for recognizer in mapView.gestureRecognizers ?? [] {
                if recognizer === singleTapRecognizer || recognizer === longPressRecognizer || recognizer === touchObserver || recognizer is UITapGestureRecognizer {
                    continue
                }
                if recognizer.state == .began || recognizer.state == .changed {
                    return true
                }
            }
            return false
        }

        func handleCameraWillChange(reason: MLNCameraChangeReason, activeContinuousGesture: Bool) {
            let userGestures: MLNCameraChangeReason = [
                .gesturePan, .gesturePinch, .gestureZoomIn, .gestureZoomOut,
                .gestureOneFingerZoom, .gestureRotate, .gestureTilt
            ]
            if activeContinuousGesture {
                lastMapTouchAt = CACurrentMediaTime()
            }
            let isRealUserGesture = activeContinuousGesture ||
                (!reason.intersection(userGestures).isEmpty && lastMapTouchAt > lastProgrammaticCameraAt)
            guard isRealUserGesture else { return }
            onUserMoving?(true)
            guard let replay else { return }
            MainActor.assumeIsolated {
                guard replay.active, activeContinuousGesture || self.lastMapTouchAt > replay.followActivatedAt else { return }
                self.recenterUntil = 0
                replay.cancelFollowFromUserGesture()
            }
        }

        /// Any manual zoom or manual scroll during replay cancels auto-follow until the Auto-Follow button is pressed again.
        func mapView(_ mapView: MLNMapView, regionWillChangeWith reason: MLNCameraChangeReason, animated: Bool) {
            handleCameraWillChange(reason: reason, activeContinuousGesture: hasActiveContinuousGesture(mapView))
        }

        func mapViewRegionIsChanging(_ mapView: MLNMapView) {
            if hasActiveContinuousGesture(mapView), let replay {
                lastMapTouchAt = CACurrentMediaTime()
                MainActor.assumeIsolated {
                    if replay.active, self.lastMapTouchAt > replay.followActivatedAt {
                        self.recenterUntil = 0
                        replay.cancelFollowFromUserGesture()
                    }
                }
            }
            if styleLoaded, let style = mapView.style { pins.cameraChanged(mapView: mapView, style: style) }
            placeReplayMarker(mapView)
            viewport?.changed()
        }

        func mapView(_ mapView: MLNMapView, regionDidChangeAnimated animated: Bool) {
            let c = mapView.centerCoordinate
            onCameraIdleCenter?(c.latitude, c.longitude)
            if styleLoaded, let style = mapView.style { pins.cameraSettled(mapView: mapView, style: style) }
            placeReplayMarker(mapView)
            viewport?.changed()
            onUserMoving?(false)
        }
    }
}
