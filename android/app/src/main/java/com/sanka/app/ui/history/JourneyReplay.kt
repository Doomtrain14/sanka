package com.sanka.app.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.service.TrackingPolicy
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * A point of a journey replay; [vt] is "virtual" seconds with long stops squeezed down and [seg]
 * the index of the history segment (activity) it belongs to.
 */
data class ReplayPoint(
    val lat: Double,
    val lng: Double,
    val timeMs: Long,
    val activity: String,
    val speedMps: Double,
    val vt: Double = 0.0,
    val seg: Int = -1
)

/**
 * Rounds a path's corners (Chaikin corner cutting) so GPS points joined by straight lines read as
 * smooth curves; the ends stay put. Long paths are left alone (they are dense already).
 */
internal fun smoothLine(points: List<Pair<Double, Double>>, rounds: Int = 2): List<Pair<Double, Double>> {
    if (points.size < 3 || points.size > 4000) return points
    var cur = points
    repeat(rounds) {
        val next = ArrayList<Pair<Double, Double>>(cur.size * 2)
        next += cur.first()
        for (i in 0 until cur.lastIndex) {
            val (aLat, aLng) = cur[i]
            val (bLat, bLng) = cur[i + 1]
            next += (aLat + (bLat - aLat) * 0.25) to (aLng + (bLng - aLng) * 0.25)
            next += (aLat + (bLat - aLat) * 0.75) to (aLng + (bLng - aLng) * 0.75)
        }
        next += cur.last()
        cur = next
    }
    return cur
}

/** Part of the covered path done with one activity (walk, run or drive). */
data class TrailRun(val activity: String, val points: List<Pair<Double, Double>>)

data class ReplayFrame(
    val lat: Double,
    val lng: Double,
    val timeMs: Long,
    val activity: String,
    val speedMps: Double,
    /** History segment being travelled right now. */
    val seg: Int,
    /** Path covered so far, split by activity, ending at the current position. */
    val trail: List<TrailRun>
)

/**
 * A journey as a smooth time-lapse: corners are rounded (Chaikin smoothing) so the marker glides,
 * and waits longer than a few seconds are compressed so the replay stays lively.
 */
class ReplayTrack(val points: List<ReplayPoint>) {
    val virtualDuration: Double = points.lastOrNull()?.vt ?: 0.0

    /** Wall-clock length of the replay at 1x: about a second per real minute, 10–30 s overall. */
    val lapseSeconds: Double = (virtualDuration / 60.0).coerceIn(10.0, 30.0)

