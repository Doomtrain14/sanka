package com.sanka.app.ui.maphub

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.ui.components.MemberAvatar
import com.sanka.app.ui.theme.SankaColors
import kotlin.math.roundToInt

private val ChipSize = 46.dp

/**
 * Small photo chips on the edge of the map for people whose pins are off screen, each pointing
 * towards them; people in the same direction share a chip with a "+N". Positions follow the camera
 * every frame through the layout and draw phases, so panning doesn't recompose anything until the
 * set of off-screen people changes.
 */
@Composable
internal fun OffscreenMemberIndicators(
    viewport: MapViewport,
    members: List<GroupMemberLiveDto>,
    serverUrl: String,
    selfId: String?,
    visible: () -> Rect,
    avoid: () -> List<Rect>,
    onTap: (List<GroupMemberLiveDto>) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val chipPx = with(density) { ChipSize.toPx() }
    val insetPx = chipPx / 2 + with(density) { 8.dp.toPx() }
    val located = remember(members) { members.filter { it.sharingVisible && it.location != null } }
    // Recomputed on every camera frame; only read inside layout/draw lambdas below.
    val indicators = remember(located, viewport, chipPx) {
        derivedStateOf {
            viewport.version
            val points = located.mapNotNull { m ->
                val loc = m.location ?: return@mapNotNull null
                viewport.toScreen(loc.latitude, loc.longitude)?.let { m.userId to it }
            }
            edgeIndicators(points, visible(), insetPx, mergeDistance = chipPx * 0.95f, avoid = avoid())
        }
    }
    val groups by remember(indicators) {
        derivedStateOf(structuralEqualityPolicy()) { indicators.value.map { it.key to it.memberIds } }
    }
    Box(modifier.fillMaxSize()) {
        groups.forEach { (k, ids) ->
            key(k) {
                val people = ids.mapNotNull { id -> located.firstOrNull { it.userId == id } }
                    .sortedBy { if (it.userId == selfId) 1 else 0 }
                if (people.isNotEmpty()) {
                    val current = { indicators.value.firstOrNull { it.key == k } }
                    IndicatorChip(
                        people = people,
                        serverUrl = serverUrl,
                        selfId = selfId,
                        angle = { current()?.angleDeg ?: 0f },
                        onClick = { onTap(people) },
                        modifier = Modifier.offset {
                            val ind = current() ?: return@offset IntOffset(-10_000, -10_000)
                            IntOffset((ind.x - chipPx / 2).roundToInt(), (ind.y - chipPx / 2).roundToInt())
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun IndicatorChip(
    people: List<GroupMemberLiveDto>,
    serverUrl: String,
    selfId: String?,
    angle: () -> Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val first = people.first()
    val appear = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)) }
    Box(
        modifier = modifier
            .size(ChipSize)
            .graphicsLayer {
                scaleX = appear.value
                scaleY = appear.value
                alpha = appear.value.coerceIn(0f, 1f)
            },
        contentAlignment = Alignment.Center
    ) {
        // A red arrow sticking out of the rim points to where they are (0° = right, clockwise).
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle() }) {
            val base = 16.dp.toPx()
            val notch = Path().apply {
                moveTo(center.x + 27.dp.toPx(), center.y)
                lineTo(center.x + base, center.y - 7.5.dp.toPx())
                lineTo(center.x + base, center.y + 7.5.dp.toPx())
                close()
            }
            drawPath(notch, Color.White, style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round))
            drawPath(notch, SankaColors.PhotoPinRed)
        }
        Box(
            Modifier
                .size(36.dp)
                .shadow(5.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White)
                .border(2.dp, SankaColors.PhotoPinRed, CircleShape)
                .clickable(onClick = onClick)
                .semantics {
                    contentDescription = if (people.size > 1) "${people.size} people off screen" else "${first.displayName} is off screen"
                }
                .padding(3.dp),
            contentAlignment = Alignment.Center
        ) {
            MemberAvatar(
                displayName = if (first.userId == selfId) "You" else first.displayName,
                colorHex = first.avatarColor,
                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, first.avatarUrl),
                size = 30.dp
            )
        }
        if (people.size > 1) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-1).dp, y = 1.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xF021252B))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text("+${people.size - 1}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
