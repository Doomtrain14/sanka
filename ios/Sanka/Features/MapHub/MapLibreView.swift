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
        activityColorHex: String,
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
            let activityColor = UIColor(hexString: activityColorHex)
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

            // 6. Small subtle live activity dot on bottom-right rim of the pin head
            let dotR: CGFloat = 4.2
            let dotCenter = CGPoint(x: cx + outerR * 0.68, y: cy + outerR * 0.56)
            let dotBg = UIBezierPath(ovalIn: CGRect(x: dotCenter.x - dotR - 1.5, y: dotCenter.y - dotR - 1.5, width: (dotR + 1.5) * 2, height: (dotR + 1.5) * 2))
            UIColor.white.setFill()
            dotBg.fill()
            let dotFill = UIBezierPath(ovalIn: CGRect(x: dotCenter.x - dotR, y: dotCenter.y - dotR, width: dotR * 2, height: dotR * 2))
            activityColor.setFill()
            dotFill.fill()
        }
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
    let scrubberPoint: PathCoordinateDto?
    let bubbleDraft: BubbleDraft?
    let cameraTarget: CameraTarget?
    let isDark: Bool
    var onCameraIdleCenter: ((Double, Double) -> Void)? = nil
    /// Screen areas covered by floating UI; camera moves center targets inside the remaining visible map.
    var cameraInsets: UIEdgeInsets = .zero
    var attributionMargins: CGPoint? = nil
    var onMemberTap: ((String) -> Void)? = nil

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
                var coords = SankaGeoMath.geodesicCircleCoordinates(latDeg: b.centerLat, lngDeg: b.centerLng, radiusMeters: b.radiusM)
                let poly = MLNPolygonFeature(coordinates: &coords, count: UInt(coords.count))
                poly.attributes = ["name": b.name]
                bubbleShapes.append(poly)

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

        // 3. Walking / Driving / Other paths + Stops
        var walkLines: [MLNPolylineFeature] = []
        var driveLines: [MLNPolylineFeature] = []
        var otherLines: [MLNPolylineFeature] = []
        var stopPts: [MLNPointFeature] = []

        for seg in historySegments {
            if seg.isStop {
                let pt = MLNPointFeature()
                pt.coordinate = CLLocationCoordinate2D(latitude: seg.centerLat, longitude: seg.centerLng)
                stopPts.append(pt)
            } else if seg.points.count >= 2 {
                var coords = seg.points.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) }
                let line = MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count))
                switch seg.activityType.lowercased() {
                case "walking": walkLines.append(line)
                case "driving": driveLines.append(line)
                default: otherLines.append(line)
                }
            }
        }
        (style.source(withIdentifier: "sanka-walk-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: walkLines)
        (style.source(withIdentifier: "sanka-drive-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: driveLines)
        (style.source(withIdentifier: "sanka-other-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: otherLines)
        (style.source(withIdentifier: "sanka-stops-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: stopPts)

        // 4. Scrubber cursor
        var scrubPts: [MLNPointFeature] = []
        if let sp = scrubberPoint {
            let pt = MLNPointFeature()
            pt.coordinate = CLLocationCoordinate2D(latitude: sp.latitude, longitude: sp.longitude)
            scrubPts.append(pt)
        }
        (style.source(withIdentifier: "sanka-scrubber-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: scrubPts)

        // 5. Live members (PhotoPins)
        var memberPts: [MLNPointFeature] = []
        var missingAvatars: [(GroupMemberLiveDto, URL)] = []

        for m in members {
            guard let loc = m.location else { continue }
            let actHex = SankaColors.activityHex(loc.activityType)
            let fullURL = AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: m.avatarURL)
            let cachedImg = AvatarImageCache.shared.cachedImage(for: fullURL)
            if let fullURL, cachedImg == nil {
                missingAvatars.append((m, fullURL))
            }

            let isSelf = (m.userId == currentUserId)
            let tag = cachedImg != nil ? (fullURL?.absoluteString ?? "img") : "init"
            let pinId = "sanka-pin-\(m.userId)-\(actHex)-\(isSelf ? "me" : "fr")-\(tag.hashValue)"
            if !coordinator.registeredPins.contains(pinId) {
                let pinImg = PhotoPinRenderer.renderPin(
                    avatar: cachedImg,
                    displayName: m.displayName,
                    avatarColorHex: m.avatarColor,
                    activityColorHex: actHex,
                    isSelf: isSelf
                )
                style.setImage(pinImg, forName: pinId)
                coordinator.registeredPins.insert(pinId)
            }

            let pt = MLNPointFeature()
            pt.coordinate = CLLocationCoordinate2D(latitude: loc.latitude, longitude: loc.longitude)
            pt.attributes = ["pin_icon": pinId, "user_id": m.userId]
            memberPts.append(pt)
        }
        (style.source(withIdentifier: "sanka-members-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: memberPts)

        if !missingAvatars.isEmpty {
            let capturedMembers = members
            let capturedServerURL = serverURL
            let capturedCurrentUserId = currentUserId
            Task {
                var loadedAny = false
                for (_, url) in missingAvatars {
                    if await AvatarImageCache.shared.loadImage(from: url) != nil {
                        loadedAny = true
                    }
                }
                if loadedAny {
                    await MainActor.run {
                        var refreshed: [MLNPointFeature] = []
                        for m in capturedMembers {
                            guard let loc = m.location else { continue }
                            let actHex = SankaColors.activityHex(loc.activityType)
                            let fullURL = AvatarImageCache.resolveFullURL(serverURL: capturedServerURL, avatarURL: m.avatarURL)
                            let img = AvatarImageCache.shared.cachedImage(for: fullURL)
                            let isSelf = (m.userId == capturedCurrentUserId)
                            let tag = img != nil ? (fullURL?.absoluteString ?? "img") : "init"
                            let pinId = "sanka-pin-\(m.userId)-\(actHex)-\(isSelf ? "me" : "fr")-\(tag.hashValue)"
                            if !coordinator.registeredPins.contains(pinId) {
                                let pinImg = PhotoPinRenderer.renderPin(
                                    avatar: img,
                                    displayName: m.displayName,
                                    avatarColorHex: m.avatarColor,
                                    activityColorHex: actHex,
                                    isSelf: isSelf
                                )
                                style.setImage(pinImg, forName: pinId)
                                coordinator.registeredPins.insert(pinId)
                            }
                            let pt = MLNPointFeature()
                            pt.coordinate = CLLocationCoordinate2D(latitude: loc.latitude, longitude: loc.longitude)
                            pt.attributes = ["pin_icon": pinId, "user_id": m.userId]
                            refreshed.append(pt)
                        }
                        (style.source(withIdentifier: "sanka-members-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: refreshed)
                    }
                }
            }
        }
    }

    private func ensureLayers(_ style: MLNStyle) {
        let sourceIDs = [
            "sanka-bubbles-src", "sanka-bubble-icons-src", "sanka-draft-src",
            "sanka-drive-src", "sanka-other-src", "sanka-walk-src",
            "sanka-stops-src", "sanka-scrubber-src", "sanka-members-src"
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
            let line = MLNLineStyleLayer(identifier: "sanka-other-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#06B6D4"))
            line.lineWidth = NSExpression(forConstantValue: 4.5)
            line.lineCap = NSExpression(forConstantValue: "round")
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
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#64748B"))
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

        init(onCameraIdleCenter: ((Double, Double) -> Void)?) {
            self.onCameraIdleCenter = onCameraIdleCenter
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
            pendingUpdate?(style)
        }

        func mapView(_ mapView: MLNMapView, regionDidChangeAnimated animated: Bool) {
            let c = mapView.centerCoordinate
            onCameraIdleCenter?(c.latitude, c.longitude)
        }
    }
}
