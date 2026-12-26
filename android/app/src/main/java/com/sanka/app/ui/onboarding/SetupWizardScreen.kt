package com.sanka.app.ui.onboarding

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.components.SankaPrimaryButton
import com.sanka.app.ui.components.SankaSecondaryButton
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.ui.theme.ThemeMode
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

private data class TourSlide(
    val badge: String,
    val title: String,
    val description: String,
    val accent: Color,
    val highlights: List<String>
)

@Composable
fun SetupWizardScreen(
    state: SankaUiState,
    @Suppress("UNUSED_PARAMETER") initialStep: Int = 0,
    @Suppress("UNUSED_PARAMETER") onSelectTheme: (ThemeMode) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onSelectAccent: (String) -> Unit = {},
    onFinish: () -> Unit
) {
    val tourPagerState = rememberPagerState(initialPage = 0, pageCount = { 4 })
    val coroutineScope = rememberCoroutineScope()
    val darkMap = when (state.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val slides = remember {
        listOf(
            TourSlide(
                badge = "Live Group Map",
                title = "See your circle in real time",
                description = "PhotoPins show who is walking, running, or driving with live speed. Pins merge smoothly when friends are together, and edge arrows point to anyone off-screen.",
                accent = SankaColors.DefaultAccent,
                highlights = listOf("Live PhotoPins", "Speed Badges", "Off-Screen Arrows")
            ),
            TourSlide(
                badge = "Journeys & Replay",
                title = "Replay trips on the map",
                description = "Every walk, stop, and drive traces along real streets and groups into labeled trips (like Home → Mall). Tap any journey to highlight its route and replay it live.",
                accent = SankaColors.ActivityDriving,
                highlights = listOf("Walk / Stop / Drive", "Street Routes", "Live Replay")
            ),
            TourSlide(
                badge = "Member Insights",
                title = "Stats, ETA & Hangouts",
                description = "Tap any friend to see battery, 5G/Wi-Fi, phone model, and live travel time (tap for Google Maps or Waze), plus Today & 30-day totals, Hangouts, and Near Misses.",
                accent = SankaColors.ActivityWalking,
                highlights = listOf("Live ETA & Directions", "Hangouts & Near Misses", "Private Chat")
            ),
            TourSlide(
                badge = "Place Alerts & Privacy",
                title = "Place alerts, clear privacy control",
                description = "Long-press anywhere on the map to create a Place Alert (Bubble) for instant arrival and departure notifications. Manage per-group sharing in Groups or pause all sharing anytime.",
                accent = SankaColors.PhotoPinRed,
                highlights = listOf("Long-Press Map", "Group & Personal Alerts", "Timed Pause")
            )
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: non-tappable progress indicator + Close
            Row(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Explore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Quick Tour · ${tourPagerState.currentPage + 1} of ${slides.size}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                TextButton(onClick = onFinish) {
                    Text("Close", style = MaterialTheme.typography.labelLarge)
                }
            }

            Spacer(Modifier.height(10.dp))

            // Slides pager
            HorizontalPager(
                state = tourPagerState,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
            ) { page ->
                val slide = slides[page]
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    TourAnimatedMapCard(page = page, accent = slide.accent, darkMap = darkMap)

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = slide.accent.copy(alpha = 0.14f)
                    ) {
                        Text(
                            slide.badge,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = slide.accent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }

                    Text(
                        slide.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        slide.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        slide.highlights.forEach { chip ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    chip,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Non-tappable page indicator dots
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(slides.size) { idx ->
                    val active = tourPagerState.currentPage == idx
                    Box(
                        modifier = Modifier
                            .height(8.dp)
                            .width(if (active) 24.dp else 8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (active) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outline
                            )
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Bottom navigation buttons
            Row(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (tourPagerState.currentPage > 0) {
                    SankaSecondaryButton(
                        text = "Back",
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        onClick = {
                            coroutineScope.launch {
                                tourPagerState.animateScrollToPage(tourPagerState.currentPage - 1)
                            }
                        },
                        modifier = Modifier.weight(0.42f)
                    )
                }

                val isFinalTourPage = tourPagerState.currentPage == slides.lastIndex
                SankaPrimaryButton(
                    text = if (isFinalTourPage) "Back to Map" else "Next Feature",
                    icon = if (isFinalTourPage) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.ArrowForward,
                    onClick = {
                        if (isFinalTourPage) {
                            onFinish()
                        } else {
                            coroutineScope.launch {
                                tourPagerState.animateScrollToPage(tourPagerState.currentPage + 1)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** Stylized real street-map canvas backdrop (parks, city blocks, waterway, local & arterial roads). */
private fun DrawScope.drawTourStreetMap(darkMap: Boolean) {
    val w = size.width
    val h = size.height
    val landColor = if (darkMap) Color(0xFF141B29) else Color(0xFFF2EFE9)
    val blockColor = if (darkMap) Color(0xFF1C2538) else Color(0xFFE7E2D8)
    val parkColor = if (darkMap) Color(0xFF153226) else Color(0xFFD6ECD2)
    val waterColor = if (darkMap) Color(0xFF142E4C) else Color(0xFFC5E3FA)
    val minorRoad = if (darkMap) Color(0xFF28344B) else Color(0xFFFFFFFF)
    val majorRoad = if (darkMap) Color(0xFF394865) else Color(0xFFFFF6D6)
    val majorCasing = if (darkMap) Color(0xFF1D273B) else Color(0xFFE6D4A3)

    drawRect(landColor)

    // Parks
    drawRoundRect(
        color = parkColor,
        topLeft = Offset(w * 0.04f, h * 0.08f),
        size = Size(w * 0.24f, h * 0.34f),
        cornerRadius = CornerRadius(14.dp.toPx())
    )
    drawRoundRect(
        color = parkColor,
        topLeft = Offset(w * 0.68f, h * 0.56f),
        size = Size(w * 0.26f, h * 0.32f),
        cornerRadius = CornerRadius(14.dp.toPx())
    )

    // Building blocks
    val blocks = listOf(
        Offset(0.32f, 0.10f) to Size(0.18f, 0.18f),
        Offset(0.55f, 0.12f) to Size(0.16f, 0.16f),
        Offset(0.76f, 0.08f) to Size(0.18f, 0.22f),
        Offset(0.08f, 0.56f) to Size(0.22f, 0.24f),
        Offset(0.36f, 0.52f) to Size(0.24f, 0.20f)
    )
    blocks.forEach { (pos, sz) ->
        drawRoundRect(
            color = blockColor,
            topLeft = Offset(w * pos.x, h * pos.y),
            size = Size(w * sz.width, h * sz.height),
            cornerRadius = CornerRadius(6.dp.toPx())
        )
    }

    // Winding creek / waterway on bottom-right
    val water = Path().apply {
        moveTo(w * 0.58f, h * 1.05f)
        cubicTo(w * 0.66f, h * 0.84f, w * 0.82f, h * 0.78f, w * 1.04f, h * 0.52f)
    }
    drawPath(water, color = waterColor, style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round))

    // Minor street grid
    val minorStroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
    drawLine(minorRoad, Offset(w * 0.29f, 0f), Offset(w * 0.31f, h), strokeWidth = 4.dp.toPx())
    drawLine(minorRoad, Offset(w * 0.52f, 0f), Offset(w * 0.54f, h), strokeWidth = 4.dp.toPx())
    drawLine(minorRoad, Offset(w * 0.74f, 0f), Offset(w * 0.73f, h), strokeWidth = 4.dp.toPx())
    drawLine(minorRoad, Offset(0f, h * 0.34f), Offset(w, h * 0.32f), strokeWidth = 4.dp.toPx())
    drawLine(minorRoad, Offset(0f, h * 0.78f), Offset(w, h * 0.74f), strokeWidth = 4.dp.toPx())

    // Curved secondary street connecting park to arterial
    val connector = Path().apply {
        moveTo(w * 0.06f, h * 0.74f)
        quadraticTo(w * 0.26f, h * 0.62f, w * 0.40f, h * 0.54f)
    }
    drawPath(connector, color = minorRoad, style = minorStroke)

    // Main curved arterial avenue across map (matches journey drive leg!)
    val arterial = Path().apply {
        moveTo(-w * 0.04f, h * 0.62f)
        cubicTo(w * 0.24f, h * 0.58f, w * 0.48f, h * 0.50f, w * 0.62f, h * 0.34f)
        cubicTo(w * 0.72f, h * 0.22f, w * 0.86f, h * 0.20f, w * 1.04f, h * 0.22f)
    }
    drawPath(arterial, color = majorCasing, style = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(arterial, color = majorRoad, style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Sample piecewise polyline at normalized progress t in [0, 1]. */
private fun samplePolyline(points: List<Offset>, t: Float): Offset {
    if (points.isEmpty()) return Offset.Zero
    if (points.size == 1) return points.first()
    val clamped = t.coerceIn(0f, 1f)
    val segLengths = FloatArray(points.size - 1)
    var total = 0f
    for (i in 0 until points.size - 1) {
        val len = (points[i + 1] - points[i]).getDistance()
        segLengths[i] = len
        total += len
    }
    if (total <= 0.0001f) return points.first()
    var target = clamped * total
    for (i in segLengths.indices) {
        if (target <= segLengths[i] || i == segLengths.lastIndex) {
            val frac = if (segLengths[i] > 0f) (target / segLengths[i]).coerceIn(0f, 1f) else 0f
            return Offset(
                points[i].x + (points[i + 1].x - points[i].x) * frac,
                points[i].y + (points[i + 1].y - points[i].y) * frac
            )
        }
        target -= segLengths[i]
    }
    return points.last()
}

@Composable
private fun TourAnimatedMapCard(page: Int, accent: Color, darkMap: Boolean) {
    val transition = rememberInfiniteTransition(label = "tourAnim")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse"
    )
    val journeyProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6400, easing = LinearEasing), RepeatMode.Restart),
        label = "journey"
    )
    val pinDrift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "drift"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(224.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when (page) {
                0 -> {
                    // Slide 1: Live Street Map + animated pulsing sonar + gliding PhotoPin + gently bouncing cluster
                    Canvas(Modifier.fillMaxSize()) {
                        drawTourStreetMap(darkMap)
                        val pinCenter = Offset(
                            size.width * (0.24f + 0.14f * pinDrift),
                            size.height * (0.58f - 0.14f * pinDrift)
                        )
                        // Subtle recent breadcrumb trail behind moving PhotoPin
                        val trail = Path().apply {
                            moveTo(size.width * 0.14f, size.height * 0.66f)
                            quadraticTo(size.width * 0.22f, size.height * 0.60f, pinCenter.x, pinCenter.y)
                        }
                        drawPath(
                            trail,
                            color = SankaColors.ActivityWalking.copy(alpha = 0.65f),
                            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
                        )
                        // Expanding sonar wave
                        val sonarRadius = (22f + 46f * pulse).dp.toPx()
                        drawCircle(
                            color = SankaColors.ActivityWalking.copy(alpha = (1f - pulse) * 0.40f),
                            radius = sonarRadius,
                            center = pinCenter,
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                    }
                    // Moving PhotoPin
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val pinX = maxWidth * (0.24f + 0.14f * pinDrift) - 27.dp
                        val pinY = maxHeight * (0.58f - 0.14f * pinDrift) - 27.dp
                        TourMockPin(
                            initials = "YE",
                            avatarBg = SankaColors.PhotoPinRed,
                            ringColor = SankaColors.ActivityWalking,
                            speed = "4.8 km/h",
                            modifier = Modifier.offset(x = pinX, y = pinY)
                        )
                        // Cluster pin with gentle breathing bob
                        val bob = (sin(pinDrift * PI).toFloat() * 4f).dp
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(2.dp, SankaColors.ActivityDriving),
                            shadowElevation = 5.dp,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 26.dp, top = 26.dp)
                                .offset(y = -bob)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFFF97316)), contentAlignment = Alignment.Center) {
                                    Text("MK", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Box(Modifier.size(28.dp).clip(CircleShape).background(SankaColors.DefaultAccent), contentAlignment = Alignment.Center) {
                                    Text("JL", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Surface(shape = CircleShape, color = Color(0xFF0F172A)) {
                                    Text("+2", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                }
                            }
                        }
                    }
                }
                1 -> {
                    // Slide 2: Actual Walk -> Stop -> Drive route on real street map + live animated traveler beacon!
                    val phaseLabel = when {
                        journeyProgress < 0.34f -> "Walking · 5 km/h"
                        journeyProgress < 0.46f -> "Stopped · Coffee shop (4 min)"
                        else -> "Driving · 48 km/h"
                    }
                    val phaseColor = when {
                        journeyProgress < 0.34f -> SankaColors.ActivityWalking
                        journeyProgress < 0.46f -> SankaColors.ActivityStationary
                        else -> SankaColors.ActivityDriving
                    }
                    Canvas(Modifier.fillMaxSize()) {
                        drawTourStreetMap(darkMap)
                        val w = size.width
                        val h = size.height
                        val walkPts = listOf(
                            Offset(w * 0.10f, h * 0.72f),
                            Offset(w * 0.22f, h * 0.64f),
                            Offset(w * 0.32f, h * 0.58f),
                            Offset(w * 0.40f, h * 0.53f)
                        )
                        val drivePts = listOf(
                            Offset(w * 0.40f, h * 0.53f),
                            Offset(w * 0.52f, h * 0.46f),
                            Offset(w * 0.62f, h * 0.34f),
                            Offset(w * 0.74f, h * 0.23f),
                            Offset(w * 0.87f, h * 0.22f)
                        )

                        // Draw Walk leg (dashed emerald)
                        val walkPath = Path().apply {
                            moveTo(walkPts.first().x, walkPts.first().y)
                            walkPts.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(
                            walkPath,
                            color = SankaColors.ActivityWalking,
                            style = Stroke(
                                width = 5.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 9f))
                            )
                        )

                        // Draw Drive leg (glow + solid blue)
                        val drivePath = Path().apply {
                            moveTo(drivePts.first().x, drivePts.first().y)
                            drivePts.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(
                            drivePath,
                            color = SankaColors.ActivityDriving.copy(alpha = 0.25f),
                            style = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        drawPath(
                            drivePath,
                            color = SankaColors.ActivityDriving,
                            style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )

                        // Waypoint dots: Home, Stop, Destination
                        drawCircle(Color.White, radius = 8.dp.toPx(), center = walkPts.first())
                        drawCircle(SankaColors.ActivityWalking, radius = 5.5.dp.toPx(), center = walkPts.first())
                        drawCircle(Color.White, radius = 8.5.dp.toPx(), center = walkPts.last())
                        drawCircle(SankaColors.ActivityStationary, radius = 6.dp.toPx(), center = walkPts.last())
                        drawCircle(Color.White, radius = 8.dp.toPx(), center = drivePts.last())
                        drawCircle(SankaColors.PhotoPinRed, radius = 5.5.dp.toPx(), center = drivePts.last())

                        // Animated traveler beacon along exact walk -> stop -> drive path
                        val beaconPos = when {
                            journeyProgress < 0.34f -> samplePolyline(walkPts, journeyProgress / 0.34f)
                            journeyProgress < 0.46f -> walkPts.last()
                            else -> samplePolyline(drivePts, (journeyProgress - 0.46f) / 0.54f)
                        }
                        val haloR = (12f + 16f * pulse).dp.toPx()
                        drawCircle(phaseColor.copy(alpha = (1f - pulse) * 0.45f), radius = haloR, center = beaconPos)
                        drawCircle(Color.White, radius = 10.dp.toPx(), center = beaconPos)
                        drawCircle(phaseColor, radius = 7.dp.toPx(), center = beaconPos)
                    }

                    // Live replay overlay bar at bottom
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shadowElevation = 3.dp,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.PlayCircleFilled, contentDescription = null, tint = phaseColor, modifier = Modifier.size(22.dp))
                                Text("Home → Mall", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text(phaseLabel, style = MaterialTheme.typography.labelSmall, color = phaseColor, fontWeight = FontWeight.SemiBold)
                            }
                            LinearProgressIndicator(
                                progress = { journeyProgress },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                                color = phaseColor,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }
                    }
                }
                2 -> {
                    // Slide 3: Member Insights over faint street map + pulsing Live status
                    Canvas(Modifier.fillMaxSize()) {
                        drawTourStreetMap(darkMap)
                        drawRect(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    (if (darkMap) Color(0xFF0F172A) else Color(0xFFFFFFFF)).copy(alpha = 0.72f)
                                )
                            )
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                Triple("84%", "Battery", SankaColors.ActivityWalking),
                                Triple("5G", "Net", SankaColors.DefaultAccent),
                                Triple("6 min", "1.8 km", SankaColors.ActivityDriving),
                                Triple("Now", "Live", SankaColors.ActivityWalking)
                            ).forEachIndexed { idx, (v, k, c) ->
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                    border = BorderStroke(1.dp, c.copy(alpha = 0.35f))
                                ) {
                                    Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                            if (idx == 3) {
                                                Box(
                                                    Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(c.copy(alpha = 0.45f + 0.55f * (1f - pulse)))
                                                )
                                            }
                                            Text(v, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c)
                                        }
                                        Text(k, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, Color(0xFFEC4899).copy(alpha = 0.35f))
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color(0xFFEC4899), modifier = Modifier.size(18.dp))
                                    Text("14 Hangouts", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, SankaColors.ActivityRunning.copy(alpha = 0.35f))
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.NearMe, contentDescription = null, tint = SankaColors.ActivityRunning, modifier = Modifier.size(18.dp))
                                    Text("3 Near Misses", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                else -> {
                    // Slide 4: Animated Place Alert geofence arrival on real street map
                    val arrived = journeyProgress >= 0.45f
                    Canvas(Modifier.fillMaxSize()) {
                        drawTourStreetMap(darkMap)
                        val zoneCenter = Offset(size.width * 0.32f, size.height * 0.50f)
                        val zoneRadius = 60.dp.toPx()

                        // Geofence fill + pulsing dashed boundary
                        drawCircle(
                            color = (if (arrived) SankaColors.ActivityWalking else SankaColors.PhotoPinRed).copy(alpha = 0.16f),
                            radius = zoneRadius,
                            center = zoneCenter
                        )
                        drawCircle(
                            color = (if (arrived) SankaColors.ActivityWalking else SankaColors.PhotoPinRed).copy(alpha = (1f - pulse) * 0.35f),
                            radius = zoneRadius + 16.dp.toPx() * pulse,
                            center = zoneCenter,
                            style = Stroke(width = 2.dp.toPx())
                        )
                        drawCircle(
                            color = if (arrived) SankaColors.ActivityWalking else SankaColors.PhotoPinRed,
                            radius = zoneRadius,
                            center = zoneCenter,
                            style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
                        )
                        drawCircle(SankaColors.PhotoPinRed, radius = 7.dp.toPx(), center = zoneCenter)

                        // Animated path crossing into the Place Alert circle
                        val approach = listOf(
                            Offset(size.width * 0.06f, size.height * 0.80f),
                            Offset(size.width * 0.18f, size.height * 0.66f),
                            Offset(size.width * 0.30f, size.height * 0.52f)
                        )
                        val traveler = samplePolyline(approach, (journeyProgress * 1.4f).coerceAtMost(1f))
                        drawLine(
                            SankaColors.ActivityWalking.copy(alpha = 0.6f),
                            approach.first(),
                            traveler,
                            strokeWidth = 3.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawCircle(Color.White, radius = 8.dp.toPx(), center = traveler)
                        drawCircle(SankaColors.ActivityWalking, radius = 5.5.dp.toPx(), center = traveler)
                    }

                    Column(
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                            border = BorderStroke(
                                1.dp,
                                if (arrived) SankaColors.ActivityWalking.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline
                            ),
                            shadowElevation = 3.dp
                        ) {
                            Row(
                                Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    if (arrived) Icons.Rounded.NotificationsActive else Icons.Rounded.Home,
                                    contentDescription = null,
                                    tint = if (arrived) SankaColors.ActivityWalking else SankaColors.PhotoPinRed,
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    if (arrived) "Arrived at Home" else "Home · 150 m",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (arrived) SankaColors.ActivityWalking else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                            border = BorderStroke(1.dp, SankaColors.GhostViolet.copy(alpha = 0.40f)),
                            shadowElevation = 2.dp
                        ) {
                            Row(
                                Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.PauseCircle, contentDescription = null, tint = SankaColors.GhostViolet, modifier = Modifier.size(17.dp))
                                Text("Pause with live timer", style = MaterialTheme.typography.labelMedium, color = SankaColors.GhostViolet, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TourMockPin(
    initials: String,
    avatarBg: Color,
    ringColor: Color,
    speed: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Surface(
                shape = CircleShape,
                color = Color.White,
                border = BorderStroke(2.5.dp, ringColor),
                shadowElevation = 4.dp,
                modifier = Modifier.size(54.dp)
            ) {
                Box(Modifier.padding(3.dp).clip(CircleShape).background(avatarBg), contentAlignment = Alignment.Center) {
                    Text(initials, style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xFF0F172A),
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 18.dp, y = (-6).dp)
            ) {
                Text(speed, style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
}
