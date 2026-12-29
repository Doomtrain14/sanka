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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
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
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Directions
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Lock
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.roundToInt
import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.ActivitySegmentDto
import com.sanka.app.data.model.GroupMemberLiveDto
import com.sanka.app.data.model.MemberHistoryResponse
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.DrivingSummaryDto
import com.sanka.app.data.model.EncounterStatsDto
import com.sanka.app.data.model.PlaceDto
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
 * Picking a journey narrows the page to it, with a replay.
 */
@Composable
fun MemberPage(
    serverUrl: String,
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    selfTrackingEnabled: Boolean = true,
    selfPermissionDenied: Boolean = false,
    selfGloballyPaused: Boolean = false,
    myLocation: LiveLocationDto?,
    history: MemberHistoryResponse?,
    historyError: String?,
    checkingLocation: Boolean = false,
    locationCheckTimedOut: Boolean = false,
    onRetryLocationCheck: () -> Unit = {},
    onRetryHistory: () -> Unit = {},
    onFocusMember: () -> Unit,
    onFocusSegment: (ActivitySegmentDto) -> Unit,
    onClose: () -> Unit,
    bubbles: List<BubbleDto> = emptyList(),
    onFocusEntry: (TimelineEntryDto) -> Unit = {},
    selectedJourneyId: String? = null,
    onClearJourney: () -> Unit = {},
    replay: JourneyReplayController? = null,
    encounters: EncounterStatsDto? = null,
    eta: MemberEta? = null,
    onNeedEta: () -> Unit = {},
    isBillingEnforced: Boolean = false,
    hasPlusOrHigher: Boolean = true,
    hasFamilyPro: Boolean = true,
    canReplaySelectedJourney: Boolean = true,
    replayDaysLimit: Int = 30,
    canUseDrivingReports: Boolean = true,
    drivingSummary: DrivingSummaryDto? = null,
    onRequestUpgrade: (String, SankaPaidTier) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    listBottomPadding: Dp = 0.dp
) {
    val activeSegment by remember(replay) { derivedStateOf { replay?.activeSegment } }
    // Travel time follows both of you (about every 100 m moved).
    val hereKey = myLocation?.let { "%.3f,%.3f".format(java.util.Locale.US, it.latitude, it.longitude) }
    val thereKey = member.location?.let { "%.3f,%.3f".format(java.util.Locale.US, it.latitude, it.longitude) }
    LaunchedEffect(member.userId, hereKey, thereKey) { if (!isSelf) onNeedEta() }
    val journey = history?.timelineOrEmpty?.firstOrNull { it.isJourney && it.startedAt == selectedJourneyId }
    // Back (gesture or button) leaves the journey for the whole page, then closes the page.
    androidx.activity.compose.BackHandler {
        if (journey != null) onClearJourney() else onClose()
    }
    val bottom = listBottomPadding + 28.dp

    Box(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MemberPageHeader(
                serverUrl = serverUrl,
                member = member,
                isSelf = isSelf,
                selfTrackingEnabled = selfTrackingEnabled,
                selfPermissionDenied = selfPermissionDenied,
                selfGloballyPaused = selfGloballyPaused,
                bubbles = bubbles,
                journeyMode = journey != null,
                history = history,
                checkingLocation = checkingLocation,
                locationCheckTimedOut = locationCheckTimedOut,
                onRetryLocationCheck = onRetryLocationCheck,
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
                            if (replay != null && replay.track != null) {
                                item(key = "journey-replay") {
                                    if (canReplaySelectedJourney) {
                                        JourneyReplayCard(replay)
                                    } else {
                                        val isFriendLocked = !isSelf && !hasPlusOrHigher
                                        LockedJourneyReplayCard(
                                            tier = if (isFriendLocked) SankaPaidTier.PLUS else null,
                                            notice = if (isFriendLocked) {
                                                "Replay friends' journeys with Sanka Plus or Pro"
                                            } else {
                                                "Replay covers the last $replayDaysLimit days"
                                            },
                                            onUpgrade = if (isFriendLocked) {
                                                {
                                                    onRequestUpgrade(
                                                        "Unlock 30-day Route Replay for both you and your friends with Sanka Plus or Pro.",
                                                        SankaPaidTier.PLUS
                                                    )
                                                }
                                            } else null
                                        )
                                    }
                                }
                            }
                        } else {
                            item(key = "overview") { MemberOverview(member, isSelf, myLocation, history, eta, encounters) }
                            item(key = "driving-report") {
                                val firstName = member.displayName.trim().substringBefore(' ').ifBlank { member.displayName }
                                DrivingReportCard(
                                    firstName = firstName,
                                    canUseDrivingReports = canUseDrivingReports,
                                    summary = drivingSummary,
                                    onUpgrade = {
                                        onRequestUpgrade(
                                            "Driving Reports, safety scores, and High-Speed alerts are included with Sanka Pro.",
                                            SankaPaidTier.PRO
                                        )
                                    }
                                )
                            }
                            if (isBillingEnforced && !hasFamilyPro) {
                                item(key = "history-tier-banner") {
                                    val firstName = member.displayName.trim().substringBefore(' ').ifBlank { member.displayName }
                                    HistoryTierBanner(
                                        isSelf = isSelf,
                                        firstName = firstName,
                                        hasPlusOrHigher = hasPlusOrHigher,
                                        onUpgrade = onRequestUpgrade
                                    )
                                }
                            }
                            item(key = "journeys-title") { JourneysTitle(history, member.userId, onRetryHistory) }
                        }
                    }
                )
            } else {
                val firstName = member.displayName.trim().substringBefore(' ').ifBlank { member.displayName }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = bottom),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "overview") { MemberOverview(member, isSelf, myLocation, history, eta, encounters) }
                    item(key = "status") {
                        when {
                            historyError != null -> SankaStagedLoader(
                                explicitError = historyError,
                                style = SankaLoaderStyle.INLINE,
                                onRetry = if (member.sharingVisible) onRetryHistory else null,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                            history == null -> SankaStagedLoader(
                                label = "Loading journeys…",
                                stillTryingLabel = "Still trying…",
                                timeoutReason = "Couldn't load $firstName's journeys right now.",
                                style = SankaLoaderStyle.INLINE,
                                retryKey = member.userId,
                                onRetry = onRetryHistory,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                JourneysTitle(history, member.userId, onRetryHistory)
                                PageNotice(
                                    if (history.coveredDays > 0) "Nothing recorded in the last ${daysLabel(history.coveredDays)}." else "Nothing recorded yet."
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
private fun MemberPageHeader(
    serverUrl: String,
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    selfTrackingEnabled: Boolean,
    selfPermissionDenied: Boolean,
    selfGloballyPaused: Boolean,
    bubbles: List<BubbleDto>,
    journeyMode: Boolean,
    history: MemberHistoryResponse?,
    checkingLocation: Boolean,
    locationCheckTimedOut: Boolean,
    onRetryLocationCheck: () -> Unit,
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    if (isSelf) "${member.displayName} (You)" else member.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                AppVersionPill(member.resolvedAppVersion)
            }
            if (journeyMode) {
                Text(
                    "Journey · back to ${if (isSelf) "your page" else member.displayName.substringBefore(' ')}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                com.sanka.app.ui.maphub.MemberActivityPlace(
                    member = member,
                    bubbles = bubbles,
                    isSelf = isSelf,
                    selfTrackingEnabled = selfTrackingEnabled,
                    selfPermissionDenied = selfPermissionDenied,
                    selfGloballyPaused = selfGloballyPaused
                )
                if (member.sharingVisible && loc != null) {
                    val since = if (moving) null else stillSince(history, System.currentTimeMillis())
                    val line = when {
                        moving -> "${(loc.speedMps * 3.6).roundToInt()} km/h"
                        since != null -> sinceLabel(since, LocalDate.now(), ZoneId.systemDefault())
                        else -> null
                    }
                    if (line != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (moving) Icons.Rounded.Speed else Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = SankaColors.activityColor(loc.activityType),
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                if (member.sharingVisible && (checkingLocation || locationCheckTimedOut)) {
                    val reason = memberNoCheckInReason(member.displayName, loc?.recordedAt)
                    SankaStagedLoader(
                        label = "Checking for an update…",
                        stillTryingLabel = "Still trying…",
                        timeoutReason = reason,
                        explicitError = if (locationCheckTimedOut) reason else null,
                        style = SankaLoaderStyle.INLINE,
                        retryKey = "${member.userId}-$locationCheckTimedOut",
                        onRetry = onRetryLocationCheck
                    )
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

private data class StatCellSpec(
    val icon: ImageVector,
    val value: String,
    val caption: String,
    val tint: Color,
    val valueLines: Int = 1,
    val captionIcon: ImageVector? = null,
    val onClick: (() -> Unit)? = null
)

private val WifiBlue = Color(0xFF3B82F6)
private val CellTeal = Color(0xFF14B8A6)
private val PhoneViolet = Color(0xFF8B5CF6)
private val AccuracyCyan = Color(0xFF06B6D4)

/** Battery, connection, phone, last update and distance (or accuracy) in one colored row, then the numbers. */
@Composable
private fun MemberOverview(
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    myLocation: LiveLocationDto?,
    history: MemberHistoryResponse?,
    eta: MemberEta?,
    encounters: EncounterStatsDto?
) {
    var directions by remember { mutableStateOf(false) }
    val firstName = member.displayName.substringBefore(' ')
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!member.sharingVisible) {
            PageNotice("${if (isSelf) "You have" else "$firstName has"} paused location sharing.", icon = Icons.Rounded.VisibilityOff, tint = SankaColors.GhostViolet)
        } else {
            val cells = memberStatCells(member, isSelf, myLocation, eta) { directions = true }
            val largeFont = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.25f
            if (cells.isNotEmpty()) {
                if (largeFont) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        cells.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { StatCell(it, Modifier.weight(1f).fillMaxHeight()) }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        cells.forEach { StatCell(it, Modifier.weight(1f).fillMaxHeight()) }
                    }
                }
            }
        }
        history?.let { PeriodStatsCard(it) }
        if (!isSelf && member.sharingVisible) encounters?.let { EncountersCard(it, firstName) }
    }
    val loc = member.location
    if (directions && loc != null) {
        val distance = myLocation?.let { formatDistance(com.sanka.app.ui.maphub.distanceMeters(it.latitude, it.longitude, loc.latitude, loc.longitude)) }
        DirectionsDialog(
            name = firstName,
            lat = loc.latitude,
            lng = loc.longitude,
            summary = listOfNotNull(distance?.let { "$it away" }, eta?.label?.let { "about ${it.removePrefix("~")}" }).joinToString(" · "),
            walking = eta?.walking == true,
            onDismiss = { directions = false }
        )
    }
}

/** Opens Google Maps or Waze with directions to where someone is. */
@Composable
private fun DirectionsDialog(name: String, lat: Double, lng: Double, summary: String, walking: Boolean, onDismiss: () -> Unit) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    fun open(url: String) {
        runCatching { uri.openUri(url) }
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Directions to $name", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (summary.isNotBlank()) Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                NavAppButton(Icons.Rounded.Map, GoogleGreen, "Google Maps", "Route with live traffic") { open(TravelTime.googleMapsUrl(lat, lng, walking)) }
                NavAppButton(Icons.Rounded.Navigation, WazeBlue, "Waze", "Start driving there now") { open(TravelTime.wazeUrl(lat, lng)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private val GoogleGreen = Color(0xFF34A853)
private val WazeBlue = Color(0xFF33CCFF)

@Composable
private fun NavAppButton(icon: ImageVector, tint: Color, title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

private val HangoutPink = Color(0xFFEC4899)
private val NearMissAmber = Color(0xFFF59E0B)

/** How often you and they were together, and how often you nearly were. */
@Composable
private fun EncountersCard(stats: EncounterStatsDto, firstName: String) {
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("You & $firstName", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (stats.days > 0) Text("last ${daysLabel(stats.days)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EncounterTile(
                    Icons.Rounded.Groups, HangoutPink, stats.togetherCount,
                    if (stats.togetherCount == 1) "Hangout" else "Hangouts",
                    if (stats.togetherSec > 0) "${formatDuration(stats.togetherSec)} together" else "None yet",
                    Modifier.weight(1f).fillMaxHeight()
                )
                EncounterTile(
                    Icons.Rounded.TrackChanges, NearMissAmber, stats.nearMissCount,
                    if (stats.nearMissCount == 1) "Near miss" else "Near misses",
                    stats.lastNearMiss?.let { "last ${encounterWhen(it.startedAt, today, zone)}" } ?: "None yet",
                    Modifier.weight(1f).fillMaxHeight()
                )
            }
            stats.lastTogether?.let { e ->
                EncounterLine(
                    Icons.Rounded.Groups, HangoutPink, "Last hangout",
                    listOfNotNull(encounterPlaceName(e.place), encounterWhen(e.startedAt, today, zone), formatDuration(e.durationSec)).joinToString(" · ")
                )
            }
            stats.lastNearMiss?.let { e ->
                val place = encounterPlaceName(e.place)
                val what = if (e.minutesApart > 0) "Missed by ${e.minutesApart} min" + (place?.let { " at $it" } ?: "")
                else "${e.distanceM} m apart" + (place?.let { " near $it" } ?: "")
                EncounterLine(Icons.Rounded.TrackChanges, NearMissAmber, "Last near miss", "$what · ${encounterWhen(e.startedAt, today, zone)}")
            }
        }
    }
}

@Composable
private fun EncounterTile(icon: ImageVector, tint: Color, count: Int, label: String, detail: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(14.dp), color = tint.copy(alpha = 0.11f), border = BorderStroke(1.dp, tint.copy(alpha = 0.22f))) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).background(tint.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$count", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(5.dp))
                    Text(label, fontSize = 12.sp, color = tint, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))
                }
                Text(detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun EncounterLine(icon: ImageVector, tint: Color, label: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(label) }
                append("  ")
                append(text)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun encounterPlaceName(place: PlaceDto?): String? =
    listOf(place?.name, place?.area, place?.city).firstOrNull { !it.isNullOrBlank() }

/** "today 3:10 PM", "yesterday", "Sat", then "Dec 3". */
internal fun encounterWhen(iso: String, today: LocalDate, zone: ZoneId): String {
    val at = runCatching { Instant.parse(iso).atZone(zone) }.getOrNull() ?: return ""
    val day = at.toLocalDate()
    return when {
        day == today -> "today ${timeFmt.withZone(zone).format(at)}"
        day == today.minusDays(1) -> "yesterday"
        day.isAfter(today.minusDays(7)) -> DateTimeFormatter.ofPattern("EEE").format(at)
        else -> DateTimeFormatter.ofPattern("MMM d").format(at)
    }
}

private fun memberStatCells(
    member: GroupMemberLiveDto,
    isSelf: Boolean,
    myLocation: LiveLocationDto?,
    eta: MemberEta?,
    onDirections: () -> Unit
): List<StatCellSpec> = buildList {
    val d = member.device
    if (d != null && d.batteryLevel >= 0) {
        val icon = when {
            d.isCharging -> Icons.Rounded.BatteryChargingFull
            d.batteryLevel >= 75 -> Icons.Rounded.BatteryFull
            d.batteryLevel >= 25 -> Icons.Rounded.Battery4Bar
            else -> Icons.Rounded.Battery0Bar
        }
        val caption = when {
            d.isCharging -> "Charging"
            d.lowPowerMode -> "Low power"
            else -> "Battery"
        }
        add(StatCellSpec(icon, "${d.batteryLevel}%", caption, if (d.isCharging) SankaColors.ChargingBlue else SankaColors.batteryColor(d.batteryLevel)))
    }
    if (d != null) {
        com.sanka.app.ui.maphub.networkVisual(d.networkType)?.let { net ->
            val type = d.networkType.lowercase()
            val (tint, caption) = when {
                type == "wifi" -> WifiBlue to "Network"
                type.startsWith("cellular") -> CellTeal to "Mobile"
                else -> SankaColors.ActivityStationary to "Network"
            }
            add(StatCellSpec(net.icon, net.label, caption, tint))
        }
        val model = shortenDeviceModel(d.deviceModel)
        if (model.isNotBlank()) {
            val ios = d.osName.contains("ios", ignoreCase = true)
            val os = listOf(d.osName, d.osVersion.substringBefore('.')).filter { it.isNotBlank() }.joinToString(" ")
            add(StatCellSpec(if (ios) Icons.Rounded.PhoneIphone else Icons.Rounded.PhoneAndroid, model, os.ifBlank { "Phone" }, PhoneViolet, valueLines = 2))
        }
    }
    val updatedIso = member.location?.recordedAt ?: d?.updatedAt
    val ageSec = updatedIso?.let { iso -> runCatching { (System.currentTimeMillis() - Instant.parse(iso).toEpochMilli()) / 1000 }.getOrNull() }
    if (ageSec != null) {
        val tint = when {
            ageSec < 5 * 60 -> SankaColors.BatteryHigh
            ageSec < 60 * 60 -> SankaColors.BatteryMedium
            else -> SankaColors.BatteryLow
        }
        val value = formatRelativeTime(updatedIso)
        add(StatCellSpec(Icons.Rounded.Schedule, value, "Updated", tint))
    }
    member.location?.let { l ->
        if (!isSelf && myLocation != null) {
            val dist = com.sanka.app.ui.maphub.distanceMeters(myLocation.latitude, myLocation.longitude, l.latitude, l.longitude)
            // Tapping it offers directions there.
            add(
                StatCellSpec(
                    Icons.Rounded.Directions,
                    formatDistance(dist),
                    eta?.let { (if (it.estimated) "~" else "") + TravelTime.label(it.seconds) } ?: "From you",
                    SankaColors.ActivityDriving,
                    captionIcon = eta?.let { if (it.walking) Icons.AutoMirrored.Rounded.DirectionsWalk else Icons.Rounded.DirectionsCar },
                    onClick = onDirections
                )
            )
        } else if (l.accuracyM > 0) {
            add(StatCellSpec(Icons.Rounded.GpsFixed, "±${l.accuracyM.roundToInt()} m", "Accuracy", AccuracyCyan))
        }
    }
}

@Composable
private fun StatCell(spec: StatCellSpec, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    val fill = spec.tint.copy(alpha = 0.11f)
    val border = BorderStroke(1.dp, spec.tint.copy(alpha = 0.22f))
    if (spec.onClick != null) {
        Surface(onClick = spec.onClick, modifier = modifier, shape = shape, color = fill, border = border) { StatCellContent(spec) }
    } else {
        Surface(modifier = modifier, shape = shape, color = fill, border = border) { StatCellContent(spec) }
    }
}

@Composable
private fun StatCellContent(spec: StatCellSpec) {
    Column(
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(spec.icon, contentDescription = null, tint = spec.tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(5.dp))
        Box(Modifier.weight(1f, fill = false), contentAlignment = Alignment.Center) {
            Text(
                spec.value,
                style = MaterialTheme.typography.labelLarge,
                fontSize = if (spec.valueLines > 1) 11.5.sp else 13.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = spec.valueLines,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            spec.captionIcon?.let {
                Icon(it, contentDescription = null, tint = spec.tint, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(2.dp))
            }
            Text(
                spec.caption,
                style = MaterialTheme.typography.labelSmall,
                color = spec.tint,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Today's and the whole period's distances and stops, as one small table. */
@Composable
private fun PeriodStatsCard(history: MemberHistoryResponse) {
    val today = remember(history) { dayTotals(history.segments, LocalDate.now(), ZoneId.systemDefault()) }
    val s = history.summary
    val rows = buildList {
        add("Today" to today)
        if (history.coveredDays > 1) {
            add(
                "Last ${daysLabel(history.coveredDays)}" to DayTotals(
                    s.walkingDistanceM + s.runningDistanceM,
                    s.drivingDistanceM + s.cyclingDistanceM + s.transitDistanceM,
                    s.stopCount
                )
            )
        }
    }
    val columns = listOf(
        Triple(Icons.AutoMirrored.Rounded.DirectionsWalk, "On foot", SankaColors.ActivityWalking),
        Triple(Icons.Rounded.DirectionsCar, "Driving", SankaColors.ActivityDriving),
        Triple(Icons.Rounded.Place, "Stops", SankaColors.ActivityRunning)
    )
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = primary.copy(alpha = 0.06f).compositeOver(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        border = BorderStroke(1.dp, primary.copy(alpha = 0.22f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1.25f))
                columns.forEach { (icon, label, tint) ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(20.dp).background(tint.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(label, fontSize = 11.sp, color = tint, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
            rows.forEachIndexed { i, (label, totals) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1.25f)
                    )
                    listOf(formatDistance(totals.onFootM), formatDistance(totals.drivingM), "${totals.stops}").forEach { value ->
                        Text(
                            value,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JourneysTitle(
    history: MemberHistoryResponse,
    memberId: String,
    onRetryPlaces: () -> Unit
) {
    val journeys = history.timelineOrEmpty.count { it.isJourney }
    val stays = history.timelineOrEmpty.size - journeys
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Journeys", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (history.placesPending) {
                SankaStagedLoader(
                    label = "Finding places…",
                    stillTryingLabel = "Still looking up places…",
                    timeoutReason = "Couldn't load place names yet.",
                    style = SankaLoaderStyle.INLINE,
                    retryKey = "$memberId-places",
                    onRetry = onRetryPlaces
                )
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

/** "Since 2:58 PM" today; "Since yesterday 2:58 PM", "Since Mon 2:58 PM", then "Since Dec 3". */
internal fun sinceLabel(iso: String, today: LocalDate, zone: ZoneId): String {
    val at = runCatching { Instant.parse(iso).atZone(zone) }.getOrNull() ?: return "Here now"
    val clock = timeFmt.withZone(zone).format(at)
    val day = at.toLocalDate()
    return when {
        day == today -> "Since $clock"
        day == today.minusDays(1) -> "Since yesterday $clock"
        day.isAfter(today.minusDays(7)) -> "Since ${DateTimeFormatter.ofPattern("EEE").format(at)} $clock"
        else -> "Since ${DateTimeFormatter.ofPattern("MMM d").format(at)}"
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
internal fun LockedJourneyReplayCard(
    tier: SankaPaidTier?,
    notice: String,
    onUpgrade: (() -> Unit)?
) {
    val tint = tier?.tint ?: MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        onClick = { onUpgrade?.invoke() },
        enabled = onUpgrade != null,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(tint),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (tier != null) Icons.Rounded.Lock else Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Route Replay", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (tier != null) SankaPaidBadge(tier, compact = true)
                }
                Text(notice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onUpgrade != null) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = tint)
            }
        }
    }
}

@Composable
private fun HistoryTierBanner(
    isSelf: Boolean,
    firstName: String,
    hasPlusOrHigher: Boolean,
    onUpgrade: (String, SankaPaidTier) -> Unit
) {
    val tier = if (hasPlusOrHigher) SankaPaidTier.PRO else SankaPaidTier.PLUS
    val headline = if (!hasPlusOrHigher) {
        if (isSelf) "Showing last 2 days of your history" else "Showing last 24 hours of $firstName's history"
    } else {
        "Showing last 30 days of history"
    }
    val detail = if (!hasPlusOrHigher) {
        "Upgrade to Sanka Plus (30 days) or Sanka Pro (90 days)."
    } else {
        "Upgrade to Sanka Pro for 90-day history & Family coverage."
    }
    Surface(
        onClick = { onUpgrade("$headline. $detail", tier) },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tier.tint.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tier.tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.History, contentDescription = null, tint = tier.tint, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(headline, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    SankaPaidBadge(tier, compact = true)
                }
                Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = tier.tint)
        }
    }
}

@Composable
private fun DrivingReportCard(
    firstName: String,
    canUseDrivingReports: Boolean,
    summary: DrivingSummaryDto?,
    onUpgrade: () -> Unit
) {
    if (!canUseDrivingReports) {
        Surface(
            onClick = onUpgrade,
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, SankaPaidTier.PRO.tint.copy(alpha = 0.28f))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(SankaPaidTier.PRO.tint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = SankaPaidTier.PRO.tint, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Driving Report & Safety Score", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        SankaPaidBadge(SankaPaidTier.PRO, compact = true)
                    }
                    Text(
                        "See top speed, harsh braking, and speeding alerts for $firstName.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = SankaPaidTier.PRO.tint)
            }
        }
    } else if (summary != null && summary.tripCount > 0) {
        val scoreTint = when {
            summary.score >= 85 -> SankaColors.ActivityWalking
            summary.score >= 70 -> SankaColors.BatteryMedium
            else -> MaterialTheme.colorScheme.error
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = scoreTint, modifier = Modifier.size(16.dp))
                        Text("Driving Report (${summary.days}d)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Surface(shape = CircleShape, color = scoreTint) {
                        Text(
                            "Score ${summary.score}/100",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DrivingStatBox("Drives", "${summary.tripCount}", Modifier.weight(1f))
                    DrivingStatBox("Top Speed", "${summary.topSpeedKmh.toInt()} km/h", Modifier.weight(1f))
                    val distText = if (summary.totalDistanceM >= 1000.0) {
                        String.format(java.util.Locale.US, "%.1f km", summary.totalDistanceM / 1000.0)
                    } else "${summary.totalDistanceM.toInt()} m"
                    DrivingStatBox("Distance", distText, Modifier.weight(1f))
                }
                Text(
                    if (summary.highSpeedEvents > 0 || summary.hardBrakeEvents > 0 || summary.hardAccelEvents > 0) {
                        "${summary.highSpeedEvents} speeding • ${summary.hardBrakeEvents} hard brakes • ${summary.hardAccelEvents} rapid accels"
                    } else {
                        "Smooth driving — no speeding or harsh braking detected."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (summary.highSpeedEvents == 0 && summary.hardBrakeEvents == 0 && summary.hardAccelEvents == 0) {
                        SankaColors.ActivityWalking
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@Composable
private fun DrivingStatBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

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
            // Appears whenever manual zoom/scroll cancelled auto-follow; pressing it re-centers at 200 m radius and resumes following.
            AnimatedVisibility(visible = replay.active && !replay.follow, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                Box(
                    Modifier
                        .padding(start = 6.dp)
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .clickable { replay.enableFollow() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.CenterFocusStrong,
                        contentDescription = "Activate auto-follow",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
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