    /** Index of the last point at or before [progress] (binary search on virtual time). */
    private fun indexAt(progress: Float): Int {
        val target = progress.coerceIn(0f, 1f) * virtualDuration
        var lo = 0
        var hi = points.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (points[mid].vt <= target) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** History segment being travelled at [progress]. */
    fun segmentAt(progress: Float): Int? = if (points.isEmpty()) null else points[indexAt(progress)].seg

    /** Where the replay is at [progress]; [withTrail] also builds the covered path (for the map). */
    fun frameAt(progress: Float, withTrail: Boolean = true): ReplayFrame? {
        if (points.isEmpty()) return null
        if (points.size == 1) {
            val p = points.first()
            return ReplayFrame(p.lat, p.lng, p.timeMs, p.activity, p.speedMps, p.seg, listOf(TrailRun(p.activity, listOf(p.lat to p.lng))))
        }
        val target = progress.coerceIn(0f, 1f) * virtualDuration
        val i = indexAt(progress).coerceAtMost(points.lastIndex - 1)
        val a = points[i]
        val b = points[i + 1]
        val span = b.vt - a.vt
        val f = if (span <= 0) 1.0 else ((target - a.vt) / span).coerceIn(0.0, 1.0)
        val lat = a.lat + (b.lat - a.lat) * f
        val lng = a.lng + (b.lng - a.lng) * f
        val near = if (f < 0.5) a else b
        return ReplayFrame(
            lat, lng,
            (a.timeMs + (b.timeMs - a.timeMs) * f).toLong(),
            near.activity,
            a.speedMps + (b.speedMps - a.speedMps) * f,
            near.seg,
            if (withTrail) trailUpTo(i, lat, lng) else emptyList()
        )
    }

    /** Covered path up to point [i] plus the current position, one run per activity. */
    private fun trailUpTo(i: Int, lat: Double, lng: Double): List<TrailRun> {
        val runs = ArrayList<TrailRun>()
        var current = ArrayList<Pair<Double, Double>>()
        var bucket = SankaColors.activityBucket(points[0].activity)
        for (k in 0..i) {
            val p = points[k]
            val b = SankaColors.activityBucket(p.activity)
            if (b != bucket && current.isNotEmpty()) {
                runs += TrailRun(bucket, current)
                // Runs share their boundary point so the colored line has no gaps.
                current = arrayListOf(current.last())
                bucket = b
            }
            current += p.lat to p.lng
        }
        current += lat to lng
        runs += TrailRun(bucket, current)
        return runs
    }

    companion object {
        private const val MAX_DWELL_SEC = 4.0
        private const val MAX_GAP_SEC = 240.0

        /** [indexes] are the segments' positions in the history, so the replay can name its current activity. */
        fun fromSegments(segments: List<ActivitySegmentDto>, indexes: List<Int> = segments.indices.toList()): ReplayTrack? {
            val raw = segments.flatMapIndexed { n, seg ->
                val segIndex = indexes.getOrElse(n) { n }
                seg.points.map { p ->
                    ReplayPoint(p.latitude, p.longitude, parseIsoMs(p.recordedAt), seg.activityType, p.speedMps, seg = segIndex)
                }
            }.sortedBy { it.timeMs }
            if (raw.size < 2) return null
            // Squeeze waits on the raw points (where stops are recognisable), then round the corners.
            return ReplayTrack(withDisplaySpeed(smooth(withVirtualTime(raw))))
        }

        /**
         * The speed shown on the replay dot: GPS speeds averaged over neighbouring points of the same
         * activity (or distance over time where the phone reported none), so it doesn't flicker.
         */
        internal fun withDisplaySpeed(points: List<ReplayPoint>, window: Int = 8): List<ReplayPoint> =
            points.mapIndexed { i, p ->
                val bucket = SankaColors.activityBucket(p.activity)
                if (bucket == "stationary") return@mapIndexed p.copy(speedMps = 0.0)
                val near = (max(0, i - window)..min(points.lastIndex, i + window))
                    .filter { SankaColors.activityBucket(points[it].activity) == bucket }
                val reported = near.map { points[it].speedMps }.filter { it > 0.2 }
                val speed = if (reported.isNotEmpty() && reported.size * 2 >= near.size) {
                    reported.average()
                } else {
                    var dist = 0.0
                    for (k in near.first() until near.last()) {
                        dist += TrackingPolicy.distanceMeters(points[k].lat, points[k].lng, points[k + 1].lat, points[k + 1].lng)
                    }
                    val seconds = (points[near.last()].timeMs - points[near.first()].timeMs) / 1000.0
                    if (seconds >= 1.0) dist / seconds else p.speedMps
                }
                p.copy(speedMps = speed)
            }

        /** Two rounds of Chaikin corner cutting; times, virtual times and speeds blend the same way. */
        internal fun smooth(points: List<ReplayPoint>, rounds: Int = 2): List<ReplayPoint> {
            var cur = points
            repeat(rounds) {
                if (cur.size < 3) return cur
                val next = ArrayList<ReplayPoint>(cur.size * 2)
                next += cur.first()
                for (i in 0 until cur.lastIndex) {
                    val p = cur[i]
                    val q = cur[i + 1]
                    next += blend(p, q, 0.25)
                    next += blend(p, q, 0.75)
                }
                next += cur.last()
                cur = next
            }
            return cur
        }

        private fun blend(p: ReplayPoint, q: ReplayPoint, t: Double) = ReplayPoint(
            p.lat + (q.lat - p.lat) * t,
            p.lng + (q.lng - p.lng) * t,
            (p.timeMs + (q.timeMs - p.timeMs) * t).toLong(),
            if (t < 0.5) p.activity else q.activity,
            p.speedMps + (q.speedMps - p.speedMps) * t,
            p.vt + (q.vt - p.vt) * t,
            if (t < 0.5) p.seg else q.seg
        )

        /** Moving keeps its real pace; standing still and data gaps are squeezed to a few seconds. */
        internal fun withVirtualTime(points: List<ReplayPoint>): List<ReplayPoint> {
            var vt = 0.0
            return points.mapIndexed { i, p ->
                if (i > 0) {
                    val prev = points[i - 1]
                    val dt = max(0.0, (p.timeMs - prev.timeMs) / 1000.0)
                    val dist = TrackingPolicy.distanceMeters(prev.lat, prev.lng, p.lat, p.lng)
                    val step = if (dist < 15.0) min(dt, MAX_DWELL_SEC) else min(dt, MAX_GAP_SEC)
                    // Every step takes some time so the marker never jumps.
                    vt += max(step, 0.15)
                }
                p.copy(vt = vt)
            }
        }
    }
}

enum class ReplayIntroStage {
    NONE,
    OVERVIEW,
    ZOOMING_IN
}

data class ReplayCameraSpec(val lat: Double, val lng: Double, val zoom: Double)

/** MapLibre zoom level where a circle of [radiusMeters] (`2 * radiusMeters` diameter) fills [mapWidthDp] horizontally. */
internal fun zoomForRadiusWidth(latitude: Double, radiusMeters: Double = 200.0, mapWidthDp: Double): Double {
    val width = max(120.0, mapWidthDp)
    val diameter = max(10.0, radiusMeters * 2.0)
    val cosLat = max(0.01, cos(Math.toRadians(latitude)))
    val z = log2(40_075_016.686 * cosLat * width / (512.0 * diameter))
    return z.coerceIn(2.0, 20.0)
}

/** Overview camera fitting every point of a journey inside [availWidthDp] × [availHeightDp]. */
internal fun overviewCamera(
    points: List<Pair<Double, Double>>,
    availWidthDp: Double,
    availHeightDp: Double,
    maxZoom: Double = 15.6
): ReplayCameraSpec {
    if (points.isEmpty()) return ReplayCameraSpec(0.0, 0.0, 2.0)
    var minLat = points[0].first
    var maxLat = points[0].first
    var minLng = points[0].second
    var maxLng = points[0].second
    for ((lat, lng) in points) {
        if (lat < minLat) minLat = lat
        if (lat > maxLat) maxLat = lat
        if (lng < minLng) minLng = lng
        if (lng > maxLng) maxLng = lng
    }
    fun mercX(lng: Double): Double = (lng + 180.0) / 360.0 * 512.0
    fun mercY(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.05, 85.05))
        return (0.5 - ln(tan(Math.PI / 4.0 + r / 2.0)) / (2.0 * Math.PI)) * 512.0
    }
    val x1 = mercX(minLng)
    val x2 = mercX(maxLng)
    val y1 = mercY(maxLat)
    val y2 = mercY(minLat)
    val mx = (x1 + x2) / 2.0
    val my = (y1 + y2) / 2.0
    val midLng = mx / 512.0 * 360.0 - 180.0
    val midLat = Math.toDegrees(2.0 * atan(exp((0.5 - my / 512.0) * 2.0 * Math.PI)) - Math.PI / 2.0)

    val dx = abs(x2 - x1)
    val dy = abs(y2 - y1)
    val w = max(80.0, availWidthDp)
    val h = max(80.0, availHeightDp)
    val fitZoom = if (dx < 1e-7 && dy < 1e-7) {
        maxZoom
    } else {
        val zx = if (dx > 1e-7) log2(w / dx) else 20.0
        val zy = if (dy > 1e-7) log2(h / dy) else 20.0
        min(zx, zy)
    }
    return ReplayCameraSpec(midLat, midLng, fitZoom.coerceIn(2.5, maxZoom))
}

