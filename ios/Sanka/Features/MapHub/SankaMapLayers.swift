import MapLibre
import UIKit

/// Every Sanka overlay on the map (sources, layers, extra images), built in one place so a unit
/// test can construct all of them: a malformed style expression throws when it is built, and the
/// map builds these right after its style loads, so a bad one would crash the app on launch.
enum SankaMapLayers {
    static let sourceIDs = [
        "sanka-bubbles-src", "sanka-bubble-icons-src", "sanka-draft-src",
        "sanka-dim-src", "sanka-glow-src",
        "sanka-drive-src", "sanka-other-src", "sanka-walk-src",
        "sanka-stops-src", "sanka-scrubber-src", "sanka-replay-current-src",
        "sanka-replay-trail-src", "sanka-replay-dot-src", "sanka-members-src"
    ]

    /// Journey lines while a replay plays: they only take their activity color behind the dot.
    static func ghostColor(dark: Bool) -> UIColor { UIColor(hexString: dark ? "#7B8494" : "#A9B1BD") }

    /// Soft neutral halo under the activity being replayed (no color until the dot passes).
    static func currentHaloColor(dark: Bool) -> UIColor { UIColor(hexString: dark ? "#E2E8F0" : "#475569") }

    /// Base colors of the activity path layers, restored when a replay ends.
    static let pathLayerColors: [(id: String, hex: String)] = [
        ("sanka-walk-line", "#10B981"), ("sanka-drive-line", "#6366F1"), ("sanka-other-line", "#F59E0B")
    ]

    /// `act` → activity color, without parsing an expression format string.
    static func activityColorExpression(_ key: String) -> NSExpression {
        let buckets = ["walking", "running", "driving"]
        var colors: [NSExpression: NSExpression] = [:]
        for b in buckets {
            colors[NSExpression(forConstantValue: b)] = NSExpression(forConstantValue: UIColor(hexString: SankaColors.activityHex(b)))
        }
        return NSExpression(
            forMLNMatchingKey: NSExpression(forKeyPath: key),
            in: colors,
            default: NSExpression(forConstantValue: UIColor(hexString: SankaColors.activityHex("stationary")))
        )
    }

    /// Images the layers use besides the PhotoPins themselves.
    static func registerImages(_ style: MLNStyle) {
        for bucket in MemberPinsController.movingBadges {
            let name = "sanka-badge-img-\(bucket)"
            if style.image(forName: name) == nil {
                style.setImage(PhotoPinRenderer.renderActivityBadge(bucket), forName: name)
            }
        }
    }

    /// All overlay layers in drawing order.
    static func makeLayers(dark: Bool, source: (String) -> MLNSource?) -> [MLNStyleLayer] {
        var layers: [MLNStyleLayer] = []
        func round(_ line: MLNLineStyleLayer) {
            line.lineCap = NSExpression(forConstantValue: "round")
            line.lineJoin = NSExpression(forConstantValue: "round")
        }

        if let src = source("sanka-bubbles-src") {
            let fill = MLNFillStyleLayer(identifier: "sanka-bubbles-fill", source: src)
            fill.fillColor = NSExpression(forConstantValue: UIColor(hexString: "#448AFF"))
            fill.fillOpacity = NSExpression(forConstantValue: 0.16)
            layers.append(fill)

            let stroke = MLNLineStyleLayer(identifier: "sanka-bubbles-stroke", source: src)
            stroke.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#448AFF"))
            stroke.lineWidth = NSExpression(forConstantValue: 2.4)
            layers.append(stroke)
        }

        if let src = source("sanka-bubble-icons-src") {
            let symbol = MLNSymbolStyleLayer(identifier: "sanka-bubbles-icons", source: src)
            symbol.iconImageName = NSExpression(forKeyPath: "bubble_icon")
            symbol.iconAnchor = NSExpression(forConstantValue: "center")
            symbol.iconAllowsOverlap = NSExpression(forConstantValue: true)
            symbol.iconIgnoresPlacement = NSExpression(forConstantValue: true)
            layers.append(symbol)
        }

        if let src = source("sanka-draft-src") {
            let fill = MLNFillStyleLayer(identifier: "sanka-draft-fill", source: src)
            fill.fillColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            fill.fillOpacity = NSExpression(forConstantValue: 0.24)
            layers.append(fill)

            let stroke = MLNLineStyleLayer(identifier: "sanka-draft-stroke", source: src)
            stroke.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            stroke.lineWidth = NSExpression(forConstantValue: 3.0)
            stroke.lineDashPattern = NSExpression(forConstantValue: [2.5, 1.8])
            layers.append(stroke)
        }

        // The rest of the range while a journey is selected: faint, so the journey stands out
        if let src = source("sanka-dim-src") {
            let line = MLNLineStyleLayer(identifier: "sanka-dim-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#94A3B8"))
            line.lineOpacity = NSExpression(forConstantValue: 0.5)
            line.lineWidth = NSExpression(forConstantValue: 3.4)
            round(line)
            layers.append(line)
        }

