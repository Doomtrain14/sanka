package com.sanka.app.ui.components

import com.sanka.app.data.model.GroupDto
import com.sanka.app.data.model.UserDto
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

/**
 * Single source of truth for effective sharing visibility vs. device GPS state.
 *
 * Hierarchy (highest priority first):
 * 1. Global Pause (indefinite or timed) — hides you in ALL groups, overriding per-group switches.
 * 2. This Phone's GPS ([trackingEnabled]) — controls whether this phone records/sends fixes.
 * 3. Per-group switches — control which specific groups see you while global sharing & GPS are on.
 */
sealed interface SharingEffectiveState {
    data object PausedIndefinitely : SharingEffectiveState
    data class PausedTemporarily(val until: Instant, val remainingSeconds: Int) : SharingEffectiveState
    data class GpsOff(val enabledGroups: Int, val totalGroups: Int) : SharingEffectiveState
    data class NoGroupsEnabled(val totalGroups: Int) : SharingEffectiveState
    data class SharingLive(val enabledGroups: Int, val totalGroups: Int) : SharingEffectiveState

    val isGloballyPaused: Boolean
        get() = this is PausedIndefinitely || this is PausedTemporarily

    val timedPauseUntil: Instant?
        get() = (this as? PausedTemporarily)?.until
}

object SharingStatusHelper {
    private val clockFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())

    fun resolve(
        user: UserDto?,
        trackingEnabled: Boolean,
        groups: List<GroupDto>,
        now: Instant = Instant.now()
    ): SharingEffectiveState {
        if (user != null) {
            if (!user.globalSharingEnabled) {
                return SharingEffectiveState.PausedIndefinitely
            }
            val until = user.sharingPausedUntil
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            if (until != null && until.isAfter(now)) {
                val diffMs = (until.toEpochMilli() - now.toEpochMilli()).coerceAtLeast(1L)
                val remaining = ceil(diffMs / 1000.0).toInt().coerceAtLeast(1)
                return SharingEffectiveState.PausedTemporarily(until, remaining)
            }
        }
        val enabledCount = groups.count { it.mySharingEnabled }
        if (!trackingEnabled) {
            return SharingEffectiveState.GpsOff(enabledCount, groups.size)
        }
        if (groups.isNotEmpty() && enabledCount == 0) {
            return SharingEffectiveState.NoGroupsEnabled(groups.size)
        }
        return SharingEffectiveState.SharingLive(enabledCount, groups.size)
    }

    /** Detailed live countdown for Me/Settings & Groups banner (e.g. "3h 59m", "58m 12s", "42s"). */
    fun detailedCountdown(remainingSeconds: Int): String {
        val secs = remainingSeconds.coerceAtLeast(0)
        val hours = secs / 3600
        val mins = (secs % 3600) / 60
        val remSecs = secs % 60
        return when {
            hours > 0 -> if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
            mins > 0 -> String.format(Locale.US, "%dm %02ds", mins, remSecs)
            else -> "${remSecs}s"
        }
    }

    /** Compact countdown for the Map status pill (e.g. "3h 59m", "58m", "<1m"). */
    fun compactCountdown(remainingSeconds: Int): String {
        val secs = remainingSeconds.coerceAtLeast(0)
        val hours = secs / 3600
        val mins = (secs % 3600) / 60
        return when {
            hours > 0 -> if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
            mins > 0 -> "${mins}m"
            else -> "<1m"
        }
    }

    fun shortTime(instant: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
        clockFormatter.withZone(zone).format(instant)

    fun mapPillTitle(state: SharingEffectiveState): String = when (state) {
        is SharingEffectiveState.PausedIndefinitely -> "Paused"
        is SharingEffectiveState.PausedTemporarily -> "Paused · ${compactCountdown(state.remainingSeconds)}"
        is SharingEffectiveState.GpsOff -> "GPS off"
        is SharingEffectiveState.NoGroupsEnabled -> "Not shared"
        is SharingEffectiveState.SharingLive -> "Sharing"
    }

    fun statusSummary(state: SharingEffectiveState, zone: ZoneId = ZoneId.systemDefault()): Pair<String, String> = when (state) {
        is SharingEffectiveState.PausedIndefinitely ->
            "Sharing paused in all groups" to "Global pause overrides every group switch until you resume."
        is SharingEffectiveState.PausedTemporarily ->
            "Paused · ${detailedCountdown(state.remainingSeconds)} left" to
                "Resumes automatically at ${shortTime(state.until, zone)}. Overrides all group switches."
        is SharingEffectiveState.GpsOff -> {
            val groupNote = if (state.totalGroups == 0) {
                "Turn on GPS on this phone when you're ready to share."
            } else {
                "Visibility is on for ${state.enabledGroups} of ${state.totalGroups} groups, but this phone's GPS is off so your pin won't update."
            }
            "This phone's GPS is off" to groupNote
        }
        is SharingEffectiveState.NoGroupsEnabled ->
            "Not visible to any group" to
                "GPS is on, but sharing is switched off in all ${state.totalGroups} ${if (state.totalGroups == 1) "group" else "groups"}. Enable a group in Groups."
        is SharingEffectiveState.SharingLive -> {
            if (state.totalGroups == 0) {
                "GPS active on this phone" to "Join or create a private group to start sharing your location."
            } else {
                "Sharing live to ${state.enabledGroups} of ${state.totalGroups} ${if (state.totalGroups == 1) "group" else "groups"}" to
                    "This phone's GPS is on and global visibility is active."
            }
        }
    }
}