/** Shared between the map (draws the trail and marker) and the history panel (controls). */
@Stable
class JourneyReplayController {
    companion object {
        const val FOLLOW_RADIUS_METERS = 200.0
        const val OVERVIEW_HOLD_MS = 1_250L
        const val ZOOM_IN_DURATION_MS = 600L
    }

    var track by mutableStateOf<ReplayTrack?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
    var playing by mutableStateOf(false)
    var speed by mutableFloatStateOf(1f)
    var introStage by mutableStateOf(ReplayIntroStage.NONE)
    var introSeq by mutableIntStateOf(0)
        private set
    var recenterSeq by mutableIntStateOf(0)
        private set
    /** Monotonic nanoTime when auto-follow was last activated, so leftover fling/scale inertia cannot cancel it. */
    var followActivatedNano: Long = 0L
        private set
    /** Keeps the moving PhotoPin centered at a 200 m-radius width zoom; any manual pan or zoom cancels this. */
    var follow by mutableStateOf(true)

    val isInIntro: Boolean get() = introStage != ReplayIntroStage.NONE
    val active: Boolean get() = track != null && (playing || progress > 0f || isInIntro)
    val frame: ReplayFrame? get() = if (active) track?.frameAt(progress) else null

    /** History segment (activity) being replayed, for highlighting it in the list. */
    val activeSegment: Int? get() = if (active) track?.segmentAt(progress) else null