        // Halo under the selected journey
        if let src = source("sanka-glow-src") {
            let outer = MLNLineStyleLayer(identifier: "sanka-glow-outer", source: src)
            outer.lineColor = NSExpression(forConstantValue: UIColor(hexString: "#448AFF"))
            outer.lineOpacity = NSExpression(forConstantValue: 0.24)
            outer.lineWidth = NSExpression(forConstantValue: 17.0)
            outer.lineBlur = NSExpression(forConstantValue: 5.0)
            round(outer)
            layers.append(outer)

            let line = MLNLineStyleLayer(identifier: "sanka-glow-line", source: src)
            line.lineColor = NSExpression(forConstantValue: UIColor.white)
            line.lineOpacity = NSExpression(forConstantValue: 0.95)
            line.lineWidth = NSExpression(forConstantValue: 9.5)
            round(line)
            layers.append(line)
        }

        // Driving (any vehicle), running and walking paths
        let paths: [(id: String, src: String, width: Double, dashed: Bool)] = [
            ("sanka-drive-line", "sanka-drive-src", 5.2, false),
            ("sanka-other-line", "sanka-other-src", 4.6, false),
            ("sanka-walk-line", "sanka-walk-src", 4.2, true)
        ]
        for p in paths {
            guard let src = source(p.src) else { continue }
            let line = MLNLineStyleLayer(identifier: p.id, source: src)
            let hex = pathLayerColors.first { $0.id == p.id }?.hex ?? "#6366F1"
            line.lineColor = NSExpression(forConstantValue: UIColor(hexString: hex))
            line.lineWidth = NSExpression(forConstantValue: p.width)
            if p.dashed {
                line.lineCap = NSExpression(forConstantValue: "round")
                line.lineDashPattern = NSExpression(forConstantValue: [1.6, 1.8])
            } else {
                round(line)
            }
            layers.append(line)
        }

        if let src = source("sanka-stops-src") {
            let dot = MLNCircleStyleLayer(identifier: "sanka-stops-dot", source: src)
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#7F848E"))
            dot.circleRadius = NSExpression(forConstantValue: 8.0)
            dot.circleStrokeWidth = NSExpression(forConstantValue: 2.5)
            dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            layers.append(dot)
        }

        if let src = source("sanka-scrubber-src") {
            let halo = MLNCircleStyleLayer(identifier: "sanka-scrubber-halo", source: src)
            halo.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            halo.circleRadius = NSExpression(forConstantValue: 16.0)
            halo.circleOpacity = NSExpression(forConstantValue: 0.28)
            layers.append(halo)

            let dot = MLNCircleStyleLayer(identifier: "sanka-scrubber-dot", source: src)
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#0D9488"))
            dot.circleRadius = NSExpression(forConstantValue: 8.5)
            dot.circleStrokeWidth = NSExpression(forConstantValue: 3.0)
            dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            layers.append(dot)
        }

        // Journey replay: a soft halo along the activity being replayed, the covered trail in each
        // activity's color, and a marker in the current activity's color
        if let src = source("sanka-replay-current-src") {
            let halo = MLNLineStyleLayer(identifier: "sanka-replay-current", source: src)
            halo.lineColor = NSExpression(forConstantValue: currentHaloColor(dark: dark))
            halo.lineOpacity = NSExpression(forConstantValue: dark ? 0.16 : 0.18)
            halo.lineWidth = NSExpression(forConstantValue: 16.0)
            halo.lineBlur = NSExpression(forConstantValue: 5.0)
            round(halo)
            layers.append(halo)
        }
        if let src = source("sanka-replay-trail-src") {
            let casing = MLNLineStyleLayer(identifier: "sanka-replay-trail-casing", source: src)
            casing.lineColor = NSExpression(forConstantValue: UIColor.white)
            casing.lineOpacity = NSExpression(forConstantValue: 0.8)
            casing.lineWidth = NSExpression(forConstantValue: 10.0)
            casing.lineBlur = NSExpression(forConstantValue: 2.5)
            round(casing)
            layers.append(casing)

            let line = MLNLineStyleLayer(identifier: "sanka-replay-trail", source: src)
            line.lineColor = activityColorExpression("act")
            line.lineWidth = NSExpression(forConstantValue: 6.0)
            round(line)
            layers.append(line)
        }
        if let src = source("sanka-replay-dot-src") {
            let halo = MLNCircleStyleLayer(identifier: "sanka-replay-halo", source: src)
            halo.circleColor = NSExpression(forConstantValue: UIColor(hexString: PhotoPinRenderer.pinCoralRedHex))
            halo.circleRadius = NSExpression(forConstantValue: 18.0)
            halo.circleOpacity = NSExpression(forConstantValue: 0.3)
            halo.circleBlur = NSExpression(forConstantValue: 0.6)
            layers.append(halo)

            let dot = MLNCircleStyleLayer(identifier: "sanka-replay-dot", source: src)
            dot.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#7F848E"))
            dot.circleRadius = NSExpression(forConstantValue: 9.0)
            dot.circleStrokeWidth = NSExpression(forConstantValue: 3.5)
            dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            layers.append(dot)
        }

