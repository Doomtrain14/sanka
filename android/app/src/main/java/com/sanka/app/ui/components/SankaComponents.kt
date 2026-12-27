package com.sanka.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Battery0Bar
import androidx.compose.material.icons.rounded.Battery4Bar
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.DirectionsTransit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalWifiOff
import androidx.compose.material.icons.rounded.SportsBasketball
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Work
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.DeviceStatus
import com.sanka.app.ui.theme.SankaColors
import java.time.Duration
import java.time.Instant
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun SankaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "primaryBtnScale"
    )

    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        interactionSource = interaction,
        modifier = modifier.heightIn(min = 44.dp).scale(scale),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun SankaSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "secondaryBtnScale"
    )

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.heightIn(min = 44.dp).scale(scale),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = tint
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun SankaCard(
    modifier: Modifier = Modifier,
    padding: Dp = 14.dp,
    accent: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val body: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (accent != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(accent.copy(alpha = 0.08f), Color.Transparent)
                            )
                        )
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(
                        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
                    )
                    .padding(padding),
                content = content
            )
        }
    }
    val liquidGlass = LocalLiquidGlassEnabled.current
    val cornerRadius by animateDpAsState(
        targetValue = if (liquidGlass) 12.dp else 20.dp,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
        label = "cardRadius"
    )
    val cardColor by animateColorAsState(
        targetValue = if (liquidGlass) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow,
        animationSpec = tween(280),
        label = "cardColor"
    )
    val shape = RoundedCornerShape(cornerRadius)
    val border = BorderStroke(
        1.dp,
        accent?.copy(alpha = if (liquidGlass) 0.24f else 0.18f) ?: MaterialTheme.colorScheme.outline
    )
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = cardColor,
            border = border,
            content = body
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = cardColor,
            border = border,
            content = body
        )
    }
}

/** Subtle top ambient accent wash so main screens feel colorful and layered without looking busy. */
@Composable
fun Modifier.sankaScreenBackground(): Modifier {
    val primary = MaterialTheme.colorScheme.primary
    val bg = MaterialTheme.colorScheme.background
    return this.background(
        Brush.verticalGradient(
            0.0f to primary.copy(alpha = 0.10f).compositeOver(bg),
            0.28f to primary.copy(alpha = 0.025f).compositeOver(bg),
            0.55f to bg,
            1.0f to bg
        )
    )
}

/** Clean card section header with a subtle 28dp tinted icon badge (follows active accent color by default). */
@Composable
fun SankaSectionHeader(
    title: String,
    icon: ImageVector,
    tint: Color = MaterialTheme.colorScheme.primary,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = tint.copy(alpha = 0.14f),
            modifier = Modifier.size(28.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun FloatingMapActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
    activeTint: Color = MaterialTheme.colorScheme.primary
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "fabScale"
    )

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier.size(42.dp).scale(scale),
        shape = RoundedCornerShape(10.dp),
        color = if (active) activeTint else MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) Color.White else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun PulsingLiveDot(
    color: Color = SankaColors.ActivityWalking,
    size: Dp = 9.dp
) {
    val transition = rememberInfiniteTransition(label = "liveDot")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = 2.1f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Restart),
        label = "liveDotScale"
    )
    val alpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Restart),
        label = "liveDotAlpha"
    )
    Box(modifier = Modifier.size(size * 2.2f), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            drawCircle(color = color.copy(alpha = alpha), radius = (this.size.minDimension / 2f) * pulse)
            drawCircle(color = color, radius = this.size.minDimension / 2f)
        }
    }
}

/**
 * Reusable animated gradient hero container with live concentric radar rings and an orbiting friend beacon.
 * Shared by [SankaRadarHeroCard] (Groups, Inbox, Admin) and the Me tab Profile Hero Card.
 */
