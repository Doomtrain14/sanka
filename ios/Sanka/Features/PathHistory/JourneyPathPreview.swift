import CoreLocation
import SwiftUI

/// A small drawing of a journey's route, each part in its activity's color, from start to the red
/// end dot.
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

    var body: some View {
        let parts = segments.filter { !$0.isStop && $0.points.count >= 2 }.map { seg in
            (PathSmoothing.smooth(seg.points.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) })
                .map { ($0.latitude, $0.longitude) },
             SankaColors.activityColor(seg.activityType))
        }
        Canvas { ctx, size in
            let fitted = Self.fit(parts.map(\.0), in: size, padding: 8)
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
        .accessibilityLabel("Route preview")
    }
}