        if let src = source("sanka-members-src") {
            let alpha = NSExpression(forKeyPath: "pin_alpha")
            let anchor = MLNCircleStyleLayer(identifier: "sanka-members-anchor", source: src)
            anchor.circleColor = NSExpression(forConstantValue: UIColor(hexString: "#EA4335"))
            anchor.circleRadius = NSExpression(forConstantValue: 5.0)
            anchor.circleOpacity = NSExpression(forFunction: "multiply:by:", arguments: [NSExpression(forConstantValue: 0.42), alpha])
            anchor.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
            anchor.circleStrokeWidth = NSExpression(forConstantValue: 1.5)
            anchor.circleStrokeOpacity = alpha
            layers.append(anchor)

            // Pure icon-only SymbolLayer so OpenFreeMap font glyphs never block PhotoPin rendering.
            // Merging and splitting animate each pin's scale, opacity and a little wobble.
            let symbol = MLNSymbolStyleLayer(identifier: "sanka-members-photopin", source: src)
            symbol.iconImageName = NSExpression(forKeyPath: "pin_icon")
            symbol.iconAnchor = NSExpression(forConstantValue: "bottom")
            symbol.iconScale = NSExpression(forKeyPath: "pin_scale")
            symbol.iconOpacity = alpha
            symbol.iconRotation = NSExpression(forKeyPath: "pin_rot")
            symbol.iconRotationAlignment = NSExpression(forConstantValue: "viewport")
            symbol.iconAllowsOverlap = NSExpression(forConstantValue: true)
            symbol.iconIgnoresPlacement = NSExpression(forConstantValue: true)
            layers.append(symbol)

            // Moving people: a sonar ring and an animated activity badge on the pin's speed chip
            let pulse = MLNCircleStyleLayer(identifier: "sanka-badge-pulse", source: src)
            pulse.predicate = NSPredicate(format: "badge IN %@", MemberPinsController.movingBadges)
            pulse.circleOpacity = NSExpression(forConstantValue: 0)
            pulse.circleRadius = NSExpression(forConstantValue: 11)
            pulse.circleStrokeColor = activityColorExpression("badge")
            pulse.circleStrokeWidth = NSExpression(forConstantValue: 2.2)
            pulse.circleStrokeOpacity = NSExpression(forConstantValue: 0.6)
            pulse.circleTranslation = NSExpression(forConstantValue: NSValue(cgVector: PhotoPinRenderer.badgeOffset))
            pulse.circleTranslationAnchor = NSExpression(forConstantValue: "viewport")
            layers.append(pulse)

            for bucket in MemberPinsController.movingBadges {
                let layer = MLNSymbolStyleLayer(identifier: "sanka-badge-\(bucket)", source: src)
                layer.predicate = NSPredicate(format: "badge == %@", bucket)
                layer.iconImageName = NSExpression(forConstantValue: "sanka-badge-img-\(bucket)")
                layer.iconAnchor = NSExpression(forConstantValue: "center")
                layer.iconTranslation = NSExpression(forConstantValue: NSValue(cgVector: PhotoPinRenderer.badgeOffset))
                layer.iconTranslationAnchor = NSExpression(forConstantValue: "viewport")
                layer.iconAllowsOverlap = NSExpression(forConstantValue: true)
                layer.iconIgnoresPlacement = NSExpression(forConstantValue: true)
                layers.append(layer)
            }
        }
        return layers
    }

    /// Builds every layer (both themes) on throwaway sources and returns their identifiers.
    static func validationLayerIdentifiers() -> [String] {
        var sources: [String: MLNSource] = [:]
        for id in sourceIDs { sources[id] = MLNShapeSource(identifier: id, features: [], options: nil) }
        let light = makeLayers(dark: false) { sources[$0] }
        _ = makeLayers(dark: true) { sources[$0] }
        // Ghosting during a replay sets these at runtime; make sure they convert too.
        for case let line as MLNLineStyleLayer in light where pathLayerColors.contains(where: { $0.id == line.identifier }) {
            line.lineColor = NSExpression(forConstantValue: ghostColor(dark: false))
            line.lineOpacity = NSExpression(forConstantValue: 0.6)
        }
        return light.map(\.identifier)
    }
}