@Composable
fun SankaRadarHeroBox(
    modifier: Modifier = Modifier,
    centerYFraction: Float = 0.50f,
    content: @Composable BoxScope.() -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "heroRadar")
    val ringWave by infinite.animateFloat(
        initialValue = 0.75f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(2400), RepeatMode.Reverse),
        label = "heroRingWave"
    )
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Restart),
        label = "heroOrbit"
    )

    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(accent, Color(0xFF2962CC), Color(0xFF283593))
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cx = size.width - 42.dp.toPx()
            val cy = size.height * centerYFraction
            val r1 = 28.dp.toPx() * ringWave
            val r2 = 52.dp.toPx() * (0.9f + (ringWave - 0.75f) * 0.35f)

            drawCircle(color = Color.White.copy(alpha = 0.12f), radius = r1, center = Offset(cx, cy))
            drawCircle(color = Color.White.copy(alpha = 0.28f), radius = r1, center = Offset(cx, cy), style = Stroke(width = 1.2.dp.toPx()))
            drawCircle(color = Color.White.copy(alpha = 0.20f), radius = r2, center = Offset(cx, cy), style = Stroke(width = 1.0.dp.toPx()))

            val rad = Math.toRadians(orbitAngle.toDouble())
            val bx = cx + (r2 * cos(rad)).toFloat()
            val by = cy + (r2 * sin(rad)).toFloat()
            drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(bx, by))
            drawCircle(color = SankaColors.PhotoPinRed, radius = 3.5.dp.toPx(), center = Offset(bx, by))
        }
        content()
    }
}

/**
 * Branded animated gradient hero banner with consistent minimum height across Groups, Inbox, Admin, and Bubbles.
 */
@Composable
fun SankaRadarHeroCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    badgeText: String? = null,
    modifier: Modifier = Modifier
) {
    SankaRadarHeroBox(
        modifier = modifier.heightIn(min = 88.dp),
        centerYFraction = 0.50f
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.CenterStart)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.White.copy(alpha = 0.18f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    if (!badgeText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White.copy(alpha = 0.22f)
                        ) {
                            Text(
                                badgeText,
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    subtitle,
                    color = Color.White.copy(alpha = 0.88f),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

fun groupIconVector(iconName: String): ImageVector = when (iconName.lowercase()) {
    "home", "family" -> Icons.Rounded.Home
    "car", "roadtrip" -> Icons.Rounded.DirectionsCar
    "work" -> Icons.Rounded.Work
    "heart" -> Icons.Rounded.Favorite
    "flight", "travel" -> Icons.Rounded.FlightTakeoff
    "sports" -> Icons.Rounded.SportsBasketball
    else -> Icons.Rounded.Groups
}

fun bubbleIconVector(iconName: String): ImageVector = when (iconName.lowercase()) {
    "home" -> Icons.Rounded.Home
    "work" -> Icons.Rounded.Work
    "school" -> Icons.Rounded.School
    "cafe" -> Icons.Rounded.LocalCafe
    "gym" -> Icons.Rounded.FitnessCenter
    "radar" -> Icons.Rounded.Radar
    else -> Icons.Rounded.LocationOn
}

@Composable
fun MemberAvatar(
    displayName: String,
    colorHex: String,
    avatarFullUrl: String? = null,
    isMoving: Boolean = false,
    size: Dp = 44.dp
) {
    val bgColor = SankaColors.parseHex(colorHex)
    val initials = displayName.trim()
        .split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "?" }

    var loadedBitmap by remember(avatarFullUrl) { mutableStateOf(AvatarImageCache.getCached(avatarFullUrl)) }
    LaunchedEffect(avatarFullUrl) {
        if (!avatarFullUrl.isNullOrBlank()) {
            loadedBitmap = AvatarImageCache.load(avatarFullUrl)
        } else {
            loadedBitmap = null
        }
    }

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size + 8.dp)) {
        if (isMoving) {
            val transition = rememberInfiniteTransition(label = "avatarPulse")
            val pulseScale by transition.animateFloat(
                initialValue = 1f,
                targetValue = 1.24f,
                animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Reverse),
                label = "pulseScale"
            )
            Canvas(modifier = Modifier.size(size)) {
                drawCircle(
                    color = bgColor.copy(alpha = 0.24f),
                    radius = (this.size.minDimension / 2f) * pulseScale
                )
            }
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor)
                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            val bmp = loadedBitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size).clip(CircleShape)
                )
            } else {
                Text(
                    text = initials,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    // Scale initials with the avatar so small chat avatars don't overflow.
                    fontSize = (size.value * 0.36f).coerceIn(9f, 22f).sp,
                    maxLines = 1
                )
            }
        }
    }
}

