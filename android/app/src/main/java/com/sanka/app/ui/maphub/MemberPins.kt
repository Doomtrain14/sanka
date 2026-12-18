package com.sanka.app.ui.maphub

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.data.model.LiveLocationDto
import com.sanka.app.service.TrackingPolicy
import com.sanka.app.ui.theme.SankaColors
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.time.OffsetDateTime
import kotlin.math.max
import kotlin.math.roundToInt

internal const val SRC_MEMBERS = "sanka-members-src"

/** Icon size that shows a PhotoPin bitmap 112 dp tall, like the iOS pin. */
internal fun pinIconSizeFor(density: Float): Float =
    (112f * density / (PhotoPinRenderer.PIN_DESIGN_HEIGHT * PhotoPinRenderer.PIN_RENDER_SCALE)).coerceIn(0.5f, 1.4f)

/** Activities whose badge is animated on its own layer while someone moves. */
internal val MOVING_BADGES = listOf("walking", "running", "driving")

/** On-screen footprint of PhotoPins (dp), used to decide when two pins would touch. */
internal object PinFootprint {
    /** Half the width of a single pin head; two side by side touch below twice this. */
    const val SINGLE_HALF_DP = 29f
    /** Half width of a moving pin, whose speed chip sticks out to the right. */
    const val MOVING_HALF_DP = 36f
    /** Half width of a shared pin's two-photo capsule. */
    const val GROUP_HALF_DP = 44f
    /** A pin (with its name label) is this tall; one directly above another touches below it. */
    const val TOUCH_H_DP = 96f
}

/** A person's pin anchor on screen, in px. */
internal data class ScreenPin(val id: String, val x: Float, val y: Float, val moving: Boolean = false)

/**
 * Groups pins whose on-screen footprints touch at the current zoom, closest pair first. Two pins
 * touch when their anchors fall inside an ellipse as wide as both pins and as tall as one pin.
 * Pins that were already together need 15% more room to split again, so they don't flicker when
 * the zoom sits right at the threshold.
 */
internal fun clusterOnScreen(
    pins: List<ScreenPin>,
    halfWidthPx: (count: Int, moving: Boolean) -> Float,
    touchHeightPx: Float,
    previousGroupOf: Map<String, String> = emptyMap()
): List<List<String>> {
    class Cluster(val ids: MutableList<String>, var x: Float, var y: Float, var moving: Boolean)
    val clusters = pins.map { Cluster(mutableListOf(it.id), it.x, it.y, it.moving) }.toMutableList()
    while (clusters.size > 1) {
        var bi = -1
        var bj = -1
        var best = 1f
        for (i in clusters.indices) {
            for (j in i + 1 until clusters.size) {
                val a = clusters[i]
                val b = clusters[j]
                val wasTogether = a.ids.any { ia ->
                    val g = previousGroupOf[ia]
                    g != null && b.ids.any { previousGroupOf[it] == g }
                }
                val slack = if (wasTogether) 1.15f else 1f
                val w = (halfWidthPx(a.ids.size, a.moving) + halfWidthPx(b.ids.size, b.moving)) * slack
                val h = touchHeightPx * slack
                val nx = (a.x - b.x) / w
                val ny = (a.y - b.y) / h
                val d = nx * nx + ny * ny
                if (d < best) {
                    best = d
                    bi = i
                    bj = j
                }
            }
        }
        if (bi < 0) break
        val a = clusters[bi]
        val b = clusters.removeAt(bj)
        val n = (a.ids.size + b.ids.size).toFloat()
        a.x = (a.x * a.ids.size + b.x * b.ids.size) / n
        a.y = (a.y * a.ids.size + b.y * b.ids.size) / n
        a.ids += b.ids
        a.moving = false
    }
    return clusters.map { it.ids }
}

/** Damped spring from 0 to 1, [seconds] after release: overshoots ~20% and wobbles back. */
internal fun pinSpring(seconds: Double, frequency: Double = 2.4, damping: Double = 0.42): Double {
    if (seconds <= 0) return 0.0
    val w = 2 * Math.PI * frequency
    val wd = w * kotlin.math.sqrt(1 - damping * damping)
    return 1 - kotlin.math.exp(-damping * w * seconds) * (kotlin.math.cos(wd * seconds) + damping * w / wd * kotlin.math.sin(wd * seconds))
}

