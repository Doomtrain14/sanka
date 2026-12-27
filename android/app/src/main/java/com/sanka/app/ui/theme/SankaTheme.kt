package com.sanka.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import com.sanka.app.ui.components.LocalLiquidGlassEnabled
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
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

// Every style is Outfit, sized like the iOS app (styles left out would fall back to Roboto).
private fun outfit(size: Float, line: Float, weight: FontWeight, tracking: Float = 0f) = TextStyle(
    fontFamily = OutfitFontFamily,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp
)

private val SankaTypography = Typography(
    displayLarge = outfit(44f, 52f, FontWeight.Bold, -0.8f),
    displayMedium = outfit(36f, 44f, FontWeight.Bold, -0.6f),
    displaySmall = outfit(30f, 38f, FontWeight.Bold, -0.5f),
    headlineLarge = outfit(28f, 34f, FontWeight.Bold, -0.5f),
    headlineMedium = outfit(24f, 30f, FontWeight.Bold, -0.4f),
    headlineSmall = outfit(20f, 26f, FontWeight.Bold, -0.3f),
    titleLarge = outfit(18f, 24f, FontWeight.Bold, -0.25f),
    titleMedium = outfit(15f, 20f, FontWeight.SemiBold),
    titleSmall = outfit(14.5f, 19f, FontWeight.SemiBold),
    bodyLarge = outfit(15f, 22f, FontWeight.Normal),
    bodyMedium = outfit(13.5f, 20f, FontWeight.Normal),
    bodySmall = outfit(12f, 17f, FontWeight.Normal),
    labelLarge = outfit(13.5f, 18f, FontWeight.SemiBold),
    labelMedium = outfit(12.5f, 16f, FontWeight.SemiBold),
    labelSmall = outfit(11.5f, 15f, FontWeight.Medium)
)

/** iPhones lay out about this many points per physical inch (460 ppi / 3 on the Pro Max). */
private const val IOS_POINTS_PER_INCH = 156f

/**
 * How much to scale the UI so a phone gets the room an iPhone of the same size has. Android picks
 * a density bucket per model: the POCO F3's 6.67" screen runs at 440 dpi, which leaves only 393 dp
 * across, while a same-size iPhone 14 Pro Max lays out 430 pt. Each dp is then ~7% bigger than an
 * iOS point and there are ~9% fewer of them, so everything looks cramped. Scaling down by at most
 * 12% gives the same layout the same physical size as on iOS. Tablets are left alone.
 */
internal fun comfortableDensityScale(shortSidePx: Int, density: Float, xdpi: Float, ydpi: Float, densityDpi: Int): Float {
    if (density <= 0f || shortSidePx <= 0) return 1f
    val widthDp = shortSidePx / density
    if (widthDp >= 600f) return 1f
    val panelDpi = (xdpi + ydpi) / 2f
    // Some phones report the density bucket instead of the panel's real pixels per inch.
    val panelKnown = panelDpi in 200f..800f && kotlin.math.abs(panelDpi - densityDpi) > 3f
    val targetDp = if (panelKnown) (shortSidePx / panelDpi * IOS_POINTS_PER_INCH).coerceIn(360f, 440f) else 412f
    return (widthDp / targetDp).coerceIn(0.88f, 1f)
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class TextSizePreference(val label: String) {
    SYSTEM("System"),
    DEFAULT("Default"),
    LARGE("Large"),
    EXTRA_LARGE("XL");

    fun resolveFontScale(systemFontScale: Float): Float = when (this) {
        SYSTEM -> systemFontScale
        DEFAULT -> 1.0f
        LARGE -> 1.18f
        EXTRA_LARGE -> 1.38f
    }
}

/** Applies [comfortableDensityScale] and selected text size scaling to everything drawn by Compose. */
@Composable
private fun ProvideComfortableDensity(
    textSizePreference: TextSizePreference,
    content: @Composable () -> Unit
) {
    val base = LocalDensity.current
    val config = LocalConfiguration.current
    val metrics = LocalContext.current.resources.displayMetrics
    val scale = remember(base.density, config.screenWidthDp, config.screenHeightDp, metrics.xdpi, metrics.ydpi) {
        comfortableDensityScale(
            shortSidePx = minOf(metrics.widthPixels, metrics.heightPixels),
            density = metrics.density,
            xdpi = metrics.xdpi,
            ydpi = metrics.ydpi,
            densityDpi = metrics.densityDpi
        )
    }
    val effectiveFontScale = textSizePreference.resolveFontScale(base.fontScale)
    if (scale >= 0.999f && effectiveFontScale == base.fontScale) {
        content()
    } else {
        CompositionLocalProvider(LocalDensity provides Density(base.density * scale, effectiveFontScale), content = content)
    }
}

// Exact Piks crisp radii (Liquid Glass mode)
private val SankaShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(14.dp)
)

