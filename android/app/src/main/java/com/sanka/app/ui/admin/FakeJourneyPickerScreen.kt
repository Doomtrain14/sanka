package com.sanka.app.ui.admin

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.data.model.FakeJourneyPreviewDto
import com.sanka.app.data.model.PathCoordinateDto
import com.sanka.app.data.model.PlaceSearchResultDto
import com.sanka.app.data.repo.apiMessage
import com.sanka.app.ui.CameraTarget
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.cameraToFit
import com.sanka.app.ui.components.*
import com.sanka.app.ui.maphub.MapLibreMapView
import com.sanka.app.ui.maphub.PlaceNameCache
import com.sanka.app.ui.maphub.bubbleContaining
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private enum class JourneyEndpoint { FROM, TO }

private data class FakeJourneyActivityOption(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val defaultKmh: Double
)

internal fun formatFakeJourneyDistance(meters: Double): String =
    if (meters >= 1000.0) String.format(Locale.US, "%.2f km", meters / 1000.0)
    else "${meters.roundToInt()} m"

internal fun formatFakeJourneyDuration(seconds: Int): String {
    val sec = seconds.coerceAtLeast(0)
    if (sec < 60) return "${sec}s"
    val h = sec / 3600
    val m = ceil((sec % 3600) / 60.0).toInt()
    return if (h > 0) "${h}h ${m}m" else "$m min"
}

