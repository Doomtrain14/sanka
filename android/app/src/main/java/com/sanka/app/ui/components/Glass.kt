package com.sanka.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/** Backdrop for floating chrome (tab bar) that sits above every tab's content. */
val LocalShellHaze = staticCompositionLocalOf<HazeState?> { null }

/** Whether iOS-style Liquid Glass chrome & blur are active; false renders pure Android Material 3. */
val LocalLiquidGlassEnabled = compositionLocalOf { true }

/** High-contrast primary ink for text/icons rendered on Liquid Glass (especially clear white-frosted dark glass). */
@Composable
fun glassContentColor(darkTheme: Boolean): Color =
    if (darkTheme && LocalLiquidGlassEnabled.current) Color.White.copy(alpha = 0.96f)
    else MaterialTheme.colorScheme.onSurface

/** Muted secondary ink for subtitles/inactive icons rendered on Liquid Glass. */
@Composable
fun glassMutedColor(darkTheme: Boolean): Color =
    if (darkTheme && LocalLiquidGlassEnabled.current) Color.White.copy(alpha = 0.78f)
    else MaterialTheme.colorScheme.onSurfaceVariant

/** Accent tint boosted for crisp legibility over dark frosted Liquid Glass. */
@Composable
fun glassAccentColor(darkTheme: Boolean): Color {
    val primary = MaterialTheme.colorScheme.primary
    return if (darkTheme && LocalLiquidGlassEnabled.current) lerp(primary, Color.White, 0.30f) else primary
}

/**
 * Optical Liquid Glass material for floating map controls:
 * tighter blur radius (12.dp) + rich vibrancy saturation + sheer crystal-white frost so map
 * colors (parks, water, roads, colored pins) remain vividly visible through every control.
 * In dark mode the glass stays clear translucent white frost (like iOS 26) while the map,
 * sheets, and screens behind it stay dark.
 */
fun glassStyle(darkTheme: Boolean): HazeStyle {
    val vibrancy = HazeTint(Color(0xFFFF3B30).copy(alpha = if (darkTheme) 0.32f else 0.26f), BlendMode.Saturation)
    return if (darkTheme) {
        HazeStyle(
            backgroundColor = Color(0xFF282E3A),
            tints = listOf(vibrancy, HazeTint(Color.White.copy(alpha = 0.18f))),
            blurRadius = 12.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFF3A4150).copy(alpha = 0.88f))
        )
    } else {
        HazeStyle(
            backgroundColor = Color(0xFFF3F6FB),
            tints = listOf(vibrancy, HazeTint(Color.White.copy(alpha = 0.22f))),
            blurRadius = 12.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFFF3F6FB).copy(alpha = 0.88f))
        )
    }
}

/**
 * Distinct iOS 26 Liquid Glass material for the floating bottom navigation capsule:
 * clear frosted white-ice glass in both light & dark themes with tighter 15.dp blur and boosted
 * saturation so blurred map/card/avatar colors clearly glow behind the bar while dual specular
 * rims and floating shadow keep it visibly lifted off the sheet underneath.
 */
fun liquidGlassBarStyle(darkTheme: Boolean): HazeStyle {
    val vibrancy = HazeTint(Color(0xFFFF3B30).copy(alpha = if (darkTheme) 0.32f else 0.26f), BlendMode.Saturation)
    return if (darkTheme) {
        HazeStyle(
            backgroundColor = Color(0xFF242A35),
            tints = listOf(vibrancy, HazeTint(Color.White.copy(alpha = 0.21f))),
            blurRadius = 15.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFF383F4E).copy(alpha = 0.90f))
        )
    } else {
        HazeStyle(
            backgroundColor = Color(0xFFEEF3FA),
            tints = listOf(vibrancy, HazeTint(Color(0xFFF2F6FC).copy(alpha = 0.28f))),
            blurRadius = 15.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFFEEF3FA).copy(alpha = 0.90f))
        )
    }
}

/** Specular rim: luminous bright-white crystal edge in dark mode; crisp refractive contrast edge in light mode. */
fun glassEdge(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.56f),
        0.48f to Color.White.copy(alpha = 0.20f),
        1f to Color.White.copy(alpha = 0.38f)
    )
} else {
    Brush.linearGradient(
        0f to Color(0xFF0F172A).copy(alpha = 0.12f),
        0.5f to Color(0xFF0F172A).copy(alpha = 0.15f),
        1f to Color(0xFF0F172A).copy(alpha = 0.21f)
    )
}

/** Outer contrast border for the floating Liquid Glass capsule so it never merges into sheets below. */
private fun liquidBarOuterRim(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.56f),
        0.5f to Color.White.copy(alpha = 0.22f),
        1f to Color.White.copy(alpha = 0.38f)
    )
} else {
    Brush.verticalGradient(
        0f to Color(0xFF0F172A).copy(alpha = 0.15f),
        0.55f to Color(0xFF0F172A).copy(alpha = 0.18f),
        1f to Color(0xFF0F172A).copy(alpha = 0.26f)
    )
}

