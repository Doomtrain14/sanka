package com.sanka.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/** Backdrop for floating chrome (tab bar) that sits above every tab's content. */
val LocalShellHaze = staticCompositionLocalOf<HazeState?> { null }

/**
 * Apple-style material: the content behind is blurred (Android 12+), its colours boosted like
 * iOS "vibrancy", and only lightly washed so the map still shows through. Older Android versions
 * get a nearly opaque tint instead of the blur.
 */
fun glassStyle(darkTheme: Boolean): HazeStyle {
    // A translucent, fully saturated tint in Saturation mode pulls the backdrop's colours toward
    // full saturation (keeping their hue and brightness), which is what makes iOS glass look vivid.
    val vibrancy = HazeTint(Color(0xFFFF3B30).copy(alpha = if (darkTheme) 0.22f else 0.11f), BlendMode.Saturation)
    return if (darkTheme) {
        HazeStyle(
            backgroundColor = Color(0xFF1C1F25),
            tints = listOf(vibrancy, HazeTint(Color(0xFF16191E).copy(alpha = 0.42f))),
            blurRadius = 30.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFF21252B).copy(alpha = 0.95f))
        )
    } else {
        HazeStyle(
            backgroundColor = Color.White,
            tints = listOf(vibrancy, HazeTint(Color.White.copy(alpha = 0.40f))),
            blurRadius = 30.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color.White.copy(alpha = 0.94f))
        )
    }
}

/** Specular rim: bright where light hits the top-left edge, fading, with a faint glint opposite. */
fun glassEdge(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.34f),
        0.45f to Color.White.copy(alpha = 0.08f),
        1f to Color.White.copy(alpha = 0.20f)
    )
} else {
    Brush.linearGradient(
        0f to Color.White,
        0.5f to Color.White.copy(alpha = 0.55f),
        1f to Color(0xFF0F131A).copy(alpha = 0.10f)
    )
}

/** Soft light falling on the top half of the glass, like the curved surface of a lens. */
private fun glassSheen(darkTheme: Boolean): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (darkTheme) 0.08f else 0.26f),
    0.55f to Color.Transparent
)

/** Fallback fill when no backdrop is available (e.g. inside dialogs). */
fun glassFallbackColor(darkTheme: Boolean): Color =
    if (darkTheme) Color(0xFF21252B).copy(alpha = 0.95f) else Color.White.copy(alpha = 0.97f)

/** Clips to [shape], blurs whatever [state] records behind it, adds the sheen and the rim. */
@Composable
fun Modifier.sankaGlass(state: HazeState?, shape: Shape, darkTheme: Boolean): Modifier {
    val base = this.clip(shape)
    val filled = if (state != null) {
        base.hazeChild(state, glassStyle(darkTheme))
    } else {
        base.background(glassFallbackColor(darkTheme))
    }
    val sheen = glassSheen(darkTheme)
    return filled
        .drawBehind { drawRect(sheen) }
        .border(if (darkTheme) 1.dp else 1.2.dp, glassEdge(darkTheme), shape)
}
