package com.sanka.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sanka.app.R

data class SankaAccentPreset(val name: String, val hex: String)

/** 9 curated accent presets sized to fit a single non-scrolling row across all phone widths. */
val SANKA_ACCENT_PRESETS: List<SankaAccentPreset> = listOf(
    SankaAccentPreset("Blue", "#448AFF"),
    SankaAccentPreset("Cyan", "#0891B2"),
    SankaAccentPreset("Teal", "#0D9488"),
    SankaAccentPreset("Emerald", "#10B981"),
    SankaAccentPreset("Amber", "#F59E0B"),
    SankaAccentPreset("Orange", "#F97316"),
    SankaAccentPreset("Coral", "#F43F5E"),
    SankaAccentPreset("Red", "#EA4335"),
    SankaAccentPreset("Violet", "#7C3AED"),
)

object SankaColors {
    // Brand
    val DefaultAccent = Color(0xFF448AFF)
    val IndigoSecondary = Color(0xFF5C6BC0)
    val PhotoPinRed = Color(0xFFEA4335)

    // Exact Piks Palette: Gallery Daylight (Light)
    val CanvasLight = Color(0xFFF6F7F9)
    val SurfaceLight = Color(0xFFFFFFFF)
    val ElevatedLight = Color(0xFFEEF0F5)
    val BorderLight = Color(0xFF0F131A).copy(alpha = 0.10f)
    val TextPrimaryLight = Color(0xFF0F131A)
    val TextSecondaryLight = Color(0xFF525B6B)

    // Exact Piks Palette: One Dark Pro (Dark)
    val CanvasDark = Color(0xFF282C34)
    val SurfaceDark = Color(0xFF2C313A)
    val ChromeDark = Color(0xFF21252B)
    val ElevatedDark = Color(0xFF323842)
    val BorderDark = Color(0xFFABB2BF).copy(alpha = 0.20f)
    val TextPrimaryDark = Color(0xFFDCDFE4)
    val TextSecondaryDark = Color(0xFFABB2BF)

    // Semantic Activity Colors (Map Polylines, Timeline & Avatar Badges)
    val ActivityWalking = Color(0xFF10B981)
    val ActivityRunning = Color(0xFFF59E0B)
    val ActivityCycling = Color(0xFF06B6D4)
    val ActivityDriving = Color(0xFF6366F1)
    val ActivityTransit = Color(0xFF8B5CF6)
    val ActivityStationary = Color(0xFF7F848E)

    // Semantic Device / Battery Colors
    val BatteryHigh = Color(0xFF10B981)
    val BatteryMedium = Color(0xFFF59E0B)
    val BatteryLow = Color(0xFFE06C75)
    val ChargingBlue = Color(0xFF448AFF)
    val GhostViolet = Color(0xFF7C3AED)

    /**
     * The four activities the app shows: walk, run, drive (any vehicle, including bikes and
     * transit) and stop.
     */
    fun activityBucket(activityType: String): String = when (activityType.lowercase()) {
        "walking", "on_foot" -> "walking"
        "running" -> "running"
        "driving", "cycling", "transit", "in_vehicle", "automotive" -> "driving"
        else -> "stationary"
    }

    fun activityColor(activityType: String): Color = when (activityBucket(activityType)) {
        "walking" -> ActivityWalking
        "running" -> ActivityRunning
        "driving" -> ActivityDriving
        else -> ActivityStationary
    }

    fun activityHex(activityType: String): String = when (activityBucket(activityType)) {
        "walking" -> "#10B981"
        "running" -> "#F59E0B"
        "driving" -> "#6366F1"
        else -> "#7F848E"
    }

    fun batteryColor(level: Int): Color = when {
        level < 0 -> ActivityStationary
        level < 20 -> BatteryLow
        level < 50 -> BatteryMedium
        else -> BatteryHigh
    }

    fun parseHex(hex: String, fallback: Color = DefaultAccent): Color {
        return try {
            val clean = hex.removePrefix("#")
            val parsed = clean.toLong(16)
            when (clean.length) {
                6 -> Color((0xFF000000L or parsed).toInt())
                8 -> Color(parsed.toInt())
                else -> fallback
            }
        } catch (_: Throwable) {
            fallback
        }
    }
}

@OptIn(ExperimentalTextApi::class)
val OutfitFontFamily = FontFamily(
    Font(resId = R.font.outfit_variable, weight = FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(resId = R.font.outfit_variable, weight = FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(resId = R.font.outfit_variable, weight = FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(resId = R.font.outfit_variable, weight = FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

private val SankaTypography = Typography(
    headlineMedium = TextStyle(fontFamily = OutfitFontFamily, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = OutfitFontFamily, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
    titleMedium = TextStyle(fontFamily = OutfitFontFamily, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontFamily = OutfitFontFamily, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontFamily = OutfitFontFamily, fontSize = 13.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontFamily = OutfitFontFamily, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontFamily = OutfitFontFamily, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
)

// Exact Piks crisp radii
private val SankaShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(14.dp)
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Composable
fun SankaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentColorHex: String = "#448AFF",
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val accent = SankaColors.parseHex(accentColorHex, SankaColors.DefaultAccent)

    val scheme = if (useDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.20f),
            onPrimaryContainer = Color(0xFFBFDBFE),
            secondary = SankaColors.IndigoSecondary,
            onSecondary = Color.White,
            background = SankaColors.CanvasDark,
            onBackground = SankaColors.TextPrimaryDark,
            surface = SankaColors.SurfaceDark,
            onSurface = SankaColors.TextPrimaryDark,
            surfaceVariant = SankaColors.ElevatedDark,
            onSurfaceVariant = SankaColors.TextSecondaryDark,
            outline = SankaColors.BorderDark,
            error = Color(0xFFE06C75),
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.14f),
            onPrimaryContainer = accent,
            secondary = SankaColors.IndigoSecondary,
            onSecondary = Color.White,
            background = SankaColors.CanvasLight,
            onBackground = SankaColors.TextPrimaryLight,
            surface = SankaColors.SurfaceLight,
            onSurface = SankaColors.TextPrimaryLight,
            surfaceVariant = SankaColors.ElevatedLight,
            onSurfaceVariant = SankaColors.TextSecondaryLight,
            outline = SankaColors.BorderLight,
            error = Color(0xFFE11D48),
            onError = Color.White
        )
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = SankaTypography,
        shapes = SankaShapes,
        content = content
    )
}
