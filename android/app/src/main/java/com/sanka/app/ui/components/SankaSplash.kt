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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sanka.app.ui.theme.SankaColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** The S-pin of the launcher icon (108-unit viewport), the same path as ic_launcher_foreground. */
internal const val SANKA_S_PIN_PATH = "M54,24 C42.8,24 33.8,33.0 33.8,44.2 C33.8,47.2 34.4,50.2 35.4,53.0 L54,53.0 " +
    "A4.5,4.5 0,1 1,54,62.0 L39.2,62.0 C43.4,69.6 49.4,76.8 52.8,80.2 C53.5,80.9 54.5,80.9 55.2,80.2 " +
    "C62.6,72.8 74.2,57.6 74.2,44.2 C74.2,44.0 74.2,43.8 74.2,43.6 L54,43.6 A5.0,5.0 0,1 1,54,33.6 " +
    "L71.8,33.6 C68.0,27.8 61.5,24 54,24 Z"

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
 * and bounces, its eye lights up, the friends orbit into place and a pulse goes out, then it all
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
    val dark = background.luminance() < 0.5f
    val pin = remember { PathParser().parsePathString(SANKA_S_PIN_PATH).toPath() }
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
            drawLogo(t, 1f - out, pin, dark)
        }
    }
}

private fun DrawScope.drawLogo(t: Float, alpha: Float, pin: androidx.compose.ui.graphics.Path, dark: Boolean) {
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

    // Friends orbit in along the outer ring to where they sit in the icon.
    val orbit = window(t, 180f, 1150f)
    if (orbit > 0f) {
        val turn = (1 - easeOutCubic(orbit)) * PI.toFloat() * 1.1f
        val fade = window(t, 180f, 420f) * alpha
        listOf(Triple(-0.250f, 1.7f, blue), Triple(2.698f, 1.3f, Color(0xFFF59E0B))).forEach { (angle, r, color) ->
            val a = angle - turn
            drawCircle(color.copy(alpha = fade), radius = r, center = Offset(54f + 22.1f * cos(a), 54f + 22.1f * sin(a)))
        }
    }

    // The pin drops in, overshoots a touch and settles; its shadow spreads as it lands.
    val drop = window(t, 120f, 700f)
    if (drop > 0f) {
        val settle = easeOutBack(drop, 1.6f)
        val shadow = easeOutCubic(window(t, 300f, 760f))
        drawOval(
            red.copy(alpha = 0.2f * alpha * shadow),
            topLeft = Offset(54f - 7f * shadow, 80.7f),
            size = Size(14f * shadow, 3.6f)
        )
        val y = -26f * (1 - settle)
        val s = 0.7f + 0.3f * settle
        val fade = window(t, 120f, 260f) * alpha
        withTransform({
            translate(0f, y)
            scale(s, s, pivot = Offset(54f, 80f))
        }) {
            drawPath(
                pin,
                Brush.linearGradient(
                    0f to Color(0xFFF25C50), 0.55f to Color(0xFFEA4335), 1f to Color(0xFFD13426),
                    start = Offset(38f, 24f), end = Offset(70f, 81f)
                ),
                alpha = fade
            )
        }
    }

    // The eye of the S lights up with a pop.
    val eye = window(t, 620f, 900f)
    if (eye > 0f) {
        val k = easeOutBack(eye, 2.6f)
        drawCircle(blue.copy(alpha = alpha), radius = 3f * k, center = Offset(54f, 38.6f))
        if (dark) drawCircle(Color.White.copy(alpha = 0.18f * alpha * (1 - eye)), radius = 5f * k, center = Offset(54f, 38.6f))
    }
}
