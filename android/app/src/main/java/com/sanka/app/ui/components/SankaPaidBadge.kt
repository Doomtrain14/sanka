package com.sanka.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanka.app.BuildConfig
import com.sanka.app.ui.theme.SankaAppIconPreset

/**
 * Centralized feature flags for easily toggling consumer vs. self-hosted app capabilities.
 * Set Gradle property or env `SANKA_ALLOW_SELF_HOSTED=true` to re-enable custom server URLs.
 */
object SankaFeatureFlags {
    val allowSelfHostedServer: Boolean get() = BuildConfig.ALLOW_SELF_HOSTED
}

enum class SankaPaidTier(val label: String, val displayName: String, val tint: Color) {
    PLUS("PLUS", "Sanka Plus", Color(0xFF4F46E5)),
    PRO("PRO", "Sanka Pro", Color(0xFFEA580C))
}

val SankaAppIconPreset.isFreeIcon: Boolean
    get() = this == SankaAppIconPreset.CORAL || this == SankaAppIconPreset.GREEN

/** Compact pill indicator placed on paid/capped buttons & settings rows. */
@Composable
fun SankaPaidBadge(
    tier: SankaPaidTier,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val gradient = if (tier == SankaPaidTier.PRO) {
        listOf(Color(0xFFFF735D), Color(0xFFC91E48))
    } else {
        listOf(Color(0xFF6366F1), Color(0xFF4338CA))
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Brush.linearGradient(gradient))
            .padding(
                horizontal = if (compact) 5.dp else 7.dp,
                vertical = if (compact) 2.dp else 3.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp)
    ) {
        Icon(
            imageVector = if (tier == SankaPaidTier.PRO) Icons.Rounded.WorkspacePremium else Icons.Rounded.AutoAwesome,
            contentDescription = "${tier.displayName} feature",
            tint = Color.White,
            modifier = Modifier.size(if (compact) 11.dp else 13.dp)
        )
        Text(
            text = tier.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1
        )
    }
}