/** Decaying side-to-side tilt (degrees) a pin does after it lands, pivoting on its tip. */
internal fun pinWobble(seconds: Double, amplitude: Double): Double {
    if (seconds <= 0) return 0.0
    return amplitude * kotlin.math.exp(-5.5 * seconds) * kotlin.math.sin(2 * Math.PI * 2.6 * seconds)
}

/** Current speed in km/h when the person is walking, running or driving right now, else null. */
internal fun movingSpeedKmh(loc: LiveLocationDto?, nowMs: Long = System.currentTimeMillis()): Int? {
    loc ?: return null
    if (SankaColors.activityBucket(loc.activityType) == "stationary") return null
    val kmh = loc.speedMps * 3.6
    if (kmh < 1.5) return null
    val at = runCatching { OffsetDateTime.parse(loc.recordedAt).toInstant().toEpochMilli() }.getOrNull() ?: return null
    if (nowMs - at > 10 * 60_000L) return null
    return kmh.roundToInt()
}

/**
 * Draws the members' PhotoPins. Pins that would touch on screen merge into one shared pin; zooming
 * in splits them again. Both changes animate: pins glide into (or out of) the shared pin while it
 * pops in (or fades away).
 *
 * The map draws pins from a GeoJSON source, and changing that source re-tiles it and re-places
 * every symbol, far too slow to do each frame. So while pins merge or split, the moving ones are
 * plain views over the map whose position, scale, tilt and opacity change each frame (cheap
 * RenderThread properties); the map takes over again just before the animation ends.
 */
internal class MemberPinsController(private val density: Float) {
    private class Pin(
        /** Who is in this pin (stable identity across updates). */
        val key: String,
        val iconKey: String,
        val lat: Double,
        val lng: Double,
        /** Person opened when the pin is tapped. */
        val tapId: String,
        val memberIds: List<String>,
        /** Activity of the animated badge for a moving single pin. */
        val badge: String?,
        /** Spread-out shared pin: tapping zooms in until it splits. */
        val zoomTo: List<LatLng>?
    )

    private val images = mutableSetOf<String>()
    /** The pictures behind [images], so animating views can show the same PhotoPin. */
    private val bitmaps = HashMap<String, Bitmap>()
    /** Views drawn over the map while pins merge or split (same size and position as the map). */
    var overlay: FrameLayout? = null
    private val sprites = ArrayList<View>()
    private var members: List<GroupMemberLiveDto> = emptyList()
    private var serverUrl = ""
    private var selfId: String? = null
    private var shown: List<Pin> = emptyList()
    private var animator: ValueAnimator? = null
    private var lastZoom = -1.0
    private var lastBearing = -1.0
    private var lastTilt = -1.0
    /** Where everyone's pins went while a journey replay plays (into the replay pin), or null. */
    private var gatheredAt: LatLng? = null

    /** True while a moving member's badge is on screen (drives the badge animation loop). */
    var hasMovingBadge by mutableStateOf(false)
        private set

    /** The style was replaced: its images and sources are gone. */
    fun reset() {
        animator?.cancel()
        animator = null
        clearSprites()
        images.clear()
        bitmaps.clear()
        shown = emptyList()
        hasMovingBadge = false
        lastZoom = -1.0
        gatheredAt = null
    }

    fun update(map: MapLibreMap, style: Style, members: List<GroupMemberLiveDto>, serverUrl: String, selfId: String?) {
        this.members = members
        this.serverUrl = serverUrl
        this.selfId = selfId
        refresh(map, style, dataChanged = true)
    }

    /** Panning keeps everyone's relative screen positions, so only zooming, rotating or tilting regroups. */
    fun onCameraMove(map: MapLibreMap, style: Style) {
        val cam = map.cameraPosition
        if (kotlin.math.abs(cam.zoom - lastZoom) < 0.005 && kotlin.math.abs(cam.bearing - lastBearing) < 0.5 && kotlin.math.abs(cam.tilt - lastTilt) < 0.5) return
        refresh(map, style, dataChanged = false)
    }

