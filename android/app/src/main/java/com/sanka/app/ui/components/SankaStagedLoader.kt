package com.sanka.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay

/**
 * Three-stage loading progression shared across Android screens so no spinner hangs indefinitely:
 * - 0..8s: spinner
 * - ~8..15s: "Still trying…"
 * - ~15s+: error state with specific reason and a Retry button
 */
enum class SankaLoadingStage {
    SPINNER,
    STILL_TRYING,
    TIMED_OUT
}

fun resolveLoadingStage(
    elapsedSeconds: Int,
    stillTryingAfterSec: Int = 8,
    timeoutAfterSec: Int = 15
): SankaLoadingStage = when {
    elapsedSeconds >= timeoutAfterSec -> SankaLoadingStage.TIMED_OUT
    elapsedSeconds >= stillTryingAfterSec -> SankaLoadingStage.STILL_TRYING
    else -> SankaLoadingStage.SPINNER
}

/** Reason text shown when a member's phone doesn't respond to a location check-in request. */
fun memberNoCheckInReason(displayName: String, lastRecordedIso: String?): String {
    val first = displayName.trim().substringBefore(' ').ifBlank { displayName }
    val timeStr = formatShortLocalTime(lastRecordedIso)
    return if (timeStr.isNotBlank()) {
        "$first's phone hasn't checked in since $timeStr."
    } else {
        "$first's phone hasn't checked in yet."
    }
}

enum class SankaLoaderStyle { INLINE, CENTERED }

@Composable
fun SankaStagedLoader(
    modifier: Modifier = Modifier,
    label: String = "",
    stillTryingLabel: String = "Still trying…",
    timeoutReason: String = "This is taking longer than expected.",
    explicitError: String? = null,
    style: SankaLoaderStyle = SankaLoaderStyle.INLINE,
    stillTryingAfterSec: Int = 8,
    timeoutAfterSec: Int = 15,
    retryKey: Any = 0,
    onRetry: (() -> Unit)? = null
) {
    var elapsedSec by remember(retryKey) { mutableIntStateOf(0) }
    var attempt by remember(retryKey) { mutableIntStateOf(0) }

    LaunchedEffect(retryKey, attempt, explicitError) {
        if (!explicitError.isNullOrBlank()) return@LaunchedEffect
        elapsedSec = 0
        val limit = timeoutAfterSec.coerceAtLeast(1)
        for (sec in 1..limit) {
            delay(1_000L)
            elapsedSec = sec
        }
    }

    val stage = if (!explicitError.isNullOrBlank()) {
        SankaLoadingStage.TIMED_OUT
    } else {
        resolveLoadingStage(elapsedSec, stillTryingAfterSec, timeoutAfterSec)
    }
    val reason = explicitError?.takeIf { it.isNotBlank() } ?: timeoutReason

    when (style) {
        SankaLoaderStyle.INLINE -> {
            when (stage) {
                SankaLoadingStage.SPINNER -> {
                    Row(
                        modifier = modifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        if (label.isNotBlank()) {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                SankaLoadingStage.STILL_TRYING -> {
                    Row(
                        modifier = modifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            stillTryingLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                SankaLoadingStage.TIMED_OUT -> {
                    Row(
                        modifier = modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = SankaColors.BatteryMedium,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        if (onRetry != null) {
                            Surface(
                                onClick = {
                                    elapsedSec = 0
                                    attempt += 1
                                    onRetry()
                                },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    "Retry",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        SankaLoaderStyle.CENTERED -> {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (stage) {
                    SankaLoadingStage.SPINNER -> {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                        if (label.isNotBlank()) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    SankaLoadingStage.STILL_TRYING -> {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                        Text(
                            stillTryingLabel,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SankaLoadingStage.TIMED_OUT -> {
                        Icon(
                            Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = SankaColors.BatteryMedium,
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (onRetry != null) {
                            SankaSecondaryButton(
                                text = "Retry",
                                icon = Icons.Rounded.Refresh,
                                tint = MaterialTheme.colorScheme.primary,
                                onClick = {
                                    elapsedSec = 0
                                    attempt += 1
                                    onRetry()
                                },
                                modifier = Modifier.widthIn(min = 140.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Staged connection subtitle for Chat headers:
 * 0..8s "Connecting…", 8..15s "Still trying to connect…", 15s+ tappable "Offline · Tap to retry".
 */
@Composable
fun StagedConnectionSubtitle(onRetry: () -> Unit) {
    var elapsedSec by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        elapsedSec = 0
        for (sec in 1..15) {
            delay(1_000L)
            elapsedSec = sec
        }
    }

    when (resolveLoadingStage(elapsedSec)) {
        SankaLoadingStage.SPINNER -> {
            Text(
                "Connecting…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SankaLoadingStage.STILL_TRYING -> {
            Text(
                "Still trying to connect…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SankaLoadingStage.TIMED_OUT -> {
            Row(
                modifier = Modifier.clickable {
                    elapsedSec = 0
                    attempt += 1
                    onRetry()
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    Icons.Rounded.WifiOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    "Offline · Tap to retry",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
