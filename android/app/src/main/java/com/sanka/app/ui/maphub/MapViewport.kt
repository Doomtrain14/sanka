package com.sanka.app.ui.maphub

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What the UI over the map needs to know about the camera: where a coordinate is on screen
 * ([version] changes with every camera move, so readers recompute) and whether the user is
 * dragging or pinching the map right now.
 */
@Stable
class MapViewport {
    var version by mutableIntStateOf(0)
        private set

    /** The user is dragging, pinching or flinging the map. */
    var userMoving by mutableStateOf(false)
        internal set

    internal var map: MapLibreMap? = null

    internal fun changed() {
        version++
    }

    /** Screen position (px, relative to the map) of a coordinate, or null before the map is ready. */
    fun toScreen(lat: Double, lng: Double): Offset? =
        map?.projection?.toScreenLocation(LatLng(lat, lng))?.let { Offset(it.x, it.y) }
}

@Composable
fun rememberMapViewport(): MapViewport = remember { MapViewport() }

/** A chip on the edge of the visible map for people whose pins are off screen, pointing their way. */
data class EdgeIndicator(val key: String, val memberIds: List<String>, val x: Float, val y: Float, val angleDeg: Float)

/**
 * Places an indicator for every point outside [visible]: on the edge of [visible] shrunk by
 * [inset], where the line from its center towards the point leaves it. Indicators that would land
 * in one of [avoid] (floating buttons) slide along the edge past it, and ones closer than
 * [mergeDistance] share one chip.
 */
internal fun edgeIndicators(
    points: List<Pair<String, Offset>>,
    visible: Rect,
    inset: Float,
    mergeDistance: Float,
    avoid: List<Rect> = emptyList()
): List<EdgeIndicator> {
    if (visible.width <= inset * 2 || visible.height <= inset * 2) return emptyList()
    val inner = Rect(visible.left + inset, visible.top + inset, visible.right - inset, visible.bottom - inset)
    val cx = inner.center.x
    val cy = inner.center.y
    val placed = points.mapNotNull { (id, p) ->
        if (visible.contains(p)) return@mapNotNull null
        val dx = p.x - cx
        val dy = p.y - cy
        if (abs(dx) < 1e-3f && abs(dy) < 1e-3f) return@mapNotNull null
        val tx = if (abs(dx) > 1e-3f) ((if (dx > 0) inner.right else inner.left) - cx) / dx else Float.MAX_VALUE
        val ty = if (abs(dy) > 1e-3f) ((if (dy > 0) inner.bottom else inner.top) - cy) / dy else Float.MAX_VALUE
        val t = minOf(tx, ty)
        var x = cx + dx * t
        var y = cy + dy * t
        for (r in avoid) {
            val grown = Rect(r.left - inset, r.top - inset, r.right + inset, r.bottom + inset)
            if (!grown.contains(Offset(x, y))) continue
            val onSide = abs(x - inner.left) < 1f || abs(x - inner.right) < 1f
            if (onSide) {
                y = if (grown.bottom <= inner.bottom) grown.bottom else grown.top.coerceAtLeast(inner.top)
            } else {
                x = if (grown.left >= inner.left) grown.left else grown.right.coerceAtMost(inner.right)
            }
        }
        val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        EdgeIndicator(id, listOf(id), x, y, angle)
    }
    // Merge chips that would overlap, nearest first.
    val clusters = ArrayList<EdgeIndicator>()
    for (ind in placed.sortedBy { atan2(it.y - cy, it.x - cx) }) {
        val near = clusters.indexOfFirst { hypot(it.x - ind.x, it.y - ind.y) < mergeDistance }
        if (near < 0) {
            clusters += ind
        } else {
            val c = clusters[near]
            val n = c.memberIds.size
            // Average the directions on the unit circle so -179° and 179° don't cancel out.
            val sx = cos(Math.toRadians(c.angleDeg.toDouble())) * n + cos(Math.toRadians(ind.angleDeg.toDouble()))
            val sy = sin(Math.toRadians(c.angleDeg.toDouble())) * n + sin(Math.toRadians(ind.angleDeg.toDouble()))
            val ids = c.memberIds + ind.memberIds
            clusters[near] = EdgeIndicator(ids.sorted().joinToString("|"), ids, c.x, c.y, Math.toDegrees(atan2(sy, sx)).toFloat())
        }
    }
    return clusters
}