fun activityIcon(type: String): ImageVector {
    if (type.equals("unknown", ignoreCase = true)) return Icons.Rounded.Info
    return when (SankaColors.activityBucket(type)) {
        "walking" -> Icons.AutoMirrored.Rounded.DirectionsWalk
        "running" -> Icons.AutoMirrored.Rounded.DirectionsRun
        "driving" -> Icons.Rounded.DirectionsCar
        else -> Icons.Rounded.PauseCircle
    }
}

/** Activity as a glyph on its color (walk / run / drive / stop), readable even without color.
 * Unknown activity omits the glyph badge rather than showing a confusing bare "?". */
@Composable
fun ActivityStatusBadge(
    activityType: String,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    size: Dp = 20.dp
) {
    if (!paused && activityType.equals("unknown", ignoreCase = true)) return
    val color = if (paused) SankaColors.GhostViolet else SankaColors.activityColor(activityType)
    val icon = when {
        paused -> Icons.Rounded.VisibilityOff
        SankaColors.activityBucket(activityType) == "stationary" -> Icons.Rounded.Pause
        else -> activityIcon(activityType)
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface)
            .padding(size * 0.1f)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = if (paused) "Sharing paused" else activityLabel(activityType), tint = Color.White, modifier = Modifier.size(size * 0.56f))
    }
}
fun activityLabel(type: String): String {
    if (type.equals("unknown", ignoreCase = true)) return "Activity unknown"
    return when (SankaColors.activityBucket(type)) {
        "walking" -> "Walking"
        "running" -> "Running"
        "driving" -> "Driving"
        else -> "Stopped"
    }
}

