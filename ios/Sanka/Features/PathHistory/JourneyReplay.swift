import CoreLocation
import Foundation
import QuartzCore

/// A point of a journey replay; `vt` is "virtual" seconds with long stops squeezed down.
struct ReplayPoint: Equatable {
    var lat: Double
    var lng: Double
    var timeMs: Int64
    var activity: String
    var speedMPS: Double
    var vt: Double = 0
}

struct ReplayFrame {
    let lat: Double
    let lng: Double
    let timeMs: Int64
    let activity: String
    let speedMPS: Double
    /// Path covered so far, ending at the current position.
    let trail: [CLLocationCoordinate2D]
}

/// A journey as a smooth time-lapse: corners are rounded (Chaikin smoothing) so the marker glides,
/// and waits longer than a few seconds are compressed so the replay stays lively.
struct ReplayTrack {
    let points: [ReplayPoint]

    var virtualDuration: Double { points.last?.vt ?? 0 }

    /// Length of the replay at 1x: about a second per real minute, 10–30 s overall.
    var lapseSeconds: Double { min(30, max(10, virtualDuration / 60)) }

    func frame(at progress: Double) -> ReplayFrame? {
        guard let first = points.first else { return nil }
        guard points.count >= 2 else {
            return ReplayFrame(lat: first.lat, lng: first.lng, timeMs: first.timeMs, activity: first.activity, speedMPS: first.speedMPS,
                               trail: [CLLocationCoordinate2D(latitude: first.lat, longitude: first.lng)])
        }
        let target = min(1, max(0, progress)) * virtualDuration
        // Last point at or before the target time.
        var lo = 0, hi = points.count - 1
        while lo < hi {
            let mid = (lo + hi + 1) / 2
            if points[mid].vt <= target { lo = mid } else { hi = mid - 1 }
        }
        let i = min(lo, points.count - 2)
        let a = points[i], b = points[i + 1]
        let span = b.vt - a.vt
        let f = span <= 0 ? 1 : min(1, max(0, (target - a.vt) / span))
        let lat = a.lat + (b.lat - a.lat) * f
        let lng = a.lng + (b.lng - a.lng) * f
        var trail = points[0...i].map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
        trail.append(CLLocationCoordinate2D(latitude: lat, longitude: lng))
        return ReplayFrame(
            lat: lat,
            lng: lng,
            timeMs: a.timeMs + Int64(Double(b.timeMs - a.timeMs) * f),
            activity: f < 0.5 ? a.activity : b.activity,
            speedMPS: a.speedMPS + (b.speedMPS - a.speedMPS) * f,
            trail: trail
        )
    }

    private static let maxDwellSec = 4.0
    private static let maxGapSec = 240.0

    static func fromSegments(_ segments: [ActivitySegmentDto]) -> ReplayTrack? {
        let raw = segments.flatMap { seg in
            seg.points.map { p in
                ReplayPoint(
                    lat: p.latitude,
                    lng: p.longitude,
                    timeMs: Int64((SankaFormatting.parseISO(p.recordedAt)?.timeIntervalSince1970 ?? 0) * 1000),
                    activity: seg.activityType,
                    speedMPS: p.speedMPS
                )
            }
        }.sorted { $0.timeMs < $1.timeMs }
        guard raw.count >= 2 else { return nil }
        // Squeeze waits on the raw points (where stops are recognisable), then round the corners.
        return ReplayTrack(points: smooth(withVirtualTime(raw)))
    }

    /// Two rounds of Chaikin corner cutting; times, virtual times and speeds blend the same way.
    static func smooth(_ points: [ReplayPoint], rounds: Int = 2) -> [ReplayPoint] {
        var cur = points
        for _ in 0..<rounds {
            guard cur.count >= 3 else { return cur }
            var next: [ReplayPoint] = []
            next.reserveCapacity(cur.count * 2)
            next.append(cur[0])
            for i in 0..<(cur.count - 1) {
                next.append(blend(cur[i], cur[i + 1], 0.25))
                next.append(blend(cur[i], cur[i + 1], 0.75))
            }
            next.append(cur[cur.count - 1])
            cur = next
        }
        return cur
    }

    private static func blend(_ p: ReplayPoint, _ q: ReplayPoint, _ t: Double) -> ReplayPoint {
        ReplayPoint(
            lat: p.lat + (q.lat - p.lat) * t,
            lng: p.lng + (q.lng - p.lng) * t,
            timeMs: p.timeMs + Int64(Double(q.timeMs - p.timeMs) * t),
            activity: t < 0.5 ? p.activity : q.activity,
            speedMPS: p.speedMPS + (q.speedMPS - p.speedMPS) * t,
            vt: p.vt + (q.vt - p.vt) * t
        )
    }

    /// Moving keeps its real pace; standing still and data gaps are squeezed to a few seconds.
    static func withVirtualTime(_ points: [ReplayPoint]) -> [ReplayPoint] {
        var vt = 0.0
        var out = points
        for i in out.indices {
            if i > 0 {
                let prev = points[i - 1], p = points[i]
                let dt = max(0, Double(p.timeMs - prev.timeMs) / 1000)
                let dist = MemberPresence.distanceMeters(prev.lat, prev.lng, p.lat, p.lng)
                let step = dist < 15 ? min(dt, maxDwellSec) : min(dt, maxGapSec)
                // Every step takes some time so the marker never jumps.
                vt += max(step, 0.15)
            }
            out[i].vt = vt
        }
        return out
    }
}

/// Plays a journey replay. The map draws frames through `frameSink` directly (no SwiftUI re-render);
/// only the small replay controls observe the published progress.
@MainActor
final class JourneyReplayController: NSObject, ObservableObject {
    @Published private(set) var track: ReplayTrack?
    @Published private(set) var progress: Double = 0
    @Published private(set) var playing = false
    @Published private(set) var speed: Double = 1

    var frameSink: ((ReplayFrame?) -> Void)?

    private var link: CADisplayLink?
    private var lastTimestamp: CFTimeInterval?

    var active: Bool { track != nil && (playing || progress > 0) }
    var currentFrame: ReplayFrame? { active ? track?.frame(at: progress) : nil }

    func load(_ newTrack: ReplayTrack?) {
        stopLink()
        track = newTrack
        progress = 0
        playing = false
        push()
    }

    func togglePlay() {
        guard track != nil else { return }
        if playing {
            playing = false
            stopLink()
        } else {
            if progress >= 1 { progress = 0 }
            playing = true
            startLink()
        }
        push()
    }

    func seek(_ value: Double) {
        progress = min(1, max(0, value))
        push()
    }

    func cycleSpeed() {
        speed = speed == 1 ? 2 : (speed == 2 ? 4 : 1)
    }

    func push() {
        frameSink?(currentFrame)
    }

    private func startLink() {
        stopLink()
        let l = CADisplayLink(target: self, selector: #selector(tick(_:)))
        l.add(to: .main, forMode: .common)
        link = l
        lastTimestamp = nil
    }

    private func stopLink() {
        link?.invalidate()
        link = nil
        lastTimestamp = nil
    }

    @objc private func tick(_ l: CADisplayLink) {
        guard let track, playing else { stopLink(); return }
        let dt = lastTimestamp.map { l.timestamp - $0 } ?? 0
        lastTimestamp = l.timestamp
        let next = progress + dt * speed / track.lapseSeconds
        if next >= 1 {
            progress = 1
            playing = false
            stopLink()
        } else {
            progress = next
        }
        push()
    }
}
