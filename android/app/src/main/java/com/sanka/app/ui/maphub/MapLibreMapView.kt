package com.sanka.app.ui.maphub

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.ui.BubbleDraft
import com.sanka.app.ui.CameraTarget
import com.sanka.app.ui.history.JourneyReplayController
import com.sanka.app.ui.history.ReplayFrame
import com.sanka.app.ui.history.ReplayIntroStage
import com.sanka.app.ui.history.smoothLine
import com.sanka.app.service.TrackingPolicy
import com.sanka.app.ui.theme.SankaColors
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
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
import kotlin.math.roundToInt
import kotlin.math.sin

private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/fiord"

private const val SRC_BUBBLES = "sanka-bubbles-src"
private const val SRC_BUBBLE_ICONS = "sanka-bubble-icons-src"
private const val SRC_DRAFT_BUBBLE = "sanka-draft-bubble-src"
private const val SRC_PATHS_WALK = "sanka-paths-walk-src"
private const val SRC_PATHS_DRIVE = "sanka-paths-drive-src"
private const val SRC_STOPS = "sanka-stops-src"
private const val SRC_REPLAY_TRAIL = "sanka-replay-trail-src"

private const val SRC_REPLAY_CURRENT = "sanka-replay-current-src"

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
    /** Whose journey is replayed: the moving marker is their PhotoPin. */
    replayMember: GroupMemberLiveDto? = null,
    bubbleDraft: BubbleDraft?,
    cameraTarget: CameraTarget?,
    darkTheme: Boolean = isSystemInDarkTheme(),
    onCameraIdleCenter: ((Double, Double) -> Unit)? = null,
    cameraInsets: () -> MapCameraInsets = { MapCameraInsets() },
    attributionMarginsPx: MapCameraInsets? = null,
    onMemberTap: ((String) -> Unit)? = null,
    onMapTap: ((Double, Double) -> Unit)? = null,
    onMapLongPress: ((Double, Double) -> Unit)? = null,
    /** Told about every camera change and whether the user is moving the map by hand. */
    viewport: MapViewport? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // TextureView rendering lets the frosted-glass overlays blur the live map behind them.
    val mapView = remember { MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)) }
    val latestInsets = rememberUpdatedState(cameraInsets)
    val latestMemberTap = rememberUpdatedState(onMemberTap)
    val latestMapTap = rememberUpdatedState(onMapTap)
    val latestMapLongPress = rememberUpdatedState(onMapLongPress)
    val latestReplay = rememberUpdatedState(replay)
    val latestViewport = rememberUpdatedState(viewport)
    val latestSegments = rememberUpdatedState(historySegments)
    val latestDark = rememberUpdatedState(darkTheme)
    val mapRef = remember { mutableStateOf<MapLibreMap?>(null) }
    val styleReady = remember { mutableStateOf(false) }
    val registeredPins = remember { mutableSetOf<String>() }
    val density = context.resources.displayMetrics.density
    val pins = remember { MemberPinsController(density) }
    // Views over the map: pins while they merge or split, and the journey replay marker. They
    // move every frame without touching the map's sources.
    val replayMarker = remember { ReplayMarkerView(context).apply { visibility = View.GONE } }
    val replayAt = remember { mutableStateOf<LatLng?>(null) }
    val recenterUntilMs = remember { mutableStateOf(0L) }
    val isFingerDownOnMap = remember { mutableStateOf(false) }
    val lastMapTouchNano = remember { mutableStateOf(0L) }
    val container = remember {
        val overlay = FrameLayout(context)
        pins.overlay = overlay
        FrameLayout(context).apply {
            addView(mapView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(replayMarker, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }
    fun placeReplayMarker(map: MapLibreMap) {
        val at = replayAt.value ?: return
        val pt = map.projection.toScreenLocation(at)
        replayMarker.moveTo(pt.x, pt.y)
    }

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
        pins.reset()
        val styleUrl = if (darkTheme) STYLE_DARK else STYLE_LIGHT
        map.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
            setupLayers(style, density, darkTheme)
            styleReady.value = true
        }
    }

    LaunchedEffect(styleReady.value, bubbles, showBubbles, showBubbleRadius, bubbleDraft) {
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

        updateBubbleSources(style, bubbles, bubbleIconKeys, showBubbles, showBubbleRadius, bubbleDraft)
    }

    // Paths: a month of history is smoothed once, off the main thread; picking a journey only
    // re-tags the lines it already has.
    val smoothedPaths = remember { mutableStateOf<SmoothedPaths?>(null) }
    LaunchedEffect(historySegments) {
        val segments = historySegments
        smoothedPaths.value = withContext(Dispatchers.Default) { SmoothedPaths.of(segments) }
    }
    LaunchedEffect(styleReady.value, smoothedPaths.value, highlightedSegments) {
        val style = mapRef.value?.style ?: return@LaunchedEffect
        if (!styleReady.value || !style.isFullyLoaded) return@LaunchedEffect
        // Until the new history is smoothed, keep showing what is drawn.
        val paths = smoothedPaths.value?.takeIf { it.source == historySegments } ?: return@LaunchedEffect
        updatePathSources(style, paths, highlightedSegments)
    }

    // PhotoPins: merged where they would touch on screen; zooming merges and splits them.
    LaunchedEffect(styleReady.value, serverUrl, currentUserId, members) {
        val map = mapRef.value ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (!styleReady.value || !style.isFullyLoaded) return@LaunchedEffect
        // Pass 1: render right away with cached photos or initials.
        pins.update(map, style, members, serverUrl, currentUserId)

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
            if (loadedAny && style.isFullyLoaded) pins.update(map, style, members, serverUrl, currentUserId)
        }
    }

    // Moving people's activity badges step (walk/run) or roll (drive) with a sonar pulse. Every
    // frame redraws the map, so it runs at 20 fps: smooth enough for a small bob, and a third less
    // work than 30 while the map is open.
    LaunchedEffect(styleReady.value, pins.hasMovingBadge) {
        if (!styleReady.value || !pins.hasMovingBadge) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val start = System.nanoTime()
            while (isActive) {
                val style = mapRef.value?.style
                if (style != null && style.isFullyLoaded) animateMovingBadges(style, (System.nanoTime() - start) / 1e9)
                delay(50L)
            }
        }
    }

    // The replay marker is the replayed person's PhotoPin (their photo once it has loaded).
    LaunchedEffect(replayMember?.userId, replayMember?.avatarUrl, replayMember?.displayName, replayMember?.avatarColor, serverUrl, currentUserId) {
        val m = replayMember
        if (m == null) {
            replayMarker.pin = null
            return@LaunchedEffect
        }
        val url = AvatarImageCache.resolveFullUrl(serverUrl, m.avatarUrl)
        fun draw(photo: android.graphics.Bitmap?) = PhotoPinRenderer.drawPhotoPinBitmap(
            avatar = photo,
            displayName = m.displayName,
            avatarColorHex = m.avatarColor,
            activityColorHex = SankaColors.activityHex("stationary"),
            isSelf = m.userId == currentUserId,
            showBadge = false
        )
        val cached = AvatarImageCache.getCached(url)
        replayMarker.pin = draw(cached)
        if (url != null && cached == null) AvatarImageCache.load(url)?.let { replayMarker.pin = draw(it) }
    }

    fun visibleMapWidthDp(insets: MapCameraInsets): Double {
        val rawPx = if (mapView.width > 0) mapView.width else context.resources.displayMetrics.widthPixels
        return ((rawPx - insets.left - insets.right) / density).toDouble().coerceAtLeast(120.0)
    }
    fun visibleMapHeightDp(insets: MapCameraInsets): Double {
        val rawPx = if (mapView.height > 0) mapView.height else context.resources.displayMetrics.heightPixels
        return ((rawPx - insets.top - insets.bottom) / density).toDouble().coerceAtLeast(120.0)
    }

    // Replay intro camera choreography: frame the whole path first, then zoom in so 200 m radius fills the map width.
    LaunchedEffect(replay?.introStage, replay?.introSeq, mapRef.value, styleReady.value) {
        val controller = replay ?: return@LaunchedEffect
        val map = mapRef.value ?: return@LaunchedEffect
        if (!styleReady.value) return@LaunchedEffect
        val track = controller.track ?: return@LaunchedEffect
        when (controller.introStage) {
            ReplayIntroStage.OVERVIEW -> {
                recenterUntilMs.value = 0L
                delay(40L)
                val insets = latestInsets.value()
                val visibleWidthDp = visibleMapWidthDp(insets)
                val visibleHeightDp = visibleMapHeightDp(insets)
                val startLat = track.points.firstOrNull()?.lat ?: return@LaunchedEffect
                val followZoom = com.sanka.app.ui.history.zoomForRadiusWidth(
                    latitude = startLat,
                    radiusMeters = JourneyReplayController.FOLLOW_RADIUS_METERS,
                    mapWidthDp = visibleWidthDp
                )
                val overview = com.sanka.app.ui.history.overviewCamera(
                    points = track.points.map { it.lat to it.lng },
                    availWidthDp = (visibleWidthDp - 80.0).coerceAtLeast(80.0),
                    availHeightDp = (visibleHeightDp - 80.0).coerceAtLeast(80.0),
                    maxZoom = (followZoom - 0.7).coerceAtLeast(3.0)
                )
                map.easeCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder(map.cameraPosition)
                            .target(LatLng(overview.lat, overview.lng))
                            .zoom(overview.zoom)
                            .padding(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
                            .build()
                    ),
                    450
                )
            }
            ReplayIntroStage.ZOOMING_IN -> {
                recenterUntilMs.value = 0L
                val first = track.frameAt(0f, withTrail = false) ?: return@LaunchedEffect
                val insets = latestInsets.value()
                val visibleWidthDp = visibleMapWidthDp(insets)
                val zoom = com.sanka.app.ui.history.zoomForRadiusWidth(
                    latitude = first.lat,
                    radiusMeters = JourneyReplayController.FOLLOW_RADIUS_METERS,
                    mapWidthDp = visibleWidthDp
                )
                map.easeCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder(map.cameraPosition)
                            .target(LatLng(first.lat, first.lng))
                            .zoom(zoom)
                            .padding(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
                            .build()
                    ),
                    450
                )
            }
            ReplayIntroStage.NONE -> Unit
        }
    }

    // Re-centering when the Auto-Follow button is pressed after manual pan/zoom.
    LaunchedEffect(replay?.recenterSeq, mapRef.value, styleReady.value) {
        val controller = replay ?: return@LaunchedEffect
        if (controller.recenterSeq == 0 || !controller.follow || controller.isInIntro) return@LaunchedEffect
        val map = mapRef.value ?: return@LaunchedEffect
        if (!styleReady.value) return@LaunchedEffect
        val track = controller.track ?: return@LaunchedEffect
        val cur = track.frameAt(controller.progress, withTrail = false) ?: return@LaunchedEffect
        val insets = latestInsets.value()
        val visibleWidthDp = visibleMapWidthDp(insets)
        val zoom = com.sanka.app.ui.history.zoomForRadiusWidth(
            latitude = cur.lat,
            radiusMeters = JourneyReplayController.FOLLOW_RADIUS_METERS,
            mapWidthDp = visibleWidthDp
        )
        recenterUntilMs.value = SystemClock.uptimeMillis() + 360L
        map.easeCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder(map.cameraPosition)
                    .target(LatLng(cur.lat, cur.lng))
                    .zoom(zoom)
                    .padding(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
                    .build()
            ),
            340
        )
        delay(365L)
        recenterUntilMs.value = 0L
    }

    // Journey replay: the trail and the current activity's glow change every frame, so only their
    // sources are touched; the marker is a view. While following, the camera keeps it centered.
    // While it plays, everyone else's pins hide in the marker; pausing or stopping lets them out.
    LaunchedEffect(replay, styleReady.value) {
        val controller = replay ?: return@LaunchedEffect
        if (!styleReady.value) return@LaunchedEffect
        var lastSeg = Int.MIN_VALUE
        var ghosted = false
        var lastAt: LatLng? = null
        try {
            snapshotFlow {
                listOf(controller.frame, controller.follow, controller.playing, controller.introStage, recenterUntilMs.value)
            }.collect { values ->
                val frame = values[0] as ReplayFrame?
                val follow = values[1] as Boolean
                val playing = values[2] as Boolean
                val introStage = values[3] as ReplayIntroStage
                val recenterDeadline = values[4] as Long
                val map = mapRef.value ?: return@collect
                val style = map.style ?: return@collect
                if (!style.isFullyLoaded) return@collect
                if (frame != null) lastAt = LatLng(frame.lat, frame.lng)
                if (playing && frame != null) pins.gather(map, style, LatLng(frame.lat, frame.lng)) else if (!playing) pins.release(map, style, lastAt)
                // While replaying, the journey's own lines turn a quiet gray: only the trail behind
                // the dot is in color.
                if ((frame != null) != ghosted) {
                    ghosted = frame != null
                    applyReplayGhost(style, ghosted, latestDark.value)
                }
                val trail = frame?.trail.orEmpty().filter { it.points.size >= 2 }.map { run ->
                    Feature.fromGeometry(LineString.fromLngLats(run.points.map { Point.fromLngLat(it.second, it.first) })).apply {
                        addStringProperty("color", SankaColors.activityHex(run.activity))
                    }
                }
                style.getSourceAs<GeoJsonSource>(SRC_REPLAY_TRAIL)?.setGeoJson(FeatureCollection.fromFeatures(trail))

                // A soft neutral halo runs along the activity being replayed, so you see where this
                // walk or drive goes without coloring it before the dot gets there.
                val seg = frame?.seg ?: -1
                if (seg != lastSeg) {
                    lastSeg = seg
                    val s = latestSegments.value.getOrNull(seg)
                    val current = if (s != null && !s.isStop && s.points.size >= 2) {
                        val line = smoothLine(s.points.map { it.latitude to it.longitude })
                        listOf(Feature.fromGeometry(LineString.fromLngLats(line.map { Point.fromLngLat(it.second, it.first) })))
                    } else emptyList()
                    style.getSourceAs<GeoJsonSource>(SRC_REPLAY_CURRENT)?.setGeoJson(FeatureCollection.fromFeatures(current))
                }

                if (frame != null) {
                    replayMarker.activity = SankaColors.activityBucket(frame.activity)
                    replayMarker.speedKmh = (frame.speedMps * 3.6).roundToInt().takeIf { it >= 1 }
                    replayAt.value = LatLng(frame.lat, frame.lng)
                }

                if (frame != null && follow && introStage == ReplayIntroStage.NONE &&
                    SystemClock.uptimeMillis() >= recenterDeadline
                ) {
                    val insets = latestInsets.value()
                    val visibleWidthDp = visibleMapWidthDp(insets)
                    val activeZoom = com.sanka.app.ui.history.zoomForRadiusWidth(
                        latitude = frame.lat,
                        radiusMeters = JourneyReplayController.FOLLOW_RADIUS_METERS,
                        mapWidthDp = visibleWidthDp
                    )
                    map.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder(map.cameraPosition)
                                .target(LatLng(frame.lat, frame.lng))
                                .zoom(activeZoom)
                                .padding(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
                                .build()
                        )
                    )
                }

                if (frame != null) {
                    placeReplayMarker(map)
                    replayMarker.visibility = View.VISIBLE
                } else {
                    replayAt.value = null
                    replayMarker.visibility = View.GONE
                }
            }
        } finally {
            // The replay went away mid-play (page closed, map rebuilt): never leave pins hidden.
            val map = mapRef.value
            val style = map?.style
            if (map != null && style != null) runCatching { pins.release(map, style, lastAt) }
        }
    }
    LaunchedEffect(cameraTarget?.seq, mapRef.value) {
        val target = cameraTarget ?: return@LaunchedEffect
        val map = mapRef.value ?: return@LaunchedEffect
        val activeReplay = latestReplay.value
        if (activeReplay?.active == true && (activeReplay.follow || activeReplay.isInIntro)) {
            activeReplay.cancelFollowFromUserGesture()
        }
        recenterUntilMs.value = 0L
        val insets = latestInsets.value()
        val position = CameraPosition.Builder()
            .target(LatLng(target.latitude, target.longitude))
            .zoom(target.zoom)
            .padding(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
            .build()
        map.easeCamera(CameraUpdateFactory.newCameraPosition(position), 550)
    }

    LaunchedEffect(viewport, mapRef.value) {
        viewport?.map = mapRef.value
        viewport?.changed()
    }

    LaunchedEffect(attributionMarginsPx, mapRef.value) {
        val map = mapRef.value ?: return@LaunchedEffect
        val m = attributionMarginsPx ?: return@LaunchedEffect
        map.uiSettings.attributionGravity = Gravity.TOP or Gravity.START
        map.uiSettings.setAttributionMargins(m.left, m.top, m.right, m.bottom)
    }

    @SuppressLint("ClickableViewAccessibility")
    AndroidView(
        factory = {
            mapView.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> {
                        isFingerDownOnMap.value = true
                        lastMapTouchNano.value = System.nanoTime()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isFingerDownOnMap.value = false
                    }
                }
                false
            }
            mapView.getMapAsync { map ->
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isAttributionEnabled = true
                map.uiSettings.isLogoEnabled = false
                map.addOnCameraIdleListener {
                    val center = map.cameraPosition.target
                    if (center != null) {
                        onCameraIdleCenter?.invoke(center.latitude, center.longitude)
                    }
                    map.style?.takeIf { it.isFullyLoaded }?.let { pins.onCameraMove(map, it) }
                    latestViewport.value?.let {
                        it.userMoving = false
                        it.changed()
                    }
                }
                map.addOnCameraMoveListener {
                    map.style?.takeIf { it.isFullyLoaded }?.let { pins.onCameraMove(map, it) }
                    placeReplayMarker(map)
                    latestViewport.value?.changed()
                }
                // Any manual zoom or manual scroll gesture started AFTER auto-follow was enabled cancels auto-follow.
                // Coasting fling / scale animators from earlier touches cannot cancel a newly activated follow.
                fun cancelFollowOnGesture() {
                    val r = latestReplay.value ?: return
                    if (!r.active) return
                    val touchedSinceFollow = isFingerDownOnMap.value || lastMapTouchNano.value > r.followActivatedNano
                    if (!touchedSinceFollow) return
                    recenterUntilMs.value = 0L
                    if (r.follow || r.introStage != ReplayIntroStage.NONE) {
                        map.cancelTransitions()
                        r.cancelFollowFromUserGesture()
                    }
                }
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        latestViewport.value?.userMoving = true
                        cancelFollowOnGesture()
                    }
                }
                map.addOnScaleListener(object : MapLibreMap.OnScaleListener {
                    override fun onScaleBegin(detector: StandardScaleGestureDetector) {
                        cancelFollowOnGesture()
                    }

                    override fun onScale(detector: StandardScaleGestureDetector) = Unit
                    override fun onScaleEnd(detector: StandardScaleGestureDetector) = Unit
                })
                map.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                    override fun onMoveBegin(detector: MoveGestureDetector) = Unit

                    override fun onMove(detector: MoveGestureDetector) {
                        if (isFingerDownOnMap.value &&
                            (kotlin.math.abs(detector.lastDistanceX) > 0.5f || kotlin.math.abs(detector.lastDistanceY) > 0.5f)
                        ) {
                            cancelFollowOnGesture()
                        }
                    }

                    override fun onMoveEnd(detector: MoveGestureDetector) = Unit
                })
                map.addOnMapClickListener { latLng ->
                    val screenPt = map.projection.toScreenLocation(latLng)
                    val hit = map.queryRenderedFeatures(screenPt, "sanka-members-photopin").firstOrNull()
                    if (hit != null) {
                        val zoomTo = if (hit.hasProperty("zoom_to")) hit.getStringProperty("zoom_to") else null
                        if (!zoomTo.isNullOrBlank()) {
                            // People merged only because the map is zoomed out: zoom in until they split.
                            zoomToSplit(map, zoomTo, latestInsets.value(), density)
                            return@addOnMapClickListener true
                        }
                        val onTap = latestMemberTap.value
                        val uid = if (hit.hasProperty("user_id")) hit.getStringProperty("user_id") else null
                        if (onTap != null && uid != null) {
                            onTap(uid)
                            return@addOnMapClickListener true
                        }
                    }
                    val onEmptyTap = latestMapTap.value ?: return@addOnMapClickListener false
                    onEmptyTap(latLng.latitude, latLng.longitude)
                    true
                }
                map.addOnMapLongClickListener { latLng ->
                    val onLong = latestMapLongPress.value ?: return@addOnMapLongClickListener false
                    onLong(latLng.latitude, latLng.longitude)
                    true
                }
                mapRef.value = map
            }
            container
        },
        modifier = modifier
    )
}

