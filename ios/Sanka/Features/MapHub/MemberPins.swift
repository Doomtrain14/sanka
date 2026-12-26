import CoreLocation
import MapLibre
import QuartzCore
import UIKit

/// On-screen footprint of PhotoPins (points), used to decide when two pins would touch.
enum PinFootprint {
    /// Half the width of a single pin head; two side by side touch below twice this.
    static let singleHalf: CGFloat = 29
    /// Half width of a moving pin, whose speed chip sticks out to the right.
    static let movingHalf: CGFloat = 36
    /// Half width of a shared pin's two-photo capsule.
    static let groupHalf: CGFloat = 44
    /// A pin (with its name label) is this tall; one directly above another touches below it.
    static let touchHeight: CGFloat = 96
}

/// A person's pin anchor on screen, in points.
struct ScreenPin {
    let id: String
    let x: CGFloat
    let y: CGFloat
    var moving: Bool = false
}

enum PinClustering {
    /// People within this distance are really together (one shared speed; tapping opens a friend).
    /// Shared pins spread wider only merged because of the zoom, so tapping zooms in to split them.
    static let togetherRadiusM = 60.0

    /// Groups pins whose on-screen footprints touch at the current zoom, closest pair first. Two pins
    /// touch when their anchors fall inside an ellipse as wide as both pins and as tall as one pin.
    /// Pins that were already together need 15% more room to split again, so they don't flicker
    /// when the zoom sits right at the threshold.
    static func clusterOnScreen(
        _ pins: [ScreenPin],
        halfWidth: (Int, Bool) -> CGFloat = { count, moving in
            count > 1 ? PinFootprint.groupHalf : (moving ? PinFootprint.movingHalf : PinFootprint.singleHalf)
        },
        touchHeight: CGFloat = PinFootprint.touchHeight,
        previousGroupOf: [String: String] = [:]
    ) -> [[String]] {
        struct Cluster { var ids: [String]; var x: CGFloat; var y: CGFloat; var moving: Bool }
        var clusters = pins.map { Cluster(ids: [$0.id], x: $0.x, y: $0.y, moving: $0.moving) }
        while clusters.count > 1 {
            var best: (i: Int, j: Int, d: CGFloat)?
            for i in clusters.indices {
                for j in (i + 1)..<clusters.count {
                    let a = clusters[i], b = clusters[j]
                    let wasTogether = a.ids.contains { ia in
                        guard let g = previousGroupOf[ia] else { return false }
                        return b.ids.contains { previousGroupOf[$0] == g }
                    }
                    let slack: CGFloat = wasTogether ? 1.15 : 1
                    let w = (halfWidth(a.ids.count, a.moving) + halfWidth(b.ids.count, b.moving)) * slack
                    let h = touchHeight * slack
                    let nx = (a.x - b.x) / w, ny = (a.y - b.y) / h
                    let d = nx * nx + ny * ny
                    if d < (best?.d ?? 1) { best = (i, j, d) }
                }
            }
            guard let pair = best else { break }
            let b = clusters.remove(at: pair.j)
            var a = clusters[pair.i]
            let n = CGFloat(a.ids.count + b.ids.count)
            a.x = (a.x * CGFloat(a.ids.count) + b.x * CGFloat(b.ids.count)) / n
            a.y = (a.y * CGFloat(a.ids.count) + b.y * CGFloat(b.ids.count)) / n
            a.ids += b.ids
            a.moving = false
            clusters[pair.i] = a
        }
        return clusters.map(\.ids)
    }

    /// Damped spring from 0 to 1 at `seconds` after release: overshoots ~20% and wobbles back.
    static func spring(_ seconds: Double, frequency: Double = 2.4, damping: Double = 0.42) -> Double {
        guard seconds > 0 else { return 0 }
        let w = 2 * Double.pi * frequency
        let wd = w * (1 - damping * damping).squareRoot()
        return 1 - exp(-damping * w * seconds) * (cos(wd * seconds) + damping * w / wd * sin(wd * seconds))
    }

    /// Decaying side-to-side tilt (degrees) a pin does after it lands, pivoting on its tip.
    static func wobble(_ seconds: Double, amplitude: Double) -> Double {
        guard seconds > 0 else { return 0 }
        return amplitude * exp(-5.5 * seconds) * sin(2 * .pi * 2.6 * seconds)
    }

