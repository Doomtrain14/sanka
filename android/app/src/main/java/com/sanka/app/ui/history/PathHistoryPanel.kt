package com.sanka.app.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.data.model.MemberHistoryResponse
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.SankaColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFmt = DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())

@Composable
fun PathHistoryPanel(
    serverUrl: String,
    member: GroupMemberLiveDto,
    selectedDays: Int,
    history: MemberHistoryResponse?,
    scrubberIndex: Int,
    allPoints: List<Pair<String, com.sanka.app.data.model.PathCoordinateDto>>,
    onChangeDays: (Int) -> Unit,
    onScrub: (Int) -> Unit,
    onFocusSegment: (ActivitySegmentDto) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header with aligned avatar, name, device summary, and close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                MemberAvatar(
                    displayName = member.displayName,
                    colorHex = member.avatarColor,
                    avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                    size = 40.dp
                )
                Column {
                    Text(member.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Walking & Driving Path History",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close history")
            }
        }

        DeviceInfoChipsRow(member.device, member.location?.recordedAt)

        // Date Range Selector Pills (aligned equal-width row)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(1 to "24h", 3 to "3d", 7 to "7d", 30 to "30d").forEach { (days, label) ->
                val selected = selectedDays == days
                FilterChip(
                    selected = selected,
                    onClick = { onChangeDays(days) },
                    label = { Text(label) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (history == null) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
            }
            return
        }

        // Color-coded Activity Distance Summary Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SummaryStatPill(
                icon = Icons.AutoMirrored.Rounded.DirectionsWalk,
                label = "Walked",
                value = formatDistance(history.summary.walkingDistanceM),
                tint = SankaColors.ActivityWalking,
                modifier = Modifier.weight(1f)
            )
            SummaryStatPill(
                icon = Icons.Rounded.DirectionsCar,
                label = "Drove",
                value = formatDistance(history.summary.drivingDistanceM),
                tint = SankaColors.ActivityDriving,
                modifier = Modifier.weight(1f)
            )
            SummaryStatPill(
                icon = Icons.Rounded.Place,
                label = "Stops",
                value = "${history.summary.stopCount}",
                tint = SankaColors.ActivityStationary,
                modifier = Modifier.weight(1f)
            )
        }

        // Interactive Timeline Scrubber
        if (allPoints.size >= 2) {
            val currentPair = allPoints[scrubberIndex.coerceIn(0, allPoints.lastIndex)]
            val currentTime = runCatching { timeFmt.format(Instant.parse(currentPair.second.recordedAt)) }.getOrDefault("")
            SankaCard(padding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Timeline Scrubber", style = MaterialTheme.typography.labelLarge)
                    ActivityBadge(currentPair.first, currentPair.second.speedMps)
                }
                Spacer(Modifier.height(4.dp))
                Slider(
                    value = scrubberIndex.toFloat(),
                    onValueChange = { onScrub(it.toInt()) },
                    valueRange = 0f..allPoints.lastIndex.toFloat(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = if (currentTime.isNotBlank()) "Point ${scrubberIndex + 1}/${allPoints.size} • $currentTime" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Tappable Trip & Stop Segment Cards
        if (history.segments.isEmpty()) {
            SankaCard {
                Text(
                    "No recorded routes in this time window.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(history.segments.reversed()) { seg ->
                    val tint = SankaColors.activityColor(seg.activityType)
                    val startStr = runCatching { timeFmt.format(Instant.parse(seg.startedAt)) }.getOrDefault("")
                    val endStr = runCatching { timeFmt.format(Instant.parse(seg.endedAt)) }.getOrDefault("")
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().clickable { onFocusSegment(seg) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = tint.copy(alpha = 0.14f),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(activityIcon(seg.activityType), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (seg.isStop) "Stopped • ${formatDuration(seg.durationSec)}"
                                    else "${activityLabel(seg.activityType)} • ${formatDistance(seg.distanceM)}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "$startStr – $endStr • ${formatDuration(seg.durationSec)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!seg.isStop && seg.avgSpeedMps > 0.5) {
                                Text(
                                    text = "${(seg.avgSpeedMps * 3.6).toInt()} km/h",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = tint,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStatPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.11f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Text(value, style = MaterialTheme.typography.labelLarge, color = tint)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
