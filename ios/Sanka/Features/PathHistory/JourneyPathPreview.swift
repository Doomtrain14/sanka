import CoreLocation
import MapLibre
import SwiftUI
import UIKit

/// A small map of a journey's route, each part in its activity's color, from start to the red end
/// dot. Without a map (offline) the route is drawn on its own.
struct JourneyPathPreview: View {
    let segments: [ActivitySegmentDto]

    /// Smallest area a preview shows (about 45 m), so a short walk isn't blown up into a scribble.
    static let minSpanDeg = 0.0004

    static func hasPath(_ segments: [ActivitySegmentDto]) -> Bool {
        segments.contains { !$0.isStop && $0.points.count >= 2 }
    }

    /// Squeezes lines of (lat, lng) into `size` with `padding`, north up, keeping the shape's
    /// proportions and centering it.
    static func fit(_ lines: [[(Double, Double)]], in size: CGSize, padding: CGFloat) -> [[CGPoint]] {
        let all = lines.flatMap { $0 }
        guard let first = all.first else { return [] }
        var minLat = first.0, maxLat = first.0
        for p in all {
            minLat = min(minLat, p.0)
            maxLat = max(maxLat, p.0)
        }
        let kx = cos((minLat + maxLat) / 2 * .pi / 180)
        var minX = first.1 * kx, maxX = first.1 * kx
        for p in all {
            minX = min(minX, p.1 * kx)
            maxX = max(maxX, p.1 * kx)
        }
        let spanX = max(maxX - minX, minSpanDeg)
        let spanY = max(maxLat - minLat, minSpanDeg)
        let scale = min((Double(size.width) - 2 * Double(padding)) / spanX, (Double(size.height) - 2 * Double(padding)) / spanY)
        let cx = (minX + maxX) / 2, cy = (minLat + maxLat) / 2
        return lines.map { line in
            line.map { p in
                CGPoint(x: Double(size.width) / 2 + (p.1 * kx - cx) * scale,
                        y: Double(size.height) / 2 - (p.0 - cy) * scale)
            }
        }
    }

    /// Caches downsampled + smoothed 68×68pt thumbnail geometry so SwiftUI body re-evaluations
    /// never re-run Chaikin smoothing on thousands of GPS points on the main thread.
    private final class CachedGeometry {
        let parts: [([(Double, Double)], Color)]
        let allPoints: [(Double, Double)]
        init(parts: [([(Double, Double)], Color)]) {
            self.parts = parts
            self.allPoints = parts.flatMap(\.0)
        }
    }

    private static let geometryCache: NSCache<NSString, CachedGeometry> = {
        let c = NSCache<NSString, CachedGeometry>()
        c.countLimit = 256
        return c
    }()