    /// Current speed in km/h when the person is walking, running or driving right now, else nil.
    static func movingSpeedKmh(_ loc: LiveLocationDto?, now: Date = Date()) -> Int? {
        guard let loc else { return nil }
        let activity = loc.displayActivity(at: now)
        guard activity != "unknown", activity != "stationary" else { return nil }
        let kmh = loc.speedMPS * 3.6
        guard kmh >= 1.5 else { return nil }
        return Int(kmh.rounded())
    }
}

/// Draws the members' PhotoPins. Pins that would touch on screen merge into one shared pin;
/// zooming in splits them again. Both changes animate: pins glide into (or out of) the shared pin
/// while it pops in (or fades away). Moving people's activity badges bob on their own layers.
/// Used from the map's delegate callbacks, which all run on the main thread.
///
/// Changing the map's pin source re-tiles it and re-places every symbol, far too slow to do each
/// frame, so while pins merge or split the moving ones are image views over the map whose
/// position, scale, tilt and opacity change each frame; the map takes over again just before the
/// animation ends.
final class MemberPinsController: NSObject {
    static let movingBadges = ["walking", "running", "driving"]

    private struct Pin {
        /// Who is in this pin (stable identity across updates).
        let key: String
        let iconKey: String
        let coordinate: CLLocationCoordinate2D
        /// Person opened when the pin is tapped.
        let tapId: String
        let memberIds: [String]
        /// Activity of the animated badge for a moving single pin.
        let badge: String?
        /// Spread-out shared pin: tapping zooms in until it splits.
        let zoomTo: [CLLocationCoordinate2D]?
    }

    private var images = Set<String>()
    /// The pictures behind `images`, so animating views can show the same PhotoPin.
    private var pinImages: [String: UIImage] = [:]
    /// Views over the map (same frame as the map) for pins that are merging or splitting.
    private weak var overlay: UIView?
    private weak var transitionMap: MLNMapView?
    private var sprites: [UIImageView] = []
    private var members: [GroupMemberLiveDto] = []
    private var serverURL = ""
    private var selfId: String?
    private var shown: [Pin] = []
    private var lastZoom: Double = -1
    private var lastDirection: Double = -1
    /// Where everyone's pins went while a journey replay plays (into the replay pin), or nil.
    private var gatheredAt: CLLocationCoordinate2D?

    private var transition: CADisplayLink?
    private var transitionStart: CFTimeInterval = 0
    private var transitionFrame: ((Double) -> Void)?
    private var transitionDone: (() -> Void)?

    private var badgeLink: CADisplayLink?
    private var badgeStart: CFTimeInterval = 0
    private weak var badgeStyle: MLNStyle?

    /// Adds the view the merge and split animations draw in, over the map.
    func attach(to mapView: MLNMapView) {
        guard overlay == nil else { return }
        let host = UIView(frame: mapView.bounds)
        host.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        host.isUserInteractionEnabled = false
        host.backgroundColor = .clear
        mapView.addSubview(host)
        overlay = host
    }

    /// The style was replaced: its images and sources are gone.
    func reset() {
        stopTransition()
        stopBadgeLoop()
        images.removeAll()
        pinImages.removeAll()
        shown = []
        lastZoom = -1
        gatheredAt = nil
    }

    /// Hides every pin into the replay pin at `point`, the way pins merge into a shared pin: they
    /// glide into it and fade. Until `release`, updates and zooming leave them hidden.
    func gather(mapView: MLNMapView, style: MLNStyle, at point: CLLocationCoordinate2D) {
        guard gatheredAt == nil else { return }
        gatheredAt = point
        stopTransition()
        animate(mapView, style, from: shown, to: [], gatherPoint: point)
    }

    /// Brings the pins back out of the replay pin at `point` (where they were gathered if nil), the
    /// way a shared pin splits: each flies out to its spot, overshoots a touch and wobbles.
    func release(mapView: MLNMapView, style: MLNStyle, at point: CLLocationCoordinate2D?) {
        guard let gathered = gatheredAt else { return }
        gatheredAt = nil
        lastZoom = mapView.zoomLevel
        lastDirection = mapView.direction
        var missing: [URL] = []
        let target = cluster(mapView).map { buildPin(style, $0, missing: &missing) }
        stopTransition()
        animate(mapView, style, from: [], to: target, gatherPoint: point ?? gathered)
    }

    func update(mapView: MLNMapView, style: MLNStyle, members: [GroupMemberLiveDto], serverURL: String, selfId: String?) -> [URL] {
        self.members = members
        self.serverURL = serverURL
        self.selfId = selfId
        return refresh(mapView: mapView, style: style, dataChanged: true)
    }

