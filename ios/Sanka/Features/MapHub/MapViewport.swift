import Combine
import MapLibre
import UIKit

/// What the UI over the map needs to know about the camera: where a coordinate is on screen
/// (`version` changes with every camera move, so observers recompute). Kept outside the view
/// model's published state so only the views that need per-frame updates observe it.
final class MapViewportModel: ObservableObject {
    @Published private(set) var version = 0
    weak var mapView: MLNMapView?

    func changed() {
        version &+= 1
    }

    /// Screen position (points, in the map view) of a coordinate, or nil before the map exists.
    func point(latitude: Double, longitude: Double) -> CGPoint? {
        guard let mapView else { return nil }
        return mapView.convert(CLLocationCoordinate2D(latitude: latitude, longitude: longitude), toPointTo: mapView)
    }
}

/// A chip on the edge of the visible map for people whose pins are off screen, pointing their way.
struct EdgeIndicator: Equatable {
    let key: String
    let memberIds: [String]
    let point: CGPoint
    /// Direction towards the people, in degrees (0 = right, clockwise).
    let angle: Double
}

enum EdgeIndicators {
    /// Places an indicator for every point outside `visible`: on the edge of `visible` shrunk by
    /// `inset`, where the line from its center towards the point leaves it. Indicators that would
    /// land in one of `avoid` (floating buttons) slide along the edge past it, and ones closer than
    /// `mergeDistance` share one chip.
    static func place(_ points: [(id: String, point: CGPoint)], visible: CGRect, inset: CGFloat,
                      mergeDistance: CGFloat, avoid: [CGRect] = []) -> [EdgeIndicator] {
        guard visible.width > inset * 2, visible.height > inset * 2 else { return [] }
        let inner = visible.insetBy(dx: inset, dy: inset)
        let c = CGPoint(x: inner.midX, y: inner.midY)
        var placed: [EdgeIndicator] = []
        for (id, p) in points where !visible.contains(p) {
            let dx = p.x - c.x, dy = p.y - c.y
            guard abs(dx) > 1e-3 || abs(dy) > 1e-3 else { continue }
            let tx = abs(dx) > 1e-3 ? ((dx > 0 ? inner.maxX : inner.minX) - c.x) / dx : .greatestFiniteMagnitude
            let ty = abs(dy) > 1e-3 ? ((dy > 0 ? inner.maxY : inner.minY) - c.y) / dy : .greatestFiniteMagnitude
            let t = min(tx, ty)
            var x = c.x + dx * t, y = c.y + dy * t
            for r in avoid {
                let grown = r.insetBy(dx: -inset, dy: -inset)
                guard grown.contains(CGPoint(x: x, y: y)) else { continue }
                let onSide = abs(x - inner.minX) < 1 || abs(x - inner.maxX) < 1
                if onSide {
                    y = grown.maxY <= inner.maxY ? grown.maxY : max(grown.minY, inner.minY)
                } else {
                    x = grown.minX >= inner.minX ? grown.minX : min(grown.maxX, inner.maxX)
                }
            }
            placed.append(EdgeIndicator(key: id, memberIds: [id], point: CGPoint(x: x, y: y), angle: atan2(dy, dx) * 180 / .pi))
        }
        // Merge chips that would overlap.
        var clusters: [EdgeIndicator] = []
        for ind in placed.sorted(by: { atan2($0.point.y - c.y, $0.point.x - c.x) < atan2($1.point.y - c.y, $1.point.x - c.x) }) {
            if let i = clusters.firstIndex(where: { hypot($0.point.x - ind.point.x, $0.point.y - ind.point.y) < mergeDistance }) {
                let cl = clusters[i]
                let n = Double(cl.memberIds.count)
                // Average the directions on the unit circle so -179° and 179° don't cancel out.
                let sx = cos(cl.angle * .pi / 180) * n + cos(ind.angle * .pi / 180)
                let sy = sin(cl.angle * .pi / 180) * n + sin(ind.angle * .pi / 180)
                let ids = cl.memberIds + ind.memberIds
                clusters[i] = EdgeIndicator(key: ids.sorted().joined(separator: "|"), memberIds: ids, point: cl.point, angle: atan2(sy, sx) * 180 / .pi)
            } else {
                clusters.append(ind)
            }
        }
        return clusters
    }
}
