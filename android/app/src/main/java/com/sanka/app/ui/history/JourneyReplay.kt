package com.sanka.app.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.service.TrackingPolicy
import kotlin.math.max
import kotlin.math.min

/** A point of a journey replay; [vt] is "virtual" seconds with long stops squeezed down. */
data class ReplayPoint(
    val lat: Double,
    val lng: Double,
    val timeMs: Long,
    val activity: String,
    val speedMps: Double,
    val vt: Double = 0.0
)

data class ReplayFrame(
    val lat: Double,
    val lng: Double,
    val timeMs: Long,
    val activity: String,
    val speedMps: Double,
    /** Path covered so far, ending at the current position. */
    val trail: List<Pair<Double, Double>>
)

/**
 * A journey as a smooth time-lapse: corners are rounded (Chaikin smoothing) so the marker glides,
 * and waits longer than a few seconds are compressed so the replay stays lively.
 */
class ReplayTrack(val points: List<ReplayPoint>) {
    val virtualDuration: Double = points.lastOrNull()?.vt ?: 0.0

    /** Wall-clock length of the replay at 1x: about a second per real minute, 10–30 s overall. */
    val lapseSeconds: Double = (virtualDuration / 60.0).coerceIn(10.0, 30.0)

    fun frameAt(progress: Float): ReplayFrame? {
        if (points.isEmpty()) return null
        val target = progress.coerceIn(0f, 1f) * virtualDuration
        var i = points.indexOfLast { it.vt <= target }.coerceAtLeast(0)
        if (i >= points.lastIndex) i = points.lastIndex - 1
        if (i < 0) {
            val p = points.first()
            return ReplayFrame(p.lat, p.lng, p.timeMs, p.activity, p.speedMps, listOf(p.lat to p.lng))
        }
        val a = points[i]
        val b = points[i + 1]
        val span = b.vt - a.vt
        val f = if (span <= 0) 1.0 else ((target - a.vt) / span).coerceIn(0.0, 1.0)
        val lat = a.lat + (b.lat - a.lat) * f
        val lng = a.lng + (b.lng - a.lng) * f
        val trail = ArrayList<Pair<Double, Double>>(i + 2)
        for (k in 0..i) trail += points[k].lat to points[k].lng
        trail += lat to lng
        return ReplayFrame(
            lat, lng,
            (a.timeMs + (b.timeMs - a.timeMs) * f).toLong(),
            if (f < 0.5) a.activity else b.activity,
            a.speedMps + (b.speedMps - a.speedMps) * f,
            trail
        )
    }

    companion object {
        private const val MAX_DWELL_SEC = 4.0
        private const val MAX_GAP_SEC = 240.0

        fun fromSegments(segments: List<ActivitySegmentDto>): ReplayTrack? {
            val raw = segments.flatMap { seg ->
                seg.points.map { p ->
                    ReplayPoint(p.latitude, p.longitude, parseIsoMs(p.recordedAt), seg.activityType, p.speedMps)
                }
            }.sortedBy { it.timeMs }
            if (raw.size < 2) return null
            // Squeeze waits on the raw points (where stops are recognisable), then round the corners.
            return ReplayTrack(smooth(withVirtualTime(raw)))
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
            p.vt + (q.vt - p.vt) * t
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

/** Shared between the map (draws the trail and marker) and the history panel (controls). */
@Stable
class JourneyReplayController {
    var track by mutableStateOf<ReplayTrack?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
    var playing by mutableStateOf(false)
    var speed by mutableFloatStateOf(1f)

    val active: Boolean get() = track != null && (playing || progress > 0f)
    val frame: ReplayFrame? get() = if (active) track?.frameAt(progress) else null

    fun load(newTrack: ReplayTrack?) {
        track = newTrack
        progress = 0f
        playing = false
    }

    fun togglePlay() {
        if (track == null) return
        if (!playing && progress >= 1f) progress = 0f
        playing = !playing
    }

    fun stop() {
        playing = false
        progress = 0f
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
    LaunchedEffect(controller.playing, controller.track) {
        val track = controller.track ?: return@LaunchedEffect
        if (!controller.playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (controller.playing) {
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

private fun parseIsoMs(iso: String): Long =
    runCatching { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrDefault(0L)
