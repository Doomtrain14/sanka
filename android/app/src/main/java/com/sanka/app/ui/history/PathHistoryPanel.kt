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
    bubbles: List<com.sanka.app.data.model.BubbleDto> = emptyList(),
    onFocusEntry: (com.sanka.app.data.model.TimelineEntryDto) -> Unit = {},
    modifier: Modifier = Modifier,
    listBottomPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Compact header with avatar, name, date range & close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                MemberAvatar(
                    displayName = member.displayName,
                    colorHex = member.avatarColor,
                    avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                    size = 34.dp
                )
                Column {
                    Text(member.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(
                        "Path History",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            // Compact inline range pills right beside close
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(1 to "24h", 3 to "3d", 7 to "7d", 30 to "30d").forEach { (days, label) ->
                    val sel = selectedDays == days
                    Surface(
                        onClick = { onChangeDays(days) },
                        shape = RoundedCornerShape(7.dp),
                        color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                        )
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close history", modifier = Modifier.size(18.dp))
                }
            }
        }

        DeviceInfoChipsRow(member.device, member.location?.recordedAt)

        if (history == null) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(26.dp))
            }
            return
        }

        // Slim single-row inline summary stats bar (compact to maximize space for activities below)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactStatChip(
                icon = Icons.AutoMirrored.Rounded.DirectionsWalk,
                label = formatDistance(history.summary.walkingDistanceM),
                tint = SankaColors.ActivityWalking,
                modifier = Modifier.weight(1f)
            )
            CompactStatChip(
                icon = Icons.Rounded.DirectionsCar,
                label = formatDistance(history.summary.drivingDistanceM),
                tint = SankaColors.ActivityDriving,
                modifier = Modifier.weight(1f)
            )
            CompactStatChip(
                icon = Icons.Rounded.Place,
                label = "${history.summary.stopCount} stops",
                tint = SankaColors.ActivityStationary,
                modifier = Modifier.weight(1f)
            )
        }

        // Slim inline timeline scrubber
        if (allPoints.size >= 2) {
            val currentPair = allPoints[scrubberIndex.coerceIn(0, allPoints.lastIndex)]
            val currentTime = runCatching { timeFmt.format(Instant.parse(currentPair.second.recordedAt)) }.getOrDefault("")
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (currentTime.isNotBlank()) "$currentTime • ${scrubberIndex + 1}/${allPoints.size}" else "Timeline",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ActivityBadge(currentPair.first, currentPair.second.speedMps)
                    }
                    Slider(
                        value = scrubberIndex.toFloat(),
                        onValueChange = { onScrub(it.toInt()) },
                        valueRange = 0f..allPoints.lastIndex.toFloat(),
                        modifier = Modifier.fillMaxWidth().height(28.dp)
                    )
                }
            }
        }

        // Activities: journeys (A → B) with their walks, drives and stops, plus stays in between
        val journeys = history.timelineOrEmpty.count { it.isJourney }
        val stays = history.timelineOrEmpty.size - journeys
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (history.timelineOrEmpty.isEmpty()) "Activities (${history.segments.size})"
                else "Activities · $journeys ${if (journeys == 1) "journey" else "journeys"} · $stays ${if (stays == 1) "place" else "places"}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (history.placesPending) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(6.dp))
                Text("Finding places…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (history.timeline == null && history.segments.isNotEmpty()) {
            Text(
                "Your Sanka server needs updating to group these into journeys with place names.",
                style = MaterialTheme.typography.labelSmall,
                color = SankaColors.BatteryMedium
            )
        }
        if (history.timelineOrEmpty.isNotEmpty()) {
            JourneyTimeline(
                history = history,
                bubbles = bubbles,
                onFocusEntry = onFocusEntry,
                onFocusSegment = onFocusSegment,
                modifier = Modifier.weight(1f),
                bottomPadding = listBottomPadding
            )
        } else if (history.segments.isEmpty()) {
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
                contentPadding = PaddingValues(bottom = listBottomPadding),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                items(history.segments.reversed()) { seg ->
                    val tint = SankaColors.activityColor(seg.activityType)
                    val startStr = runCatching { timeFmt.format(Instant.parse(seg.startedAt)) }.getOrDefault("")
                    val endStr = runCatching { timeFmt.format(Instant.parse(seg.endedAt)) }.getOrDefault("")
                    Surface(
                        onClick = { onFocusSegment(seg) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = tint.copy(alpha = 0.14f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(activityIcon(seg.activityType), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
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
private fun CompactStatChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.24f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = tint, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