    /// Panning keeps everyone's relative screen positions, so only zooming or rotating regroups.
    /// Throttled in flight so camera fly-to animations don't re-cluster on every 120Hz frame.
    func cameraChanged(mapView: MLNMapView, style: MLNStyle) {
        guard abs(mapView.zoomLevel - lastZoom) > 0.18 || abs(mapView.direction - lastDirection) > 2.0 else { return }
        _ = refresh(mapView: mapView, style: style, dataChanged: false)
    }

    /// Runs an exact clustering pass once the camera finishes moving.
    func cameraSettled(mapView: MLNMapView, style: MLNStyle) {
        guard abs(mapView.zoomLevel - lastZoom) > 0.005 || abs(mapView.direction - lastDirection) > 0.5 else { return }
        _ = refresh(mapView: mapView, style: style, dataChanged: false)
    }

    /// Returns photos that still need downloading.
    @discardableResult
    private func refresh(mapView: MLNMapView, style: MLNStyle, dataChanged: Bool) -> [URL] {
        guard gatheredAt == nil else { return [] }
        lastZoom = mapView.zoomLevel
        lastDirection = mapView.direction
        let groups = cluster(mapView)
        let keys = Set(groups.map { $0.map(\.userId).joined(separator: "|") })
        if !dataChanged && keys == Set(shown.map(\.key)) { return [] }
        var missing: [URL] = []
        let target = groups.map { buildPin(style, $0, missing: &missing) }
        let from = shown
        stopTransition()
        if Set(target.map(\.key)) == Set(from.map(\.key)) {
            commit(style, target)
        } else {
            animate(mapView, style, from: from, to: target)
        }
        return missing
    }

    private func cluster(_ mapView: MLNMapView) -> [[GroupMemberLiveDto]] {
        let located = members.filter { $0.location != nil }
        guard !located.isEmpty else { return [] }
        let now = Date()
        let screen = located.map { m -> ScreenPin in
            let loc = m.location!
            let p = mapView.convert(CLLocationCoordinate2D(latitude: loc.latitude, longitude: loc.longitude), toPointTo: mapView)
            return ScreenPin(id: m.userId, x: p.x, y: p.y, moving: PinClustering.movingSpeedKmh(loc, now: now) != nil)
        }
        var previous: [String: String] = [:]
        for p in shown { for id in p.memberIds { previous[id] = p.key } }
        let ids = PinClustering.clusterOnScreen(screen, previousGroupOf: previous)
        let byId = Dictionary(located.map { ($0.userId, $0) }, uniquingKeysWith: { a, _ in a })
        return ids.map { group in
            let ms = group.compactMap { byId[$0] }
            return ms.filter { $0.userId == selfId } + ms.filter { $0.userId != selfId }
        }
    }

