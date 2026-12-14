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

struct MapLibreView: UIViewRepresentable {
    let members: [GroupMemberLiveDto]
    let bubbles: [BubbleDto]
    let showBubbles: Bool
    let historySegments: [ActivitySegmentDto]
    let scrubberPoint: PathCoordinateDto?
    let bubbleDraft: BubbleDraft?
    let cameraTarget: CameraTarget?
    let isDark: Bool
    var onCameraIdleCenter: ((Double, Double) -> Void)? = nil

    private static let lightStyleURL = URL(string: "https://tiles.openfreemap.org/styles/liberty")!
    private static let darkStyleURL = URL(string: "https://tiles.openfreemap.org/styles/dark")!

    func makeCoordinator() -> Coordinator {
        Coordinator(onCameraIdleCenter: onCameraIdleCenter)
    }

    func makeUIView(context: Context) -> MLNMapView {
        let mapView = MLNMapView(frame: .zero, styleURL: isDark ? Self.darkStyleURL : Self.lightStyleURL)
        mapView.delegate = context.coordinator
        mapView.compassView.isHidden = true
        mapView.logoView.isHidden = true
        mapView.setCenter(CLLocationCoordinate2D(latitude: 14.5995, longitude: 120.9842), zoomLevel: 12, animated: false)
        context.coordinator.lastDark = isDark
        return mapView
    }

    func updateUIView(_ mapView: MLNMapView, context: Context) {
        context.coordinator.onCameraIdleCenter = onCameraIdleCenter

        if context.coordinator.lastDark != isDark {
            context.coordinator.lastDark = isDark
            context.coordinator.styleLoaded = false
            mapView.styleURL = isDark ? Self.darkStyleURL : Self.lightStyleURL
        }

        context.coordinator.pendingUpdate = { style in
            self.applyData(to: style)
        }
        if context.coordinator.styleLoaded, let style = mapView.style {
            applyData(to: style)
        }

        if let target = cameraTarget, context.coordinator.lastCameraSeq != target.seq {
            context.coordinator.lastCameraSeq = target.seq
            mapView.setCenter(
                CLLocationCoordinate2D(latitude: target.latitude, longitude: target.longitude),
                zoomLevel: target.zoom,
                animated: true
            )
        }
    }

    private func applyData(to style: MLNStyle) {
        ensureLayers(style)

        // 1. Bubbles
        var bubbleShapes: [MLNPolygonFeature] = []
        if showBubbles {
            for b in bubbles where b.isActive {
                var coords = SankaGeoMath.geodesicCircleCoordinates(latDeg: b.centerLat, lngDeg: b.centerLng, radiusMeters: b.radiusM)
                let poly = MLNPolygonFeature(coordinates: &coords, count: UInt(coords.count))
                poly.attributes = ["name": b.name]
                bubbleShapes.append(poly)
            }
        }
        (style.source(withIdentifier: "sanka-bubbles-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: bubbleShapes)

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

        // 5. Live members
        var memberPts: [MLNPointFeature] = []
        for m in members {
            guard let loc = m.location else { continue }
            let pt = MLNPointFeature()
            pt.coordinate = CLLocationCoordinate2D(latitude: loc.latitude, longitude: loc.longitude)
            pt.attributes = ["label": m.displayName]
            memberPts.append(pt)
        }
        (style.source(withIdentifier: "sanka-members-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: memberPts)
    }

    private func ensureLayers(_ style: MLNStyle) {
        let sourceIDs = [
            "sanka-bubbles-src", "sanka-draft-src",
            "sanka-drive-src", "sanka-other-src", "sanka-walk-src",
            "sanka-stops-src", "sanka-scrubber-src", "sanka-members-src"
        ]
        for id in sourceIDs where style.source(withIdentifier: id) == nil {
            style.addSource(MLNShapeSource(identifier: id, features: [], options: nil))
        }

        if style.layer(withIdentifier: "sanka-bubbles-fill") == nil,
           let src = style.source(withIdentifier: "sanka-bubbles-src") {
            let fill = MLNFillStyleLayer(identifier: "sanka-bubbles-fill", source: src)
            fill.fillColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            fill.fillOpacity = NSExpression(forConstantValue: 0.16)
            style.addLayer(fill)

            let stroke = MLNLineStyleLayer(identifier: "sanka-bubbles-stroke", source: src)
            stroke.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            stroke.lineWidth = NSExpression(forConstantValue: 2.4)
            style.addLayer(stroke)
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

        if style.layer(withIdentifier: "sanka-members-dot") == nil,
           let src = style.source(withIdentifier: "sanka-members-src") {
            let halo = MLNCircleStyleLayer(identifier: "sanka-members-halo", source: src)
            halo.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#2DD4BF"))
            halo.circleRadius = NSExpression(forConstantValue: 19.0)
            halo.circleOpacity = NSExpression(forConstantValue: 0.28)
            style.addLayer(halo)

            let dot = MLNCircleStyleLayer(identifier: "sanka-members-dot", source: src)
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            dot.circleRadius = NSExpression(forConstantValue: 12.0)
            dot.circleStrokeWidth = NSExpression(forConstantValue: 3.0)
            dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            style.addLayer(dot)

            let label = MLNSymbolStyleLayer(identifier: "sanka-members-label", source: src)
            label.text = NSExpression(forKeyPath: "label")
            label.textFontSize = NSExpression(forConstantValue: 12.0)
            label.textOffset = NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: 0, dy: 1.8)))
            label.textColor = NSExpression(forConstantValue: UIColor.white)
            label.textHaloColor = NSExpression(forConstantValue: UIColor(hexString: "#0F172A"))
            label.textHaloWidth = NSExpression(forConstantValue: 1.6)
            style.addLayer(label)
        }
    }

    final class Coordinator: NSObject, MLNMapViewDelegate {
        var lastDark: Bool = false
        var styleLoaded: Bool = false
        var lastCameraSeq: UUID?
        var pendingUpdate: ((MLNStyle) -> Void)?
        var onCameraIdleCenter: ((Double, Double) -> Void)?

        init(onCameraIdleCenter: ((Double, Double) -> Void)?) {
            self.onCameraIdleCenter = onCameraIdleCenter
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
