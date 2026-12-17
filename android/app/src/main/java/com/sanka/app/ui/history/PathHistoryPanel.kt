package com.sanka.app.ui.history

import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    history: MemberHistoryResponse?,
    onFocusSegment: (ActivitySegmentDto) -> Unit,
    onClose: () -> Unit,
    bubbles: List<com.sanka.app.data.model.BubbleDto> = emptyList(),
    onFocusEntry: (com.sanka.app.data.model.TimelineEntryDto) -> Unit = {},
    selectedJourneyId: String? = null,
    onClearJourney: () -> Unit = {},
    replay: JourneyReplayController? = null,
    modifier: Modifier = Modifier,
    listBottomPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val activeSegment by remember(replay) { derivedStateOf { replay?.activeSegment } }
    val journeyMode = selectedJourneyId != null && history?.timelineOrEmpty?.any { it.startedAt == selectedJourneyId } == true
    // Back (gesture or button) leaves the journey for the whole list, then closes the history.
    androidx.activity.compose.BackHandler {
        if (journeyMode) onClearJourney() else onClose()
    }
    Column(
        modifier = modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header: avatar (a back button inside a journey), name, how far back history goes, close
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
                androidx.compose.animation.AnimatedContent(
                    targetState = journeyMode,
                    transitionSpec = {
                        (fadeIn(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.scaleIn(initialScale = 0.7f)) togetherWith
                            (fadeOut(androidx.compose.animation.core.tween(120)) + androidx.compose.animation.scaleOut(targetScale = 0.7f))
                    },
                    label = "historyBack"
                ) { inJourney ->
                    if (inJourney) {
                        // In a journey: the avatar becomes a back button to the whole activity list.
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                .clickable(onClick = onClearJourney),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to all activity",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        MemberAvatar(
                            displayName = member.displayName,
                            colorHex = member.avatarColor,
                            avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                            size = 40.dp
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .then(if (journeyMode) Modifier.clickable(onClick = onClearJourney) else Modifier)
                ) {
                    Text(
                        member.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        when {
                            journeyMode -> "Journey · back to all activity"
                            (history?.coveredDays ?: 0) > 0 -> "Path History · last ${daysLabel(history!!.coveredDays)}"
                            else -> "Path History"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (journeyMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Close history", modifier = Modifier.size(16.dp))
            }
        }

        DeviceInfoChipsRow(member.device, member.location?.recordedAt)

        if (history == null) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(26.dp))
            }
            return
        }

        val journey = history.timelineOrEmpty.firstOrNull { it.isJourney && it.startedAt == selectedJourneyId }
        val journeySegs = journey?.segments?.mapNotNull { history.segments.getOrNull(it) }.orEmpty()

        // Slim single-row summary: the selected journey's numbers, or the whole range
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (journey != null) {
                CompactStatChip(
                    icon = activityIcon(journey.primaryActivity),
                    label = formatDistance(journeySegs.sumOf { it.distanceM }.takeIf { it > 0 } ?: journey.distanceM),
                    tint = SankaColors.activityColor(journey.primaryActivity),
                    modifier = Modifier.weight(1f)
                )
                CompactStatChip(
                    icon = Icons.Rounded.Schedule,
                    label = formatDuration(journey.durationSec),
                    tint = SankaColors.ActivityStationary,
                    modifier = Modifier.weight(1f)
                )
            } else {
                CompactStatChip(
                    icon = Icons.AutoMirrored.Rounded.DirectionsWalk,
                    label = formatDistance(history.summary.walkingDistanceM + history.summary.runningDistanceM),
                    tint = SankaColors.ActivityWalking,
                    modifier = Modifier.weight(1f)
                )
                CompactStatChip(
                    icon = Icons.Rounded.DirectionsCar,
                    label = formatDistance(history.summary.drivingDistanceM + history.summary.cyclingDistanceM + history.summary.transitDistanceM),
                    tint = SankaColors.ActivityDriving,
                    modifier = Modifier.weight(1f)
                )
            }
            if (journey != null) {
                CompactStatChip(
                    icon = Icons.Rounded.Speed,
                    label = "max ${journeyMaxKmh(journeySegs)} km/h",
                    tint = SankaColors.ActivityRunning,
                    modifier = Modifier.weight(1f)
                )
            } else {
                CompactStatChip(
                    icon = Icons.Rounded.Place,
                    label = "${history.summary.stopCount} stops",
                    tint = SankaColors.ActivityStationary,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (journey != null && replay != null && replay.track != null) {
            JourneyReplayCard(replay)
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
                selectedJourneyId = journey?.startedAt,
                activeSegmentIndex = if (journey != null) activeSegment else null,
                onFocusEntry = onFocusEntry,
                onFocusSegment = onFocusSegment,
                modifier = Modifier.weight(1f),
                bottomPadding = listBottomPadding
            )
        } else if (history.segments.isEmpty()) {
            SankaCard {
                Text(
                    if (history.coveredDays > 0) "Nothing recorded in the last ${daysLabel(history.coveredDays)}." else "Nothing recorded yet.",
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
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = tint, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** "24 hours", "1 day", "30 days". */
fun daysLabel(days: Int): String = when {
    days <= 1 -> "24 hours"
    else -> "$days days"
}
/** Fastest moment of a journey, in km/h. */
fun journeyMaxKmh(segments: List<ActivitySegmentDto>): Int =
    ((segments.filter { SankaColors.activityBucket(it.activityType) != "stationary" }.maxOfOrNull { it.maxSpeedMps } ?: 0.0) * 3.6).toInt()

private val replayClock = DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())

/**
 * The history sheet while a replay plays: just the journey's name and the replay controls, so
 * the map has room to follow the dot. Pull it up (or tap Activities) for the full list.
 */
@Composable
fun ReplayMiniPlayer(
    serverUrl: String,
    member: GroupMemberLiveDto,
    journey: com.sanka.app.data.model.TimelineEntryDto?,
    bubbles: List<com.sanka.app.data.model.BubbleDto>,
    replay: JourneyReplayController,
    onExpand: () -> Unit,
    onEnd: () -> Unit,
    places: List<JourneyPlace> = emptyList(),
    modifier: Modifier = Modifier
) {
    // Where the dot is: a bubble first, then the nearest establishment, then the street. Only
    // recomposes when the label itself changes, not on every frame.
    val location by remember(places, bubbles) {
        derivedStateOf {
            replay.frame?.let { f -> replayLocationLabel(journeyPlaceAt(places, f.lat, f.lng, f.timeMs), f.lat, f.lng, bubbles) }
        }
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MemberAvatar(
                displayName = member.displayName,
                colorHex = member.avatarColor,
                avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                size = 32.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    journey?.let { rememberJourneyTitle(it, bubbles) } ?: "Journey",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                androidx.compose.animation.AnimatedContent(
                    targetState = location,
                    transitionSpec = {
                        (fadeIn(androidx.compose.animation.core.tween(220)) + androidx.compose.animation.slideInVertically { it / 2 }) togetherWith
                            (fadeOut(androidx.compose.animation.core.tween(160)) + androidx.compose.animation.slideOutVertically { -it / 2 })
                    },
                    label = "replayLocation"
                ) { where ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (where != null) {
                            Icon(
                                Icons.Rounded.Place,
                                contentDescription = null,
                                tint = SankaColors.PhotoPinRed,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(
                            where ?: "Replaying ${member.displayName.trim().substringBefore(' ')}'s journey",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (where != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                    .clickable(onClick = onExpand)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(3.dp))
                Text("Activities", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onEnd),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "End replay", modifier = Modifier.size(16.dp))
            }
        }
        JourneyReplayCard(replay)
    }
}

/** Time-lapse controls: play/pause, seek, the moment being shown, and playback speed. */
@Composable
internal fun JourneyReplayCard(replay: JourneyReplayController) {
    val frame = replay.track?.frameAt(replay.progress, withTrail = false)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledIconButton(
                onClick = replay::togglePlay,
                modifier = Modifier.size(44.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = SankaColors.PhotoPinRed)
            ) {
                Icon(
                    if (replay.playing) Icons.Rounded.Pause else if (replay.progress >= 1f) Icons.Rounded.Replay else Icons.Rounded.PlayArrow,
                    contentDescription = if (replay.playing) "Pause replay" else "Replay journey",
                    tint = Color.White
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (frame != null && replay.active) {
                        ActivityStatusBadge(frame.activity, size = 16.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            replayClock.format(Instant.ofEpochMilli(frame.timeMs)) +
                                (if (frame.speedMps > 0.8) " · ${(frame.speedMps * 3.6).toInt()} km/h" else ""),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        Text("Replay this journey", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                Slider(
                    value = replay.progress,
                    onValueChange = { replay.seekTo(it) },
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                    colors = SliderDefaults.colors(thumbColor = SankaColors.PhotoPinRed, activeTrackColor = SankaColors.PhotoPinRed)
                )
            }
            // Moved the map by hand: bring the moving dot back to the middle.
            AnimatedVisibility(visible = replay.active && !replay.follow, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                Box(
                    Modifier
                        .padding(start = 6.dp)
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .clickable { replay.follow = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.CenterFocusStrong, contentDescription = "Follow the replay", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                onClick = replay::cycleSpeed,
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    "${replay.speed.toInt()}×",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }
    }
}