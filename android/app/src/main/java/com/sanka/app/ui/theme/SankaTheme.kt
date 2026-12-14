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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object SankaColors {
    // Brand
    val TealPrimaryLight = Color(0xFF0D9488)
    val TealPrimaryDark = Color(0xFF2DD4BF)
    val IndigoSecondaryLight = Color(0xFF4F46E5)
    val IndigoSecondaryDark = Color(0xFF818CF8)

    // Surfaces (Fiord-harmonized layered twilight slate in dark mode — never pitch-black or flat)
    val CanvasLight = Color(0xFFF1F5FA)
    val SurfaceLight = Color(0xFFFFFFFF)
    val ElevatedLight = Color(0xFFE9EFF6)
    val BorderLight = Color(0xFFDADFE8)
    val TextPrimaryLight = Color(0xFF0F172A)
    val TextSecondaryLight = Color(0xFF475569)

    val CanvasDark = Color(0xFF192337)
    val SurfaceDark = Color(0xFF24324D)
    val ElevatedDark = Color(0xFF304162)
    val BorderDark = Color(0xFF42567A)
    val TextPrimaryDark = Color(0xFFF8FAFC)
    val TextSecondaryDark = Color(0xFFCBD5E1)

    // Semantic Activity Colors (Map Polylines, Timeline & Avatar Badges)
    val ActivityWalking = Color(0xFF10B981)
    val ActivityRunning = Color(0xFFF59E0B)
    val ActivityCycling = Color(0xFF06B6D4)
    val ActivityDriving = Color(0xFF6366F1)
    val ActivityTransit = Color(0xFF8B5CF6)
    val ActivityStationary = Color(0xFF64748B)

    // Semantic Device / Battery Colors
    val BatteryHigh = Color(0xFF10B981)
    val BatteryMedium = Color(0xFFF59E0B)
    val BatteryLow = Color(0xFFF43F5E)
    val ChargingBlue = Color(0xFF38BDF8)
    val GhostViolet = Color(0xFF8B5CF6)

    fun activityColor(activityType: String): Color = when (activityType.lowercase()) {
        "walking" -> ActivityWalking
        "running" -> ActivityRunning
        "cycling" -> ActivityCycling
        "driving" -> ActivityDriving
        "transit" -> ActivityTransit
        else -> ActivityStationary
    }

    fun activityHex(activityType: String): String = when (activityType.lowercase()) {
        "walking" -> "#10B981"
        "running" -> "#F59E0B"
        "cycling" -> "#06B6D4"
        "driving" -> "#6366F1"
        "transit" -> "#8B5CF6"
        else -> "#64748B"
    }

    fun batteryColor(level: Int): Color = when {
        level < 0 -> ActivityStationary
        level < 20 -> BatteryLow
        level < 50 -> BatteryMedium
        else -> BatteryHigh
    }

    fun parseHex(hex: String, fallback: Color = TealPrimaryLight): Color {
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

private val LightScheme = lightColorScheme(
    primary = SankaColors.TealPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF115E59),
    secondary = SankaColors.IndigoSecondaryLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E7FF),
    onSecondaryContainer = Color(0xFF312E81),
    background = SankaColors.CanvasLight,
    onBackground = SankaColors.TextPrimaryLight,
    surface = SankaColors.SurfaceLight,
    onSurface = SankaColors.TextPrimaryLight,
    surfaceVariant = SankaColors.ElevatedLight,
    onSurfaceVariant = SankaColors.TextSecondaryLight,
    outline = SankaColors.BorderLight,
    error = SankaColors.BatteryLow,
    onError = Color.White
)

private val DarkScheme = darkColorScheme(
    primary = SankaColors.TealPrimaryDark,
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF134E4A),
    onPrimaryContainer = Color(0xFF99F6E4),
    secondary = SankaColors.IndigoSecondaryDark,
    onSecondary = Color(0xFF1E1B4B),
    secondaryContainer = Color(0xFF312E81),
    onSecondaryContainer = Color(0xFFE0E7FF),
    background = SankaColors.CanvasDark,
    onBackground = SankaColors.TextPrimaryDark,
    surface = SankaColors.SurfaceDark,
    onSurface = SankaColors.TextPrimaryDark,
    surfaceVariant = SankaColors.ElevatedDark,
    onSurfaceVariant = SankaColors.TextSecondaryDark,
    outline = SankaColors.BorderDark,
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519)
)

private val SankaTypography = Typography(
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
)

private val SankaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Composable
fun SankaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkScheme else LightScheme,
        typography = SankaTypography,
        shapes = SankaShapes,
        content = content
    )
}