/** Inner refractive specular bevel highlighting the curved top and opposite glint of Liquid Glass. */
private fun liquidBarInnerBevel(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.50f),
        0.45f to Color.White.copy(alpha = 0.10f),
        1f to Color.White.copy(alpha = 0.30f)
    )
} else {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.94f),
        0.42f to Color.White.copy(alpha = 0.24f),
        1f to Color.White.copy(alpha = 0.58f)
    )
}

/** Delicate top curved-lens highlight — light enough that blurred map colors stay vivid beneath. */
private fun glassSheen(darkTheme: Boolean): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (darkTheme) 0.18f else 0.18f),
    0.42f to Color.Transparent,
    1f to if (darkTheme) Color.White.copy(alpha = 0.06f) else Color(0xFF0F172A).copy(alpha = 0.03f)
)

/** Fallback fill when no backdrop is available (e.g. inside dialogs). */
fun glassFallbackColor(darkTheme: Boolean): Color =
    if (darkTheme) Color(0xFF39404F).copy(alpha = 0.90f) else Color(0xFFEEF3FA).copy(alpha = 0.90f)

/**
 * Clips to [shape], blurs whatever [state] records behind it, adds the sheen and the rim.
 * When Liquid Glass is turned off, renders a pure Android Material 3 elevated tonal surface.
 */
@Composable
fun Modifier.sankaGlass(state: HazeState?, shape: Shape, darkTheme: Boolean): Modifier {
    if (!LocalLiquidGlassEnabled.current) {
        val m3Fill = MaterialTheme.colorScheme.surfaceContainerHigh
        val m3Border = MaterialTheme.colorScheme.outlineVariant
        return this
            .shadow(elevation = 4.dp, shape = shape, clip = false)
            .clip(shape)
            .background(m3Fill, shape)
            .border(1.dp, m3Border, shape)
    }
    val base = this
        .shadow(
            elevation = if (darkTheme) 10.dp else 6.dp,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (darkTheme) 0.48f else 0.16f),
            spotColor = Color.Black.copy(alpha = if (darkTheme) 0.55f else 0.20f)
        )
        .clip(shape)
    val filled = if (state != null) {
        base.hazeChild(state, glassStyle(darkTheme))
    } else {
        base.background(glassFallbackColor(darkTheme))
    }
    val sheen = glassSheen(darkTheme)
    val innerHighlight = Brush.linearGradient(
        0f to Color.White.copy(alpha = if (darkTheme) 0.34f else 0.85f),
        0.5f to Color.White.copy(alpha = if (darkTheme) 0.06f else 0.18f),
        1f to Color.White.copy(alpha = if (darkTheme) 0.20f else 0.45f)
    )
    return filled
        .drawBehind { drawRect(sheen) }
        .drawWithContent {
            drawContent()
            val inset = 1.dp.toPx()
            val w = (size.width - inset * 2f).coerceAtLeast(0f)
            val h = (size.height - inset * 2f).coerceAtLeast(0f)
            val r = (minOf(w, h) / 2f).coerceAtMost(24.dp.toPx())
            drawRoundRect(
                brush = innerHighlight,
                topLeft = Offset(inset, inset),
                size = Size(w, h),
                cornerRadius = CornerRadius(r, r),
                style = Stroke(width = 1.dp.toPx())
            )
        }
        .border(if (darkTheme) 1.1.dp else 1.1.dp, glassEdge(darkTheme), shape)
}

/**
 * Elevated iOS 26-style Liquid Glass capsule for the floating bottom bar:
 * ambient floating shadow + translucent white-frosted optical blur + dual-rim (outer contrast edge
 * + inner specular bevel) so the tab bar pops cleanly off the member sheet underneath.
 */
@Composable
fun Modifier.sankaLiquidGlassBar(state: HazeState?, shape: Shape, darkTheme: Boolean): Modifier {
    val shadowElev = if (darkTheme) 16.dp else 14.dp
    val ambient = Color.Black.copy(alpha = if (darkTheme) 0.56f else 0.22f)
    val spot = Color.Black.copy(alpha = if (darkTheme) 0.64f else 0.28f)
    val base = this
        .shadow(elevation = shadowElev, shape = shape, clip = false, ambientColor = ambient, spotColor = spot)
        .clip(shape)
    val filled = if (state != null) {
        base.hazeChild(state, liquidGlassBarStyle(darkTheme))
    } else {
        base.background(glassFallbackColor(darkTheme))
    }
    val sheen = glassSheen(darkTheme)
    val innerBevel = liquidBarInnerBevel(darkTheme)
    val outerRim = liquidBarOuterRim(darkTheme)
    return filled
        .drawBehind { drawRect(sheen) }
        .drawWithContent {
            drawContent()
            val inset = 1.25.dp.toPx()
            val w = (size.width - inset * 2f).coerceAtLeast(0f)
            val h = (size.height - inset * 2f).coerceAtLeast(0f)
            val corner = (h / 2f).coerceAtLeast(0f)
            drawRoundRect(
                brush = innerBevel,
                topLeft = Offset(inset, inset),
                size = Size(w, h),
                cornerRadius = CornerRadius(corner, corner),
                style = Stroke(width = 1.2.dp.toPx())
            )
        }
        .border(1.1.dp, outerRim, shape)
}
