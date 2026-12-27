package com.sanka.app.ui.history

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.MemberHistoryResponse
import com.sanka.app.data.model.PlaceDto
import com.sanka.app.data.model.TimelineEntryDto
import com.sanka.app.ui.components.activityIcon
import com.sanka.app.ui.components.activityLabel
import com.sanka.app.ui.components.bubbleIconVector
import com.sanka.app.ui.components.formatDistance
import com.sanka.app.ui.components.formatDuration
import com.sanka.app.ui.maphub.PlaceNameCache
import com.sanka.app.ui.maphub.bubbleContaining
import com.sanka.app.ui.theme.SankaColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clockFmt = DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())
private val dayFmt = DateTimeFormatter.ofPattern("EEE, MMM d")

private fun clock(iso: String): String = runCatching { clockFmt.format(Instant.parse(iso)) }.getOrDefault("")

private fun localDay(iso: String): LocalDate? =
    runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()

private fun dayTitle(day: LocalDate): String {
    val today = LocalDate.now()
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(dayFmt)
    }
}

private fun isVehicle(activity: String) = activity == "driving" || activity == "transit" || activity == "cycling"

/**
 * Names a coordinate: bubbles first, then the server's establishment/area, and as a last resort
 * (server geocoding off or still pending) the phone's own geocoder.
 */
@Composable
private fun rememberPlaceLabel(place: PlaceDto?, lat: Double, lng: Double, bubbles: List<BubbleDto>): PlaceLabel? {
    val needsFallback = bubbleContaining(lat, lng, bubbles) == null &&
        place?.let { it.name.isNullOrBlank() && it.area.isNullOrBlank() && it.street.isNullOrBlank() && it.city.isNullOrBlank() } != false
    val context = LocalContext.current
    val fallback by produceState(if (needsFallback) PlaceNameCache.cached(lat, lng) else null, needsFallback, lat, lng) {
        if (needsFallback) value = PlaceNameCache.lookup(context, lat, lng)
    }
    return placeLabel(place, lat, lng, bubbles, fallback)
}

/** "Home → Office" for a journey, naming places the same way the timeline does. */
@Composable
internal fun rememberJourneyTitle(entry: TimelineEntryDto, bubbles: List<BubbleDto>): String {
    val start = rememberPlaceLabel(entry.startPlace, entry.startLat, entry.startLng, bubbles)
    val end = rememberPlaceLabel(entry.endPlace, entry.endLat, entry.endLng, bubbles)
    return journeyTitle(start, end, entry.ongoing)
}

private sealed interface TimelineRow {
    data class Day(val title: String) : TimelineRow
    data class Entry(val index: Int, val entry: TimelineEntryDto) : TimelineRow
}

/** All journeys start collapsed by default; tapping the chevron or selecting a journey expands it. */
internal fun isJourneyCardExpanded(journeyKey: String, selectedJourneyId: String?, toggled: Set<String>): Boolean =
    selectedJourneyId == journeyKey || journeyKey in toggled