@Composable
fun ActivityBadge(
    activityType: String,
    speedMps: Double = 0.0
) {
    val color = SankaColors.activityColor(activityType)
    val speedKmh = (speedMps * 3.6).toInt()
    val label = if (speedKmh >= 4 && activityType.lowercase() != "stationary") {
        "${activityLabel(activityType)} • $speedKmh km/h"
    } else {
        activityLabel(activityType)
    }

    AnimatedContent(
        targetState = Pair(activityType, label),
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
        label = "activityBadge"
    ) { (act, text) ->
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = color.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(activityIcon(act), contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
                Text(text, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/**
 * Simplified single-row, non-scrolling status strip:
 * [Battery] [Network] [Short Phone Model] [Updated]
 * Automatically fits on one clean horizontal line on any phone or tablet without scrolling.
 */
@Composable
fun DeviceInfoChipsRow(
    device: DeviceStatus?,
    lastSeenIso: String? = null
) {
    if (device == null && lastSeenIso == null) return
    val shortModel = shortenDeviceModel(device?.deviceModel)
    val relTime = formatUpdatedRelativeTime(lastSeenIso ?: device?.updatedAt)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 1. Battery
        if (device != null && device.batteryLevel >= 0) {
            val bColor = if (device.isCharging) SankaColors.ChargingBlue else SankaColors.batteryColor(device.batteryLevel)
            val bIcon = when {
                device.isCharging -> Icons.Rounded.BatteryChargingFull
                device.batteryLevel >= 75 -> Icons.Rounded.BatteryFull
                device.batteryLevel >= 25 -> Icons.Rounded.Battery4Bar
                else -> Icons.Rounded.Battery0Bar
            }
            CompactStatusPill(icon = bIcon, label = "${device.batteryLevel}%", tint = bColor)
        }

        // 2. Network (Wi-Fi / 5G / LTE / Cell / Off)
        if (device != null && device.networkType.isNotBlank() && device.networkType != "unknown") {
            val (nIcon, nLabel) = when (device.networkType.lowercase()) {
                "wifi" -> Icons.Rounded.Wifi to "Wi-Fi"
                "cellular_5g" -> Icons.Rounded.SignalCellularAlt to "5G"
                "cellular_lte" -> Icons.Rounded.SignalCellularAlt to "4G"
                "cellular_3g" -> Icons.Rounded.SignalCellularAlt to "3G"
                "cellular_2g" -> Icons.Rounded.SignalCellularAlt to "E"
                "cellular" -> Icons.Rounded.SignalCellularAlt to "Cell"
                "offline" -> Icons.Rounded.SignalWifiOff to "Off"
                else -> Icons.Rounded.SignalCellularAlt to device.networkType.take(4)
            }
            CompactStatusPill(icon = nIcon, label = nLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 3. Phone model (flexes cleanly with ellipsis so row never overflows or scrolls)
        if (shortModel.isNotBlank()) {
            CompactStatusPill(
                icon = Icons.Rounded.PhoneAndroid,
                label = shortModel,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false)
            )
        }

        // 4. Last updated
        if (relTime.isNotBlank()) {
            CompactStatusPill(
                icon = Icons.Rounded.Schedule,
                label = relTime,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CompactStatusPill(
    icon: ImageVector?,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
            }
            Text(
                text = label,
                color = tint,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun appVersionBadge(raw: String?): String? {
    val version = raw?.trim()?.removePrefix("v")?.removePrefix("V")?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return "v$version"
}

@Composable
fun AppVersionPill(
    raw: String?,
    modifier: Modifier = Modifier
) {
    val label = appVersionBadge(raw) ?: return
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

internal fun appVersionLabel(raw: String?, sharingVisible: Boolean): String? {
    if (!sharingVisible) return null
    val version = appVersionBadge(raw) ?: return null
    return "Sanka $version"
}

fun shortenDeviceModel(raw: String?): String {
    val cleaned = raw?.trim().orEmpty()
    if (cleaned.isEmpty()) return ""
    // Strip verbose vendor prefixes so the model fits comfortably in the compact badge
    val stripped = cleaned
        .replace(Regex("^(samsung|google|xiaomi|oneplus|motorola|huawei|oppo|vivo|realme|sony|asus|nothing)\\s+", RegexOption.IGNORE_CASE), "")
        .trim()
    return stripped.ifBlank { cleaned }
}

fun formatCompactRelativeTime(iso: String?, now: Instant = Instant.now()): String =
    formatRelativeTime(iso, now)

fun formatRelativeTime(iso: String?, now: Instant = Instant.now()): String {
    if (iso.isNullOrBlank()) return ""
    return try {
        val then = Instant.parse(iso)
        val secs = Duration.between(then, now).seconds.coerceAtLeast(0)
        when {
            secs < 45 -> "Just now"
            secs < 60 -> "$secs sec ago"
            secs < 3600 -> "${secs / 60} min ago"
            secs < 86400 -> {
                val hrs = secs / 3600
                if (hrs == 1L) "1 hr ago" else "$hrs hr ago"
            }
            else -> {
                val days = secs / 86400
                if (days == 1L) "1 day ago" else "$days days ago"
            }
        }
    } catch (_: Throwable) {
        ""
    }
}

fun formatUpdatedRelativeTime(iso: String?, now: Instant = Instant.now()): String {
    val rel = formatRelativeTime(iso, now)
    if (rel.isBlank()) return ""
    return if (rel == "Just now") "Updated just now" else "Updated $rel"
}

fun formatShortLocalTime(iso: String?, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    if (iso.isNullOrBlank()) return ""
    return runCatching {
        java.time.format.DateTimeFormatter.ofPattern("h:mm a")
            .withZone(zone)
            .format(Instant.parse(iso))
    }.getOrDefault("")
}

/** Plain-language explanation shown when a user taps "Activity unknown". */
fun unknownActivityReason(
    displayName: String,
    location: com.sanka.app.data.model.LiveLocationDto?,
    now: Instant = Instant.now()
): String {
    val first = displayName.trim().substringBefore(' ').ifBlank { displayName }
    if (location == null) {
        return "$first's phone hasn't shared a location update yet."
    }
    if (location.activityType.equals("unknown", ignoreCase = true)) {
        return "$first's phone didn't report a motion activity with this update — Physical Activity permission may be off or their phone hasn't moved recently."
    }
    val timeStr = formatShortLocalTime(location.recordedAt)
    val ago = formatRelativeTime(location.recordedAt, now)
    if (timeStr.isNotBlank() && ago.isNotBlank()) {
        return "$first's last update was at $timeStr ($ago), so we don't know if they're still moving or stopped right now."
    }
    return "$first's phone hasn't sent a recent update, so current activity isn't known."
}

fun formatDistance(meters: Double): String {
    return if (meters >= 1000.0) {
        String.format("%.1f km", meters / 1000.0)
    } else {
        "${meters.toInt()} m"
    }
}

fun formatDuration(seconds: Long): String {
    val mins = (seconds / 60).coerceAtLeast(1)
    return if (mins >= 60) {
        "${mins / 60}h ${mins % 60}m"
    } else {
        "${mins} min"
    }
}

/**
 * Formats typed Sanka invite/join codes with automatic hyphens (SNK-XXXX-XXXX / GRP-XXXX-XXXX)
 * while leaving pasted invite URLs or opaque link tokens intact.
 */
fun formatAutoHyphenCode(raw: String, allowLinks: Boolean = true): String {
    val trimmed = raw.trim()
    if (allowLinks && (trimmed.contains("://") || trimmed.contains("/invite/"))) {
        return trimmed
    }
    // If pasted an opaque URL-safe token (mixed case or >11 alnum without SNK/GRP prefix), keep raw
    val stripped = trimmed.replace("-", "")
    if (allowLinks && stripped.length > 11 && !stripped.uppercase().startsWith("SNK") && !stripped.uppercase().startsWith("GRP")) {
        return trimmed
    }
    val alnum = stripped.filter { it.isLetterOrDigit() }.uppercase().take(11)
    return buildString {
        for (i in alnum.indices) {
            if (i == 3 || i == 7) append('-')
            append(alnum[i])
        }
    }
}

fun extractInviteToken(raw: String): String {
    var s = raw.trim()
    val idx = s.indexOf("/invite/")
    if (idx >= 0) {
        s = s.substring(idx + "/invite/".length)
    } else if (s.lowercase().startsWith("sanka://invite/")) {
        s = s.substring("sanka://invite/".length)
    }
    val q = s.indexOfAny(charArrayOf('?', '#', ' ', '\n', '\r', '\t'))
    if (q >= 0) s = s.substring(0, q)
    return s.trim('/', ' ')
}

private val GROUP_CODE_PATTERN = Regex("GRP[^A-Z0-9]{0,3}([A-Z0-9]{4})[^A-Z0-9]{0,3}([A-Z0-9]{4})")

/** Pulls a GRP-XXXX-XXXX join code out of typed input, a pasted share message, or a sanka://join link. */
fun extractGroupJoinCode(raw: String): String? {
    val upper = raw.uppercase()
    GROUP_CODE_PATTERN.find(upper)?.let { return "GRP-${it.groupValues[1]}-${it.groupValues[2]}" }
    val alnum = upper.filter { it in 'A'..'Z' || it in '0'..'9' }
    return if (alnum.length == 8) "GRP-${alnum.take(4)}-${alnum.drop(4)}" else null
}

/** QR / link payload that opens Sanka and joins the group (scannable in-app or by the phone camera). */
fun groupJoinDeepLink(code: String): String = "sanka://join/$code"

/** Generated join codes work for a whole family/barkada instead of a single person. */
const val JOIN_CODE_MAX_USES = 10

private fun Char.isAsciiAlnum(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

/** True when the field holds a pasted link / opaque invite token that must be kept verbatim. */
fun isLinkLikeCodeInput(raw: String, allowLinks: Boolean): Boolean {
    if (!allowLinks) return false
    val trimmed = raw.trim()
    if (trimmed.contains("://") || trimmed.contains("/invite/")) return true
    val alnum = trimmed.filter { it.isAsciiAlnum() }.uppercase()
    return alnum.length > 11 && !alnum.startsWith("SNK") && !alnum.startsWith("GRP")
}

/**
 * Normalizes typed codes to at most 11 uppercase ASCII letters/digits (hyphens are drawn by
 * [CodeHyphenTransformation]) and keeps the cursor right after the last character the user typed.
 */
fun sanitizeCodeInput(input: TextFieldValue, allowLinks: Boolean): TextFieldValue {
    val raw = input.text
    if (isLinkLikeCodeInput(raw, allowLinks)) return input
    // A pasted share message ("…using code: GRP-ABCD-2345") keeps just the code instead of the first 11 letters.
    if (!allowLinks && raw.count { it.isAsciiAlnum() } > 11) {
        extractGroupJoinCode(raw)?.let { code ->
            val text = code.replace("-", "")
            return TextFieldValue(text, TextRange(text.length))
        }
    }
    val cursor = input.selection.end.coerceIn(0, raw.length)
    val out = StringBuilder()
    var keptBeforeCursor = 0
    raw.forEachIndexed { i, ch ->
        if (ch.isAsciiAlnum() && out.length < 11) {
            out.append(ch.uppercaseChar())
            if (i < cursor) keptBeforeCursor = out.length
        }
    }
    val text = out.toString()
    if (text == raw) return input
    return TextFieldValue(text, TextRange(keptBeforeCursor.coerceAtMost(text.length)))
}

/** Draws XXX-XXXX-XXXX hyphens without inserting them into the edited text, so the cursor never jumps. */
class CodeHyphenTransformation(private val allowLinks: Boolean) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (isLinkLikeCodeInput(raw, allowLinks) || raw.any { !it.isAsciiAlnum() }) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val len = raw.length
        val out = buildString {
            raw.forEachIndexed { i, c ->
                if (i == 3 || i == 7) append('-')
                append(c)
            }
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                offset + (if (offset > 3) 1 else 0) + (if (offset > 7) 1 else 0)

            override fun transformedToOriginal(offset: Int): Int {
                var o = offset
                if (len > 7 && offset > 8) o -= 1
                if (len > 3 && offset > 3) o -= 1
                return o.coerceIn(0, len)
            }
        }
        return TransformedText(AnnotatedString(out), mapping)
    }
}

@Composable
fun SankaCodeField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    allowLinks: Boolean,
    modifier: Modifier = Modifier,
    errorText: String? = null,
    onDone: (() -> Unit)? = null
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    LaunchedEffect(value) {
        if (value != fieldValue.text) fieldValue = TextFieldValue(value, TextRange(value.length))
    }
    val transformation = remember(allowLinks) { CodeHyphenTransformation(allowLinks) }
    OutlinedTextField(
        value = fieldValue,
        onValueChange = { incoming ->
            val sanitized = sanitizeCodeInput(incoming, allowLinks)
            fieldValue = sanitized
            if (sanitized.text != value) onValueChange(sanitized.text)
        },
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        isError = errorText != null,
        supportingText = errorText?.let { msg -> { Text(msg) } },
        visualTransformation = transformation,
        textStyle = LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = if (onDone != null) ImeAction.Done else ImeAction.Default
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    )
}

@Composable
fun QrCodeImage(content: String, size: Dp = 180.dp) {
    val bitmap = remember(content) {
        try {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 360, 360)
            val bmp = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888)
            for (x in 0 until 360) {
                for (y in 0 until 360) {
                    bmp.setPixel(x, y, if (matrix.get(x, y)) 0xFF0F172A.toInt() else 0xFFFFFFFF.toInt())
                }
            }
            bmp
        } catch (_: Throwable) {
            null
        }
    }
    if (bitmap != null) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color.White,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "QR Code",
                modifier = Modifier.size(size).padding(10.dp)
            )
        }
    }
}