    private func photo(_ m: GroupMemberLiveDto, missing: inout [URL]) -> (UIImage?, String) {
        let url = AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: m.avatarURL)
        let img = AvatarImageCache.shared.cachedImage(for: url)
        if let url, img == nil { missing.append(url) }
        return (img, img != nil ? (url?.absoluteString ?? "img") : "init")
    }

    private func buildPin(_ style: MLNStyle, _ group: [GroupMemberLiveDto], missing: inout [URL]) -> Pin {
        let key = group.map(\.userId).joined(separator: "|")
        let now = Date()
        if group.count == 1, let m = group.first, let loc = m.location {
            let (img, tag) = photo(m, missing: &missing)
            let bucket = loc.displayActivity(at: now)
            let isSelf = m.userId == selfId
            let speed = PinClustering.movingSpeedKmh(loc, now: now)
            let iconKey = "sanka-pin-\(m.userId)-\(bucket)-\(isSelf ? "me" : "fr")-\(tag.hashValue)-\(m.displayName.hashValue)-\(speed.map(String.init) ?? "s")"
            if !images.contains(iconKey) {
                let image = PhotoPinRenderer.renderPin(
                    avatar: img,
                    displayName: m.displayName,
                    avatarColorHex: m.avatarColor,
                    activityType: bucket,
                    isSelf: isSelf,
                    speedKmh: speed
                )
                style.setImage(image, forName: iconKey)
                pinImages[iconKey] = image
                images.insert(iconKey)
            }
            return Pin(key: key, iconKey: iconKey, coordinate: CLLocationCoordinate2D(latitude: loc.latitude, longitude: loc.longitude),
                       tapId: m.userId, memberIds: [m.userId], badge: speed != nil ? bucket : nil, zoomTo: nil)
        }

        var parts: [PhotoPinRenderer.TogetherMember] = []
        var tagKey = ""
        for m in group {
            let (img, tag) = photo(m, missing: &missing)
            let bucket = m.location?.displayActivity(at: now) ?? "unknown"
            let first = m.displayName.split(separator: " ").first.map(String.init) ?? m.displayName
            parts.append(PhotoPinRenderer.TogetherMember(
                avatar: img,
                label: m.userId == selfId ? "You" : first,
                displayName: m.displayName,
                avatarColorHex: m.avatarColor,
                activityType: bucket
            ))
            tagKey += "|\(m.userId):\(bucket):\(tag.hashValue):\(m.displayName.hashValue)"
        }
        let locs = group.compactMap(\.location)
        var spread = 0.0
        for i in locs.indices {
            for j in (i + 1)..<locs.count {
                spread = max(spread, MemberPresence.distanceMeters(locs[i].latitude, locs[i].longitude, locs[j].latitude, locs[j].longitude))
            }
        }
        let together = spread < PinClustering.togetherRadiusM
        // Travelling together (everyone moving, e.g. in one car): show how fast the group goes. Pins
        // merged only because the map is zoomed out don't share a speed.
        let speeds = group.compactMap { PinClustering.movingSpeedKmh($0.location, now: now) }
        let speed = together && speeds.count == group.count ? Int((Double(speeds.reduce(0, +)) / Double(speeds.count)).rounded()) : nil
        let iconKey = "sanka-tog-\(tagKey.hashValue)-\(speed.map(String.init) ?? "s")"
        if !images.contains(iconKey) {
            let image = PhotoPinRenderer.renderTogetherPin(members: parts, containsSelf: group.contains { $0.userId == selfId }, speedKmh: speed)
            style.setImage(image, forName: iconKey)
            pinImages[iconKey] = image
            images.insert(iconKey)
        }
        let center = CLLocationCoordinate2D(
            latitude: locs.map(\.latitude).reduce(0, +) / Double(max(1, locs.count)),
            longitude: locs.map(\.longitude).reduce(0, +) / Double(max(1, locs.count))
        )
        return Pin(
            key: key,
            iconKey: iconKey,
            coordinate: center,
            // Tapping a shared pin focuses a friend rather than yourself.
            tapId: group.first { $0.userId != selfId }?.userId ?? group[0].userId,
            memberIds: group.map(\.userId),
            badge: nil,
            zoomTo: together ? nil : locs.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) }
        )
    }

    private func feature(_ pin: Pin, at c: CLLocationCoordinate2D, scale: Double, alpha: Double, rotation: Double = 0, withBadge: Bool) -> MLNPointFeature {
        let pt = MLNPointFeature()
        pt.coordinate = c
        var attrs: [String: Any] = [
            "pin_icon": pin.iconKey,
            "user_id": pin.tapId,
            "pin_scale": scale,
            "pin_alpha": alpha,
            "pin_rot": rotation
        ]
        if let pts = pin.zoomTo {
            attrs["zoom_to"] = pts.map { "\($0.latitude),\($0.longitude)" }.joined(separator: ";")
        }
        if withBadge, let badge = pin.badge {
            attrs["badge"] = badge
        }
        pt.attributes = attrs
        return pt
    }

    private func push(_ style: MLNStyle, _ features: [MLNPointFeature]) {
        (style.source(withIdentifier: "sanka-members-src") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: features)
    }

    private func commit(_ style: MLNStyle, _ pins: [Pin]) {
        shown = pins
        push(style, pins.map { feature($0, at: $0.coordinate, scale: 1, alpha: 1, withBadge: true) })
        updateBadgeLoop(style, moving: pins.contains { $0.badge != nil })
        // Drop pictures no pin uses any more (old speeds, old groupings) so memory stays flat.
        let inUse = Set(pins.map(\.iconKey))
        for key in images where !inUse.contains(key) {
            style.removeImage(forName: key)
            images.remove(key)
            pinImages.removeValue(forKey: key)
        }
    }

    /// A PhotoPin drawn as a view over the map, pivoting on its anchor (bottom center) like the symbol.
    private func makeSprite(_ pin: Pin, in host: UIView) -> UIImageView? {
        guard let image = pinImages[pin.iconKey] else { return nil }
        let view = UIImageView(image: image)
        view.frame = CGRect(origin: .zero, size: image.size)
        view.layer.anchorPoint = CGPoint(x: 0.5, y: 1)
        view.isUserInteractionEnabled = false
        view.alpha = 0
        host.addSubview(view)
        sprites.append(view)
        return view
    }

    private func place(_ view: UIImageView, at c: CLLocationCoordinate2D, in mapView: MLNMapView, host: UIView,
                       scale: Double, alpha: Double, rotation: Double = 0) {
        view.center = mapView.convert(c, toPointTo: host)
        view.transform = CGAffineTransform(scaleX: scale, y: scale).rotated(by: rotation * .pi / 180)
        view.alpha = min(1, max(0, alpha))
    }

    private func clearSprites() {
        sprites.forEach { $0.removeFromSuperview() }
        sprites.removeAll()
    }

    /// Merging: the pins slide into the shared pin and fade, then it lands with a springy bounce and
    /// a little wobble on its tip. Splitting: the shared pin puffs and fades while each person's pin
    /// flies out to its spot, overshoots a touch and settles, wobbling. With a `gatherPoint`, pins
    /// leaving without a new pin to go to merge into that point, and new pins split out of it.
    private func animate(_ mapView: MLNMapView, _ style: MLNStyle, from: [Pin], to: [Pin], gatherPoint: CLLocationCoordinate2D? = nil) {
        guard let host = overlay, host.window != nil else {
            commit(style, to)
            return
        }
        let fromKeys = Set(from.map(\.key)), toKeys = Set(to.map(\.key))
        var fromByMember: [String: Pin] = [:], toByMember: [String: Pin] = [:]
        for p in from { for id in p.memberIds { fromByMember[id] = p } }
        for p in to { for id in p.memberIds { toByMember[id] = p } }
        let staying = to.filter { fromKeys.contains($0.key) }

        struct Entering { let pin: Pin; let origin: CLLocationCoordinate2D; let merged: Bool; let tilt: Double }
        struct Exiting { let pin: Pin; let dest: CLLocationCoordinate2D; let absorbed: Bool }
        let entering: [Entering] = to.filter { !fromKeys.contains($0.key) }.enumerated().map { i, p in
            let sources = Set(p.memberIds.compactMap { fromByMember[$0]?.key })
            let origin = fromByMember[p.memberIds[0]]?.coordinate ?? gatherPoint ?? p.coordinate
            // Tilt away from where it came from so a split looks like the pins spring apart.
            let dx = p.coordinate.longitude - origin.longitude
            let tilt = sources.count > 1 ? (i % 2 == 0 ? 10.0 : -10.0) : (dx >= 0 ? 8.0 : -8.0)
            return Entering(pin: p, origin: origin, merged: sources.count > 1, tilt: tilt)
        }
        let exiting: [Exiting] = from.filter { !toKeys.contains($0.key) }.map { p in
            let targets = Set(p.memberIds.compactMap { toByMember[$0]?.key })
            let dest = toByMember[p.memberIds[0]]?.coordinate ?? gatherPoint ?? p.coordinate
            return Exiting(pin: p, dest: dest, absorbed: targets.count == 1 || (targets.isEmpty && gatherPoint != nil))
        }
        shown = to
        updateBadgeLoop(style, moving: to.contains { $0.badge != nil })
        // The map keeps drawing whoever stays put; the pins that move become views for a moment.
        push(style, staying.map { feature($0, at: $0.coordinate, scale: 1, alpha: 1, withBadge: true) })
        transitionMap = mapView
        let exitViews = exiting.compactMap { x in makeSprite(x.pin, in: host).map { (x, $0) } }
        let enterViews = entering.compactMap { e in makeSprite(e.pin, in: host).map { (e, $0) } }

        func lerp(_ a: CLLocationCoordinate2D, _ b: CLLocationCoordinate2D, _ t: Double) -> CLLocationCoordinate2D {
            CLLocationCoordinate2D(latitude: a.latitude + (b.latitude - a.latitude) * t, longitude: a.longitude + (b.longitude - a.longitude) * t)
        }
        let mergeDelay = 0.16
        var handedOver = false
        transitionFrame = { [weak self, weak style, weak host] t in
            guard let self, let style, let host, let mapView = self.transitionMap else { return }
            let s = t * Self.transitionSeconds
            for (x, view) in exitViews {
                if x.absorbed {
                    // Slide (accelerating) into the shared pin and fade as it arrives.
                    let g = min(1, s / mergeDelay)
                    self.place(view, at: lerp(x.pin.coordinate, x.dest, g * g), in: mapView, host: host,
                               scale: 1 - 0.25 * g, alpha: 1 - max(0, s - 0.06) / 0.12)
                } else {
                    // A shared pin splitting: a quick puff, then gone.
                    let puff = s < 0.06 ? 1 + 0.12 * (s / 0.06) : max(0.6, 1.12 - (s - 0.06) * 4)
                    self.place(view, at: x.pin.coordinate, in: mapView, host: host, scale: puff, alpha: 1 - s / 0.16)
                }
            }
            for (e, view) in enterViews {
                let local = e.merged ? s - mergeDelay : s
                guard local > 0 else {
                    view.alpha = 0
                    continue
                }
                let spring = PinClustering.spring(local)
                let position = e.merged ? e.pin.coordinate : lerp(e.origin, e.pin.coordinate, spring)
                self.place(view, at: position, in: mapView, host: host, scale: 0.55 + 0.45 * spring,
                           alpha: min(1, local / 0.1), rotation: PinClustering.wobble(local, amplitude: e.tilt))
            }
            // Hand back to the map while the views still cover the pins, so nothing blinks.
            if !handedOver && s >= Self.transitionSeconds - Self.handoffSeconds {
                handedOver = true
                self.commit(style, to)
            }
        }
        transitionDone = { [weak self, weak style] in
            guard let self else { return }
            if !handedOver, let style { self.commit(style, to) }
            self.clearSprites()
        }
        transitionStart = CACurrentMediaTime()
        transitionFrame?(0)
        let link = CADisplayLink(target: self, selector: #selector(stepTransition(_:)))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        link.add(to: .main, forMode: .common)
        transition = link
    }

    /// How long before the end the map draws the final pins again under the views.
    private static let handoffSeconds = 0.2
    private static let transitionSeconds = 0.8

    @objc private func stepTransition(_ link: CADisplayLink) {
        let t = min(1, (CACurrentMediaTime() - transitionStart) / Self.transitionSeconds)
        transitionFrame?(t)
        if t >= 1 {
            let done = transitionDone
            stopTransition()
            done?()
        }
    }

    private func stopTransition() {
        transition?.invalidate()
        transition = nil
        transitionFrame = nil
        transitionDone = nil
        clearSprites()
    }

    // MARK: Moving badges

    private func updateBadgeLoop(_ style: MLNStyle, moving: Bool) {
        if moving {
            badgeStyle = style
            guard badgeLink == nil else { return }
            badgeStart = CACurrentMediaTime()
            let link = CADisplayLink(target: self, selector: #selector(stepBadges(_:)))
            link.preferredFrameRateRange = CAFrameRateRange(minimum: 15, maximum: 30, preferred: 30)
            link.add(to: .main, forMode: .common)
            badgeLink = link
        } else {
            stopBadgeLoop()
        }
    }

    private func stopBadgeLoop() {
        badgeLink?.invalidate()
        badgeLink = nil
    }

    /// Walking and running badges step, driving rolls, and a sonar ring pulses around them.
    @objc private func stepBadges(_ link: CADisplayLink) {
        guard let style = badgeStyle else { stopBadgeLoop(); return }
        let t = CACurrentMediaTime() - badgeStart
        let base = PhotoPinRenderer.badgeOffset
        func step(_ hz: Double, _ amp: Double) -> CGFloat { CGFloat(abs(sin(t * .pi * hz)) * amp) }
        func translate(_ id: String, _ dx: CGFloat, _ dy: CGFloat) {
            (style.layer(withIdentifier: id) as? MLNSymbolStyleLayer)?.iconTranslation =
                NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: base.dx + dx, dy: base.dy + dy)))
        }
        translate("sanka-badge-walking", 0, -step(1.8, 2.6))
        translate("sanka-badge-running", 0, -step(2.9, 3.2))
        translate("sanka-badge-driving", CGFloat(sin(t * 2 * .pi * 0.9) * 1.8), -step(3.6, 0.8))
        let phase = (t.truncatingRemainder(dividingBy: 1.6)) / 1.6
        if let pulse = style.layer(withIdentifier: "sanka-badge-pulse") as? MLNCircleStyleLayer {
            pulse.circleRadius = NSExpression(forConstantValue: 11 + 13 * phase)
            pulse.circleStrokeOpacity = NSExpression(forConstantValue: 0.8 * (1 - phase))
        }
    }
}