/** Newest-first list of stays and journeys ("Home → Office" with its walks, drives and stops). */
@Composable
fun JourneyTimeline(
    history: MemberHistoryResponse,
    bubbles: List<BubbleDto>,
    onFocusEntry: (TimelineEntryDto) -> Unit,
    onFocusSegment: (ActivitySegmentDto) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    /** When set, only this journey is listed (expanded). */
    selectedJourneyId: String? = null,
    /** History segment being replayed: highlighted and scrolled into view. */
    activeSegmentIndex: Int? = null,
    /** Items above the journeys that scroll with them (the member's overview). */
    header: LazyListScope.() -> Unit = {}
) {
    val rows = remember(history, selectedJourneyId) {
        if (selectedJourneyId != null) {
            val i = history.timelineOrEmpty.indexOfFirst { it.isJourney && it.startedAt == selectedJourneyId }
            if (i >= 0) return@remember listOf<TimelineRow>(TimelineRow.Entry(i, history.timelineOrEmpty[i]))
        }
        val out = mutableListOf<TimelineRow>()
        val multiDay = history.timelineOrEmpty.mapNotNull { localDay(it.startedAt) }.distinct().size > 1 ||
            history.timelineOrEmpty.firstOrNull()?.let { localDay(it.startedAt) != LocalDate.now() } == true
        var lastDay: LocalDate? = null
        history.timelineOrEmpty.indices.reversed().forEach { i ->
            val e = history.timelineOrEmpty[i]
            val day = localDay(e.endedAt)
            if (multiDay && day != null && day != lastDay) {
                out += TimelineRow.Day(dayTitle(day))
                lastDay = day
            }
            out += TimelineRow.Entry(i, e)
        }
        out
    }
    var toggled by remember(history.userId, history.from) { mutableStateOf(setOf<String>()) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        header()
        items(rows, key = { row ->
            when (row) {
                is TimelineRow.Day -> "day-${row.title}"
                is TimelineRow.Entry -> "entry-${row.entry.startedAt}-${row.entry.kind}"
            }
        }) { row ->
            when (row) {
                is TimelineRow.Day -> Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.11f),
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp).animateItem()
                ) {
                    Text(
                        row.title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                is TimelineRow.Entry -> {
                    val e = row.entry
                    if (e.isJourney) {
                        val key = e.startedAt
                        val selected = selectedJourneyId == key
                        val open = isJourneyCardExpanded(key, selectedJourneyId, toggled)
                        val indexes = e.segments.filter { history.segments.getOrNull(it) != null }
                        JourneyCard(
                            entry = e,
                            segments = indexes.map { history.segments[it] },
                            segmentIndexes = indexes,
                            activeSegmentIndex = if (selected) activeSegmentIndex else null,
                            bubbles = bubbles,
                            expanded = open,
                            selected = selected,
                            onToggle = { toggled = if (key in toggled) toggled - key else toggled + key },
                            onFocus = { onFocusEntry(e) },
                            onFocusSegment = onFocusSegment,
                            modifier = Modifier.animateItem()
                        )
                    } else {
                        StayCard(e, bubbles, onFocus = { onFocusEntry(e) }, modifier = Modifier.animateItem())
                    }
                }
            }
        }
    }
}

