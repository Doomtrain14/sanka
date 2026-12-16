package com.sanka.app.ui.maphub

import android.graphics.Color
import android.view.Gravity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.data.model.PathCoordinateDto
import com.sanka.app.ui.BubbleDraft
import com.sanka.app.ui.CameraTarget
import com.sanka.app.ui.history.JourneyReplayController
import com.sanka.app.service.TrackingPolicy
import com.sanka.app.ui.theme.SankaColors
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/fiord"

private const val SRC_BUBBLES = "sanka-bubbles-src"
private const val SRC_BUBBLE_ICONS = "sanka-bubble-icons-src"
private const val SRC_DRAFT_BUBBLE = "sanka-draft-bubble-src"
private const val SRC_PATHS_WALK = "sanka-paths-walk-src"
private const val SRC_PATHS_DRIVE = "sanka-paths-drive-src"
private const val SRC_STOPS = "sanka-stops-src"
private const val SRC_SCRUBBER = "sanka-scrubber-src"
private const val SRC_MEMBERS = "sanka-members-src"
private const val SRC_REPLAY_TRAIL = "sanka-replay-trail-src"
private const val SRC_REPLAY_DOT = "sanka-replay-dot-src"

/** People this close share one "together" PhotoPin. */
const val TOGETHER_RADIUS_M = 60.0