    private static func downsample(_ points: [PathCoordinateDto], maxCount: Int = 48) -> [CLLocationCoordinate2D] {
        guard points.count > maxCount, maxCount >= 2 else {
            return points.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) }
        }
        var out: [CLLocationCoordinate2D] = []
        out.reserveCapacity(maxCount)
        let lastIdx = points.count - 1
        let step = Double(lastIdx) / Double(maxCount - 1)
        for i in 0..<maxCount {
            let p = points[min(lastIdx, Int((Double(i) * step).rounded()))]
            out.append(CLLocationCoordinate2D(latitude: p.latitude, longitude: p.longitude))
        }
        return out
    }

    private static func cachedGeometry(for segments: [ActivitySegmentDto]) -> CachedGeometry {
        let key = "\(segments.first?.startedAt ?? "")|\(segments.last?.endedAt ?? "")|\(segments.count)" as NSString
        if let hit = geometryCache.object(forKey: key) {
            return hit
        }
        let parts: [([(Double, Double)], Color)] = segments.filter { !$0.isStop && $0.points.count >= 2 }.map { seg in
            let reduced = downsample(seg.points)
            let smoothed = PathSmoothing.smooth(reduced, rounds: 1).map { ($0.latitude, $0.longitude) }
            return (smoothed, SankaColors.activityColor(seg.activityType))
        }
        let entry = CachedGeometry(parts: parts)
        geometryCache.setObject(entry, forKey: key)
        return entry
    }

    @Environment(\.colorScheme) private var colorScheme
    @State private var map: UIImage?

    var body: some View {
        let geom = Self.cachedGeometry(for: segments)
        let parts = geom.parts
        GeometryReader { geo in
            let size = geo.size
            let dark = colorScheme == .dark
            let camera = JourneyMapSnapshots.camera(fitting: geom.allPoints, size: size, padding: 10)
            let key = "\(segments.first?.startedAt ?? "")|\(segments.last?.endedAt ?? "")|\(segments.count)|\(Int(size.width))x\(Int(size.height))|\(dark)"
            let displayMap = map ?? JourneyMapSnapshots.shared.cached(key)
            ZStack {
                if let displayMap {
                    Image(uiImage: displayMap).resizable()
                }
                Canvas { ctx, size in
                    let fitted = displayMap != nil && camera != nil
                        ? parts.map { JourneyMapSnapshots.project($0.0, camera: camera!, size: size) }
                        : Self.fit(parts.map(\.0), in: size, padding: 8)
                    guard let start = fitted.first?.first, let end = fitted.last?.last else { return }
                    func path(_ pts: [CGPoint]) -> Path {
                        var p = Path()
                        p.addLines(pts)
                        return p
                    }
                    let casing = SankaColors.bgSurface
                    for pts in fitted {
                        ctx.stroke(path(pts), with: .color(casing), style: StrokeStyle(lineWidth: 4.6, lineCap: .round, lineJoin: .round))
                    }
                    for (i, pts) in fitted.enumerated() {
                        ctx.stroke(path(pts), with: .color(parts[i].1), style: StrokeStyle(lineWidth: 2.4, lineCap: .round, lineJoin: .round))
                    }
                    func dot(_ c: CGPoint, _ r: CGFloat, _ color: Color) {
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: r * 2, height: r * 2)), with: .color(color))
                    }
                    dot(start, 3.8, casing)
                    dot(start, 2.4, parts.first?.1 ?? SankaColors.activityWalking)
                    dot(end, 4.4, casing)
                    dot(end, 3, SankaColors.photoPinRed)
                }
            }
            .task(id: key) {
                if let hit = JourneyMapSnapshots.shared.cached(key) {
                    if map !== hit { map = hit }
                    return
                }
                guard let camera, size.width >= 1, size.height >= 1 else { return }
                // Let the map camera fly-to and sheet spring finish before spinning up an offscreen
                // MLNMapSnapshotter Metal context; SwiftUI cancels this automatically if scrolled past.
                try? await Task.sleep(nanoseconds: 450_000_000)
                guard !Task.isCancelled else { return }
                map = await JourneyMapSnapshots.shared.render(key: key, camera: camera, size: size, dark: dark)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityLabel("Route preview")
    }
}

/// A small street-map thumbnail centered on a shared location pin, matching `JourneyPathPreview` in the journey list.
struct LocationMapPreview: View {
    let latitude: Double
    let longitude: Double
    var zoom: Double = 15.6

    @Environment(\.colorScheme) private var colorScheme
    @State private var map: UIImage?

    static func cacheKey(latitude: Double, longitude: Double, size: CGSize, dark: Bool) -> String {
        String(format: "pin|%.5f,%.5f|%dx%d|%@", latitude, longitude, Int(size.width.rounded()), Int(size.height.rounded()), dark ? "d" : "l")
    }

    var body: some View {
        GeometryReader { geo in
            let size = geo.size
            let dark = colorScheme == .dark
            let camera = PreviewCamera(lat: latitude, lng: longitude, zoom: zoom)
            let key = Self.cacheKey(latitude: latitude, longitude: longitude, size: size, dark: dark)
            ZStack {
                if let map {
                    Image(uiImage: map).resizable().scaledToFill()
                } else {
                    (dark ? Color(hex: "#1E2430") : Color(hex: "#EEF2F7"))
                }
                Canvas { ctx, size in
                    let center = CGPoint(x: size.width / 2, y: size.height / 2)
                    if map == nil {
                        let gridColor = (dark ? Color.white : Color.black).opacity(0.06)
                        var grid = Path()
                        let step = max(12, min(size.width, size.height) / 4)
                        var x = step
                        while x < size.width {
                            grid.move(to: CGPoint(x: x, y: 0))
                            grid.addLine(to: CGPoint(x: x, y: size.height))
                            x += step
                        }
                        var y = step
                        while y < size.height {
                            grid.move(to: CGPoint(x: 0, y: y))
                            grid.addLine(to: CGPoint(x: size.width, y: y))
                            y += step
                        }
                        ctx.stroke(grid, with: .color(gridColor), lineWidth: 1)
                    }
                    func dot(_ r: CGFloat, _ color: Color) {
                        ctx.fill(
                            Path(ellipseIn: CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)),
                            with: .color(color)
                        )
                    }
                    dot(10.5, SankaColors.photoPinRed.opacity(0.20))
                    dot(5.6, .white)
                    dot(3.8, SankaColors.photoPinRed)
                }
            }
            .task(id: key) {
                map = JourneyMapSnapshots.shared.cached(key)
                guard map == nil, size.width >= 1, size.height >= 1 else { return }
                map = await JourneyMapSnapshots.shared.render(key: key, camera: camera, size: size, dark: dark)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityLabel("Shared location map preview")
    }
}

/// Where a preview's map looks: its center and (MapLibre, 512-point tiles) zoom.
struct PreviewCamera: Equatable {
    let lat: Double
    let lng: Double
    let zoom: Double
}

/// Map pictures behind journey previews, drawn one at a time and kept in memory.
@MainActor
final class JourneyMapSnapshots {
    static let shared = JourneyMapSnapshots()

