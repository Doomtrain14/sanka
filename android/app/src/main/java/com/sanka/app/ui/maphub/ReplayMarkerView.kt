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
import kotlin.math.sin

/**
 * The dot of a journey replay: the activity badge (walk, run, drive, stop) bobbing or rolling with
 * a sonar pulse, and the speed at that moment in a chip beside it. A view over the map, so it moves
 * every frame without touching the map's sources; [moveTo] puts the badge center on a screen point.
 */
internal class ReplayMarkerView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val badgeRadius = 16f * dp
    private val centerX = 34f * dp
    private val centerY = 34f * dp
    private val widthPx = (centerX + badgeRadius + 110f * dp).toInt()
    private val heightPx = (centerY * 2).toInt()
    private val started = SystemClock.uptimeMillis()
    private val badges = HashMap<String, Bitmap>()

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
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF021252B.toInt() }
    private val chipBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1f * dp
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 13.5f * dp; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 255, 255, 255); textSize = 10f * dp; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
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

    /** Puts the badge center on screen point ([x], [y]) of the map. */
    fun moveTo(x: Float, y: Float) {
        translationX = x - centerX
        translationY = y - centerY
    }

    override fun onDraw(canvas: Canvas) {
        val t = (SystemClock.uptimeMillis() - started) / 1000.0
        val moving = activity != "stationary"
        val color = Color.parseColor(SankaColors.activityHex(activity))

        if (moving) {
            val phase = ((t % 1.6) / 1.6).toFloat()
            pulsePaint.color = color
            pulsePaint.alpha = (200 * (1 - phase)).toInt()
            canvas.drawCircle(centerX, centerY, badgeRadius + 16f * dp * phase, pulsePaint)
        }
        haloPaint.color = color
        haloPaint.alpha = 60
        canvas.drawCircle(centerX, centerY, badgeRadius + 5f * dp, haloPaint)

        val speed = speedKmh
        if (moving && speed != null && speed > 0) {
            val number = speed.toString()
            val unit = " km/h"
            val textLeft = centerX + badgeRadius + 6f * dp
            val textWidth = numberPaint.measureText(number) + unitPaint.measureText(unit)
            chipRect.set(centerX, centerY - 12.5f * dp, textLeft + textWidth + 10f * dp, centerY + 12.5f * dp)
            canvas.drawRoundRect(chipRect, 12.5f * dp, 12.5f * dp, chipPaint)
            canvas.drawRoundRect(chipRect, 12.5f * dp, 12.5f * dp, chipBorder)
            val fm = numberPaint.fontMetrics
            val baseline = centerY - (fm.ascent + fm.descent) / 2f
            canvas.drawText(number, textLeft, baseline, numberPaint)
            canvas.drawText(unit, textLeft + numberPaint.measureText(number), baseline, unitPaint)
        }

        // Walking and running step, driving rolls; a stop stays still.
        fun step(hz: Double, amp: Double) = (abs(sin(t * Math.PI * hz)) * amp).toFloat() * dp
        val (dx, dy) = when (activity) {
            "walking" -> 0f to -step(1.8, 2.6)
            "running" -> 0f to -step(2.9, 3.2)
            "driving" -> (sin(t * 2 * Math.PI * 0.9) * 1.8).toFloat() * dp to -step(3.6, 0.8)
            else -> 0f to 0f
        }
        val badge = badges.getOrPut(activity) { PhotoPinRenderer.drawActivityBadgeBitmap(activity) }
        // The bitmap has a 1-unit margin around the badge's white ring.
        val half = badgeRadius * BADGE_BITMAP_HALF / BADGE_OUTER
        badgeRect.set(centerX + dx - half, centerY + dy - half, centerX + dx + half, centerY + dy + half)
        canvas.drawBitmap(badge, null, badgeRect, bitmapPaint)

        if (moving && isShown) postInvalidateOnAnimation()
    }

    private companion object {
        /** Badge radius plus ring, and the bitmap's half size, in PhotoPin design units. */
        const val BADGE_OUTER = 19.5f
        const val BADGE_BITMAP_HALF = 20.5f
    }
}