    /**
     * Hides every pin into the replay pin at [at], the way pins merge into a shared pin: they glide
     * into it and fade. Until [release], updates and zooming leave them hidden.
     */
    fun gather(map: MapLibreMap, style: Style, at: LatLng) {
        if (gatheredAt != null) return
        gatheredAt = at
        if (!style.isFullyLoaded) return
        animator?.cancel()
        animator = null
        animate(map, style, shown, emptyList(), gatherPoint = at)
    }

    /**
     * Brings the pins back out of the replay pin at [at] (where they were gathered if null), the
     * way a shared pin splits: each flies out to its spot, overshoots a touch and wobbles.
     */
    fun release(map: MapLibreMap, style: Style, at: LatLng?) {
        val origin = at ?: gatheredAt ?: return
        if (gatheredAt == null) return
        gatheredAt = null
        if (!style.isFullyLoaded) return
        map.cameraPosition.let {
            lastZoom = it.zoom
            lastBearing = it.bearing
            lastTilt = it.tilt
        }
        val target = cluster(map).map { buildPin(style, it) }
        animator?.cancel()
        animator = null
        animate(map, style, emptyList(), target, gatherPoint = origin)
    }

    private fun refresh(map: MapLibreMap, style: Style, dataChanged: Boolean) {
        if (!style.isFullyLoaded || gatheredAt != null) return
        map.cameraPosition.let {
            lastZoom = it.zoom
            lastBearing = it.bearing
            lastTilt = it.tilt
        }
        val groups = cluster(map)
        val keys = groups.map { g -> g.joinToString("|") { it.userId } }
        if (!dataChanged && keys.toSet() == shown.map { it.key }.toSet()) return
        val target = groups.map { buildPin(style, it) }
        val from = shown
        animator?.cancel()
        animator = null
        if (target.map { it.key }.toSet() == from.map { it.key }.toSet()) {
            commit(style, target)
        } else {
            animate(map, style, from, target)
        }
    }