// Pure Android Material 3 rounded shapes
private val Material3Shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SankaTheme(
    themeMode: ThemeMode = ThemeMode.LIGHT,
    accentColorHex: String = "#448AFF",
    textSizePreference: TextSizePreference = TextSizePreference.SYSTEM,
    liquidGlassEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val accent = SankaColors.parseHex(accentColorHex, SankaColors.DefaultAccent)

    val scheme = if (!liquidGlassEnabled) {
        // Pure Material 3 tonal surface hierarchy harmonized with the selected accent color.
        if (useDark) {
            val baseBg = Color(0xFF121318)
            val surf = accent.copy(alpha = 0.04f).compositeOver(Color(0xFF14151B))
            val surfLow = accent.copy(alpha = 0.05f).compositeOver(Color(0xFF1A1C23))
            val surfCont = accent.copy(alpha = 0.08f).compositeOver(Color(0xFF1E2028))
            val surfHigh = accent.copy(alpha = 0.11f).compositeOver(Color(0xFF272A34))
            val surfHighest = accent.copy(alpha = 0.14f).compositeOver(Color(0xFF313440))
            darkColorScheme(
                primary = accent,
                onPrimary = Color.White,
                primaryContainer = accent.copy(alpha = 0.24f).compositeOver(Color(0xFF1A1C23)),
                onPrimaryContainer = Color(0xFFE0ECFF),
                secondary = SankaColors.IndigoSecondary,
                onSecondary = Color.White,
                secondaryContainer = accent.copy(alpha = 0.22f).compositeOver(Color(0xFF222530)),
                onSecondaryContainer = Color(0xFFE4EAFF),
                background = baseBg,
                onBackground = Color(0xFFE4E6EC),
                surface = surf,
                onSurface = Color(0xFFE4E6EC),
                surfaceVariant = surfHigh,
                onSurfaceVariant = Color(0xFFC2C6D2),
                surfaceContainerLowest = Color(0xFF0D0E12),
                surfaceContainerLow = surfLow,
                surfaceContainer = surfCont,
                surfaceContainerHigh = surfHigh,
                surfaceContainerHighest = surfHighest,
                outline = Color(0xFF8C919E).copy(alpha = 0.36f),
                outlineVariant = Color(0xFF8C919E).copy(alpha = 0.22f),
                error = Color(0xFFF2B8B5),
                onError = Color(0xFF601410)
            )
        } else {
            val baseBg = accent.copy(alpha = 0.025f).compositeOver(Color(0xFFFBFBFF))
            val surfLow = accent.copy(alpha = 0.04f).compositeOver(Color(0xFFF6F7FB))
            val surfCont = accent.copy(alpha = 0.065f).compositeOver(Color(0xFFF1F3F9))
            val surfHigh = accent.copy(alpha = 0.09f).compositeOver(Color(0xFFEBEEF6))
            val surfHighest = accent.copy(alpha = 0.12f).compositeOver(Color(0xFFE4E8F2))
            lightColorScheme(
                primary = accent,
                onPrimary = Color.White,
                primaryContainer = accent.copy(alpha = 0.16f).compositeOver(Color.White),
                onPrimaryContainer = Color(0xFF0F172A),
                secondary = SankaColors.IndigoSecondary,
                onSecondary = Color.White,
                secondaryContainer = accent.copy(alpha = 0.15f).compositeOver(Color(0xFFEEF2FF)),
                onSecondaryContainer = Color(0xFF0F172A),
                background = baseBg,
                onBackground = Color(0xFF1A1C22),
                surface = Color.White,
                onSurface = Color(0xFF1A1C22),
                surfaceVariant = surfHigh,
                onSurfaceVariant = Color(0xFF454A57),
                surfaceContainerLowest = Color.White,
                surfaceContainerLow = surfLow,
                surfaceContainer = surfCont,
                surfaceContainerHigh = surfHigh,
                surfaceContainerHighest = surfHighest,
                outline = Color(0xFF747885).copy(alpha = 0.34f),
                outlineVariant = Color(0xFF747885).copy(alpha = 0.18f),
                error = Color(0xFFBA1A1A),
                onError = Color.White
            )
        }
    } else if (useDark) {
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

    val colorSpec = tween<Color>(durationMillis = 320, easing = FastOutSlowInEasing)
    val animPrimary by animateColorAsState(scheme.primary, colorSpec, label = "schemePrimary")
    val animPrimaryContainer by animateColorAsState(scheme.primaryContainer, colorSpec, label = "schemePrimaryContainer")
    val animSecondaryContainer by animateColorAsState(scheme.secondaryContainer, colorSpec, label = "schemeSecondaryContainer")
    val animBackground by animateColorAsState(scheme.background, colorSpec, label = "schemeBackground")
    val animSurface by animateColorAsState(scheme.surface, colorSpec, label = "schemeSurface")
    val animSurfaceVariant by animateColorAsState(scheme.surfaceVariant, colorSpec, label = "schemeSurfaceVariant")
    val animSurfaceContainerLow by animateColorAsState(scheme.surfaceContainerLow, colorSpec, label = "schemeSurfaceContainerLow")
    val animSurfaceContainer by animateColorAsState(scheme.surfaceContainer, colorSpec, label = "schemeSurfaceContainer")
    val animSurfaceContainerHigh by animateColorAsState(scheme.surfaceContainerHigh, colorSpec, label = "schemeSurfaceContainerHigh")
    val animOutline by animateColorAsState(scheme.outline, colorSpec, label = "schemeOutline")
    val animOutlineVariant by animateColorAsState(scheme.outlineVariant, colorSpec, label = "schemeOutlineVariant")
    val animatedScheme: ColorScheme = scheme.copy(
        primary = animPrimary,
        primaryContainer = animPrimaryContainer,
        secondaryContainer = animSecondaryContainer,
        background = animBackground,
        surface = animSurface,
        surfaceVariant = animSurfaceVariant,
        surfaceContainerLow = animSurfaceContainerLow,
        surfaceContainer = animSurfaceContainer,
        surfaceContainerHigh = animSurfaceContainerHigh,
        outline = animOutline,
        outlineVariant = animOutlineVariant
    )

    CompositionLocalProvider(LocalLiquidGlassEnabled provides liquidGlassEnabled) {
        MaterialTheme(
            colorScheme = animatedScheme,
            typography = SankaTypography,
            shapes = if (liquidGlassEnabled) SankaShapes else Material3Shapes
        ) {
            ProvideComfortableDensity(textSizePreference = textSizePreference, content = content)
        }
    }
}