@Composable
fun FakeJourneyPickerScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    isTablet: Boolean,
    darkTheme: Boolean
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val draft = state.fakeJourneyDraft
    val primary = MaterialTheme.colorScheme.primary

    var editingEndpoint by remember { mutableStateOf(JourneyEndpoint.TO) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PlaceSearchResultDto>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchAttempt by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<FakeJourneyPreviewDto?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var loadingPreview by remember { mutableStateOf(false) }
    var previewAttempt by remember { mutableIntStateOf(0) }
    var fitNextPreview by remember { mutableStateOf(draft.toPicked) }
    var pickerCamera by remember { mutableStateOf<CameraTarget?>(CameraTarget(draft.fromLatitude, draft.fromLongitude, 14.0)) }
    var fromGeo by remember { mutableStateOf<String?>(null) }
    var toGeo by remember { mutableStateOf<String?>(null) }

    val startTint = Color(0xFF16A34A)
    val destTint = Color(0xFFDC2626)
    val activeTint = if (editingEndpoint == JourneyEndpoint.FROM) startTint else destTint

    LaunchedEffect(draft.fromLatitude, draft.fromLongitude) {
        fromGeo = PlaceNameCache.cached(draft.fromLatitude, draft.fromLongitude)
            ?: PlaceNameCache.lookup(context, draft.fromLatitude, draft.fromLongitude)
    }
    LaunchedEffect(draft.toLatitude, draft.toLongitude, draft.toPicked) {
        if (draft.toPicked) {
            toGeo = PlaceNameCache.cached(draft.toLatitude, draft.toLongitude)
                ?: PlaceNameCache.lookup(context, draft.toLatitude, draft.toLongitude)
        }
    }

    LaunchedEffect(searchQuery, searchAttempt) {
        val trimmed = searchQuery.trim()
        if (trimmed.length < 2) {
            searching = false
            searchResults = emptyList()
            return@LaunchedEffect
        }
        val parsed = parseFakeCoordinates(trimmed)
        if (parsed != null) {
            searching = false
            searchResults = listOf(
                PlaceSearchResultDto(
                    name = String.format(Locale.US, "%.5f, %.5f", parsed.first, parsed.second),
                    subtitle = "Jump to coordinates",
                    latitude = parsed.first,
                    longitude = parsed.second
                )
            )
            return@LaunchedEffect
        }
        searching = true
        if (searchAttempt == 0) delay(280)
        val bLat = if (editingEndpoint == JourneyEndpoint.FROM) draft.fromLatitude else draft.toLatitude
        val bLng = if (editingEndpoint == JourneyEndpoint.FROM) draft.fromLongitude else draft.toLongitude
        searchResults = vm.searchPlaces(trimmed, bLat, bLng)
        searching = false
    }

    LaunchedEffect(
        draft.fromLatitude,
        draft.fromLongitude,
        draft.toLatitude,
        draft.toLongitude,
        draft.toPicked,
        draft.activityType,
        draft.avgSpeedKmh,
        previewAttempt
    ) {
        if (!draft.toPicked) {
            preview = null
            previewError = null
            loadingPreview = false
            return@LaunchedEffect
        }
        loadingPreview = true
        previewError = null
        delay(280)
        val res = vm.previewFakeJourney(draft)
        loadingPreview = false
        res.onSuccess { p ->
            preview = p
            previewError = null
            if (fitNextPreview && p.points.size >= 2) {
                val fit = cameraToFit(p.points.map { it.latitude to it.longitude })
                pickerCamera = fit.copy(zoom = fit.zoom.coerceAtMost(15.5))
                fitNextPreview = false
            }
        }.onFailure { err ->
            preview = null
            previewError = err.apiMessage("Could not preview road route")
        }
    }

    val assignEndpoint: (Double, Double, String?, Boolean) -> Unit = { lat, lng, name, moveCam ->
        vm.updateFakeJourneyDraft { cur ->
            val lbl = name?.take(80).orEmpty()
            if (editingEndpoint == JourneyEndpoint.FROM) {
                cur.copy(fromLatitude = lat, fromLongitude = lng, fromLabel = lbl)
            } else {
                cur.copy(toLatitude = lat, toLongitude = lng, toLabel = lbl, toPicked = true)
            }
        }
        searchResults = emptyList()
        focusManager.clearFocus()
        if (moveCam) {
            fitNextPreview = true
            pickerCamera = CameraTarget(lat, lng, 15.2)
        }
    }

    val fromBubble = remember(draft.fromLatitude, draft.fromLongitude, state.bubbles) {
        bubbleContaining(draft.fromLatitude, draft.fromLongitude, state.bubbles)
    }
    val toBubble = remember(draft.toLatitude, draft.toLongitude, state.bubbles) {
        bubbleContaining(draft.toLatitude, draft.toLongitude, state.bubbles)
    }
    val fromTitle = draft.fromLabel.takeIf { it.isNotBlank() }
        ?: fromBubble?.name
        ?: fromGeo?.takeIf { it.isNotBlank() }
        ?: String.format(Locale.US, "%.4f, %.4f", draft.fromLatitude, draft.fromLongitude)
    val toTitle = if (!draft.toPicked) {
        "Tap map or search destination"
    } else {
        draft.toLabel.takeIf { it.isNotBlank() }
            ?: toBubble?.name
            ?: toGeo?.takeIf { it.isNotBlank() }
            ?: String.format(Locale.US, "%.4f, %.4f", draft.toLatitude, draft.toLongitude)
    }

    val previewSegments = remember(preview, draft.fromLatitude, draft.toLatitude, draft.fromLongitude, draft.toLongitude) {
        val p = preview
        if (p == null || p.points.size < 2) emptyList()
        else listOf(
            ActivitySegmentDto(
                activityType = p.activityType,
                startedAt = "preview-route",
                endedAt = "preview-route",
                durationSec = p.durationSec.toLong(),
                distanceM = p.distanceM,
                avgSpeedMps = p.avgSpeedKmh / 3.6,
                maxSpeedMps = p.avgSpeedKmh / 3.6,
                isStop = false,
                centerLat = (draft.fromLatitude + draft.toLatitude) / 2.0,
                centerLng = (draft.fromLongitude + draft.toLongitude) / 2.0,
                points = p.points.map { PathCoordinateDto(it.latitude, it.longitude, p.avgSpeedKmh / 3.6, "") }
            )
        )
    }

    val activities = remember {
        listOf(
            FakeJourneyActivityOption("driving", "Driving", Icons.Rounded.DirectionsCar, 40.0),
            FakeJourneyActivityOption("walking", "Walking", Icons.AutoMirrored.Rounded.DirectionsWalk, 5.0),
            FakeJourneyActivityOption("running", "Running", Icons.AutoMirrored.Rounded.DirectionsRun, 10.0)
        )
    }
    val speedPresets = remember(draft.activityType) {
        when (draft.activityType) {
            "walking" -> listOf(3.0, 5.0, 6.0, 8.0)
            "running" -> listOf(8.0, 10.0, 12.0, 15.0)
            else -> listOf(25.0, 40.0, 60.0, 80.0, 100.0)
        }
    }
    val speedRange = remember(draft.activityType) {
        when (draft.activityType) {
            "walking" -> 1f..12f
            "running" -> 4f..25f
            else -> 5f..160f
        }
    }
    val quickPickBubbles = remember(state.bubbles) { state.bubbles.filter { it.isActive } }

    val mapContent: @Composable () -> Unit = {
        val pulseTransition = rememberInfiniteTransition(label = "fakeJourneyPulse")
        val pulseScale by pulseTransition.animateFloat(
            initialValue = 0.8f,
            targetValue = 1.55f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "fjScale"
        )
        val pulseAlpha by pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "fjAlpha"
        )

        Box(modifier = Modifier.fillMaxSize()) {
            MapLibreMapView(
                serverUrl = state.serverUrl,
                currentUserId = state.currentUser?.id,
                members = state.displayMembers,
                bubbles = state.bubbles,
                showBubbles = true,
                historySegments = previewSegments,
                highlightedSegments = if (previewSegments.isNotEmpty()) setOf(0) else null,
                bubbleDraft = null,
                cameraTarget = pickerCamera,
                darkTheme = darkTheme,
                onMapTap = { lat, lng -> assignEndpoint(lat, lng, null, false) }
            )

            Canvas(modifier = Modifier.align(Alignment.Center).size(48.dp)) {
                drawCircle(
                    color = activeTint.copy(alpha = pulseAlpha),
                    radius = (size.minDimension / 2f) * pulseScale,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            TextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = {
                                    Text(
                                        if (editingEndpoint == JourneyEndpoint.FROM) "Search start place (A)…" else "Search destination (B)…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = {
                                    searchAttempt++
                                    focusManager.clearFocus()
                                }),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        searchQuery = ""
                                        searchResults = emptyList()
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    Surface(
                        onClick = { vm.updateFakeJourneyDraft { it.copy(active = false) } },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close journey planner")
                        }
                    }
                }

                if (searching && searchResults.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        shadowElevation = 4.dp
                    ) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                            SankaStagedLoader(
                                label = "Searching places…",
                                stillTryingLabel = "Still searching…",
                                timeoutReason = "Place search took too long.",
                                style = SankaLoaderStyle.INLINE,
                                retryKey = "$searchQuery-$searchAttempt",
                                onRetry = { searchAttempt++ }
                            )
                        }
                    }
                }

                if (searchResults.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            searchResults.take(5).forEachIndexed { idx, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            searchQuery = item.name
                                            assignEndpoint(item.latitude, item.longitude, item.name, true)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Rounded.Place, contentDescription = null, tint = activeTint, modifier = Modifier.size(20.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (item.subtitle.isNotBlank()) {
                                            Text(item.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                if (idx < minOf(searchResults.size, 5) - 1) {
                                    HorizontalDivider(modifier = Modifier.padding(start = 42.dp))
                                }
                            }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp),
                shape = RoundedCornerShape(999.dp),
                color = activeTint.copy(alpha = 0.92f),
                shadowElevation = 4.dp
            ) {
                Text(
                    if (editingEndpoint == JourneyEndpoint.FROM) "Tap anywhere on the map to set Start (A)" else "Tap anywhere on the map to set Destination (B)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }

    val controlsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    JourneyEndpointRow(
                        badge = "A",
                        badgeColor = startTint,
                        caption = "Start",
                        title = fromTitle,
                        selected = editingEndpoint == JourneyEndpoint.FROM,
                        onClick = {
                            editingEndpoint = JourneyEndpoint.FROM
                            searchQuery = ""
                            searchResults = emptyList()
                        }
                    )
                    JourneyEndpointRow(
                        badge = "B",
                        badgeColor = destTint,
                        caption = "Destination",
                        title = toTitle,
                        selected = editingEndpoint == JourneyEndpoint.TO,
                        onClick = {
                            editingEndpoint = JourneyEndpoint.TO
                            searchQuery = ""
                            searchResults = emptyList()
                        }
                    )
                }

                Surface(
                    onClick = {
                        fitNextPreview = true
                        vm.updateFakeJourneyDraft { cur ->
                            cur.copy(
                                fromLatitude = cur.toLatitude,
                                fromLongitude = cur.toLongitude,
                                fromLabel = cur.toLabel,
                                toLatitude = cur.fromLatitude,
                                toLongitude = cur.fromLongitude,
                                toLabel = cur.fromLabel,
                                toPicked = true
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = primary.copy(alpha = 0.12f)
                ) {
                    Box(modifier = Modifier.width(40.dp).height(76.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.SwapVert, contentDescription = "Swap start and destination", tint = primary)
                    }
                }
            }

            if (state.effectiveOwnLocation != null || quickPickBubbles.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.effectiveOwnLocation?.let { cur ->
                        Surface(
                            onClick = { assignEndpoint(cur.latitude, cur.longitude, "Current spot", true) },
                            shape = RoundedCornerShape(999.dp),
                            color = primary.copy(alpha = 0.12f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = primary, modifier = Modifier.size(15.dp))
                                Text("Current Spot", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = primary)
                            }
                        }
                    }
                    quickPickBubbles.forEach { b ->
                        val tint = runCatching { Color(android.graphics.Color.parseColor(b.color)) }.getOrDefault(primary)
                        Surface(
                            onClick = { assignEndpoint(b.centerLat, b.centerLng, b.name, true) },
                            shape = RoundedCornerShape(999.dp),
                            color = tint.copy(alpha = 0.13f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(bubbleIconVector(b.icon), contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
                                Text(b.name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
                            }
                        }
                    }
                }
            }

            when {
                loadingPreview -> SankaStagedLoader(
                    label = "Calculating road route…",
                    stillTryingLabel = "Still finding roads…",
                    timeoutReason = "Couldn't load road route.",
                    style = SankaLoaderStyle.INLINE,
                    retryKey = "fj-prev-$previewAttempt",
                    onRetry = { previewAttempt++ }
                )
                preview != null -> {
                    val p = preview!!
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = primary.copy(alpha = 0.10f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Route, contentDescription = null, tint = primary, modifier = Modifier.size(18.dp))
                            Text(
                                "${if (p.routeSource == "osrm") "Road route" else "Direct route"} • ${formatFakeJourneyDistance(p.distanceM)} • ~${formatFakeJourneyDuration(p.durationSec)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                previewError != null -> Text(
                    previewError!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Activity", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    activities.forEach { item ->
                        val selected = draft.activityType == item.id
                        Surface(
                            onClick = {
                                vm.updateFakeJourneyDraft { it.copy(activityType = item.id, avgSpeedKmh = item.defaultKmh) }
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    item.icon,
                                    contentDescription = null,
                                    tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    item.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Average Speed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${draft.avgSpeedKmh.roundToInt()} km/h",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = primary
                    )
                }
                Slider(
                    value = draft.avgSpeedKmh.toFloat().coerceIn(speedRange.start, speedRange.endInclusive),
                    onValueChange = { v ->
                        vm.updateFakeJourneyDraft { it.copy(avgSpeedKmh = v.roundToInt().toDouble()) }
                    },
                    valueRange = speedRange
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    speedPresets.forEach { spd ->
                        val selected = abs(draft.avgSpeedKmh - spd) < 0.5
                        Surface(
                            onClick = { vm.updateFakeJourneyDraft { it.copy(avgSpeedKmh = spd) } },
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    "${spd.toInt()} km/h",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("Stay at destination on arrival", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Holds a stationary pin at B so real GPS won't jump back",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = draft.holdAtDestination,
                    onCheckedChange = { checked -> vm.updateFakeJourneyDraft { it.copy(holdAtDestination = checked) } }
                )
            }
        }
    }

    val actionBar: @Composable () -> Unit = {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SankaSecondaryButton(
                        text = "Cancel",
                        onClick = { vm.updateFakeJourneyDraft { it.copy(active = false) } },
                        modifier = Modifier.weight(1f)
                    )
                    SankaPrimaryButton(
                        text = "Start Journey",
                        icon = Icons.Rounded.PlayArrow,
                        enabled = draft.toPicked && previewError == null && !loadingPreview,
                        onClick = { vm.startFakeJourney() },
                        modifier = Modifier.weight(1.35f)
                    )
                }
            }
        }
    }

    if (isTablet) {
        Row(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.width(400.dp).fillMaxHeight(),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        controlsContent()
                    }
                    actionBar()
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) { mapContent() }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxWidth().weight(0.44f)) { mapContent() }
            Surface(
                modifier = Modifier.fillMaxWidth().weight(0.56f),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        controlsContent()
                    }
                    actionBar()
                }
            }
        }
    }
}

@Composable
private fun JourneyEndpointRow(
    badge: String,
    badgeColor: Color,
    caption: String,
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(11.dp),
        color = if (selected) badgeColor.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant,
        border = if (selected) BorderStroke(1.5.dp, badgeColor) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Box(
                modifier = Modifier.size(22.dp).background(badgeColor, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(badge, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (selected) {
                Text("Picking", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = badgeColor)
            }
        }
    }
}