@Composable
private fun JourneyCard(
    entry: TimelineEntryDto,
    segments: List<ActivitySegmentDto>,
    segmentIndexes: List<Int> = segments.indices.toList(),
    activeSegmentIndex: Int? = null,
    bubbles: List<BubbleDto>,
    expanded: Boolean,
    selected: Boolean = false,
    onToggle: () -> Unit,
    onFocus: () -> Unit,
    onFocusSegment: (ActivitySegmentDto) -> Unit,
    modifier: Modifier = Modifier
) {
    val start = rememberPlaceLabel(entry.startPlace, entry.startLat, entry.startLng, bubbles)
    val end = rememberPlaceLabel(entry.endPlace, entry.endLat, entry.endLng, bubbles)
    val tint = SankaColors.activityColor(entry.primaryActivity)
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")

    Surface(
        onClick = onFocus,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else if (entry.ongoing) tint.copy(alpha = 0.55f) else tint.copy(alpha = 0.24f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .fillMaxHeight()
                    .background(if (selected) MaterialTheme.colorScheme.primary else tint.copy(alpha = 0.78f))
            )
            Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasPreviewPath(segments)) {
                    JourneyPathPreview(
                        segments,
                        Modifier.size(68.dp).background(tint.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                    )
                } else {
                    Box(
                        Modifier.size(42.dp).background(tint.copy(alpha = 0.15f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(activityIcon(entry.primaryActivity), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        start?.bubble?.let {
                            Icon(bubbleIconVector(it.icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            journeyTitle(start, end, entry.ongoing),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        "${clock(entry.startedAt)} – ${if (entry.ongoing) "now" else clock(entry.endedAt)} · " +
                            "${formatDuration(entry.durationSec)} · ${formatDistance(entry.distanceM)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    val maxKmh = journeyMaxKmh(segments)
                    if (entry.activities.size > 1 || entry.ongoing || maxKmh > 3) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 3.dp)
                        ) {
                            if (entry.ongoing) {
                                Box(Modifier.size(7.dp).background(SankaColors.ActivityWalking, CircleShape))
                                Text("In progress", style = MaterialTheme.typography.labelSmall, color = SankaColors.ActivityWalking, fontWeight = FontWeight.SemiBold)
                            }
                            entry.activities.map { SankaColors.activityBucket(it) }.distinct().forEach {
                                Icon(activityIcon(it), contentDescription = activityLabel(it), tint = SankaColors.activityColor(it), modifier = Modifier.size(14.dp))
                            }
                            if (maxKmh > 3) {
                                Icon(Icons.Rounded.Speed, contentDescription = null, tint = SankaColors.ActivityRunning, modifier = Modifier.size(13.dp))
                                Text("max $maxKmh km/h", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (segments.isNotEmpty()) {
                    IconButton(onClick = onToggle) {
                        Icon(
                            Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "Hide activities" else "Show activities",
                            modifier = Modifier.rotate(chevron)
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(Modifier.padding(start = 12.dp, end = 10.dp, bottom = 12.dp)) {
                    segments.forEachIndexed { i, seg ->
                        SegmentRow(
                            seg, bubbles,
                            first = i == 0,
                            last = i == segments.lastIndex,
                            active = segmentIndexes.getOrNull(i) == activeSegmentIndex && activeSegmentIndex != null,
                            onClick = { onFocusSegment(seg) }
                        )
                    }
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SegmentRow(
    seg: ActivitySegmentDto,
    bubbles: List<BubbleDto>,
    first: Boolean,
    last: Boolean,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val stopped = seg.isStop || seg.activityType == "stationary"
    val tint = if (stopped) SankaColors.ActivityStationary else SankaColors.activityColor(seg.activityType)
    val rail = MaterialTheme.colorScheme.outline
    val wantsPlace = !isVehicle(seg.activityType) || stopped
    val label = if (wantsPlace) rememberPlaceLabel(seg.place, seg.centerLat, seg.centerLng, bubbles) else null
    // The activity being replayed lights up and scrolls into view.
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(active) { if (active) bringIntoView.bringIntoView() }
    val highlight by animateColorAsState(if (active) tint.copy(alpha = 0.14f) else Color.Transparent, label = "segHighlight")
    val outline by animateColorAsState(if (active) tint.copy(alpha = 0.55f) else Color.Transparent, label = "segOutline")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoView)
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(10.dp))
            .background(highlight)
            .border(1.5.dp, outline, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Box(Modifier.width(40.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val x = size.width / 2
                val top = if (first) size.height / 2 else 0f
                val bottom = if (last) size.height / 2 else size.height
                if (bottom > top) drawLine(rail, Offset(x, top), Offset(x, bottom), strokeWidth = 2.dp.toPx())
            }
            Box(
                Modifier.size(26.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(2.dp)
                    .background(tint.copy(alpha = 0.18f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (stopped) Icons.Rounded.PauseCircle else activityIcon(seg.activityType),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val speed = if (!stopped && isVehicle(seg.activityType) && seg.avgSpeedMps > 0.5) " · ${(seg.avgSpeedMps * 3.6).toInt()} km/h, max ${(seg.maxSpeedMps * 3.6).toInt()}" else ""
            Text(
                if (stopped) "Stopped · ${formatDuration(seg.durationSec)}"
                else "${activityLabel(seg.activityType)} · ${formatDistance(seg.distanceM)}$speed",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            label?.let { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        l.bubble?.let { bubbleIconVector(it.icon) } ?: placeKindIcon(l.kind),
                        contentDescription = null,
                        tint = if (l.bubble != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        segmentPlaceText(l, stopped),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (l.bubble != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Text(
            clock(seg.startedAt),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterVertically).padding(start = 6.dp)
        )
    }
}

@Composable
private fun StayCard(entry: TimelineEntryDto, bubbles: List<BubbleDto>, onFocus: () -> Unit, modifier: Modifier = Modifier) {
    val label = rememberPlaceLabel(entry.startPlace, entry.startLat, entry.startLng, bubbles)
    val inBubble = label?.bubble != null
    val tint = if (inBubble) MaterialTheme.colorScheme.primary else SankaColors.ActivityStationary
    Surface(
        onClick = onFocus,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).background(tint.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    label?.bubble?.let { bubbleIconVector(it.icon) } ?: placeKindIcon(label?.kind),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    label?.let { "At ${it.title}" } ?: "Stayed in one place",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (inBubble) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                label?.subtitle?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "${clock(entry.startedAt)} – ${if (entry.ongoing) "now" else clock(entry.endedAt)} · ${formatDuration(entry.durationSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
