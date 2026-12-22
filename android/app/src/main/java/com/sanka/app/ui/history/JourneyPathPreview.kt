package com.sanka.app.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.ui.theme.SankaColors
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Smallest area a preview shows (about 45 m), so a short walk isn't blown up into a scribble. */
private const val MIN_SPAN_DEG = 0.0004

/**
 * Squeezes lines of (lat, lng) into a [width] x [height] box with [padding], north up, keeping the
 * shape's proportions and centering it.
 */
internal fun fitPathToBox(lines: List<List<Pair<Double, Double>>>, width: Float, height: Float, padding: Float): List<List<Offset>> {
    val all = lines.flatten()
    if (all.isEmpty()) return emptyList()
    val minLat = all.minOf { it.first }
    val maxLat = all.maxOf { it.first }
    val kx = cos(Math.toRadians((minLat + maxLat) / 2))
    val minX = all.minOf { it.second * kx }
    val maxX = all.maxOf { it.second * kx }
    val spanX = max(maxX - minX, MIN_SPAN_DEG)
    val spanY = max(maxLat - minLat, MIN_SPAN_DEG)
    val scale = min((width - 2 * padding) / spanX, (height - 2 * padding) / spanY)
    val cx = (minX + maxX) / 2
    val cy = (minLat + maxLat) / 2
    return lines.map { line ->
        line.map { (lat, lng) ->
            Offset((width / 2 + (lng * kx - cx) * scale).toFloat(), (height / 2 - (lat - cy) * scale).toFloat())
        }
    }
}

/** True when the journey has a route to draw (not only stops). */
fun hasPreviewPath(segments: List<ActivitySegmentDto>): Boolean = segments.any { !it.isStop && it.points.size >= 2 }

/**
 * A small map of a journey's route, each part in its activity's color, from start to the red end
 * dot. Without a map (offline) the route is drawn on its own.
 */
@Composable
fun JourneyPathPreview(segments: List<ActivitySegmentDto>, modifier: Modifier = Modifier) {
    val lines = remember(segments) {
        segments.filter { !it.isStop && it.points.size >= 2 }
            .map { seg -> smoothLine(seg.points.map { it.latitude to it.longitude }) to seg.activityType }
    }
    val casing = MaterialTheme.colorScheme.surface
    val dark = casing.luminance() < 0.5f
    val context = LocalContext.current
    BoxWithConstraints(modifier.clip(RoundedCornerShape(12.dp)).semantics { contentDescription = "Route preview" }) {
        val w = maxWidth.value
        val h = maxHeight.value
        val camera = remember(lines, w, h) { previewCamera(lines.flatMap { it.first }, w, h, padding = 10f) }
        val key = remember(segments, w, h, dark) {
            val first = segments.firstOrNull()?.startedAt.orEmpty()
            val last = segments.lastOrNull()?.endedAt.orEmpty()
            "$first|$last|${segments.size}|${w.toInt()}x${h.toInt()}|$dark"
        }
        var map by remember(key) { mutableStateOf(JourneyMapSnapshots.cached(key)) }
        LaunchedEffect(key) {
            if (map == null && camera != null && w >= 1f && h >= 1f) {
                map = JourneyMapSnapshots.render(context, key, camera, w.toInt(), h.toInt(), dark)
            }
        }
        map?.let { bmp ->
            Image(bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
        }
        Canvas(Modifier.matchParentSize()) {
            if (lines.isEmpty()) return@Canvas
            val fitted = if (map != null && camera != null) {
                val k = size.width / w
                lines.map { (pts, _) -> projectToPreview(pts, camera, w, h).map { Offset(it.x * k, it.y * k) } }
            } else {
                fitPathToBox(lines.map { it.first }, size.width, size.height, 8.dp.toPx())
            }
            fun path(points: List<Offset>) = Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
            }
            val casingStroke = Stroke(width = 4.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val lineStroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            fitted.forEach { drawPath(path(it), casing, style = casingStroke) }
            fitted.forEachIndexed { i, pts -> drawPath(path(pts), SankaColors.activityColor(lines[i].second), style = lineStroke) }
            val start = fitted.first().first()
            val end = fitted.last().last()
            drawCircle(casing, radius = 3.8.dp.toPx(), center = start)
            drawCircle(SankaColors.activityColor(lines.first().second), radius = 2.4.dp.toPx(), center = start)
            drawCircle(casing, radius = 4.4.dp.toPx(), center = end)
            drawCircle(SankaColors.PhotoPinRed, radius = 3.dp.toPx(), center = end)
        }
    }
}

internal fun locationPreviewCacheKey(latitude: Double, longitude: Double, widthDp: Int, heightDp: Int, dark: Boolean): String =
    String.format(java.util.Locale.US, "pin|%.5f,%.5f|%dx%d|%s", latitude, longitude, widthDp, heightDp, if (dark) "d" else "l")

/**
 * A small street-map thumbnail centered on a shared location pin, matching [JourneyPathPreview] in the journey list.
 */
@Composable
fun LocationMapPreview(
    latitude: Double,
    longitude: Double,
    modifier: Modifier = Modifier,
    zoom: Double = 15.6
) {
    val casing = MaterialTheme.colorScheme.surface
    val dark = casing.luminance() < 0.5f
    val context = LocalContext.current
    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .semantics { contentDescription = "Shared location map preview" }
    ) {
        val w = maxWidth.value
        val h = maxHeight.value
        val camera = remember(latitude, longitude, zoom) { PreviewCamera(latitude, longitude, zoom) }
        val key = remember(latitude, longitude, w.toInt(), h.toInt(), dark) {
            locationPreviewCacheKey(latitude, longitude, w.toInt(), h.toInt(), dark)
        }
        var map by remember(key) { mutableStateOf(JourneyMapSnapshots.cached(key)) }
        LaunchedEffect(key) {
            if (map == null && w >= 1f && h >= 1f) {
                map = JourneyMapSnapshots.render(context, key, camera, w.toInt(), h.toInt(), dark)
            }
        }
        map?.let { bmp ->
            Image(
                bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
        Canvas(Modifier.matchParentSize()) {
            if (map == null) {
                drawRect(if (dark) androidx.compose.ui.graphics.Color(0xFF1E2430) else androidx.compose.ui.graphics.Color(0xFFEEF2F7))
                val gridColor = (if (dark) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Black).copy(alpha = 0.06f)
                val step = max(12.dp.toPx(), min(size.width, size.height) / 4f)
                var x = step
                while (x < size.width) {
                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    x += step
                }
                var y = step
                while (y < size.height) {
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    y += step
                }
            }
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(SankaColors.PhotoPinRed.copy(alpha = 0.20f), radius = 10.5.dp.toPx(), center = center)
            drawCircle(androidx.compose.ui.graphics.Color.White, radius = 5.6.dp.toPx(), center = center)
            drawCircle(SankaColors.PhotoPinRed, radius = 3.8.dp.toPx(), center = center)
        }
    }
}