/** Screen-space insets (px) covered by floating UI, so camera moves center targets in the visible map area. */
data class MapCameraInsets(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

@Composable
fun MapLibreMapView(
    serverUrl: String = "",
    currentUserId: String? = null,
    members: List<GroupMemberLiveDto>,
    bubbles: List<BubbleDto>,
    showBubbles: Boolean,
    showBubbleRadius: Boolean = true,
    historySegments: List<ActivitySegmentDto>,
    /** Segment indexes of the selected journey (drawn bold, the rest dimmed), or null for none. */
    highlightedSegments: Set<Int>? = null,
    replay: JourneyReplayController? = null,
    scrubberPoint: PathCoordinateDto?,
    bubbleDraft: BubbleDraft?,
    cameraTarget: CameraTarget?,
    darkTheme: Boolean = isSystemInDarkTheme(),
    onCameraIdleCenter: ((Double, Double) -> Unit)? = null,
    cameraInsets: () -> MapCameraInsets = { MapCameraInsets() },
    attributionMarginsPx: MapCameraInsets? = null,
    onMemberTap: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // TextureView rendering lets the frosted-glass overlays blur the live map behind them.
    val mapView = remember { MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)) }
    val latestInsets = rememberUpdatedState(cameraInsets)
    val latestMemberTap = rememberUpdatedState(onMemberTap)
    val mapRef = remember { mutableStateOf<MapLibreMap?>(null) }
    val styleReady = remember { mutableStateOf(false) }
    val registeredPins = remember { mutableSetOf<String>() }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> mapView.onCreate(null)
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(darkTheme, mapRef.value) {
        val map = mapRef.value ?: return@LaunchedEffect
        styleReady.value = false
        registeredPins.clear()
        val styleUrl = if (darkTheme) STYLE_DARK else STYLE_LIGHT
        val density = context.resources.displayMetrics.density
        map.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
            setupLayers(style, density)
            styleReady.value = true
        }
    }

    LaunchedEffect(styleReady.value, serverUrl, currentUserId, members, bubbles, showBubbles, showBubbleRadius, historySegments, highlightedSegments, scrubberPoint, bubbleDraft) {
        val style = mapRef.value?.style ?: return@LaunchedEffect
        if (!styleReady.value || !style.isFullyLoaded) return@LaunchedEffect

        // Register Bubble center icon badges for active bubbles
        val bubbleIconKeys = mutableMapOf<String, String>()
        if (showBubbles) {
            bubbles.filter { it.isActive }.forEach { b ->
                val bid = "sanka-bub-${b.id}-${b.icon}-${b.color}-${b.name.hashCode()}"
                if (registeredPins.add(bid)) {
                    style.addImage(bid, PhotoPinRenderer.drawBubbleBadgeBitmap(b.icon, b.name, b.color))
                }
                bubbleIconKeys[b.id] = bid
            }
        }

        // Pass 1: render right away with cached photos or initials; people together share a pin.
        val clusters = clusterTogether(members, currentUserId)
        val render = {
            val pins = registerPins(style, clusters, registeredPins, serverUrl, currentUserId)
            updateGeoJson(style, pins, bubbles, bubbleIconKeys, showBubbles, showBubbleRadius, historySegments, highlightedSegments, scrubberPoint, bubbleDraft)
        }
        render()

        // Pass 2: fetch photos that weren't cached yet and upgrade those PhotoPins.
        val uncached = members.mapNotNull { m ->
            if (m.location == null) return@mapNotNull null
            AvatarImageCache.resolveFullUrl(serverUrl, m.avatarUrl)?.takeIf { AvatarImageCache.getCached(it) == null }
        }.distinct()
        if (uncached.isNotEmpty()) {
            var loadedAny = false
            for (url in uncached) {
                if (AvatarImageCache.load(url) != null) loadedAny = true
            }
            if (loadedAny && style.isFullyLoaded) render()
        }
    }

    // Journey replay: trail and marker change every frame, so only their two sources are touched.
    LaunchedEffect(replay, styleReady.value) {
        val controller = replay ?: return@LaunchedEffect
        if (!styleReady.value) return@LaunchedEffect
        snapshotFlow { controller.frame }.collect { frame ->
            val style = mapRef.value?.style ?: return@collect
            if (!style.isFullyLoaded) return@collect
            val trail = if (frame != null && frame.trail.size >= 2) {
                listOf(Feature.fromGeometry(LineString.fromLngLats(frame.trail.map { Point.fromLngLat(it.second, it.first) })))
            } else emptyList()
            val dot = if (frame != null) {
                listOf(Feature.fromGeometry(Point.fromLngLat(frame.lng, frame.lat)).apply {
                    addStringProperty("color", SankaColors.activityHex(frame.activity))
                })
            } else emptyList()
            style.getSourceAs<GeoJsonSource>(SRC_REPLAY_TRAIL)?.setGeoJson(FeatureCollection.fromFeatures(trail))
            style.getSourceAs<GeoJsonSource>(SRC_REPLAY_DOT)?.setGeoJson(FeatureCollection.fromFeatures(dot))
        }
    }
    LaunchedEffect(cameraTarget?.seq, mapRef.value) {
        val target = cameraTarget ?: return@LaunchedEffect
        val map = mapRef.value ?: return@LaunchedEffect
        val insets = latestInsets.value()
        val position = CameraPosition.Builder()
            .target(LatLng(target.latitude, target.longitude))
            .zoom(target.zoom)
            .padding(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
            .build()
        map.easeCamera(CameraUpdateFactory.newCameraPosition(position), 550)
    }

    LaunchedEffect(attributionMarginsPx, mapRef.value) {
        val map = mapRef.value ?: return@LaunchedEffect
        val m = attributionMarginsPx ?: return@LaunchedEffect
        map.uiSettings.attributionGravity = Gravity.TOP or Gravity.START
        map.uiSettings.setAttributionMargins(m.left, m.top, m.right, m.bottom)
    }

    AndroidView(
        factory = {
            mapView.getMapAsync { map ->
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isAttributionEnabled = true
                map.uiSettings.isLogoEnabled = false
                map.addOnCameraIdleListener {
                    val center = map.cameraPosition.target
                    if (center != null) {
                        onCameraIdleCenter?.invoke(center.latitude, center.longitude)
                    }
                }
                map.addOnMapClickListener { latLng ->
                    val onTap = latestMemberTap.value ?: return@addOnMapClickListener false
                    val screenPt = map.projection.toScreenLocation(latLng)
                    val hit = map.queryRenderedFeatures(screenPt, "sanka-members-photopin")
                        .firstNotNullOfOrNull { f -> f.getStringProperty("user_id") }
                    if (hit != null) {
                        onTap(hit)
                        true
                    } else {
                        false
                    }
                }
                mapRef.value = map
            }
            mapView
        },
        modifier = modifier
    )
}

