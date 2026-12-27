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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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

/** Accent tint lightly lifted for crisp legibility over dark frosted Liquid Glass. */
@Composable
fun glassAccentColor(darkTheme: Boolean): Color {
    val primary = MaterialTheme.colorScheme.primary
    return if (darkTheme && LocalLiquidGlassEnabled.current) lerp(primary, Color.White, 0.16f) else primary
}

/**
 * Optical Liquid Glass material for floating map controls:
 * tight 12.dp blur radius + rich vibrancy saturation + sheer frost so map colors (parks, water,
 * roads, colored pins) remain vividly visible through every control.
 * In dark mode it stays a clear, subtly luminous frosted lens (not milky white, not heavy black)
 * while the map, member sheet, and settings behind it remain dark.
 */
fun glassStyle(darkTheme: Boolean): HazeStyle {
    val vibrancy = HazeTint(Color(0xFFFF3B30).copy(alpha = if (darkTheme) 0.30f else 0.26f), BlendMode.Saturation)
    return if (darkTheme) {
        HazeStyle(
            backgroundColor = Color(0xFF1F242D),
            tints = listOf(vibrancy, HazeTint(Color.White.copy(alpha = 0.07f))),
            blurRadius = 12.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFF282E38).copy(alpha = 0.88f))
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
 * sheer frosted glass in both light & dark themes with 15.dp blur and boosted saturation so
 * blurred map/card/avatar colors clearly glow behind the bar, separated from sheets underneath
 * by a delicate single specular hairline and soft floating shadow.
 */
fun liquidGlassBarStyle(darkTheme: Boolean): HazeStyle {
    val vibrancy = HazeTint(Color(0xFFFF3B30).copy(alpha = if (darkTheme) 0.28f else 0.26f), BlendMode.Saturation)
    return if (darkTheme) {
        HazeStyle(
            backgroundColor = Color(0xFF1C212A),
            tints = listOf(vibrancy, HazeTint(Color.White.copy(alpha = 0.09f))),
            blurRadius = 15.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFF272D37).copy(alpha = 0.90f))
        )
    } else {
        HazeStyle(
            backgroundColor = Color(0xFFEEF3FA),
            tints = listOf(vibrancy, HazeTint(Color(0xFFF2F6FC).copy(alpha = 0.26f))),
            blurRadius = 15.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFFEEF3FA).copy(alpha = 0.90f))
        )
    }
}

/** Refined single hairline rim for floating map controls. */
fun glassEdge(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.24f),
        0.5f to Color.White.copy(alpha = 0.07f),
        1f to Color.White.copy(alpha = 0.14f)
    )
} else {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.65f),
        0.5f to Color(0xFF0F172A).copy(alpha = 0.08f),
        1f to Color(0xFF0F172A).copy(alpha = 0.14f)
    )
}

/** Delicate single specular hairline for the floating Liquid Glass capsule. */
private fun liquidBarRim(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.26f),
        0.5f to Color.White.copy(alpha = 0.09f),
        1f to Color.White.copy(alpha = 0.16f)
    )
} else {
    Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.72f),
        0.45f to Color(0xFF0F172A).copy(alpha = 0.10f),
        1f to Color(0xFF0F172A).copy(alpha = 0.16f)
    )
}

/** Subtle curved-lens top highlight — light enough that blurred map colors stay vivid beneath. */
private fun glassSheen(darkTheme: Boolean): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (darkTheme) 0.07f else 0.16f),
    0.38f to Color.Transparent,
    1f to if (darkTheme) Color.White.copy(alpha = 0.02f) else Color(0xFF0F172A).copy(alpha = 0.025f)
)

/** Fallback fill when no backdrop is available (e.g. inside dialogs). */
fun glassFallbackColor(darkTheme: Boolean): Color =
    if (darkTheme) Color(0xFF282E38).copy(alpha = 0.90f) else Color(0xFFEEF3FA).copy(alpha = 0.90f)

/**
 * Clips to [shape], blurs whatever [state] records behind it, adds a subtle sheen and fine hairline.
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
            .border(0.75.dp, m3Border, shape)
    }
    val base = this
        .shadow(
            elevation = if (darkTheme) 8.dp else 5.dp,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (darkTheme) 0.40f else 0.14f),
            spotColor = Color.Black.copy(alpha = if (darkTheme) 0.46f else 0.18f)
        )
        .clip(shape)
    val filled = if (state != null) {
        base.hazeChild(state, glassStyle(darkTheme))
    } else {
        base.background(glassFallbackColor(darkTheme))
    }
    val sheen = glassSheen(darkTheme)
    return filled
        .drawBehind { drawRect(sheen) }
        .border(0.7.dp, glassEdge(darkTheme), shape)
}

/**
 * Elevated iOS 26-style Liquid Glass capsule for the floating bottom bar:
 * soft floating shadow + sheer frosted blur + delicate 0.75.dp specular hairline so the tab bar
 * separates cleanly from the member sheet underneath without thick or glaring borders.
 */
@Composable
fun Modifier.sankaLiquidGlassBar(state: HazeState?, shape: Shape, darkTheme: Boolean): Modifier {
    val shadowElev = if (darkTheme) 12.dp else 10.dp
    val ambient = Color.Black.copy(alpha = if (darkTheme) 0.46f else 0.18f)
    val spot = Color.Black.copy(alpha = if (darkTheme) 0.54f else 0.24f)
    val base = this
        .shadow(elevation = shadowElev, shape = shape, clip = false, ambientColor = ambient, spotColor = spot)
        .clip(shape)
    val filled = if (state != null) {
        base.hazeChild(state, liquidGlassBarStyle(darkTheme))
    } else {
        base.background(glassFallbackColor(darkTheme))
    }
    val sheen = glassSheen(darkTheme)
    return filled
        .drawBehind { drawRect(sheen) }
        .border(0.75.dp, liquidBarRim(darkTheme), shape)
}