/** dp per PhotoPin design unit (pins are 212 units, shown 112 dp tall). */
private const val PIN_DP_PER_UNIT = 112f / PhotoPinRenderer.PIN_DESIGN_HEIGHT
private val BADGE_DX_DP = PhotoPinRenderer.BADGE_DX * PIN_DP_PER_UNIT
private val BADGE_DY_DP = PhotoPinRenderer.BADGE_DY * PIN_DP_PER_UNIT

/** One frame of the moving-badge animation; [t] is seconds since it started. */
private fun animateMovingBadges(style: Style, t: Double) {
    fun step(hz: Double, amp: Double) = (kotlin.math.abs(sin(t * Math.PI * hz)) * amp).toFloat()
    (style.getLayer("sanka-badge-walking") as? SymbolLayer)?.setProperties(
        PropertyFactory.iconTranslate(arrayOf(BADGE_DX_DP, BADGE_DY_DP - step(1.8, 2.6)))
    )
    (style.getLayer("sanka-badge-running") as? SymbolLayer)?.setProperties(
        PropertyFactory.iconTranslate(arrayOf(BADGE_DX_DP, BADGE_DY_DP - step(2.9, 3.2)))
    )
    (style.getLayer("sanka-badge-driving") as? SymbolLayer)?.setProperties(
        PropertyFactory.iconTranslate(arrayOf(BADGE_DX_DP + (sin(t * 2 * Math.PI * 0.9) * 1.8).toFloat(), BADGE_DY_DP - step(3.6, 0.8)))
    )
    val phase = ((t % 1.6) / 1.6).toFloat()
    (style.getLayer("sanka-badge-pulse") as? CircleLayer)?.setProperties(
        PropertyFactory.circleRadius(11f + 13f * phase),
        PropertyFactory.circleStrokeOpacity(0.8f * (1f - phase))
    )
}

