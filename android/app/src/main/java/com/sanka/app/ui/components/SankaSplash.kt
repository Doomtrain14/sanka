package com.sanka.app.ui.components

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sanka.app.R
import com.sanka.app.ui.theme.SankaColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal fun DrawScope.drawSankaMark(mark: ImageBitmap, alpha: Float = 1f) {
    drawImage(mark, dstOffset = IntOffset(23, 23), dstSize = IntSize(62, 62),
        alpha = alpha, filterQuality = FilterQuality.High)
}

private const val INTRO_MS = 1300f
private const val OUTRO_MS = 380f

/** Plays once per app start, not when the screen rotates or you come back to the app. */
private object SplashOnce {
    var played = false
}

private fun window(t: Float, start: Float, end: Float): Float = ((t - start) / (end - start)).coerceIn(0f, 1f)
private fun easeOutCubic(x: Float) = 1 - (1 - x).pow(3)
private fun easeInCubic(x: Float) = x * x * x
private fun easeOutBack(x: Float, s: Float = 1.9f): Float {
    val p = x - 1
    return 1 + (s + 1) * p * p * p + s * p * p
}

/**
 * The Sanka logo coming together over the app as it opens: the radar rings grow, the pin drops in
 * and bounces, the friends orbit into place and a pulse goes out, then it all
 * zooms away to the map. Skipped when the system's animations are off.
 */
@Composable
fun SankaSplashOverlay() {
    val context = LocalContext.current
    var visible by remember {
        val animationsOff = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        mutableStateOf(!SplashOnce.played && !animationsOff)
    }
    if (!visible) return
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        SplashOnce.played = true
        clock.animateTo(INTRO_MS + OUTRO_MS, tween((INTRO_MS + OUTRO_MS).toInt(), easing = LinearEasing))
        visible = false
    }
    val background = MaterialTheme.colorScheme.background
    val pin = ImageBitmap.imageResource(R.drawable.sanka_logo)
    Canvas(
        Modifier
            .fillMaxSize()
            // Taps wait until the map is showing.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
    ) {
        val t = clock.value
        val out = easeInCubic(window(t, INTRO_MS, INTRO_MS + OUTRO_MS))
        drawRect(background.copy(alpha = 1f - out))
        val unit = 200.dp.toPx() / 108f
        withTransform({
            translate(center.x - 54f * unit, center.y - 54f * unit)
            scale(unit * (1f + 0.25f * out), unit * (1f + 0.25f * out), pivot = Offset.Zero)
        }) {
            drawLogo(t, 1f - out, pin)
        }
    }
}

private fun DrawScope.drawLogo(t: Float, alpha: Float, pin: ImageBitmap) {
    // Everything below is in launcher-icon units, scaled about the icon's center (54, 54).
    val c = Offset(54f, 54f)
    val blue = SankaColors.DefaultAccent
    val red = SankaColors.PhotoPinRed

    // Radar rings grow out of the center.
    val rings = window(t, 0f, 480f)
    if (rings > 0f) {
        val k = easeOutBack(rings, 1.4f)
        drawCircle(blue.copy(alpha = 0.26f * alpha * rings), radius = 22f * k, center = c, style = Stroke(1.2f))
        drawCircle(red.copy(alpha = 0.22f * alpha * rings), radius = 15.5f * k, center = c, style = Stroke(1.0f))
    }

    // A pulse goes out once the pin has landed.
    val pulse = window(t, 720f, 1300f)
    if (pulse > 0f && pulse < 1f) {
        val e = easeOutCubic(pulse)
        drawCircle(blue.copy(alpha = 0.45f * (1 - e) * alpha), radius = 22f + 20f * e, center = c, style = Stroke(1.6f * (1 - e) + 0.4f))
    }

    // Friends orbit in along the outer ring.
    val orbit = window(t, 180f, 1150f)
    if (orbit > 0f) {
        val turn = (1 - easeOutCubic(orbit)) * PI.toFloat() * 1.1f
        val fade = window(t, 180f, 420f) * alpha
        listOf(Triple(-0.250f, 1.7f, blue), Triple(2.698f, 1.3f, Color(0xFF34A853))).forEach { (angle, r, color) ->
            val a = angle - turn
            drawCircle(color.copy(alpha = fade), radius = r, center = Offset(54f + 22.1f * cos(a), 54f + 22.1f * sin(a)))
        }
    }

    // The pin drops in, overshoots a touch and settles.
    val drop = window(t, 120f, 700f)
    if (drop > 0f) {
        val settle = easeOutBack(drop, 1.6f)
        val y = -26f * (1 - settle)
        val s = 0.7f + 0.3f * settle
        val fade = window(t, 120f, 260f) * alpha
        withTransform({
            translate(0f, y)
            scale(s, s, pivot = Offset(54f, 80f))
        }) {
            drawSankaMark(pin, fade)
        }
    }
}
