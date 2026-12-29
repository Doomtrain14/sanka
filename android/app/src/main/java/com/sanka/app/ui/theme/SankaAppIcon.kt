package com.sanka.app.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sanka.app.R

/**
 * Controls whether the app icon follows system light/dark mode or forces Light / Dark styling.
 */
enum class SankaAppIconAppearance(
    val id: String,
    val displayName: String,
    val aliasSuffix: String
) {
    AUTO("auto", "Auto", ""),
    LIGHT("light", "Light", "Light"),
    DARK("dark", "Dark", "Dark");

    fun resolvedDark(systemDark: Boolean): Boolean = when (this) {
        AUTO -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromId(raw: String?): SankaAppIconAppearance =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

/**
 * Selectable Sanka app icon background themes. Default is [CORAL].
 * Each preset renders the Two-Toned + Framed Pin Ring mark in pure white on light mode
 * and deep obsidian (#0F172A) on dark mode (including Android night adaptive icons).
 */
enum class SankaAppIconPreset(
    val id: String,
    val displayName: String,
    val aliasSimpleName: String,
    val lightStartHex: String,
    val lightEndHex: String,
    val darkStartHex: String,
    val darkEndHex: String
) {
    CORAL("coral", "Coral", "LauncherCoral", "#FF735D", "#C91E48", "#FF7D69", "#DC2F4A"),
    GREEN("green", "Green", "LauncherGreen", "#3AE874", "#16A34A", "#3AE874", "#16A34A"),
    EMERALD("emerald", "Emerald", "LauncherEmerald", "#10B981", "#047857", "#34D399", "#059669"),
    TEAL("teal", "Teal", "LauncherTeal", "#14B8A6", "#0F766E", "#2DD4BF", "#0D9488"),
    PURPLE("purple", "Purple", "LauncherPurple", "#8B6CF6", "#665CAC", "#A78BFA", "#7C3AED"),
    BLUE("blue", "Blue", "LauncherBlue", "#448AFF", "#2563EB", "#60A5FA", "#3B82F6"),
    AMBER("amber", "Amber", "LauncherAmber", "#F59E0B", "#EA580C", "#FBBF24", "#F59E0B"),
    SLATE("slate", "Obsidian", "LauncherSlate", "#334155", "#0F172A", "#CBD5E1", "#94A3B8");

    fun aliasNameFor(appearance: SankaAppIconAppearance): String = "$aliasSimpleName${appearance.aliasSuffix}"

    fun startColor(darkTheme: Boolean): Color = SankaColors.parseHex(if (darkTheme) darkStartHex else lightStartHex)
    fun endColor(darkTheme: Boolean): Color = SankaColors.parseHex(if (darkTheme) darkEndHex else lightEndHex)

    companion object {
        fun fromId(raw: String?): SankaAppIconPreset =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: CORAL
    }
}

object SankaAppIconManager {
    private const val MANIFEST_NAMESPACE = "com.sanka.app"

    /**
     * Switches the active Android launcher `<activity-alias>` without disabling `MainActivity`.
     * Enables the target alias first so the home screen always has an active entry.
     */
    fun applyLauncherIcon(
        context: Context,
        preset: SankaAppIconPreset,
        appearance: SankaAppIconAppearance = SankaAppIconAppearance.AUTO
    ): Boolean = runCatching {
        val pm = context.packageManager
        val pkg = context.packageName
        val targetAlias = preset.aliasNameFor(appearance)
        val target = ComponentName(pkg, "$MANIFEST_NAMESPACE.$targetAlias")
        pm.setComponentEnabledSetting(
            target,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        for (p in SankaAppIconPreset.entries) {
            for (mode in SankaAppIconAppearance.entries) {
                val alias = p.aliasNameFor(mode)
                if (alias == targetAlias) continue
                val comp = ComponentName(pkg, "$MANIFEST_NAMESPACE.$alias")
                pm.setComponentEnabledSetting(
                    comp,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
        true
    }.getOrDefault(false)
}

/**
 * Renders the Two-Toned + Framed Pin Ring Sanka app icon using the user's chosen background color,
 * automatically switching the white mark to the dark obsidian mark in dark mode.
 */
@Composable
fun SankaAppIconBadge(
    preset: SankaAppIconPreset,
    darkTheme: Boolean,
    size: Dp = 56.dp,
    cornerRadius: Dp = size * 0.225f,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(cornerRadius)
    val start = preset.startColor(darkTheme)
    val end = preset.endColor(darkTheme)
    val markRes = if (darkTheme) R.drawable.sanka_logo_dark else R.drawable.sanka_logo_white

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(start, end),
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                )
            )
            .border(0.75.dp, Color.White.copy(alpha = if (darkTheme) 0.14f else 0.18f), shape),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(markRes),
            contentDescription = "Sanka App Icon",
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(size * 0.78f)
        )
    }
}