private fun setupLayers(style: Style, density: Float) {
    // Same physical size as the iOS PhotoPin (112 pt tall) on every screen density.
    val pinIconSize = (112f * density / (212f * PhotoPinRenderer.PIN_RENDER_SCALE)).coerceIn(0.5f, 1.4f)
    val bubbleIconSize = (46f * density / 120f).coerceIn(0.75f, 1.50f)
    listOf(SRC_BUBBLES, SRC_BUBBLE_ICONS, SRC_DRAFT_BUBBLE, SRC_PATHS_WALK, SRC_PATHS_DRIVE, SRC_STOPS, SRC_SCRUBBER, SRC_REPLAY_TRAIL, SRC_REPLAY_DOT, SRC_MEMBERS).forEach { id ->
        if (style.getSource(id) == null) {
            style.addSource(GeoJsonSource(id, FeatureCollection.fromFeatures(emptyList())))
        }
    }

    if (style.getLayer("sanka-bubbles-fill") == null) {
        style.addLayer(
            FillLayer("sanka-bubbles-fill", SRC_BUBBLES).withProperties(
                PropertyFactory.fillColor(Expression.get("color")),
                PropertyFactory.fillOpacity(0.16f)
            )
        )
        style.addLayer(
            LineLayer("sanka-bubbles-stroke", SRC_BUBBLES).withProperties(
                PropertyFactory.lineColor(Expression.get("color")),
                PropertyFactory.lineWidth(2.4f),
                PropertyFactory.lineOpacity(0.85f)
            )
        )
        style.addLayer(
            SymbolLayer("sanka-bubbles-icons", SRC_BUBBLE_ICONS).withProperties(
                PropertyFactory.iconImage(Expression.get("bubble_icon")),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                PropertyFactory.iconSize(bubbleIconSize),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        )
    }

    if (style.getLayer("sanka-draft-bubble-fill") == null) {
        style.addLayer(
            FillLayer("sanka-draft-bubble-fill", SRC_DRAFT_BUBBLE).withProperties(
                PropertyFactory.fillColor(Expression.get("color")),
                PropertyFactory.fillOpacity(0.24f)
            )
        )
        style.addLayer(
            LineLayer("sanka-draft-bubble-stroke", SRC_DRAFT_BUBBLE).withProperties(
                PropertyFactory.lineColor(Expression.get("color")),
                PropertyFactory.lineWidth(3.0f),
                PropertyFactory.lineDasharray(arrayOf(2.5f, 1.8f))
            )
        )
    }

    // "hl" on path features: 2 = selected journey (bold with a glow), 1 = normal, 0 = dimmed.
    fun byHighlight(dim: Float, normal: Float, selected: Float) = Expression.interpolate(
        Expression.linear(), Expression.get("hl"),
        Expression.stop(0, dim), Expression.stop(1, normal), Expression.stop(2, selected)
    )
    listOf(SRC_PATHS_DRIVE, SRC_PATHS_WALK).forEach { src ->
        val id = "$src-glow"
        if (style.getLayer(id) == null) {
            style.addLayer(
                LineLayer(id, src).withProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(14f),
                    PropertyFactory.lineBlur(6f),
                    PropertyFactory.lineOpacity(0.35f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                ).withFilter(Expression.eq(Expression.get("hl"), Expression.literal(2)))
            )
        }
    }

    // Driving (any vehicle) and running: smooth bold polylines
    if (style.getLayer("sanka-paths-drive-line") == null) {
        style.addLayer(
            LineLayer("sanka-paths-drive-line", SRC_PATHS_DRIVE).withProperties(
                PropertyFactory.lineColor(Expression.get("color")),
                PropertyFactory.lineWidth(byHighlight(3.5f, 5f, 7f)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.lineOpacity(byHighlight(0.2f, 0.92f, 1f))
            )
        )
    }

    // Walking: crisp dashed emerald polyline
    if (style.getLayer("sanka-paths-walk-line") == null) {
        style.addLayer(
            LineLayer("sanka-paths-walk-line", SRC_PATHS_WALK).withProperties(
                PropertyFactory.lineColor(Expression.get("color")),
                PropertyFactory.lineWidth(byHighlight(3f, 4.2f, 5.6f)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineDasharray(arrayOf(1.6f, 1.8f)),
                PropertyFactory.lineOpacity(byHighlight(0.22f, 0.95f, 1f))
            )
        )
    }

    // Stationary stop markers along path
    if (style.getLayer("sanka-stops-circle") == null) {
        style.addLayer(
            CircleLayer("sanka-stops-circle", SRC_STOPS).withProperties(
                PropertyFactory.circleColor("#64748B"),
                PropertyFactory.circleRadius(8.0f),
                PropertyFactory.circleStrokeWidth(2.5f),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleOpacity(byHighlight(0.25f, 1f, 1f)),
                PropertyFactory.circleStrokeOpacity(byHighlight(0.25f, 1f, 1f))
            )
        )
    }

    // Journey replay: glowing trail and a marker in the current activity's color
    if (style.getLayer("sanka-replay-trail") == null) {
        style.addLayer(
            LineLayer("sanka-replay-trail-glow", SRC_REPLAY_TRAIL).withProperties(
                PropertyFactory.lineColor("#FFFFFF"),
                PropertyFactory.lineWidth(11f),
                PropertyFactory.lineBlur(3f),
                PropertyFactory.lineOpacity(0.7f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
        style.addLayer(
            LineLayer("sanka-replay-trail", SRC_REPLAY_TRAIL).withProperties(
                PropertyFactory.lineColor("#EA4335"),
                PropertyFactory.lineWidth(5.5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
        style.addLayer(
            CircleLayer("sanka-replay-halo", SRC_REPLAY_DOT).withProperties(
                PropertyFactory.circleColor(Expression.get("color")),
                PropertyFactory.circleRadius(20f),
                PropertyFactory.circleBlur(0.6f),
                PropertyFactory.circleOpacity(0.35f)
            )
        )
        style.addLayer(
            CircleLayer("sanka-replay-dot", SRC_REPLAY_DOT).withProperties(
                PropertyFactory.circleColor(Expression.get("color")),
                PropertyFactory.circleRadius(9f),
                PropertyFactory.circleStrokeWidth(3.5f),
                PropertyFactory.circleStrokeColor("#FFFFFF")
            )
        )
    }

    // Interactive timeline scrubber cursor
    if (style.getLayer("sanka-scrubber-halo") == null) {
        style.addLayer(
            CircleLayer("sanka-scrubber-halo", SRC_SCRUBBER).withProperties(
                PropertyFactory.circleColor("#0D9488"),
                PropertyFactory.circleRadius(16.0f),
                PropertyFactory.circleOpacity(0.28f)
            )
        )
        style.addLayer(
            CircleLayer("sanka-scrubber-dot", SRC_SCRUBBER).withProperties(
                PropertyFactory.circleColor("#0D9488"),
                PropertyFactory.circleRadius(8.5f),
                PropertyFactory.circleStrokeWidth(3.0f),
                PropertyFactory.circleStrokeColor("#FFFFFF")
            )
        )
    }

    // Live friend PhotoPin markers (pure icon layer — name pill is baked into bitmap so OpenFreeMap font glyphs never block rendering)
    if (style.getLayer("sanka-members-anchor") == null) {
        style.addLayer(
            CircleLayer("sanka-members-anchor", SRC_MEMBERS).withProperties(
                PropertyFactory.circleColor("#EA4335"),
                PropertyFactory.circleRadius(5.5f),
                PropertyFactory.circleOpacity(0.42f),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(1.5f)
            )
        )
    }
    if (style.getLayer("sanka-members-photopin") == null) {
        style.addLayer(
            SymbolLayer("sanka-members-photopin", SRC_MEMBERS).withProperties(
                PropertyFactory.iconImage(Expression.get("pin_icon")),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconSize(pinIconSize),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        )
    }
}

private data class PinPlacement(val iconKey: String, val lat: Double, val lng: Double, val userId: String)

/** Groups members standing within [radiusM] of each other; you come first in your group. */
internal fun clusterTogether(
    members: List<GroupMemberLiveDto>,
    selfId: String?,
    radiusM: Double = TOGETHER_RADIUS_M
): List<List<GroupMemberLiveDto>> {
    val located = members.filter { it.location != null }
    val used = BooleanArray(located.size)
    val out = mutableListOf<List<GroupMemberLiveDto>>()
    for (i in located.indices) {
        if (used[i]) continue
        used[i] = true
        val seed = located[i].location!!
        val group = mutableListOf(located[i])
        for (j in i + 1 until located.size) {
            if (used[j]) continue
            val l = located[j].location!!
            if (TrackingPolicy.distanceMeters(seed.latitude, seed.longitude, l.latitude, l.longitude) <= radiusM) {
                used[j] = true
                group += located[j]
            }
        }
        out += group.sortedByDescending { it.userId == selfId }
    }
    return out
}

private fun registerPins(
    style: Style,
    clusters: List<List<GroupMemberLiveDto>>,
    registered: MutableSet<String>,
    serverUrl: String,
    currentUserId: String?
): List<PinPlacement> = clusters.map { group ->
    if (group.size == 1) {
        val m = group[0]
        val loc = m.location!!
        val fullUrl = AvatarImageCache.resolveFullUrl(serverUrl, m.avatarUrl)
        val bmp = AvatarImageCache.getCached(fullUrl)
        val bucket = SankaColors.activityBucket(loc.activityType)
        val isSelf = m.userId == currentUserId
        val tag = if (bmp != null) (fullUrl ?: "img") else "init"
        val key = "sanka-pin-${m.userId}-$bucket-${if (isSelf) "me" else "fr"}-${tag.hashCode()}-${m.displayName.hashCode()}"
        if (registered.add(key)) {
            style.addImage(
                key,
                PhotoPinRenderer.drawPhotoPinBitmap(
                    avatar = bmp,
                    displayName = m.displayName,
                    avatarColorHex = m.avatarColor,
                    activityColorHex = SankaColors.activityHex(loc.activityType),
                    isSelf = isSelf,
                    activityType = bucket
                )
            )
        }
        PinPlacement(key, loc.latitude, loc.longitude, m.userId)
    } else {
        val parts = group.map { m ->
            val fullUrl = AvatarImageCache.resolveFullUrl(serverUrl, m.avatarUrl)
            val bmp = AvatarImageCache.getCached(fullUrl)
            val tag = if (bmp != null) (fullUrl ?: "img") else "init"
            Triple(m, bmp, tag)
        }
        val key = "sanka-tog-" + parts.joinToString("|") { (m, _, tag) ->
            "${m.userId}:${SankaColors.activityBucket(m.location!!.activityType)}:${tag.hashCode()}:${m.displayName.hashCode()}"
        }.hashCode()
        if (registered.add(key)) {
            style.addImage(
                key,
                PhotoPinRenderer.drawTogetherPinBitmap(
                    parts.map { (m, bmp, _) ->
                        PhotoPinRenderer.TogetherMember(
                            avatar = bmp,
                            label = if (m.userId == currentUserId) "You" else m.displayName.trim().substringBefore(' ').ifBlank { m.displayName },
                            displayName = m.displayName,
                            avatarColorHex = m.avatarColor,
                            activityType = SankaColors.activityBucket(m.location!!.activityType)
                        )
                    },
                    containsSelf = group.any { it.userId == currentUserId }
                )
            )
        }
        val lat = group.map { it.location!!.latitude }.average()
        val lng = group.map { it.location!!.longitude }.average()
        // Tapping a shared pin focuses a friend rather than yourself.
        PinPlacement(key, lat, lng, group.firstOrNull { it.userId != currentUserId }?.userId ?: group[0].userId)
    }
}

private fun updateGeoJson(
    style: Style,
    pins: List<PinPlacement>,
    bubbles: List<BubbleDto>,
    bubbleIconKeys: Map<String, String>,
    showBubbles: Boolean,
    showBubbleRadius: Boolean,
    historySegments: List<ActivitySegmentDto>,
    highlightedSegments: Set<Int>?,
    scrubberPoint: PathCoordinateDto?,
    bubbleDraft: BubbleDraft?
) {
    // 1. Bubbles: radius circles (optional) and center icon badges
    val bubbleFeatures = if (showBubbles && showBubbleRadius) {
        bubbles.filter { it.isActive }.map { b ->
            Feature.fromGeometry(geodesicCirclePolygon(b.centerLat, b.centerLng, b.radiusM)).apply {
                addStringProperty("color", b.color)
                addStringProperty("name", b.name)
            }
        }
    } else emptyList()
    style.getSourceAs<GeoJsonSource>(SRC_BUBBLES)?.setGeoJson(FeatureCollection.fromFeatures(bubbleFeatures))

    val bubbleIconFeatures = if (showBubbles) {
        bubbles.filter { it.isActive }.mapNotNull { b ->
            val key = bubbleIconKeys[b.id] ?: return@mapNotNull null
            Feature.fromGeometry(Point.fromLngLat(b.centerLng, b.centerLat)).apply {
                addStringProperty("bubble_icon", key)
            }
        }
    } else emptyList()
    style.getSourceAs<GeoJsonSource>(SRC_BUBBLE_ICONS)?.setGeoJson(FeatureCollection.fromFeatures(bubbleIconFeatures))

    // 2. Interactive draft bubble preview
    val draftFeatures = if (bubbleDraft != null && bubbleDraft.active) {
        listOf(
            Feature.fromGeometry(geodesicCirclePolygon(bubbleDraft.centerLat, bubbleDraft.centerLng, bubbleDraft.radiusM)).apply {
                addStringProperty("color", bubbleDraft.color)
            }
        )
    } else emptyList()
    style.getSourceAs<GeoJsonSource>(SRC_DRAFT_BUBBLE)?.setGeoJson(FeatureCollection.fromFeatures(draftFeatures))

    // 3. Activity-colored paths & stops; a selected journey stands out and the rest fades
    val walkFeatures = mutableListOf<Feature>()
    val driveFeatures = mutableListOf<Feature>()
    val stopFeatures = mutableListOf<Feature>()

    historySegments.forEachIndexed { idx, seg ->
        val hl = when {
            highlightedSegments == null -> 1
            idx in highlightedSegments -> 2
            else -> 0
        }
        if (seg.isStop) {
            stopFeatures.add(Feature.fromGeometry(Point.fromLngLat(seg.centerLng, seg.centerLat)).apply { addNumberProperty("hl", hl) })
        } else if (seg.points.size >= 2) {
            val line = LineString.fromLngLats(seg.points.map { Point.fromLngLat(it.longitude, it.latitude) })
            val feat = Feature.fromGeometry(line).apply {
                addStringProperty("color", SankaColors.activityHex(seg.activityType))
                addNumberProperty("hl", hl)
            }
            if (SankaColors.activityBucket(seg.activityType) == "walking") {
                walkFeatures.add(feat)
            } else {
                driveFeatures.add(feat)
            }
        }
    }
    style.getSourceAs<GeoJsonSource>(SRC_PATHS_WALK)?.setGeoJson(FeatureCollection.fromFeatures(walkFeatures))
    style.getSourceAs<GeoJsonSource>(SRC_PATHS_DRIVE)?.setGeoJson(FeatureCollection.fromFeatures(driveFeatures))
    style.getSourceAs<GeoJsonSource>(SRC_STOPS)?.setGeoJson(FeatureCollection.fromFeatures(stopFeatures))

    // 4. Scrubber cursor
    val scrubFeatures = if (scrubberPoint != null) {
        listOf(Feature.fromGeometry(Point.fromLngLat(scrubberPoint.longitude, scrubberPoint.latitude)))
    } else emptyList()
    style.getSourceAs<GeoJsonSource>(SRC_SCRUBBER)?.setGeoJson(FeatureCollection.fromFeatures(scrubFeatures))

    // 5. Live members (PhotoPins; people together share one)
    val memberFeatures = pins.map { pin ->
        Feature.fromGeometry(Point.fromLngLat(pin.lng, pin.lat)).apply {
            addStringProperty("pin_icon", pin.iconKey)
            addStringProperty("user_id", pin.userId)
        }
    }
    style.getSourceAs<GeoJsonSource>(SRC_MEMBERS)?.setGeoJson(FeatureCollection.fromFeatures(memberFeatures))
}
fun geodesicCirclePolygon(latDeg: Double, lngDeg: Double, radiusMeters: Double, vertices: Int = 64): Polygon {
    val earthR = 6371000.0
    val lat1 = Math.toRadians(latDeg)
    val lng1 = Math.toRadians(lngDeg)
    val dByR = radiusMeters / earthR
    val ring = ArrayList<Point>(vertices + 1)

    for (i in 0..vertices) {
        val bearing = (2.0 * Math.PI * i) / vertices
        val lat2 = asin(sin(lat1) * cos(dByR) + cos(lat1) * sin(dByR) * cos(bearing))
        val lng2 = lng1 + atan2(
            sin(bearing) * sin(dByR) * cos(lat1),
            cos(dByR) - sin(lat1) * sin(lat2)
        )
        ring.add(Point.fromLngLat(Math.toDegrees(lng2), Math.toDegrees(lat2)))
    }
    return Polygon.fromLngLats(listOf(ring))
}
