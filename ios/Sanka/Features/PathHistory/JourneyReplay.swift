import CoreLocation
import Foundation
import QuartzCore

/// A point of a journey replay; `vt` is "virtual" seconds with long stops squeezed down and `seg`
/// the index of the history segment (activity) it belongs to.
struct ReplayPoint: Equatable {
    var lat: Double
    var lng: Double
    var timeMs: Int64
    var activity: String
    var speedMPS: Double
    var vt: Double = 0
    var seg: Int = -1
}

enum PathSmoothing {
    /// Rounds a path's corners (Chaikin corner cutting) so GPS points joined by straight lines read
    /// as smooth curves; the ends stay put. Long paths are left alone (they are dense already).
    static func smooth(_ coords: [CLLocationCoordinate2D], rounds: Int = 2) -> [CLLocationCoordinate2D] {
        guard coords.count >= 3, coords.count <= 4000 else { return coords }
        var cur = coords
        for _ in 0..<rounds {
            var next: [CLLocationCoordinate2D] = [cur[0]]
            next.reserveCapacity(cur.count * 2)
            for i in 0..<(cur.count - 1) {
                let a = cur[i], b = cur[i + 1]
                next.append(CLLocationCoordinate2D(latitude: a.latitude + (b.latitude - a.latitude) * 0.25,
                                                   longitude: a.longitude + (b.longitude - a.longitude) * 0.25))
                next.append(CLLocationCoordinate2D(latitude: a.latitude + (b.latitude - a.latitude) * 0.75,
                                                   longitude: a.longitude + (b.longitude - a.longitude) * 0.75))
            }
            next.append(cur[cur.count - 1])
            cur = next
        }
        return cur
    }
}

/// Part of the covered path done with one activity (walk, run or drive).
struct TrailRun {
    let activity: String
    let coordinates: [CLLocationCoordinate2D]
}

struct ReplayFrame {
    let lat: Double
    let lng: Double
    let timeMs: Int64
    let activity: String
    let speedMPS: Double
    /// History segment being travelled right now.
    let seg: Int
    /// Path covered so far, split by activity, ending at the current position.
    let trail: [TrailRun]
}

/// A journey as a smooth time-lapse: corners are rounded (Chaikin smoothing) so the marker glides,
/// and waits longer than a few seconds are compressed so the replay stays lively.
struct ReplayTrack {
    let points: [ReplayPoint]

    var virtualDuration: Double { points.last?.vt ?? 0 }

    /// Length of the replay at 1x: about a second per real minute, 10–30 s overall.
    var lapseSeconds: Double { min(30, max(10, virtualDuration / 60)) }

    /// Index of the last point at or before `progress` (binary search on virtual time).
    private func index(at progress: Double) -> Int {
        let target = min(1, max(0, progress)) * virtualDuration
        var lo = 0, hi = points.count - 1
        while lo < hi {
            let mid = (lo + hi + 1) / 2
            if points[mid].vt <= target { lo = mid } else { hi = mid - 1 }
        }
        return lo
    }

    /// History segment being travelled at `progress`.
    func segment(at progress: Double) -> Int? {
        points.isEmpty ? nil : points[index(at: progress)].seg
    }

    /// Where the replay is at `progress`; `withTrail` also builds the covered path (for the map).
    func frame(at progress: Double, withTrail: Bool = true) -> ReplayFrame? {
        guard let first = points.first else { return nil }
        guard points.count >= 2 else {
            let c = CLLocationCoordinate2D(latitude: first.lat, longitude: first.lng)
            return ReplayFrame(lat: first.lat, lng: first.lng, timeMs: first.timeMs, activity: first.activity, speedMPS: first.speedMPS,
                               seg: first.seg, trail: [TrailRun(activity: first.activity, coordinates: [c])])
        }
        let target = min(1, max(0, progress)) * virtualDuration
        let i = min(index(at: progress), points.count - 2)
        let a = points[i], b = points[i + 1]
        let span = b.vt - a.vt
        let f = span <= 0 ? 1 : min(1, max(0, (target - a.vt) / span))
        let lat = a.lat + (b.lat - a.lat) * f
        let lng = a.lng + (b.lng - a.lng) * f
        let near = f < 0.5 ? a : b
        return ReplayFrame(
            lat: lat,
            lng: lng,
            timeMs: a.timeMs + Int64(Double(b.timeMs - a.timeMs) * f),
            activity: near.activity,
            speedMPS: a.speedMPS + (b.speedMPS - a.speedMPS) * f,
            seg: near.seg,
            trail: withTrail ? trail(upTo: i, lat: lat, lng: lng) : []
        )
    }

