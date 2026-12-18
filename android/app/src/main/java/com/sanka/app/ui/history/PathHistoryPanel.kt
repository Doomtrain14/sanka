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
import androidx.compose.material.icons.rounded.Battery0Bar
import androidx.compose.material.icons.rounded.Battery4Bar
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.roundToInt
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.data.model.MemberHistoryResponse
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.LiveLocationDto
import com.sanka.app.data.model.TimelineEntryDto
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.SankaColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFmt = DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())

/**
 * A member's page in the people sheet: who they are and what they're doing at the top, their phone
 * and their numbers below, and their journeys further down (scroll up or pull the sheet higher).
 * Picking a journey narrows the page to it, with a replay. Others get a floating message button.
 */
@Composable
fun MemberPage(
    serverUrl: String,
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    myLocation: LiveLocationDto?,
    history: MemberHistoryResponse?,
    historyError: String?,
    onFocusMember: () -> Unit,
    onFocusSegment: (ActivitySegmentDto) -> Unit,
    onClose: () -> Unit,
    bubbles: List<BubbleDto> = emptyList(),
    onFocusEntry: (TimelineEntryDto) -> Unit = {},
    selectedJourneyId: String? = null,
    onClearJourney: () -> Unit = {},
    replay: JourneyReplayController? = null,
    onMessage: (() -> Unit)? = null,
    showMessageButton: Boolean = true,
    modifier: Modifier = Modifier,
    listBottomPadding: Dp = 0.dp
) {
    val activeSegment by remember(replay) { derivedStateOf { replay?.activeSegment } }
    val journey = history?.timelineOrEmpty?.firstOrNull { it.isJourney && it.startedAt == selectedJourneyId }
    // Back (gesture or button) leaves the journey for the whole page, then closes the page.
    androidx.activity.compose.BackHandler {
        if (journey != null) onClearJourney() else onClose()
    }
    val fabVisible = onMessage != null && showMessageButton
    val bottom = listBottomPadding + if (fabVisible) 76.dp else 8.dp

    Box(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MemberPageHeader(
                serverUrl = serverUrl,
                member = member,
                isSelf = isSelf,
                bubbles = bubbles,
                journeyMode = journey != null,
                onBack = onClearJourney,
                onFocusMember = onFocusMember,
                onClose = onClose
            )
            if (history != null && history.timelineOrEmpty.isNotEmpty()) {
                val journeySegs = journey?.segments?.mapNotNull { history.segments.getOrNull(it) }.orEmpty()
                JourneyTimeline(
                    history = history,
                    bubbles = bubbles,
                    selectedJourneyId = journey?.startedAt,
                    activeSegmentIndex = if (journey != null) activeSegment else null,
                    onFocusEntry = onFocusEntry,
                    onFocusSegment = onFocusSegment,
                    modifier = Modifier.weight(1f),
                    bottomPadding = bottom,
                    header = {
                        if (journey != null) {
                            item(key = "journey-stats") { JourneyStats(journey, journeySegs) }
                            if (replay != null && replay.track != null) item(key = "journey-replay") { JourneyReplayCard(replay) }
                        } else {
                            item(key = "overview") { MemberOverview(member, isSelf, myLocation, history) }
                            item(key = "journeys-title") { JourneysTitle(history) }
                        }
                    }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = bottom),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "overview") { MemberOverview(member, isSelf, myLocation, history) }
                    item(key = "status") {
                        when {
                            historyError != null -> PageNotice(historyError)
                            history == null -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("Loading journeys…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                JourneysTitle(history)
                                PageNotice(
                                    if (history.coveredDays > 0) "Nothing recorded in the last ${daysLabel(history.coveredDays)}." else "Nothing recorded yet."
                                )
                            }
                        }
                    }
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = fabVisible,
            enter = androidx.compose.animation.scaleIn(initialScale = 0.6f) + fadeIn(),
            exit = androidx.compose.animation.scaleOut(targetScale = 0.6f) + fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = listBottomPadding + 16.dp)
        ) {
            FloatingActionButton(
                onClick = { onMessage?.invoke() },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White
            ) {
                Icon(Icons.Rounded.ChatBubble, contentDescription = "Message ${member.displayName}", modifier = Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun MemberPageHeader(
    serverUrl: String,
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    bubbles: List<BubbleDto>,
    journeyMode: Boolean,
    onBack: () -> Unit,
    onFocusMember: () -> Unit,
    onClose: () -> Unit
) {
    val loc = member.location
    val moving = loc != null && loc.activityType != "stationary" && loc.activityType != "unknown"
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.animation.AnimatedContent(
            targetState = journeyMode,
            transitionSpec = {
                (fadeIn(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.scaleIn(initialScale = 0.7f)) togetherWith
                    (fadeOut(androidx.compose.animation.core.tween(120)) + androidx.compose.animation.scaleOut(targetScale = 0.7f))
            },
            label = "memberBack"
        ) { inJourney ->
            if (inJourney) {
                // In a journey: the avatar becomes a back button to the whole page.
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to ${member.displayName}", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                }
            } else {
                Box(Modifier.clip(CircleShape).clickable(onClick = onFocusMember)) {
                    MemberAvatar(
                        displayName = member.displayName,
                        colorHex = member.avatarColor,
                        avatarFullUrl = AvatarImageCache.resolveFullUrl(serverUrl, member.avatarUrl),
                        isMoving = moving,
                        size = 48.dp
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f).clickable(onClick = if (journeyMode) onBack else onFocusMember),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                if (isSelf) "${member.displayName} (You)" else member.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (journeyMode) {
                Text(
                    "Journey · back to ${if (isSelf) "your page" else member.displayName.substringBefore(' ')}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                com.sanka.app.ui.maphub.MemberActivityPlace(member, bubbles)
                val updated = com.sanka.app.ui.maphub.memberUpdatedLabel(member)
                if (updated.isNotBlank()) {
                    Text("Updated $updated", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Close, contentDescription = "Close ${member.displayName}", modifier = Modifier.size(16.dp))
        }
    }
}

private data class InfoTileSpec(val icon: ImageVector, val value: String, val caption: String, val tint: Color)

/** Their phone and where they are now, as a two-column grid, then today's and the period's numbers. */
@Composable
private fun MemberOverview(member: GroupMemberLiveDto, isSelf: Boolean, myLocation: LiveLocationDto?, history: MemberHistoryResponse?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!member.sharingVisible) {
            PageNotice("${if (isSelf) "You have" else member.displayName.substringBefore(' ') + " has"} paused location sharing.", icon = Icons.Rounded.VisibilityOff, tint = SankaColors.GhostViolet)
        } else {
            val tiles = buildList {
                member.device?.let { d ->
                    if (d.batteryLevel >= 0) {
                        val color = if (d.isCharging) SankaColors.ChargingBlue else SankaColors.batteryColor(d.batteryLevel)
                        val icon = when {
                            d.isCharging -> Icons.Rounded.BatteryChargingFull
                            d.batteryLevel >= 75 -> Icons.Rounded.BatteryFull
                            d.batteryLevel >= 25 -> Icons.Rounded.Battery4Bar
                            else -> Icons.Rounded.Battery0Bar
                        }
                        add(InfoTileSpec(icon, "${d.batteryLevel}%", when {
                            d.isCharging -> "Charging"
                            d.lowPowerMode -> "Low power mode"
                            else -> "Battery"
                        }, color))
                    }
                    com.sanka.app.ui.maphub.networkVisual(d.networkType)?.let { add(InfoTileSpec(it.icon, it.label, "Connection", muted)) }
                    val model = shortenDeviceModel(d.deviceModel)
                    if (model.isNotBlank()) {
                        val os = listOf(d.osName, d.osVersion).filter { it.isNotBlank() }.joinToString(" ")
                        val ios = d.osName.contains("ios", ignoreCase = true)
                        add(InfoTileSpec(if (ios) Icons.Rounded.PhoneIphone else Icons.Rounded.PhoneAndroid, model, os.ifBlank { "Phone" }, muted))
                    }
                }
                member.location?.let { l ->
                    val moving = l.activityType != "stationary" && l.activityType != "unknown"
                    if (moving) {
                        add(InfoTileSpec(Icons.Rounded.Speed, "${(l.speedMps * 3.6).roundToInt()} km/h", activityLabel(l.activityType), SankaColors.activityColor(l.activityType)))
                    } else {
                        stillSince(history, System.currentTimeMillis())?.let { since ->
                            val (value, caption) = sinceLabels(since, LocalDate.now(), ZoneId.systemDefault())
                            add(InfoTileSpec(Icons.Rounded.Schedule, value, caption, SankaColors.ActivityStationary))
                        }
                    }
                    if (!isSelf && myLocation != null) {
                        val d = com.sanka.app.ui.maphub.distanceMeters(myLocation.latitude, myLocation.longitude, l.latitude, l.longitude)
                        add(InfoTileSpec(Icons.Rounded.NearMe, formatDistance(d), "From you", primary))
                    } else if (l.accuracyM > 0) {
                        add(InfoTileSpec(Icons.Rounded.GpsFixed, "±${l.accuracyM.roundToInt()} m", "Accuracy", muted))
                    }
                }
            }
            if (tiles.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tiles.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { InfoTile(it, Modifier.weight(1f)) }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        history?.let { PeriodStats(it) }
    }
}

@Composable
private fun InfoTile(spec: InfoTileSpec, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(32.dp).background(spec.tint.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(spec.icon, contentDescription = null, tint = spec.tint, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(spec.value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(spec.caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Today's distances and stops, then the whole period's. */
@Composable
private fun PeriodStats(history: MemberHistoryResponse) {
    val today = remember(history) { dayTotals(history.segments, LocalDate.now(), ZoneId.systemDefault()) }
    val s = history.summary
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StatsLine("Today", today.onFootM, today.drivingM, today.stops)
        if (history.coveredDays > 1) {
            StatsLine(
                "Last ${daysLabel(history.coveredDays)}",
                s.walkingDistanceM + s.runningDistanceM,
                s.drivingDistanceM + s.cyclingDistanceM + s.transitDistanceM,
                s.stopCount
            )
        }
    }
}

@Composable
private fun StatsLine(label: String, onFootM: Double, drivingM: Double, stops: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactStatChip(Icons.AutoMirrored.Rounded.DirectionsWalk, formatDistance(onFootM), SankaColors.ActivityWalking, Modifier.weight(1f))
            CompactStatChip(Icons.Rounded.DirectionsCar, formatDistance(drivingM), SankaColors.ActivityDriving, Modifier.weight(1f))
            CompactStatChip(Icons.Rounded.Place, "$stops ${if (stops == 1) "stop" else "stops"}", SankaColors.ActivityStationary, Modifier.weight(1f))
        }
    }
}

@Composable
private fun JourneysTitle(history: MemberHistoryResponse) {
    val journeys = history.timelineOrEmpty.count { it.isJourney }
    val stays = history.timelineOrEmpty.size - journeys
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Journeys", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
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
        } else if (history.timelineOrEmpty.isNotEmpty()) {
            Text(
                "$journeys ${if (journeys == 1) "journey" else "journeys"} · $stays ${if (stays == 1) "place" else "places"}" +
                    if (history.coveredDays > 0) " · last ${daysLabel(history.coveredDays)}" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The selected journey's distance, time and top speed. */
@Composable
private fun JourneyStats(journey: TimelineEntryDto, segments: List<ActivitySegmentDto>) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CompactStatChip(
            icon = activityIcon(journey.primaryActivity),
            label = formatDistance(segments.sumOf { it.distanceM }.takeIf { it > 0 } ?: journey.distanceM),
            tint = SankaColors.activityColor(journey.primaryActivity),
            modifier = Modifier.weight(1f)
        )
        CompactStatChip(Icons.Rounded.Schedule, formatDuration(journey.durationSec), SankaColors.ActivityStationary, Modifier.weight(1f))
        CompactStatChip(Icons.Rounded.Speed, "max ${journeyMaxKmh(segments)} km/h", SankaColors.ActivityRunning, Modifier.weight(1f))
    }
}

@Composable
private fun PageNotice(text: String, icon: ImageVector = Icons.Rounded.Info, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Since 2:58 PM" today; "Since yesterday" / "Since Mon" with the time in the caption otherwise. */
internal fun sinceLabels(iso: String, today: LocalDate, zone: ZoneId): Pair<String, String> {
    val at = runCatching { Instant.parse(iso).atZone(zone) }.getOrNull() ?: return "Here now" to "At this place"
    val clock = timeFmt.withZone(zone).format(at)
    val day = at.toLocalDate()
    return when {
        day == today -> "Since $clock" to "At this place"
        day == today.minusDays(1) -> "Since yesterday" to "At this place · $clock"
        day.isAfter(today.minusDays(7)) -> "Since ${DateTimeFormatter.ofPattern("EEE").format(at)}" to "At this place · $clock"
        else -> "Since ${DateTimeFormatter.ofPattern("MMM d").format(at)}" to "At this place · $clock"
    }
}

/** Distances and stops for one day (each segment counts on the day it started). */
data class DayTotals(val onFootM: Double, val drivingM: Double, val stops: Int)

fun dayTotals(segments: List<ActivitySegmentDto>, day: LocalDate, zone: ZoneId): DayTotals {
    var foot = 0.0
    var drive = 0.0
    var stops = 0
    segments.forEach { s ->
        val started = runCatching { Instant.parse(s.startedAt).atZone(zone).toLocalDate() }.getOrNull()
        if (started != day) return@forEach
        when {
            s.isStop -> stops++
            SankaColors.activityBucket(s.activityType) == "driving" -> drive += s.distanceM
            SankaColors.activityBucket(s.activityType) == "walking" || SankaColors.activityBucket(s.activityType) == "running" -> foot += s.distanceM
        }
    }
    return DayTotals(foot, drive, stops)
}

/** When they arrived where they are now, if they are still at the place the history ends with. */
fun stillSince(history: MemberHistoryResponse?, nowMs: Long): String? {
    val last = history?.timelineOrEmpty?.lastOrNull() ?: return null
    if (last.isJourney) return null
    val end = runCatching { Instant.parse(last.endedAt).toEpochMilli() }.getOrNull() ?: return null
    return if (last.ongoing || nowMs - end < 20 * 60_000L) last.startedAt else null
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