/** Fits the merged people on screen (zoomed in at most to street level) so their pins split. */
private fun zoomToSplit(map: MapLibreMap, encoded: String, insets: MapCameraInsets, density: Float) {
    val points = encoded.split(';').mapNotNull { pair ->
        val parts = pair.split(',')
        val lat = parts.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
        val lng = parts.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
        LatLng(lat, lng)
    }
    if (points.size < 2) return
    val bounds = LatLngBounds.Builder().includes(points).build()
    val margin = (80 * density).toInt()
    val camera = map.getCameraForLatLngBounds(
        bounds,
        intArrayOf(insets.left + margin, insets.top + margin, insets.right + margin, insets.bottom + margin)
    ) ?: return
    val zoom = camera.zoom.coerceAtMost(19.5).coerceAtLeast(map.cameraPosition.zoom + 1.0)
    map.easeCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(camera).zoom(zoom).build()), 650)
}

/** "hl" on path features: 2 = selected journey (bold with a glow), 1 = normal, 0 = dimmed. */
private fun byHighlight(dim: Float, normal: Float, selected: Float) = Expression.interpolate(
    Expression.linear(), Expression.get("hl"),
    Expression.stop(0, dim), Expression.stop(1, normal), Expression.stop(2, selected)
)

private val DRIVE_OPACITY get() = byHighlight(0.2f, 0.92f, 1f)
private val WALK_OPACITY get() = byHighlight(0.22f, 0.95f, 1f)

