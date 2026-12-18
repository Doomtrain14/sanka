package com.sanka.app.ui.maphub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import com.sanka.app.ui.theme.SankaColors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The person being replayed: their PhotoPin, the same size as on the map, with what they were doing
 * at that moment in a small badge on the head's upper-right rim (stepping, rolling or still) and
 * the speed in a capsule beside it, and a sonar pulse round the head while they move. A view over
 * the map, so it moves every frame without touching the map's sources; [moveTo] puts the pin's tip
 * on a screen point.
 */
internal class ReplayMarkerView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    /** Pixels per PhotoPin design unit (the pin is 200 x 212 units, shown 112 dp tall like map pins). */
    private val unit = PhotoPinRenderer.PIN_RENDER_SCALE * pinIconSizeFor(dp)
    private val pinW = 200f * unit
    private val pinH = PhotoPinRenderer.PIN_DESIGN_HEIGHT * unit
    /** Room either side of the pin for the speed capsule. */
    private val side = 64f * dp
    private val widthPx = (pinW + 2 * side).toInt()
    private val heightPx = pinH.toInt()
    private val headX = widthPx / 2f
    private val headY = 114f * unit
    private val headR = 54f * unit
    private val badgeR = 10f * dp
    private val badgeX = headX + headR * cos(Math.toRadians(40.0)).toFloat()
    private val badgeY = headY - headR * sin(Math.toRadians(40.0)).toFloat()
    private val started = SystemClock.uptimeMillis()
    private val badges = HashMap<String, Bitmap>()

    /** The person's PhotoPin (without its own badge). */
    var pin: Bitmap? = null
        set(value) {
            if (field !== value) {
                field = value
                invalidate()
            }
        }

    /** Activity bucket: walking, running, driving or stationary. */
    var activity: String = "stationary"
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** Current speed, shown while moving. */
    var speedKmh: Int? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f * dp }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF021252B.toInt() }
    private val chipBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1f * dp
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 12f * dp; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 255, 255, 255); textSize = 9f * dp; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val pinRect = RectF()
    private val chipRect = RectF()
    private val badgeRect = RectF()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(widthPx, heightPx)
    }

    /** Puts the pin's tip (its bottom center, like the map's pins) on screen point ([x], [y]). */
    fun moveTo(x: Float, y: Float) {
        translationX = x - widthPx / 2f
        translationY = y - heightPx
    }

    override fun onDraw(canvas: Canvas) {
        val t = (SystemClock.uptimeMillis() - started) / 1000.0
        val moving = activity != "stationary"
        val color = Color.parseColor(SankaColors.activityHex(activity))

        if (moving) {
            val phase = ((t % 1.6) / 1.6).toFloat()
            pulsePaint.color = color
            pulsePaint.alpha = (190 * (1 - phase)).toInt()
            canvas.drawCircle(headX, headY, headR + 14f * dp * phase, pulsePaint)
        }

        pin?.let {
            pinRect.set(side, 0f, side + pinW, pinH)
            canvas.drawBitmap(it, null, pinRect, bitmapPaint)
        }

        val speed = speedKmh
        if (moving && speed != null && speed > 0) {
            val number = speed.toString()
            val unit = " km/h"
            val textLeft = badgeX + badgeR + 4f * dp
            val textWidth = numberPaint.measureText(number) + unitPaint.measureText(unit)
            chipRect.set(badgeX, badgeY - badgeR, textLeft + textWidth + 7f * dp, badgeY + badgeR)
            canvas.drawRoundRect(chipRect, badgeR, badgeR, chipPaint)
            canvas.drawRoundRect(chipRect, badgeR, badgeR, chipBorder)
            val fm = numberPaint.fontMetrics
            val baseline = badgeY - (fm.ascent + fm.descent) / 2f
            canvas.drawText(number, textLeft, baseline, numberPaint)
            canvas.drawText(unit, textLeft + numberPaint.measureText(number), baseline, unitPaint)
        }

        // Walking and running step, driving rolls; a stop stays still.
        fun step(hz: Double, amp: Double) = (abs(sin(t * Math.PI * hz)) * amp).toFloat() * dp
        val (dx, dy) = when (activity) {
            "walking" -> 0f to -step(1.8, 2.0)
            "running" -> 0f to -step(2.9, 2.4)
            "driving" -> (sin(t * 2 * Math.PI * 0.9) * 1.3).toFloat() * dp to -step(3.6, 0.6)
            else -> 0f to 0f
        }
        val badge = badges.getOrPut(activity) { PhotoPinRenderer.drawActivityBadgeBitmap(activity) }
        // The bitmap has a 1-unit margin around the badge's white ring.
        val half = badgeR * BADGE_BITMAP_HALF / BADGE_OUTER
        badgeRect.set(badgeX + dx - half, badgeY + dy - half, badgeX + dx + half, badgeY + dy + half)
        canvas.drawBitmap(badge, null, badgeRect, bitmapPaint)

        if (moving && isShown) postInvalidateOnAnimation()
    }

    private companion object {
        /** Badge radius plus ring, and the bitmap's half size, in PhotoPin design units. */
        const val BADGE_OUTER = 19.5f
        const val BADGE_BITMAP_HALF = 20.5f
    }
}
