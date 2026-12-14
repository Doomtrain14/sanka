package com.sanka.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
 * iOS-like frosted glass: the content behind is blurred (Android 12+), washed with a translucent
 * tint and outlined by a hairline with a brighter top edge. Older Android versions get a nearly
 * opaque tint instead of the blur.
 */
fun glassStyle(darkTheme: Boolean): HazeStyle = if (darkTheme) {
    HazeStyle(
        backgroundColor = Color(0xFF21252B),
        tints = listOf(HazeTint(Color(0xFF2A2F37).copy(alpha = 0.62f))),
        blurRadius = 24.dp,
        noiseFactor = 0.06f,
        fallbackTint = HazeTint(Color(0xFF21252B).copy(alpha = 0.95f))
    )
} else {
    HazeStyle(
        backgroundColor = Color.White,
        tints = listOf(HazeTint(Color.White.copy(alpha = 0.58f))),
        blurRadius = 24.dp,
        noiseFactor = 0.05f,
        fallbackTint = HazeTint(Color.White.copy(alpha = 0.96f))
    )
}

fun glassEdge(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.08f)))
} else {
    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), Color(0xFF0F131A).copy(alpha = 0.12f)))
}

/** Fallback fill when no backdrop is available (e.g. inside dialogs). */
fun glassFallbackColor(darkTheme: Boolean): Color =
    if (darkTheme) Color(0xFF21252B).copy(alpha = 0.95f) else Color.White.copy(alpha = 0.97f)

/** Clips to [shape], blurs whatever [state] records behind it, and draws the hairline edge. */
@Composable
fun Modifier.sankaGlass(state: HazeState?, shape: Shape, darkTheme: Boolean): Modifier {
    val base = this.clip(shape)
    val filled = if (state != null) {
        base.hazeChild(state, glassStyle(darkTheme))
    } else {
        base.background(glassFallbackColor(darkTheme))
    }
    return filled.border(1.dp, glassEdge(darkTheme), shape)
}
