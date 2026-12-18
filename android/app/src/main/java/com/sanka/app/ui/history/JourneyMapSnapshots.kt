package com.sanka.app.ui.history

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshot
import org.maplibre.android.snapshotter.MapSnapshotter
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh

/** Where a preview's map looks: its center and (MapLibre, 512-px tiles) zoom. */
data class PreviewCamera(val lat: Double, val lng: Double, val zoom: Double)

private const val WORLD = 512.0

/** Web Mercator position at zoom 0, in MapLibre's 512-unit world. */
internal fun mercator(lat: Double, lng: Double): Pair<Double, Double> {
    val s = sin(Math.toRadians(lat.coerceIn(-85.0, 85.0)))
    return (lng + 180.0) / 360.0 * WORLD to (0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * WORLD
}

/**
 * The camera that fits [points] (lat, lng) in a [width] x [height] (dp) map with [padding] around
 * them, zoomed in no further than [maxZoom] so a short walk still shows its streets.
 */
fun previewCamera(points: List<Pair<Double, Double>>, width: Float, height: Float, padding: Float, maxZoom: Double = 16.5): PreviewCamera? {
    if (points.isEmpty()) return null
    val xy = points.map { mercator(it.first, it.second) }
    val minX = xy.minOf { it.first }
    val maxX = xy.maxOf { it.first }
    val minY = xy.minOf { it.second }
    val maxY = xy.maxOf { it.second }
    val fitX = (width - 2 * padding) / max(maxX - minX, 1e-9)
    val fitY = (height - 2 * padding) / max(maxY - minY, 1e-9)
    val zoom = log2(min(fitX, fitY)).coerceIn(1.0, maxZoom)
    val cx = (minX + maxX) / 2
    val cy = (minY + maxY) / 2
    val lng = cx / WORLD * 360.0 - 180.0
    val lat = Math.toDegrees(atan(sinh(PI * (1 - 2 * cy / WORLD))))
    return PreviewCamera(lat, lng, zoom)
}

/** Where (lat, lng) points fall on a [width] x [height] (dp) map seen through [camera]. */
fun projectToPreview(points: List<Pair<Double, Double>>, camera: PreviewCamera, width: Float, height: Float): List<Offset> {
    val (cx, cy) = mercator(camera.lat, camera.lng)
    val scale = 2.0.pow(camera.zoom)
    return points.map { (lat, lng) ->
        val (x, y) = mercator(lat, lng)
        Offset((width / 2 + (x - cx) * scale).toFloat(), (height / 2 + (y - cy) * scale).toFloat())
    }
}

/** Map pictures behind journey previews, drawn one at a time and kept in memory. */
object JourneyMapSnapshots {
    const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
    const val STYLE_DARK = "https://tiles.openfreemap.org/styles/fiord"

    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val turn = Mutex()

    fun cached(key: String): Bitmap? = cache.get(key)

    /** The map for [camera], or null when it can't be drawn (offline, style unreachable). */
    suspend fun render(context: Context, key: String, camera: PreviewCamera, widthDp: Int, heightDp: Int, dark: Boolean): Bitmap? {
        cache.get(key)?.let { return it }
        return turn.withLock {
            cache.get(key) ?: withContext(Dispatchers.Main) {
                withTimeoutOrNull(20_000) { snapshot(context.applicationContext, camera, widthDp, heightDp, dark) }
            }?.also { cache.put(key, it) }
        }
    }

    private suspend fun snapshot(context: Context, camera: PreviewCamera, widthDp: Int, heightDp: Int, dark: Boolean): Bitmap? =
        suspendCancellableCoroutine { cont ->
            val options = MapSnapshotter.Options(widthDp, heightDp)
                .withPixelRatio(context.resources.displayMetrics.density)
                .withStyleBuilder(Style.Builder().fromUri(if (dark) STYLE_DARK else STYLE_LIGHT))
                .withCameraPosition(CameraPosition.Builder().target(LatLng(camera.lat, camera.lng)).zoom(camera.zoom).build())
                .withLogo(false)
            // A thumbnail has no room for the logo and attribution; the full map shows them.
            val snapshotter = object : MapSnapshotter(context, options) {
                override fun addOverlay(mapSnapshot: MapSnapshot) = Unit
            }
            cont.invokeOnCancellation { runCatching { snapshotter.cancel() } }
            snapshotter.start(
                { snap -> if (cont.isActive) cont.resume(snap.bitmap) },
                { _ -> if (cont.isActive) cont.resume(null) }
            )
        }
}
