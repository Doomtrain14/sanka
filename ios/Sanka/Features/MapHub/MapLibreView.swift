import CoreLocation
import MapLibre
import SwiftUI
import UIKit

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
    static func cameraToFit(_ points: [(Double, Double)]) -> (latitude: Double, longitude: Double, zoom: Double) {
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
        return (lat, lng, min(16.5, max(10, zoom)))
    }
}

private extension UIColor {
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

    static func renderPin(
        avatar: UIImage?,
        displayName: String,
        avatarColorHex: String,
        activityType: String,
        isSelf: Bool = false
    ) -> UIImage {
        // Exact logo pin ratio: outerR = 23.0, spanY = 23.0 * 1.52 = 35.0 (matches logo's 1.529 ratio 1:1!)
        // Designed on an 82 x 86 pt canvas and drawn larger (112 pt tall) so pins read easily.
        let pinScale: CGFloat = 112.0 / 86.0
        let size = CGSize(width: 82, height: 86)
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
            let pillW = max(30.0, min(size.width - 6.0, labelSize.width + 12.0))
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

            // 6. Activity badge (walk / run / drive / stop glyph) on the bottom-right rim of the pin head
            drawActivityBadge(at: CGPoint(x: cx + outerR * 0.70, y: cy + outerR * 0.58), radius: 6.4, activityType: activityType)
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
    static func renderTogetherPin(members: [TogetherMember], containsSelf: Bool) -> UIImage {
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

            // Name label: "Ana & Ben" or "You & Ana +2"
            var label = shown.map(\.label).joined(separator: " & ") + (extra > 0 ? " +\(extra)" : "")
            let labelAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 9.3, weight: .bold),
                .foregroundColor: UIColor.white
            ]
            while label.size(withAttributes: labelAttrs).width > size.width - 16, label.count > 4 {
                label = String(label.dropLast(2)) + "…"
            }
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
    private static func drawActivityBadge(at center: CGPoint, radius r: CGFloat, activityType: String) {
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

/// People this close share one "together" PhotoPin.
enum TogetherPins {
    static let radiusM = 60.0

    /// Groups members standing within `radiusM` of each other; you come first in your group.
    static func cluster(_ members: [GroupMemberLiveDto], selfId: String?, radiusM: Double = TogetherPins.radiusM) -> [[GroupMemberLiveDto]] {
        let located = members.filter { $0.location != nil }
        var used = Array(repeating: false, count: located.count)
        var out: [[GroupMemberLiveDto]] = []
        for i in located.indices where !used[i] {
            used[i] = true
            guard let seed = located[i].location else { continue }
            var group = [located[i]]
            for j in (i + 1)..<located.count where !used[j] {
                guard let l = located[j].location else { continue }
                if MemberPresence.distanceMeters(seed.latitude, seed.longitude, l.latitude, l.longitude) <= radiusM {
                    used[j] = true
                    group.append(located[j])
                }
            }
            out.append(group.filter { $0.userId == selfId } + group.filter { $0.userId != selfId })
        }
        return out
    }
}

struct MapLibreView: UIViewRepresentable {
    var serverURL: String = ""
    var currentUserId: String? = nil
    let members: [GroupMemberLiveDto]
    let bubbles: [BubbleDto]
    let showBubbles: Bool
    let historySegments: [ActivitySegmentDto]
    let scrubberPoint: PathCoordinateDto?
    let bubbleDraft: BubbleDraft?
    let cameraTarget: CameraTarget?
    let isDark: Bool
    var onCameraIdleCenter: ((Double, Double) -> Void)? = nil
    /// Screen areas covered by floating UI; camera moves center targets inside the remaining visible map.
    var cameraInsets: UIEdgeInsets = .zero
    var attributionMargins: CGPoint? = nil
    var onMemberTap: ((String) -> Void)? = nil
    /// Draw the bubble circles (the center icons always show while bubbles are on).
    var showBubbleRadius: Bool = true
    /// Indexes of history segments to highlight (a selected journey); the rest of the path is dimmed.
    var highlightedSegments: Set<Int>? = nil
    var replay: JourneyReplayController? = nil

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

        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleMapTap(_:)))
        for recognizer in mapView.gestureRecognizers ?? [] where recognizer is UITapGestureRecognizer {
            tap.require(toFail: recognizer)
        }
        mapView.addGestureRecognizer(tap)
        return mapView
    }

    func updateUIView(_ mapView: MLNMapView, context: Context) {
        context.coordinator.onCameraIdleCenter = onCameraIdleCenter
        context.coordinator.onMemberTap = onMemberTap
        if let replay {
            replay.frameSink = { [weak coordinator = context.coordinator, weak mapView] frame in
                guard let coordinator, coordinator.styleLoaded, let style = mapView?.style else { return }
                coordinator.applyReplay(frame, style: style)
            }
        }

        if context.coordinator.lastDark != isDark {
            context.coordinator.lastDark = isDark
            context.coordinator.styleLoaded = false
            context.coordinator.registeredPins.removeAll()
            mapView.styleURL = isDark ? Self.darkStyleURL : Self.lightStyleURL
        }

        context.coordinator.pendingUpdate = { style in
            self.applyData(to: style, coordinator: context.coordinator)
        }
        if context.coordinator.styleLoaded, let style = mapView.style {
            applyData(to: style, coordinator: context.coordinator)
        }

        if let target = cameraTarget, context.coordinator.lastCameraSeq != target.seq {
            context.coordinator.lastCameraSeq = target.seq
            let center = SankaGeoMath.centerShowing(
                latitude: target.latitude,
                longitude: target.longitude,
                zoom: target.zoom,
                insets: cameraInsets
            )
            mapView.setCenter(center, zoomLevel: target.zoom, animated: true)
        }
    }

    private func applyData(to style: MLNStyle, coordinator: Coordinator) {
        ensureLayers(style)

        // 1. Bubbles (polygons + center icon badges)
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

        // 2. Interactive draft bubble
        var draftShapes: [MLNPolygonFeature] = []
        if let draft = bubbleDraft, draft.active {
            var coords = SankaGeoMath.geodesicCircleCoordinates(latDeg: draft.centerLat, lngDeg: draft.centerLng, radiusMeters: draft.radiusM)
            let poly = MLNPolygonFeature(coordinates: &coords, count: UInt(coords.count))
            draftShapes.append(poly)
            let draftColor = UIColor(hexString: draft.color)
            (style.layer(withIdentifier: "sanka-draft-fill") as? MLNFillStyleLayer)?.fillColor = NSExpression(forConstantValue: draftColor)
            (style.layer(withIdentifier: "sanka-draft-stroke") as? MLNLineStyleLayer)?.lineColor = NSExpression(forConstantValue: draftColor)
        }
        (style.source(withIdentifier: "sanka-draft-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: draftShapes)

        // 3. Walk / run / drive paths + stops; a selected journey glows and the rest of the range dims
        var walkLines: [MLNPolylineFeature] = []
        var driveLines: [MLNPolylineFeature] = []
        var runLines: [MLNPolylineFeature] = []
        var dimLines: [MLNPolylineFeature] = []
        var glowLines: [MLNPolylineFeature] = []
        var stopPts: [MLNPointFeature] = []

        for (i, seg) in historySegments.enumerated() {
            if seg.isStop {
                let pt = MLNPointFeature()
                pt.coordinate = CLLocationCoordinate2D(latitude: seg.centerLat, longitude: seg.centerLng)
                stopPts.append(pt)
                continue
            }
            guard seg.points.count >= 2 else { continue }
            var coords = seg.points.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) }
            if let highlighted = highlightedSegments {
                guard highlighted.contains(i) else {
                    dimLines.append(MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count)))
                    continue
                }
                glowLines.append(MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count)))
            }
            let line = MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count))
            switch SankaColors.activityBucket(seg.activityType) {
            case "driving": driveLines.append(line)
            case "running": runLines.append(line)
            default: walkLines.append(line)
            }
        }
        (style.source(withIdentifier: "sanka-dim-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: dimLines)
        (style.source(withIdentifier: "sanka-glow-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: glowLines)
        (style.source(withIdentifier: "sanka-walk-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: walkLines)
        (style.source(withIdentifier: "sanka-drive-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: driveLines)
        (style.source(withIdentifier: "sanka-other-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: runLines)
        (style.source(withIdentifier: "sanka-stops-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: stopPts)

        // 4. Scrubber cursor
        var scrubPts: [MLNPointFeature] = []
        if let sp = scrubberPoint {
            let pt = MLNPointFeature()
            pt.coordinate = CLLocationCoordinate2D(latitude: sp.latitude, longitude: sp.longitude)
            scrubPts.append(pt)
        }
        (style.source(withIdentifier: "sanka-scrubber-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: scrubPts)

        // 5. Live members (PhotoPins; people together share one)
        let built = Self.memberFeatures(members: members, serverURL: serverURL, currentUserId: currentUserId, style: style, coordinator: coordinator)
        (style.source(withIdentifier: "sanka-members-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: built.features)

        if !built.missing.isEmpty {
            let capturedMembers = members
            let capturedServerURL = serverURL
            let capturedCurrentUserId = currentUserId
            let missing = built.missing
            Task {
                var loadedAny = false
                for url in missing {
                    if await AvatarImageCache.shared.loadImage(from: url) != nil {
                        loadedAny = true
                    }
                }
                if loadedAny {
                    await MainActor.run {
                        let refreshed = Self.memberFeatures(members: capturedMembers, serverURL: capturedServerURL, currentUserId: capturedCurrentUserId, style: style, coordinator: coordinator)
                        (style.source(withIdentifier: "sanka-members-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: refreshed.features)
                    }
                }
            }
        }

        // 6. Keep an active journey replay drawn after the data refresh
        coordinator.applyReplay(replay?.currentFrame, style: style)
    }

    /// PhotoPin features for everyone with a location; people within 60 m share one "together" pin.
    @MainActor
    private static func memberFeatures(
        members: [GroupMemberLiveDto],
        serverURL: String,
        currentUserId: String?,
        style: MLNStyle,
        coordinator: Coordinator
    ) -> (features: [MLNPointFeature], missing: [URL]) {
        var features: [MLNPointFeature] = []
        var missing: [URL] = []
        func photo(_ m: GroupMemberLiveDto) -> (UIImage?, String) {
            let url = AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: m.avatarURL)
            let img = AvatarImageCache.shared.cachedImage(for: url)
            if let url, img == nil { missing.append(url) }
            return (img, img != nil ? (url?.absoluteString ?? "img") : "init")
        }

        for group in TogetherPins.cluster(members, selfId: currentUserId) {
            guard let lead = group.first, let leadLoc = lead.location else { continue }
            let pt = MLNPointFeature()
            if group.count == 1 {
                let (img, tag) = photo(lead)
                let bucket = SankaColors.activityBucket(leadLoc.activityType)
                let isSelf = lead.userId == currentUserId
                let pinId = "sanka-pin-\(lead.userId)-\(bucket)-\(isSelf ? "me" : "fr")-\(tag.hashValue)-\(lead.displayName.hashValue)"
                if !coordinator.registeredPins.contains(pinId) {
                    let pinImg = PhotoPinRenderer.renderPin(
                        avatar: img,
                        displayName: lead.displayName,
                        avatarColorHex: lead.avatarColor,
                        activityType: bucket,
                        isSelf: isSelf
                    )
                    style.setImage(pinImg, forName: pinId)
                    coordinator.registeredPins.insert(pinId)
                }
                pt.coordinate = CLLocationCoordinate2D(latitude: leadLoc.latitude, longitude: leadLoc.longitude)
                pt.attributes = ["pin_icon": pinId, "user_id": lead.userId]
            } else {
                var parts: [PhotoPinRenderer.TogetherMember] = []
                var key = ""
                for m in group {
                    let (img, tag) = photo(m)
                    let bucket = SankaColors.activityBucket(m.location?.activityType ?? "")
                    let first = m.displayName.split(separator: " ").first.map(String.init) ?? m.displayName
                    parts.append(PhotoPinRenderer.TogetherMember(
                        avatar: img,
                        label: m.userId == currentUserId ? "You" : first,
                        displayName: m.displayName,
                        avatarColorHex: m.avatarColor,
                        activityType: bucket
                    ))
                    key += "|\(m.userId):\(bucket):\(tag.hashValue):\(m.displayName.hashValue)"
                }
                let pinId = "sanka-tog-\(key.hashValue)"
                if !coordinator.registeredPins.contains(pinId) {
                    let containsSelf = group.contains { $0.userId == currentUserId }
                    style.setImage(PhotoPinRenderer.renderTogetherPin(members: parts, containsSelf: containsSelf), forName: pinId)
                    coordinator.registeredPins.insert(pinId)
                }
                let locs = group.compactMap(\.location)
                pt.coordinate = CLLocationCoordinate2D(
                    latitude: locs.map(\.latitude).reduce(0, +) / Double(locs.count),
                    longitude: locs.map(\.longitude).reduce(0, +) / Double(locs.count)
                )
                // Tapping a shared pin focuses a friend rather than yourself.
                let focusId = group.first { $0.userId != currentUserId }?.userId ?? lead.userId
                pt.attributes = ["pin_icon": pinId, "user_id": focusId]
            }
            features.append(pt)
        }
        return (features, missing)
    }

    private func ensureLayers(_ style: MLNStyle) {
        let sourceIDs = [
            "sanka-bubbles-src", "sanka-bubble-icons-src", "sanka-draft-src",
            "sanka-dim-src", "sanka-glow-src",
            "sanka-drive-src", "sanka-other-src", "sanka-walk-src",
            "sanka-stops-src", "sanka-scrubber-src",
            "sanka-replay-trail-src", "sanka-replay-dot-src", "sanka-members-src"
        ]
        for id in sourceIDs where style.source(withIdentifier: id) == nil {
            style.addSource(MLNShapeSource(identifier: id, features: [], options: nil))
        }

        if style.layer(withIdentifier: "sanka-bubbles-fill") == nil,
           let src = style.source(withIdentifier: "sanka-bubbles-src") {
            let fill = MLNFillStyleLayer(identifier: "sanka-bubbles-fill", source: src)
            fill.fillColor = NSExpression(forConstantValue: UIColor(hexString: "#448AFF"))
            fill.fillOpacity = NSExpression(forConstantValue: 0.16)
            style.addLayer(fill)

            let stroke = MLNLineStyleLayer(identifier: "sanka-bubbles-stroke", source: src)
            stroke.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#448AFF"))
            stroke.lineWidth = NSExpression(forConstantValue: 2.4)
            style.addLayer(stroke)
        }

        if style.layer(withIdentifier: "sanka-bubbles-icons") == nil,
           let src = style.source(withIdentifier: "sanka-bubble-icons-src") {
            let symbol = MLNSymbolStyleLayer(identifier: "sanka-bubbles-icons", source: src)
            symbol.iconImageName = NSExpression(forKeyPath: "bubble_icon")
            symbol.iconAnchor = NSExpression(forConstantValue: "center")
            symbol.iconAllowsOverlap = NSExpression(forConstantValue: true)
            symbol.iconIgnoresPlacement = NSExpression(forConstantValue: true)
            style.addLayer(symbol)
        }

        if style.layer(withIdentifier: "sanka-draft-fill") == nil,
           let src = style.source(withIdentifier: "sanka-draft-src") {
            let fill = MLNFillStyleLayer(identifier: "sanka-draft-fill", source: src)
            fill.fillColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            fill.fillOpacity = NSExpression(forConstantValue: 0.24)
            style.addLayer(fill)

            let stroke = MLNLineStyleLayer(identifier: "sanka-draft-stroke", source: src)
            stroke.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            stroke.lineWidth = NSExpression(forConstantValue: 3.0)
            stroke.lineDashPattern = NSExpression(forConstantValue: [2.5, 1.8])
            style.addLayer(stroke)
        }

        // The rest of the range while a journey is selected: faint, so the journey stands out
        if style.layer(withIdentifier: "sanka-dim-line") == nil,
           let src = style.source(withIdentifier: "sanka-dim-src") {
            let line = MLNLineStyleLayer(identifier: "sanka-dim-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#94A3B8"))
            line.lineOpacity = NSExpression(forConstantValue: 0.5)
            line.lineWidth = NSExpression(forConstantValue: 3.4)
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(line)
        }

        // Halo under the selected journey
        if style.layer(withIdentifier: "sanka-glow-line") == nil,
           let src = style.source(withIdentifier: "sanka-glow-src") {
            let outer = MLNLineStyleLayer(identifier: "sanka-glow-outer", source: src)
            outer.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#448AFF"))
            outer.lineOpacity = NSExpression(forConstantValue: 0.24)
            outer.lineWidth = NSExpression(forConstantValue: 17.0)
            outer.lineBlur = NSExpression(forConstantValue: 5.0)
            outer.lineCap = NSExpression(forConstantValue: "round")
            outer.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(outer)

            let line = MLNLineStyleLayer(identifier: "sanka-glow-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor.white)
            line.lineOpacity = NSExpression(forConstantValue: 0.95)
            line.lineWidth = NSExpression(forConstantValue: 9.5)
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(line)
        }

        if style.layer(withIdentifier: "sanka-drive-line") == nil,
           let src = style.source(withIdentifier: "sanka-drive-src") {
            let line = MLNLineStyleLayer(identifier: "sanka-drive-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#6366F1"))
            line.lineWidth = NSExpression(forConstantValue: 5.2)
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(line)
        }

        if style.layer(withIdentifier: "sanka-other-line") == nil,
           let src = style.source(withIdentifier: "sanka-other-src") {
            // Running
            let line = MLNLineStyleLayer(identifier: "sanka-other-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#F59E0B"))
            line.lineWidth = NSExpression(forConstantValue: 4.6)
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(line)
        }

        if style.layer(withIdentifier: "sanka-walk-line") == nil,
           let src = style.source(withIdentifier: "sanka-walk-src") {
            let line = MLNLineStyleLayer(identifier: "sanka-walk-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#10B981"))
            line.lineWidth = NSExpression(forConstantValue: 4.2)
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineDashPattern = NSExpression(forConstantValue: [1.6, 1.8])
            style.addLayer(line)
        }

        if style.layer(withIdentifier: "sanka-stops-dot") == nil,
           let src = style.source(withIdentifier: "sanka-stops-src") {
            let dot = MLNCircleStyleLayer(identifier: "sanka-stops-dot", source: src)
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#7F848E"))
            dot.circleRadius = NSExpression(forConstantValue: 8.0)
            dot.circleStrokeWidth = NSExpression(forConstantValue: 2.5)
            dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            style.addLayer(dot)
        }

        if style.layer(withIdentifier: "sanka-scrubber-dot") == nil,
           let src = style.source(withIdentifier: "sanka-scrubber-src") {
            let halo = MLNCircleStyleLayer(identifier: "sanka-scrubber-halo", source: src)
            halo.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            halo.circleRadius = NSExpression(forConstantValue: 16.0)
            halo.circleOpacity = NSExpression(forConstantValue: 0.28)
            style.addLayer(halo)

            let dot = MLNCircleStyleLayer(identifier: "sanka-scrubber-dot", source: src)
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            dot.circleRadius = NSExpression(forConstantValue: 8.5)
            dot.circleStrokeWidth = NSExpression(forConstantValue: 3.0)
            dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            style.addLayer(dot)
        }

        // Journey replay: the covered trail and a moving marker colored by activity
        if style.layer(withIdentifier: "sanka-replay-trail") == nil,
           let src = style.source(withIdentifier: "sanka-replay-trail-src") {
            let line = MLNLineStyleLayer(identifier: "sanka-replay-trail", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: PhotoPinRenderer.pinCoralRedHex))
            line.lineWidth = NSExpression(forConstantValue: 5.5)
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(line)
        }
        if style.layer(withIdentifier: "sanka-replay-dot") == nil,
           let src = style.source(withIdentifier: "sanka-replay-dot-src") {
            let halo = MLNCircleStyleLayer(identifier: "sanka-replay-halo", source: src)
            halo.circleColor = NSExpression(forConstantValue: UIColor(hexString: PhotoPinRenderer.pinCoralRedHex))
            halo.circleRadius = NSExpression(forConstantValue: 18.0)
            halo.circleOpacity = NSExpression(forConstantValue: 0.3)
            halo.circleBlur = NSExpression(forConstantValue: 0.6)
            style.addLayer(halo)

            let dot = MLNCircleStyleLayer(identifier: "sanka-replay-dot", source: src)
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#7F848E"))
            dot.circleRadius = NSExpression(forConstantValue: 9.0)
            dot.circleStrokeWidth = NSExpression(forConstantValue: 3.5)
            dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            style.addLayer(dot)
        }

        if style.layer(withIdentifier: "sanka-members-anchor") == nil,
           let src = style.source(withIdentifier: "sanka-members-src") {
            let anchor = MLNCircleStyleLayer(identifier: "sanka-members-anchor", source: src)
            anchor.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#EA4335"))
            anchor.circleRadius = NSExpression(forConstantValue: 5.0)
            anchor.circleOpacity = NSExpression(forConstantValue: 0.42)
            anchor.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            anchor.circleStrokeWidth = NSExpression(forConstantValue: 1.5)
            style.addLayer(anchor)
        }

        if style.layer(withIdentifier: "sanka-members-photopin") == nil,
           let src = style.source(withIdentifier: "sanka-members-src") {
            // Pure icon-only SymbolLayer so OpenFreeMap font glyphs never block PhotoPin rendering
            let symbol = MLNSymbolStyleLayer(identifier: "sanka-members-photopin", source: src)
            symbol.iconImageName = NSExpression(forKeyPath: "pin_icon")
            symbol.iconAnchor = NSExpression(forConstantValue: "bottom")
            symbol.iconAllowsOverlap = NSExpression(forConstantValue: true)
            symbol.iconIgnoresPlacement = NSExpression(forConstantValue: true)
            style.addLayer(symbol)
        }
    }

    final class Coordinator: NSObject, MLNMapViewDelegate {
        var lastDark: Bool = false
        var styleLoaded: Bool = false
        var lastCameraSeq: UUID?
        var registeredPins: Set<String> = []
        var pendingUpdate: ((MLNStyle) -> Void)?
        var onCameraIdleCenter: ((Double, Double) -> Void)?
        var onMemberTap: ((String) -> Void)?
        private var replayActivity: String?

        init(onCameraIdleCenter: ((Double, Double) -> Void)?) {
            self.onCameraIdleCenter = onCameraIdleCenter
        }

        /// Draws (or clears) the replay trail and marker; the scrubber hides while a replay runs.
        func applyReplay(_ frame: ReplayFrame?, style: MLNStyle) {
            let trailSrc = style.source(withIdentifier: "sanka-replay-trail-src") as? MLNShapeSource
            let dotSrc = style.source(withIdentifier: "sanka-replay-dot-src") as? MLNShapeSource
            if let frame {
                var coords = frame.trail
                trailSrc?.shape = coords.count >= 2 ? MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count)) : nil
                let pt = MLNPointFeature()
                pt.coordinate = CLLocationCoordinate2D(latitude: frame.lat, longitude: frame.lng)
                dotSrc?.shape = pt
                let bucket = SankaColors.activityBucket(frame.activity)
                if bucket != replayActivity, let dot = style.layer(withIdentifier: "sanka-replay-dot") as? MLNCircleStyleLayer {
                    replayActivity = bucket
                    dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: SankaColors.activityHex(bucket)))
                }
            } else {
                trailSrc?.shape = nil
                dotSrc?.shape = nil
            }
            style.layer(withIdentifier: "sanka-scrubber-dot")?.isVisible = frame == nil
            style.layer(withIdentifier: "sanka-scrubber-halo")?.isVisible = frame == nil
        }

        @objc func handleMapTap(_ gesture: UITapGestureRecognizer) {
            guard gesture.state == .ended,
                  let mapView = gesture.view as? MLNMapView,
                  let onMemberTap else { return }
            let point = gesture.location(in: mapView)
            let hit = mapView.visibleFeatures(at: point, styleLayerIdentifiers: ["sanka-members-photopin"])
                .compactMap { $0.attribute(forKey: "user_id") as? String }
                .first
            if let hit {
                onMemberTap(hit)
            }
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            styleLoaded = true
            replayActivity = nil
            pendingUpdate?(style)
        }

        func mapView(_ mapView: MLNMapView, regionDidChangeAnimated animated: Bool) {
            let c = mapView.centerCoordinate
            onCameraIdleCenter?(c.latitude, c.longitude)
        }
    }
}