    private fun cluster(map: MapLibreMap): List<List<GroupMemberLiveDto>> {
        val located = members.filter { it.location != null }
        if (located.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val screen = located.map { m ->
            val loc = m.location!!
            val p = map.projection.toScreenLocation(LatLng(loc.latitude, loc.longitude))
            ScreenPin(m.userId, p.x, p.y, moving = movingSpeedKmh(loc, now) != null)
        }
        val previous = shown.flatMap { p -> p.memberIds.map { it to p.key } }.toMap()
        val ids = clusterOnScreen(
            screen,
            halfWidthPx = { count, moving ->
                density * when {
                    count > 1 -> PinFootprint.GROUP_HALF_DP
                    moving -> PinFootprint.MOVING_HALF_DP
                    else -> PinFootprint.SINGLE_HALF_DP
                }
            },
            touchHeightPx = PinFootprint.TOUCH_H_DP * density,
            previousGroupOf = previous
        )
        val byId = located.associateBy { it.userId }
        return ids.map { group ->
            val ms = group.mapNotNull { byId[it] }
            ms.filter { it.userId == selfId } + ms.filter { it.userId != selfId }
        }
    }

    private fun buildPin(style: Style, group: List<GroupMemberLiveDto>): Pin {
        val key = group.joinToString("|") { it.userId }
        val now = System.currentTimeMillis()
        if (group.size == 1) {
            val m = group[0]
            val loc = m.location!!
            val fullUrl = AvatarImageCache.resolveFullUrl(serverUrl, m.avatarUrl)
            val bmp = AvatarImageCache.getCached(fullUrl)
            val bucket = SankaColors.activityBucket(loc.activityType)
            val isSelf = m.userId == selfId
            val speed = movingSpeedKmh(loc, now)
            val tag = if (bmp != null) (fullUrl ?: "img") else "init"
            val iconKey = "sanka-pin-${m.userId}-$bucket-${if (isSelf) "me" else "fr"}-${tag.hashCode()}-${m.displayName.hashCode()}-${speed ?: "s"}"
            if (images.add(iconKey)) {
                val pinBitmap = PhotoPinRenderer.drawPhotoPinBitmap(
                    avatar = bmp,
                    displayName = m.displayName,
                    avatarColorHex = m.avatarColor,
                    activityColorHex = SankaColors.activityHex(loc.activityType),
                    isSelf = isSelf,
                    activityType = bucket,
                    speedKmh = speed
                )
                bitmaps[iconKey] = pinBitmap
                style.addImage(iconKey, pinBitmap)
            }
            return Pin(key, iconKey, loc.latitude, loc.longitude, m.userId, listOf(m.userId), if (speed != null) bucket else null, null)
        }

        val parts = group.map { m ->
            val fullUrl = AvatarImageCache.resolveFullUrl(serverUrl, m.avatarUrl)
            val bmp = AvatarImageCache.getCached(fullUrl)
            Triple(m, bmp, if (bmp != null) (fullUrl ?: "img") else "init")
        }
        val locs = group.map { it.location!! }
        var spread = 0.0
        for (i in locs.indices) for (j in i + 1 until locs.size) {
            spread = max(spread, TrackingPolicy.distanceMeters(locs[i].latitude, locs[i].longitude, locs[j].latitude, locs[j].longitude))
        }
        val together = spread < SPLITTABLE_SPREAD_M
        // Travelling together (everyone moving, e.g. in one car): show how fast the group goes. Pins
        // merged only because the map is zoomed out don't share a speed.
        val speeds = group.mapNotNull { movingSpeedKmh(it.location, now) }
        val speed = if (together && speeds.size == group.size) speeds.average().roundToInt() else null
        val iconKey = "sanka-tog-" + parts.joinToString("|") { (m, _, tag) ->
            "${m.userId}:${SankaColors.activityBucket(m.location!!.activityType)}:${tag.hashCode()}:${m.displayName.hashCode()}"
        }.hashCode() + "-${speed ?: "s"}"
        if (images.add(iconKey)) {
            val pinBitmap = PhotoPinRenderer.drawTogetherPinBitmap(
                parts.map { (m, bmp, _) ->
                    PhotoPinRenderer.TogetherMember(
                        avatar = bmp,
                        label = if (m.userId == selfId) "You" else m.displayName.trim().substringBefore(' ').ifBlank { m.displayName },
                        displayName = m.displayName,
                        avatarColorHex = m.avatarColor,
                        activityType = SankaColors.activityBucket(m.location!!.activityType)
                    )
                },
                containsSelf = group.any { it.userId == selfId },
                speedKmh = speed
            )
            bitmaps[iconKey] = pinBitmap
            style.addImage(iconKey, pinBitmap)
        }
        return Pin(
            key = key,
            iconKey = iconKey,
            lat = locs.map { it.latitude }.average(),
            lng = locs.map { it.longitude }.average(),
            // Tapping a shared pin focuses a friend rather than yourself.
            tapId = group.firstOrNull { it.userId != selfId }?.userId ?: group[0].userId,
            memberIds = group.map { it.userId },
            badge = null,
            zoomTo = if (!together) locs.map { LatLng(it.latitude, it.longitude) } else null
        )
    }

    private fun feature(pin: Pin, lat: Double, lng: Double, scale: Float, alpha: Float, withBadge: Boolean, rotation: Float = 0f) =
        Feature.fromGeometry(Point.fromLngLat(lng, lat)).apply {
            addStringProperty("pin_icon", pin.iconKey)
            addStringProperty("user_id", pin.tapId)
            addNumberProperty("pin_scale", scale)
            addNumberProperty("pin_alpha", alpha)
            addNumberProperty("pin_rot", rotation)
            pin.zoomTo?.let { pts -> addStringProperty("zoom_to", pts.joinToString(";") { "${it.latitude},${it.longitude}" }) }
            if (withBadge && pin.badge != null) {
                addStringProperty("badge", pin.badge)
                addStringProperty("badge_color", SankaColors.activityHex(pin.badge))
            }
        }

    private fun push(style: Style, features: List<Feature>) {
        style.getSourceAs<GeoJsonSource>(SRC_MEMBERS)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun commit(style: Style, pins: List<Pin>) {
        shown = pins
        push(style, pins.map { feature(it, it.lat, it.lng, 1f, 1f, withBadge = true) })
        hasMovingBadge = pins.any { it.badge != null }
        // Drop pictures no pin uses any more (old speeds, old groupings) so memory stays flat.
        val inUse = pins.map { it.iconKey }.toSet()
        images.filter { it !in inUse }.forEach { key ->
            runCatching { style.removeImage(key) }
            images.remove(key)
            bitmaps.remove(key)
        }
    }

    /** A PhotoPin drawn as a view over the map, pivoting on its anchor (bottom center) like the symbol. */
    private inner class Sprite(host: FrameLayout, bitmap: Bitmap) {
        private val iconScale = pinIconSizeFor(density)
        val w = bitmap.width * iconScale
        val h = bitmap.height * iconScale
        val view = ImageView(host.context).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            pivotX = w / 2f
            pivotY = h
            alpha = 0f
        }

        init {
            host.addView(view, FrameLayout.LayoutParams(w.roundToInt(), h.roundToInt()))
            sprites += view
        }

        fun place(map: MapLibreMap, lat: Double, lng: Double, scale: Float, alpha: Float, rotation: Float = 0f) {
            val pt = map.projection.toScreenLocation(LatLng(lat, lng))
            view.translationX = pt.x - w / 2f
            view.translationY = pt.y - h
            view.scaleX = scale
            view.scaleY = scale
            view.rotation = rotation
            view.alpha = alpha.coerceIn(0f, 1f)
        }
    }

    private fun clearSprites() {
        sprites.forEach { v -> (v.parent as? FrameLayout)?.removeView(v) }
        sprites.clear()
    }

    /**
     * Merging: the pins slide into the shared pin and fade, then it lands with a springy bounce and
     * a little wobble on its tip. Splitting: the shared pin puffs and fades while each person's pin
     * flies out to its spot, overshoots a touch and settles, wobbling. With a [gatherPoint], pins
     * leaving without a new pin to go to merge into that point, and new pins split out of it.
     */
    private fun animate(map: MapLibreMap, style: Style, from: List<Pin>, to: List<Pin>, gatherPoint: LatLng? = null) {
        clearSprites()
        val host = overlay
        if (host == null || !host.isAttachedToWindow) {
            commit(style, to)
            return
        }
        class Entering(val pin: Pin, val originLat: Double, val originLng: Double, val merged: Boolean, val tilt: Double)
        class Exiting(val pin: Pin, val destLat: Double, val destLng: Double, val absorbed: Boolean)

        val fromKeys = from.map { it.key }.toSet()
        val toKeys = to.map { it.key }.toSet()
        val fromByMember = from.flatMap { p -> p.memberIds.map { it to p } }.toMap()
        val toByMember = to.flatMap { p -> p.memberIds.map { it to p } }.toMap()
        val staying = to.filter { it.key in fromKeys }
        val entering = to.filter { it.key !in fromKeys }.mapIndexed { i, p ->
            val sources = p.memberIds.mapNotNull { fromByMember[it]?.key }.toSet()
            val origin = fromByMember[p.memberIds.first()]
            val oLat = origin?.lat ?: gatherPoint?.latitude ?: p.lat
            val oLng = origin?.lng ?: gatherPoint?.longitude ?: p.lng
            // Tilt away from where it came from so a split looks like the pins spring apart.
            val tilt = if (sources.size > 1) (if (i % 2 == 0) 10.0 else -10.0) else (if (p.lng >= oLng) 8.0 else -8.0)
            Entering(p, oLat, oLng, merged = sources.size > 1, tilt = tilt)
        }
        val exiting = from.filter { it.key !in toKeys }.map { p ->
            val targets = p.memberIds.mapNotNull { toByMember[it]?.key }.toSet()
            val dest = toByMember[p.memberIds.first()]
            Exiting(
                p,
                dest?.lat ?: gatherPoint?.latitude ?: p.lat,
                dest?.lng ?: gatherPoint?.longitude ?: p.lng,
                absorbed = targets.size == 1 || (targets.isEmpty() && gatherPoint != null)
            )
        }
        shown = to
        hasMovingBadge = to.any { it.badge != null }
        // The map keeps drawing whoever stays put; the pins that move become views for a moment.
        push(style, staying.map { feature(it, it.lat, it.lng, 1f, 1f, withBadge = true) })
        val exitSprites = exiting.mapNotNull { x -> bitmaps[x.pin.iconKey]?.let { x to Sprite(host, it) } }
        val enterSprites = entering.mapNotNull { e -> bitmaps[e.pin.iconKey]?.let { e to Sprite(host, it) } }
        var handedOver = false
        fun frame(s: Double) {
            exitSprites.forEach { (x, sprite) ->
                if (x.absorbed) {
                    // Slide (accelerating) into the shared pin and fade as it arrives.
                    val g = (s / MERGE_DELAY).coerceAtMost(1.0)
                    val e = (g * g).toFloat()
                    val alpha = (1 - ((s - 0.06).coerceAtLeast(0.0) / 0.12)).coerceAtLeast(0.0).toFloat()
                    sprite.place(map, lerp(x.pin.lat, x.destLat, e), lerp(x.pin.lng, x.destLng, e), 1f - 0.25f * g.toFloat(), alpha)
                } else {
                    // A shared pin splitting: a quick puff, then gone.
                    val puff = if (s < 0.06) 1 + 0.12 * (s / 0.06) else (1.12 - (s - 0.06) * 4).coerceAtLeast(0.6)
                    sprite.place(map, x.pin.lat, x.pin.lng, puff.toFloat(), (1 - s / 0.16).coerceAtLeast(0.0).toFloat())
                }
            }
            enterSprites.forEach { (en, sprite) ->
                val local = if (en.merged) s - MERGE_DELAY else s
                if (local <= 0) {
                    sprite.view.alpha = 0f
                    return@forEach
                }
                val spring = pinSpring(local).toFloat()
                val lat = if (en.merged) en.pin.lat else lerp(en.originLat, en.pin.lat, spring)
                val lng = if (en.merged) en.pin.lng else lerp(en.originLng, en.pin.lng, spring)
                sprite.place(
                    map, lat, lng,
                    scale = 0.55f + 0.45f * spring,
                    alpha = (local / 0.1).coerceAtMost(1.0).toFloat(),
                    rotation = pinWobble(local, en.tilt).toFloat()
                )
            }
            // Hand back to the map while the views still cover the pins, so nothing blinks.
            if (!handedOver && s >= TRANSITION_SECONDS - HANDOFF_SECONDS && style.isFullyLoaded) {
                handedOver = true
                commit(style, to)
            }
        }
        frame(0.0)
        val a = ValueAnimator.ofFloat(0f, 1f).setDuration((TRANSITION_SECONDS * 1000).toLong())
        a.interpolator = android.view.animation.LinearInterpolator()
        var cancelled = false
        a.addUpdateListener { anim -> frame((anim.animatedValue as Float) * TRANSITION_SECONDS) }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled && !handedOver && style.isFullyLoaded) commit(style, to)
                clearSprites()
                if (animator === a) animator = null
            }
        })
        animator = a
        a.start()
    }

    private fun lerp(a: Double, b: Double, t: Float) = a + (b - a) * t

    companion object {
        private const val TRANSITION_SECONDS = 0.8
        private const val MERGE_DELAY = 0.16
        /** How long before the end the map draws the final pins again under the views. */
        private const val HANDOFF_SECONDS = 0.2

        /**
         * People within this distance are really together (one shared speed; tapping opens a friend).
         * Shared pins spread wider only merged because of the zoom, so tapping zooms in to split them.
         */
        const val SPLITTABLE_SPREAD_M = 60.0
    }
}