    fun load(newTrack: ReplayTrack?) {
        track = newTrack
        progress = 0f
        playing = false
        introStage = ReplayIntroStage.NONE
        followActivatedNano = System.nanoTime()
        follow = true
    }

    fun togglePlay() {
        if (track == null) return
        if (playing) {
            playing = false
            introStage = ReplayIntroStage.NONE
            return
        }
        val startingFresh = progress <= 0.001f || progress >= 1f
        if (progress >= 1f) progress = 0f
        followActivatedNano = System.nanoTime()
        follow = true
        if (startingFresh) {
            introStage = ReplayIntroStage.OVERVIEW
            introSeq++
        } else {
            introStage = ReplayIntroStage.NONE
            recenterSeq++
        }
        playing = true
    }

    /** Cancels auto-follow immediately when the user manually zooms or scrolls the map. */
    fun cancelFollowFromUserGesture() {
        follow = false
        if (introStage != ReplayIntroStage.NONE) {
            introStage = ReplayIntroStage.NONE
        }
    }

    /** Re-activates auto-follow at the 200 m-radius map width zoom when the user presses the Auto-Follow button. */
    fun enableFollow() {
        followActivatedNano = System.nanoTime()
        if (introStage != ReplayIntroStage.NONE) {
            introStage = ReplayIntroStage.NONE
        }
        follow = true
        if (track != null) {
            recenterSeq++
        }
    }

    /** Jumps to a moment (from the seek bar). */
    fun seekTo(value: Float) {
        introStage = ReplayIntroStage.NONE
        progress = value.coerceIn(0f, 1f)
    }

    /** Ends the replay: the dot disappears and the journey shows normally again. */
    fun stop() {
        playing = false
        introStage = ReplayIntroStage.NONE
        progress = 0f
        follow = true
    }

    fun cycleSpeed() {
        speed = when (speed) {
            1f -> 2f
            2f -> 4f
            else -> 1f
        }
    }
}

@Composable
fun rememberJourneyReplayController(): JourneyReplayController {
    val controller = remember { JourneyReplayController() }
    LaunchedEffect(controller.playing, controller.track, controller.introSeq) {
        val track = controller.track ?: return@LaunchedEffect
        if (!controller.playing) return@LaunchedEffect
        if (controller.introStage == ReplayIntroStage.OVERVIEW) {
            val seq = controller.introSeq
            var waited = 0L
            while (waited < JourneyReplayController.OVERVIEW_HOLD_MS &&
                controller.playing && controller.introSeq == seq && controller.introStage == ReplayIntroStage.OVERVIEW
            ) {
                delay(50L)
                waited += 50L
            }
            if (!controller.playing || controller.introSeq != seq) return@LaunchedEffect
            if (controller.introStage == ReplayIntroStage.OVERVIEW) {
                controller.introStage = ReplayIntroStage.ZOOMING_IN
                var zoomWaited = 0L
                while (zoomWaited < JourneyReplayController.ZOOM_IN_DURATION_MS &&
                    controller.playing && controller.introSeq == seq && controller.introStage == ReplayIntroStage.ZOOMING_IN
                ) {
                    delay(50L)
                    zoomWaited += 50L
                }
                if (!controller.playing || controller.introSeq != seq) return@LaunchedEffect
                if (controller.introStage == ReplayIntroStage.ZOOMING_IN) {
                    controller.introStage = ReplayIntroStage.NONE
                }
            }
        }
        var last = withFrameNanos { it }
        while (controller.playing && controller.introStage == ReplayIntroStage.NONE) {
            val now = withFrameNanos { it }
            val dt = (now - last) / 1_000_000_000.0
            last = now
            val next = controller.progress + (dt * controller.speed / track.lapseSeconds).toFloat()
            if (next >= 1f) {
                controller.progress = 1f
                controller.playing = false
            } else {
                controller.progress = next
            }
        }
    }
    return controller
}

internal fun parseIsoMs(iso: String): Long =
    runCatching { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrDefault(0L)
