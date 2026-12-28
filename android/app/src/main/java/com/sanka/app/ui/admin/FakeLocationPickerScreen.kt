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
import com.sanka.app.data.model.PlaceSearchResultDto
import com.sanka.app.service.TrackingPolicy
import com.sanka.app.ui.CameraTarget
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.maphub.MapLibreMapView
import com.sanka.app.ui.maphub.PlaceNameCache
import com.sanka.app.ui.maphub.bubbleContaining
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay
import java.util.Locale

internal fun parseFakeCoordinates(raw: String): Pair<Double, Double>? {
    val parts = raw.replace("°", "")
        .split(',', ' ', '\t')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (parts.size != 2) return null
    val lat = parts[0].toDoubleOrNull() ?: return null
    val lng = parts[1].toDoubleOrNull() ?: return null
    if (!lat.isFinite() || !lng.isFinite() || lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) {
        return null
    }
    return lat to lng
}

private data class FakeActivityOption(val id: String, val label: String, val icon: ImageVector)

@Composable
fun FakeLocationPickerScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    isTablet: Boolean,
    darkTheme: Boolean
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val draft = state.fakeLocationDraft
    val primary = MaterialTheme.colorScheme.primary

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PlaceSearchResultDto>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchAttempt by remember { mutableIntStateOf(0) }
    var pickedPlaceName by remember { mutableStateOf<String?>(null) }
    var pickerCamera by remember { mutableStateOf<CameraTarget?>(CameraTarget(draft.latitude, draft.longitude, 15.2)) }
    var geocodedPlace by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(draft.latitude, draft.longitude) {
        geocodedPlace = PlaceNameCache.cached(draft.latitude, draft.longitude)
            ?: PlaceNameCache.lookup(context, draft.latitude, draft.longitude)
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
        val found = vm.searchPlaces(trimmed, draft.latitude, draft.longitude)
        searchResults = found
        searching = false
    }

    val selectSpot: (Double, Double, String?, Double) -> Unit = { lat, lng, name, zoom ->
        pickedPlaceName = name
        vm.updateFakeLocationDraft { cur ->
            val nextLabel = if (!name.isNullOrBlank() && cur.label.isBlank()) name.take(80) else cur.label
            cur.copy(latitude = lat, longitude = lng, label = nextLabel)
        }
        pickerCamera = CameraTarget(lat, lng, zoom)
        searchResults = emptyList()
        focusManager.clearFocus()
    }

    val containingBubble = remember(draft.latitude, draft.longitude, state.bubbles) {
        bubbleContaining(draft.latitude, draft.longitude, state.bubbles)
    }
    val displayPlaceTitle = pickedPlaceName?.takeIf { it.isNotBlank() }
        ?: containingBubble?.name
        ?: geocodedPlace?.takeIf { it.isNotBlank() }
        ?: "Selected spot on map"

    val activities = remember {
        listOf(
            FakeActivityOption("stationary", "Stationary", Icons.Rounded.AccessibilityNew),
            FakeActivityOption("walking", "Walking", Icons.AutoMirrored.Rounded.DirectionsWalk),
            FakeActivityOption("running", "Running", Icons.AutoMirrored.Rounded.DirectionsRun),
            FakeActivityOption("driving", "Driving", Icons.Rounded.DirectionsCar)
        )
    }
    val durations = remember {
        listOf(0 to "Manual", 60 to "1h", 180 to "3h", 480 to "8h", 1440 to "24h")
    }
    val quickPickBubbles = remember(state.bubbles) { state.bubbles.filter { it.isActive } }

    val mapContent: @Composable () -> Unit = {
        val pulseTransition = rememberInfiniteTransition(label = "fakeLocPulse")
        val pulseScale by pulseTransition.animateFloat(
            initialValue = 0.7f,
            targetValue = 1.65f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "fakeLocScale"
        )
        val pulseAlpha by pulseTransition.animateFloat(
            initialValue = 0.55f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
            label = "fakeLocAlpha"
        )

        Box(modifier = Modifier.fillMaxSize()) {
            MapLibreMapView(
                serverUrl = state.serverUrl,
                currentUserId = state.currentUser?.id,
                members = state.displayMembers,
                bubbles = state.bubbles,
                showBubbles = true,
                historySegments = emptyList(),
                bubbleDraft = null,
                cameraTarget = pickerCamera,
                darkTheme = darkTheme,
                onCameraIdleCenter = { lat, lng ->
                    if (TrackingPolicy.distanceMeters(draft.latitude, draft.longitude, lat, lng) > 25.0) {
                        pickedPlaceName = null
                    }
                    vm.updateFakeLocationDraft { it.copy(latitude = lat, longitude = lng) }
                },
                onMapTap = { lat, lng ->
                    selectSpot(lat, lng, null, 15.8)
                },
                modifier = Modifier.fillMaxSize()
            )
            Canvas(modifier = Modifier.align(Alignment.Center).size(72.dp)) {
                drawCircle(
                    color = primary.copy(alpha = pulseAlpha),
                    radius = (size.minDimension / 2.6f) * pulseScale,
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
            Surface(
                shape = CircleShape,
                color = primary,
                border = BorderStroke(2.5.dp, Color.White),
                modifier = Modifier.align(Alignment.Center).size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = "Fake location crosshair",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Floating Search Bar + Live Results Dropdown
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(20.dp)
                        )
                        TextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    "Search place, mall, cafe, or address…",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                searchResults.firstOrNull()?.let { first ->
                                    searchQuery = first.name
                                    selectSpot(first.latitude, first.longitude, first.name, 15.8)
                                } ?: focusManager.clearFocus()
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
                                    searching = false
                                    searchQuery = ""
                                    searchResults = emptyList()
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(
                            onClick = { vm.updateFakeLocationDraft { it.copy(active = false) } },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close fake location picker")
                        }
                    }
                }

                if (searching) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    ) {
                        SankaStagedLoader(
                            label = "Searching places…",
                            stillTryingLabel = "Still searching…",
                            timeoutReason = "Place search is taking too long.",
                            style = SankaLoaderStyle.INLINE,
                            stillTryingAfterSec = 4,
                            timeoutAfterSec = 10,
                            retryKey = "$searchQuery-$searchAttempt",
                            onRetry = { searchAttempt += 1 },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 10.dp)
                        )
                    }
                } else if (searchResults.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            searchResults.forEachIndexed { idx, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            searchQuery = item.name
                                            selectSpot(item.latitude, item.longitude, item.name, 15.8)
                                        }
                                        .padding(horizontal = 13.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Rounded.Place, contentDescription = null, tint = primary, modifier = Modifier.size(18.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            item.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (item.subtitle.isNotBlank()) {
                                            Text(
                                                item.subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                if (idx < searchResults.lastIndex) {
                                    HorizontalDivider(modifier = Modifier.padding(start = 41.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val formOptions: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        displayPlaceTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "Tap or drag the map, or search any place above",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.isFakeLocationActive) {
                    Surface(shape = CircleShape, color = primary) {
                        Text(
                            "Active",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (state.ownLocation != null || quickPickBubbles.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.ownLocation?.let { real ->
                        Surface(
                            onClick = { selectSpot(real.latitude, real.longitude, "My Current Spot", 16.0) },
                            shape = CircleShape,
                            color = primary.copy(alpha = 0.12f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = primary, modifier = Modifier.size(14.dp))
                                Text("Pin Real GPS", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = primary)
                            }
                        }
                    }
                    quickPickBubbles.forEach { b ->
                        val tint = SankaColors.parseHex(b.color)
                        Surface(
                            onClick = { selectSpot(b.centerLat, b.centerLng, b.name, 16.0) },
                            shape = CircleShape,
                            color = tint.copy(alpha = 0.13f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(bubbleIconVector(b.icon), contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                                Text(b.name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = tint)
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Activity", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    activities.forEach { item ->
                        val sel = draft.activityType == item.id
                        Surface(
                            onClick = { vm.updateFakeLocationDraft { it.copy(activityType = item.id) } },
                            shape = CircleShape,
                            color = if (sel) primary else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.height(32.dp).padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    item.icon,
                                    contentDescription = null,
                                    tint = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    item.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Auto-stop", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    durations.forEach { (mins, label) ->
                        val sel = draft.durationMinutes == mins
                        Surface(
                            onClick = { vm.updateFakeLocationDraft { it.copy(durationMinutes = mins) } },
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f).height(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val actionBar: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.isFakeLocationActive) {
                SankaSecondaryButton(
                    text = "Turn Off",
                    icon = Icons.Rounded.LocationOff,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { vm.disableFakeLocation() },
                    modifier = Modifier.weight(1f)
                )
            } else {
                SankaSecondaryButton(
                    text = "Cancel",
                    onClick = { vm.updateFakeLocationDraft { it.copy(active = false) } },
                    modifier = Modifier.weight(1f)
                )
            }
            SankaPrimaryButton(
                text = if (state.isFakeLocationActive) "Update Spot" else "Set Fake Location",
                icon = Icons.Rounded.CheckCircle,
                onClick = { vm.saveFakeLocation() },
                modifier = Modifier.weight(1.3f)
            )
        }
    }

    if (isTablet) {
        Row(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.width(370.dp).fillMaxHeight(),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
                    formOptions(Modifier.weight(1f).verticalScroll(rememberScrollState()))
                    HorizontalDivider()
                    actionBar()
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                mapContent()
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                mapContent()
            }
            HorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .navigationBarsPadding()
            ) {
                formOptions(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()))
                actionBar()
            }
        }
    }
}