/** Ghosts (or restores) the activity paths and their glow for a journey replay. */
private fun applyReplayGhost(style: Style, on: Boolean, dark: Boolean) {
    val ghost = if (dark) "#7B8494" else "#A9B1BD"
    listOf("sanka-paths-drive-line" to DRIVE_OPACITY, "sanka-paths-walk-line" to WALK_OPACITY).forEach { (id, opacity) ->
        (style.getLayer(id) as? LineLayer)?.setProperties(
            if (on) PropertyFactory.lineColor(ghost) else PropertyFactory.lineColor(Expression.get("color")),
            PropertyFactory.lineOpacity(if (on) byHighlight(0.2f, 0.6f, 0.6f) else opacity)
        )
    }
    listOf("$SRC_PATHS_DRIVE-glow", "$SRC_PATHS_WALK-glow").forEach { id ->
        style.getLayer(id)?.setProperties(PropertyFactory.visibility(if (on) Property.NONE else Property.VISIBLE))
    }
}

private fun setupLayers(style: Style, density: Float, dark: Boolean) {
    // Same physical size as the iOS PhotoPin (112 pt tall) on every screen density.
    val pinIconSize = pinIconSizeFor(density)
    val bubbleIconSize = (46f * density / 120f).coerceIn(0.75f, 1.50f)
    listOf(SRC_BUBBLES, SRC_BUBBLE_ICONS, SRC_DRAFT_BUBBLE, SRC_PATHS_WALK, SRC_PATHS_DRIVE, SRC_STOPS, SRC_REPLAY_CURRENT, SRC_REPLAY_TRAIL, SRC_MEMBERS).forEach { id ->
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

    listOf(SRC_PATHS_DRIVE, SRC_PATHS_WALK).forEach { src ->
        val id = "$src-glow"
        if (style.getLayer(id) == null) {
            style.addLayer(
                LineLayer(id, src).withProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(10f),
                    PropertyFactory.lineBlur(4.5f),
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
                PropertyFactory.lineWidth(byHighlight(2.6f, 3.8f, 5f)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.lineOpacity(DRIVE_OPACITY)
            )
        )
    }

    // Walking: crisp dashed emerald polyline
    if (style.getLayer("sanka-paths-walk-line") == null) {
        style.addLayer(
            LineLayer("sanka-paths-walk-line", SRC_PATHS_WALK).withProperties(
                PropertyFactory.lineColor(Expression.get("color")),
                PropertyFactory.lineWidth(byHighlight(2.4f, 3.4f, 4.4f)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineDasharray(arrayOf(1.6f, 1.8f)),
                PropertyFactory.lineOpacity(WALK_OPACITY)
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

    // Journey replay: a soft neutral halo along the activity being replayed and the covered trail
    // in each activity's color (the marker itself is a view, see ReplayMarkerView)
    if (style.getLayer("sanka-replay-trail") == null) {
        style.addLayer(
            LineLayer("sanka-replay-current", SRC_REPLAY_CURRENT).withProperties(
                PropertyFactory.lineColor(if (dark) "#E2E8F0" else "#475569"),
                PropertyFactory.lineWidth(12f),
                PropertyFactory.lineBlur(4f),
                PropertyFactory.lineOpacity(if (dark) 0.16f else 0.18f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
        style.addLayer(
            LineLayer("sanka-replay-trail-glow", SRC_REPLAY_TRAIL).withProperties(
                PropertyFactory.lineColor("#FFFFFF"),
                PropertyFactory.lineWidth(8.5f),
                PropertyFactory.lineBlur(2.5f),
                PropertyFactory.lineOpacity(0.7f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
        style.addLayer(
            LineLayer("sanka-replay-trail", SRC_REPLAY_TRAIL).withProperties(
                PropertyFactory.lineColor(Expression.get("color")),
                PropertyFactory.lineWidth(4.4f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }

    // Live friend PhotoPin markers (pure icon layer — name pill is baked into bitmap so OpenFreeMap font glyphs never block rendering)
    if (style.getLayer("sanka-members-anchor") == null) {
        style.addLayer(
            CircleLayer("sanka-members-anchor", SRC_MEMBERS).withProperties(
                PropertyFactory.circleColor("#EA4335"),
                PropertyFactory.circleRadius(5.5f),
                PropertyFactory.circleOpacity(Expression.product(Expression.literal(0.42f), pinAlpha)),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(1.5f),
                PropertyFactory.circleStrokeOpacity(pinAlpha)
            )
        )
    }
    if (style.getLayer("sanka-members-photopin") == null) {
        style.addLayer(
            SymbolLayer("sanka-members-photopin", SRC_MEMBERS).withProperties(
                PropertyFactory.iconImage(Expression.get("pin_icon")),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                // Merging and splitting animate each pin's scale and opacity.
                PropertyFactory.iconSize(Expression.product(Expression.literal(pinIconSize), Expression.coalesce(Expression.get("pin_scale"), Expression.literal(1f)))),
                PropertyFactory.iconOpacity(pinAlpha),
                PropertyFactory.iconRotate(Expression.coalesce(Expression.get("pin_rot"), Expression.literal(0f))),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        )
    }

    // Moving people: a sonar ring and an animated activity badge sitting on the pin's speed chip
    MOVING_BADGES.forEach { bucket ->
        val key = "sanka-badge-img-$bucket"
        if (style.getImage(key) == null) style.addImage(key, PhotoPinRenderer.drawActivityBadgeBitmap(bucket))
    }
    if (style.getLayer("sanka-badge-pulse") == null) {
        style.addLayer(
            CircleLayer("sanka-badge-pulse", SRC_MEMBERS).withProperties(
                PropertyFactory.circleOpacity(0f),
                PropertyFactory.circleRadius(11f),
                PropertyFactory.circleStrokeColor(Expression.get("badge_color")),
                PropertyFactory.circleStrokeWidth(2.2f),
                PropertyFactory.circleStrokeOpacity(0.6f),
                PropertyFactory.circleTranslate(arrayOf(BADGE_DX_DP, BADGE_DY_DP)),
                PropertyFactory.circleTranslateAnchor(Property.CIRCLE_TRANSLATE_ANCHOR_VIEWPORT),
                PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_VIEWPORT)
            ).withFilter(Expression.has("badge"))
        )
    }
    MOVING_BADGES.forEach { bucket ->
        val id = "sanka-badge-$bucket"
        if (style.getLayer(id) == null) {
            style.addLayer(
                SymbolLayer(id, SRC_MEMBERS).withProperties(
                    PropertyFactory.iconImage("sanka-badge-img-$bucket"),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                    PropertyFactory.iconSize(pinIconSize),
                    PropertyFactory.iconTranslate(arrayOf(BADGE_DX_DP, BADGE_DY_DP)),
                    PropertyFactory.iconTranslateAnchor(Property.ICON_TRANSLATE_ANCHOR_VIEWPORT),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true)
                ).withFilter(Expression.eq(Expression.get("badge"), Expression.literal(bucket)))
            )
        }
    }
}

private val pinAlpha: Expression get() = Expression.coalesce(Expression.get("pin_alpha"), Expression.literal(1f))

private fun updateBubbleSources(
    style: Style,
    bubbles: List<BubbleDto>,
    bubbleIconKeys: Map<String, String>,
    showBubbles: Boolean,
    showBubbleRadius: Boolean,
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
}

/** History paths with their corners already rounded, for the segments in [source]. */
private class SmoothedPaths(val source: List<ActivitySegmentDto>, val lines: List<LineString?>) {
    companion object {
        fun of(segments: List<ActivitySegmentDto>) = SmoothedPaths(
            segments,
            segments.map { seg ->
                if (seg.isStop || seg.points.size < 2) null
                else LineString.fromLngLats(smoothLine(seg.points.map { it.latitude to it.longitude }).map { Point.fromLngLat(it.second, it.first) })
            }
        )
    }
}

/** Activity-colored paths and stops; when [highlightedSegments] is given, only those are drawn. */
private fun updatePathSources(style: Style, paths: SmoothedPaths, highlightedSegments: Set<Int>?) {
    val walkFeatures = mutableListOf<Feature>()
    val driveFeatures = mutableListOf<Feature>()
    val stopFeatures = mutableListOf<Feature>()

    paths.source.forEachIndexed { idx, seg ->
        val hl = when {
            highlightedSegments == null -> 1
            idx in highlightedSegments -> 2
            else -> return@forEachIndexed
        }
        val line = paths.lines[idx]
        if (seg.isStop) {
            stopFeatures.add(Feature.fromGeometry(Point.fromLngLat(seg.centerLng, seg.centerLat)).apply { addNumberProperty("hl", hl) })
        } else if (line != null) {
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