    /// Covered path up to point `i` plus the current position, one run per activity.
    private func trail(upTo i: Int, lat: Double, lng: Double) -> [TrailRun] {
        var runs: [TrailRun] = []
        var current: [CLLocationCoordinate2D] = []
        var bucket = SankaColors.activityBucket(points[0].activity)
        for p in points[0...i] {
            let b = SankaColors.activityBucket(p.activity)
            if b != bucket, let last = current.last {
                runs.append(TrailRun(activity: bucket, coordinates: current))
                // Runs share their boundary point so the colored line has no gaps.
                current = [last]
                bucket = b
            }
            current.append(CLLocationCoordinate2D(latitude: p.lat, longitude: p.lng))
        }
        current.append(CLLocationCoordinate2D(latitude: lat, longitude: lng))
        runs.append(TrailRun(activity: bucket, coordinates: current))
        return runs
    }

    private static let maxDwellSec = 4.0
    private static let maxGapSec = 240.0

    /// `indexes` are the segments' positions in the history, so the replay can name its current activity.
    static func fromSegments(_ segments: [ActivitySegmentDto], indexes: [Int]? = nil) -> ReplayTrack? {
        let raw = segments.enumerated().flatMap { n, seg in
            let segIndex = indexes.flatMap { $0.indices.contains(n) ? $0[n] : nil } ?? n
            return seg.points.map { p in
                ReplayPoint(
                    lat: p.latitude,
                    lng: p.longitude,
                    timeMs: Int64((SankaFormatting.parseISO(p.recordedAt)?.timeIntervalSince1970 ?? 0) * 1000),
                    activity: seg.activityType,
                    speedMPS: p.speedMPS,
                    seg: segIndex
                )
            }
        }.sorted { $0.timeMs < $1.timeMs }
        guard raw.count >= 2 else { return nil }
        // Squeeze waits on the raw points (where stops are recognisable), then round the corners.
        return ReplayTrack(points: withDisplaySpeed(smooth(withVirtualTime(raw))))
    }

