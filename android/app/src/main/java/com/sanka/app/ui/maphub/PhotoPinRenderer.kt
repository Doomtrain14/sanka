package com.sanka.app.ui.maphub

import android.graphics.*
import kotlin.math.min

/**
 * Renders crisp high-DPI teardrop PhotoPin markers for MapLibre SymbolLayer.
 * Each pin displays the member's circular profile photo (or stylized initials),
 * a crisp white border shell, a live activity-colored outer ring, and a pointer tail
 * anchored at the bottom center (exact GPS coordinate).
 */
object PhotoPinRenderer {

    fun drawPhotoPinBitmap(
        avatar: Bitmap?,
        displayName: String,
        avatarColorHex: String,
        activityColorHex: String
    ): Bitmap {
        val width = 148
        val height = 178
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val cx = width / 2f
        val cy = 68f
        val outerR = 54f
        val innerWhiteR = 48f
        val photoR = 42f
        val tipY = 166f

        val activityColor = parseColorSafe(activityColorHex, 0xFF0D9488.toInt())
        val avatarColor = parseColorSafe(avatarColorHex, 0xFF0D9488.toInt())

        // 1. Soft ground anchor shadow under pin tip
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 15, 23, 42)
            maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawOval(RectF(cx - 26f, tipY - 8f, cx + 26f, tipY + 8f), shadowPaint)

        // 2. Teardrop pin body (activity-colored outer rim + pointer tail)
        val pinPath = Path().apply {
            addCircle(cx, cy, outerR, Path.Direction.CW)
            moveTo(cx - 28f, cy + outerR - 14f)
            quadTo(cx - 10f, tipY - 22f, cx, tipY)
            quadTo(cx + 10f, tipY - 22f, cx + 28f, cy + outerR - 14f)
            close()
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = activityColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(pinPath, bodyPaint)

        // 3. Crisp white inner shell + subtle tail highlight
        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val innerPath = Path().apply {
            addCircle(cx, cy, innerWhiteR, Path.Direction.CW)
            moveTo(cx - 18f, cy + innerWhiteR - 10f)
            lineTo(cx, tipY - 12f)
            lineTo(cx + 18f, cy + innerWhiteR - 10f)
            close()
        }
        canvas.drawPath(innerPath, whitePaint)

        // 4. Circular-clipped profile photo OR bold initials
        val photoRect = RectF(cx - photoR, cy - photoR, cx + photoR, cy + photoR)
        val saveCount = canvas.save()
        val clipPath = Path().apply { addCircle(cx, cy, photoR, Path.Direction.CW) }
        canvas.clipPath(clipPath)

        if (avatar != null && !avatar.isRecycled) {
            val side = min(avatar.width, avatar.height)
            val srcX = (avatar.width - side) / 2
            val srcY = (avatar.height - side) / 2
            val srcRect = Rect(srcX, srcY, srcX + side, srcY + side)
            val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(avatar, srcRect, photoRect, imgPaint)
        } else {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = avatarColor }
            canvas.drawCircle(cx, cy, photoR, fillPaint)

            val initials = displayName.trim()
                .split(" ")
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString("") { it.first().uppercase() }
                .ifBlank { "?" }

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 34f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(initials, cx, baseline, textPaint)
        }
        canvas.restoreToCount(saveCount)

        return bmp
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int {
        return try {
            Color.parseColor(hex)
        } catch (_: Throwable) {
            fallback
        }
    }
}