    private static let lightStyleURL = URL(string: "https://tiles.openfreemap.org/styles/liberty")!
    private static let darkStyleURL = URL(string: "https://tiles.openfreemap.org/styles/fiord")!
    private static let world = 512.0

    private let cache = NSCache<NSString, UIImage>()
    private var busy = false
    private var waiting: [CheckedContinuation<Void, Never>] = []
    private var current: MLNMapSnapshotter?

    private init() {
        cache.totalCostLimit = 16 * 1024 * 1024
    }

    /// Web Mercator position at zoom 0, in MapLibre's 512-unit world.
    nonisolated static func mercator(_ lat: Double, _ lng: Double) -> (x: Double, y: Double) {
        let s = sin(min(max(lat, -85), 85) * .pi / 180)
        return ((lng + 180) / 360 * world, (0.5 - log((1 + s) / (1 - s)) / (4 * .pi)) * world)
    }

    /// The camera that fits `points` (lat, lng) in `size` with `padding` around them, zoomed in no
    /// further than `maxZoom` so a short walk still shows its streets.
    nonisolated static func camera(fitting points: [(Double, Double)], size: CGSize, padding: Double, maxZoom: Double = 16.5) -> PreviewCamera? {
        guard !points.isEmpty, size.width > 0, size.height > 0 else { return nil }
        let xy = points.map { mercator($0.0, $0.1) }
        let minX = xy.map(\.x).min()!, maxX = xy.map(\.x).max()!
        let minY = xy.map(\.y).min()!, maxY = xy.map(\.y).max()!
        let fitX = (Double(size.width) - 2 * padding) / max(maxX - minX, 1e-9)
        let fitY = (Double(size.height) - 2 * padding) / max(maxY - minY, 1e-9)
        let zoom = min(max(log2(min(fitX, fitY)), 1), maxZoom)
        let cx = (minX + maxX) / 2, cy = (minY + maxY) / 2
        let lng = cx / world * 360 - 180
        let lat = atan(sinh(.pi * (1 - 2 * cy / world))) * 180 / .pi
        return PreviewCamera(lat: lat, lng: lng, zoom: zoom)
    }

    /// Where (lat, lng) points fall on a map of `size` seen through `camera`.
    nonisolated static func project(_ points: [(Double, Double)], camera: PreviewCamera, size: CGSize) -> [CGPoint] {
        let c = mercator(camera.lat, camera.lng)
        let scale = pow(2, camera.zoom)
        return points.map { p in
            let m = mercator(p.0, p.1)
            return CGPoint(x: Double(size.width) / 2 + (m.x - c.x) * scale, y: Double(size.height) / 2 + (m.y - c.y) * scale)
        }
    }

    func cached(_ key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    /// The map for `camera`, or nil when it can't be drawn (offline, style unreachable).
    func render(key: String, camera: PreviewCamera, size: CGSize, dark: Bool) async -> UIImage? {
        if let hit = cached(key) { return hit }
        await acquire()
        defer { release() }
        if let hit = cached(key) { return hit }
        if Task.isCancelled { return nil }
        let options = MLNMapSnapshotOptions(
            styleURL: dark ? Self.darkStyleURL : Self.lightStyleURL,
            camera: MLNMapCamera(lookingAtCenter: CLLocationCoordinate2D(latitude: camera.lat, longitude: camera.lng), altitude: 1000, pitch: 0, heading: 0),
            size: size
        )
        options.zoomLevel = camera.zoom
        // A thumbnail has no room for the logo and attribution; the full map shows them.
        options.showsLogo = false
        options.showsAttribution = false
        let snapshotter = MLNMapSnapshotter(options: options)
        current = snapshotter
        let image: UIImage? = await withCheckedContinuation { cont in
            var finished = false
            snapshotter.start { snapshot, _ in
                guard !finished else { return }
                finished = true
                cont.resume(returning: snapshot?.image)
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 20) {
                guard !finished else { return }
                finished = true
                snapshotter.cancel()
                cont.resume(returning: nil)
            }
        }
        current = nil
        if let image {
            let cost = Int(image.size.width * image.size.height * image.scale * image.scale * 4)
            cache.setObject(image, forKey: key as NSString, cost: cost)
        }
        return image
    }

    private func acquire() async {
        if !busy {
            busy = true
            return
        }
        await withCheckedContinuation { waiting.append($0) }
    }

    private func release() {
        if waiting.isEmpty {
            busy = false
        } else {
            waiting.removeFirst().resume()
        }
    }
}