    /// The speed shown on the replay dot: GPS speeds averaged over neighbouring points of the same
    /// activity (or distance over time where the phone reported none), so it doesn't flicker.
    static func withDisplaySpeed(_ points: [ReplayPoint], window: Int = 8) -> [ReplayPoint] {
        var out = points
        for i in points.indices {
            let bucket = SankaColors.activityBucket(points[i].activity)
            if bucket == "stationary" {
                out[i].speedMPS = 0
                continue
            }
            let near = (max(0, i - window)...min(points.count - 1, i + window))
                .filter { SankaColors.activityBucket(points[$0].activity) == bucket }
            let reported = near.map { points[$0].speedMPS }.filter { $0 > 0.2 }
            if !reported.isEmpty && reported.count * 2 >= near.count {
                out[i].speedMPS = reported.reduce(0, +) / Double(reported.count)
            } else if let first = near.first, let last = near.last {
                var dist = 0.0
                if first < last {
                    for k in first..<last {
                        dist += MemberPresence.distanceMeters(points[k].lat, points[k].lng, points[k + 1].lat, points[k + 1].lng)
                    }
                }
                let seconds = Double(points[last].timeMs - points[first].timeMs) / 1000
                if seconds >= 1 { out[i].speedMPS = dist / seconds }
            }
        }
        return out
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
            vt: p.vt + (q.vt - p.vt) * t,
            seg: t < 0.5 ? p.seg : q.seg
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

/// The history segment being replayed, published only when it changes so the activity list can
/// highlight it without re-rendering on every frame.
@MainActor
final class ReplaySegmentTracker: ObservableObject {
    @Published fileprivate(set) var activeSegment: Int?
}

enum ReplayIntroStage: Equatable {
    case idle
    case overview
    case zoomingIn
}

enum ReplayCameraCommand: Equatable {
    case overview
    case zoomInToStart
    case recenterFollow
}

/// Plays a journey replay. The map draws frames through `frameSink` directly (no SwiftUI re-render);
/// only the small replay controls observe the published progress.
@MainActor
final class JourneyReplayController: NSObject, ObservableObject {
    static let followRadiusMeters: Double = 200.0
    static let overviewHoldSeconds: Double = 1.25
    static let zoomInDurationSeconds: Double = 0.45

    @Published private(set) var track: ReplayTrack?
    @Published private(set) var progress: Double = 0
    @Published private(set) var playing = false
    @Published private(set) var speed: Double = 1
    @Published private(set) var introStage: ReplayIntroStage = .idle
    @Published private(set) var introSeq: Int = 0
    /// Monotonic timestamp when auto-follow was last activated, so leftover map drift from earlier touches cannot cancel it.
    private(set) var followActivatedAt: CFTimeInterval = 0
    /// Keeps the moving PhotoPin centered at a 200 m-radius width zoom; any manual pan or zoom cancels this.
    @Published var follow = true

    let segments = ReplaySegmentTracker()
    var frameSink: ((ReplayFrame?) -> Void)?
    var cameraSink: ((ReplayCameraCommand, ReplayTrack) -> Void)?

    private var link: CADisplayLink?
    private var lastTimestamp: CFTimeInterval?
    private var introTask: Task<Void, Never>?

    var isInIntro: Bool { introStage != .idle }
    var active: Bool { track != nil && (playing || progress > 0 || isInIntro) }
    var currentFrame: ReplayFrame? { active ? track?.frame(at: progress) : nil }

    func load(_ newTrack: ReplayTrack?) {
        cancelIntro()
        stopLink()
        track = newTrack
        progress = 0
        playing = false
        followActivatedAt = CACurrentMediaTime()
        follow = true
        push()
    }

    func togglePlay() {
        guard let track else { return }
        if playing {
            cancelIntro()
            playing = false
            stopLink()
            push()
            return
        }
        let startingFresh = progress <= 0.001 || progress >= 1
        if progress >= 1 { progress = 0 }
        followActivatedAt = CACurrentMediaTime()
        playing = true
        follow = true
        if startingFresh {
            startIntroSequence(for: track)
        } else {
            introStage = .idle
            cameraSink?(.recenterFollow, track)
            startLink()
            push()
        }
    }

    /// Cancels auto-follow immediately when the user manually scrolls or zooms the map.
    func cancelFollowFromUserGesture() {
        let wasInIntro = isInIntro
        if wasInIntro {
            cancelIntro()
        }
        if follow {
            follow = false
        }
        if wasInIntro && playing && link == nil {
            startLink()
            push()
        }
    }

    /// Re-activates auto-follow at the 200 m-radius map width zoom when the user taps the Auto-Follow button.
    func enableFollow() {
        followActivatedAt = CACurrentMediaTime()
        let wasInIntro = isInIntro
        if wasInIntro {
            cancelIntro()
            if playing && link == nil {
                startLink()
            }
        }
        follow = true
        if let track {
            cameraSink?(.recenterFollow, track)
        }
        push()
    }

    private func startIntroSequence(for track: ReplayTrack) {
        cancelIntro()
        stopLink()
        introStage = .overview
        introSeq &+= 1
        let seq = introSeq
        push()
        introTask = Task { @MainActor [weak self] in
            // Brief settle so SwiftUI updates replayFocus before issuing the overview camera.
            try? await Task.sleep(nanoseconds: 60_000_000)
            guard let self, !Task.isCancelled, self.playing, self.introSeq == seq, let initialTrack = self.track else { return }
            self.cameraSink?(.overview, initialTrack)
            try? await Task.sleep(nanoseconds: UInt64((Self.overviewHoldSeconds - 0.06) * 1_000_000_000))
            guard !Task.isCancelled, self.playing, self.introSeq == seq, let currentTrack = self.track else { return }
            self.introStage = .zoomingIn
            self.cameraSink?(.zoomInToStart, currentTrack)
            try? await Task.sleep(nanoseconds: UInt64(Self.zoomInDurationSeconds * 1_000_000_000))
            guard !Task.isCancelled, self.playing, self.introSeq == seq else { return }
            self.introStage = .idle
            self.startLink()
            self.push()
        }
    }

    private func cancelIntro() {
        introTask?.cancel()
        introTask = nil
        introStage = .idle
    }

    /// Ends the replay: the dot disappears and the journey shows normally again.
    func stop() {
        cancelIntro()
        stopLink()
        playing = false
        progress = 0
        follow = true
        push()
    }

    /// Jumps to a moment (from the seek bar).
    func seek(_ value: Double) {
        cancelIntro()
        progress = min(1, max(0, value))
        if playing && link == nil {
            startLink()
        }
        push()
    }

    func cycleSpeed() {
        speed = speed == 1 ? 2 : (speed == 2 ? 4 : 1)
    }

    func push() {
        frameSink?(currentFrame)
        let seg = active ? track?.segment(at: progress) : nil
        if segments.activeSegment != seg { segments.activeSegment = seg }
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
