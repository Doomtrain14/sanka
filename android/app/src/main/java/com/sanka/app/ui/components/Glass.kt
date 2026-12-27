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
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/** Backdrop for floating chrome (tab bar) that sits above every tab's content. */
val LocalShellHaze = staticCompositionLocalOf<HazeState?> { null }

/** Whether iOS-style Liquid Glass chrome & blur are active; false renders pure Android Material 3. */
val LocalLiquidGlassEnabled = compositionLocalOf { true }

/**
 * Apple-style material: the content behind is blurred (Android 12+), its colours boosted like
 * iOS "vibrancy", and only lightly washed so the map still shows through. Older Android versions
 * get a nearly opaque tint instead of the blur.
 */
fun glassStyle(darkTheme: Boolean): HazeStyle {
    val vibrancy = HazeTint(Color(0xFFFF3B30).copy(alpha = if (darkTheme) 0.22f else 0.11f), BlendMode.Saturation)
    return if (darkTheme) {
        HazeStyle(
            backgroundColor = Color(0xFF1C1F25),
            tints = listOf(vibrancy, HazeTint(Color(0xFF16191E).copy(alpha = 0.44f))),
            blurRadius = 30.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFF21252B).copy(alpha = 0.95f))
        )
    } else {
        HazeStyle(
            backgroundColor = Color(0xFFF3F5FA),
            tints = listOf(vibrancy, HazeTint(Color(0xFFF3F5FA).copy(alpha = 0.48f))),
            blurRadius = 30.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFFF5F7FB).copy(alpha = 0.94f))
        )
    }
}

/**
 * Distinct iOS 26 Liquid Glass material for the floating bottom navigation capsule:
 * cool-frosted optical density so it pops unmistakably above white or dark sheets underneath.
 */
fun liquidGlassBarStyle(darkTheme: Boolean): HazeStyle {
    val vibrancy = HazeTint(Color(0xFFFF3B30).copy(alpha = if (darkTheme) 0.24f else 0.14f), BlendMode.Saturation)
    return if (darkTheme) {
        HazeStyle(
            backgroundColor = Color(0xFF171B22),
            tints = listOf(vibrancy, HazeTint(Color(0xFF151921).copy(alpha = 0.64f))),
            blurRadius = 34.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFF1B2028).copy(alpha = 0.96f))
        )
    } else {
        HazeStyle(
            backgroundColor = Color(0xFFEAF0F8),
            tints = listOf(vibrancy, HazeTint(Color(0xFFEAF0F8).copy(alpha = 0.64f))),
            blurRadius = 34.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(Color(0xFFEEF2F8).copy(alpha = 0.95f))
        )
    }
}

/** Specular rim: bright where light hits the top-left edge, with a crisp contrast edge opposite. */
fun glassEdge(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.36f),
        0.48f to Color.White.copy(alpha = 0.10f),
        1f to Color.White.copy(alpha = 0.22f)
    )
} else {
    Brush.linearGradient(
        0f to Color(0xFF0F172A).copy(alpha = 0.12f),
        0.5f to Color(0xFF0F172A).copy(alpha = 0.16f),
        1f to Color(0xFF0F172A).copy(alpha = 0.22f)
    )
}

/** Outer contrast border for the floating Liquid Glass capsule so it never merges into sheets below. */
private fun liquidBarOuterRim(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.34f),
        0.5f to Color.White.copy(alpha = 0.13f),
        1f to Color.White.copy(alpha = 0.22f)
    )
} else {
    Brush.verticalGradient(
        0f to Color(0xFF0F172A).copy(alpha = 0.15f),
        0.55f to Color(0xFF0F172A).copy(alpha = 0.18f),
        1f to Color(0xFF0F172A).copy(alpha = 0.27f)
    )
}

/** Inner refractive specular bevel highlighting the curved top and opposite glint of Liquid Glass. */
private fun liquidBarInnerBevel(darkTheme: Boolean): Brush = if (darkTheme) {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.28f),
        0.45f to Color.White.copy(alpha = 0.04f),
        1f to Color.White.copy(alpha = 0.16f)
    )
} else {
    Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.94f),
        0.42f to Color.White.copy(alpha = 0.22f),
        1f to Color.White.copy(alpha = 0.56f)
    )
}

/** Soft light falling on the top half of the glass, like the curved surface of a lens. */
private fun glassSheen(darkTheme: Boolean): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (darkTheme) 0.09f else 0.34f),
    0.55f to Color.Transparent,
    1f to if (darkTheme) Color.White.copy(alpha = 0.03f) else Color(0xFF0F172A).copy(alpha = 0.04f)
)

/** Fallback fill when no backdrop is available (e.g. inside dialogs). */
fun glassFallbackColor(darkTheme: Boolean): Color =
    if (darkTheme) Color(0xFF1E222B).copy(alpha = 0.96f) else Color(0xFFEEF2F8).copy(alpha = 0.96f)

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
            ambientColor = Color.Black.copy(alpha = if (darkTheme) 0.45f else 0.18f),
            spotColor = Color.Black.copy(alpha = if (darkTheme) 0.50f else 0.20f)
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
        .border(if (darkTheme) 1.dp else 1.15.dp, glassEdge(darkTheme), shape)
}

/**
 * Elevated iOS 26-style Liquid Glass capsule for the floating bottom bar:
 * ambient floating shadow + cool frosted glass + dual-rim (outer contrast edge + inner specular bevel)
 * so the tab bar pops cleanly off the member sheet underneath.
 */
@Composable
fun Modifier.sankaLiquidGlassBar(state: HazeState?, shape: Shape, darkTheme: Boolean): Modifier {
    val shadowElev = if (darkTheme) 18.dp else 14.dp
    val ambient = Color.Black.copy(alpha = if (darkTheme) 0.58f else 0.24f)
    val spot = Color.Black.copy(alpha = if (darkTheme) 0.68f else 0.30f)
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
