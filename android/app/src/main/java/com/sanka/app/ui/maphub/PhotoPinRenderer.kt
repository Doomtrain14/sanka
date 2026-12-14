package com.sanka.app.ui.maphub

import android.graphics.*
import kotlin.math.max
import kotlin.math.min

/**
 * Renders crisp high-DPI Coral-Red (#EA4335) PhotoPin markers matching the exact
 * 1.52x rounded teardrop proportions of the Sanka app logo (never long/pointy).
 */
object PhotoPinRenderer {
    private const val PIN_CORAL_RED = 0xFFEA4335.toInt()

    fun drawPhotoPinBitmap(
        avatar: Bitmap?,
        displayName: String,
        avatarColorHex: String,
        activityColorHex: String,
        isSelf: Boolean = false
    ): Bitmap {
        val width = 200
        val height = 212
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val cx = width / 2f
        val cy = 114f
        val outerR = 54f
        val innerWhiteR = 44f
        val photoR = 39f
        val tipY = cy + outerR * 1.52f // 196.0 — exact logo ratio (1.529), never elongated!

        val activityColor = parseColorSafe(activityColorHex, 0xFF448AFF.toInt())
        val avatarColor = parseColorSafe(avatarColorHex, 0xFF448AFF.toInt())

        // 1. Sleek floating name pill above the PhotoPin
        val rawLabel = if (isSelf) "You" else displayName.trim().ifBlank { "Friend" }
        val shortLabel = if (rawLabel.length > 13) rawLabel.take(12) + "…" else rawLabel
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 23f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textW = labelPaint.measureText(shortLabel)
        val pillW = max(72f, min(width - 12f, textW + 28f))
        val pillH = 36f
        val pillTop = 8f
        val pillRect = RectF(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillTop + pillH)

        val pillShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(80, 15, 19, 26)
            maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRoundRect(
            RectF(pillRect.left, pillRect.top + 3f, pillRect.right, pillRect.bottom + 3f),
            16f, 16f, pillShadowPaint
        )

        val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isSelf) 0xF2EA4335.toInt() else 0xF021252B.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(pillRect, 16f, 16f, pillBgPaint)

        val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(if (isSelf) 150 else 100, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        canvas.drawRoundRect(pillRect, 16f, 16f, pillBorderPaint)

        val lfm = labelPaint.fontMetrics
        val labelBaseline = pillRect.centerY() - (lfm.ascent + lfm.descent) / 2f
        canvas.drawText(shortLabel, cx, labelBaseline, labelPaint)

        // 2. Soft coral-red ground shadow right under pin tip
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 234, 67, 53)
            maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawOval(RectF(cx - 24f, tipY - 5f, cx + 24f, tipY + 8f), shadowPaint)

        // 3. Exact logo-proportioned Coral-Red (#EA4335) teardrop pin body
        val pinPath = makeIconPinPath(cx, cy, outerR, tipY)
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PIN_CORAL_RED
            style = Paint.Style.FILL
        }
        canvas.drawPath(pinPath, bodyPaint)

        // 4. Crisp white circular ring framing the photo inside the red pin head
        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, innerWhiteR, whitePaint)

        // 5. Circular-clipped profile photo OR bold initials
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
                textSize = 31f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(initials, cx, baseline, textPaint)
        }
        canvas.restoreToCount(saveCount)

        // 6. Small subtle live activity dot on bottom-right rim of the pin head
        val dotR = 10f
        val dotCx = cx + outerR * 0.68f
        val dotCy = cy + outerR * 0.56f
        canvas.drawCircle(dotCx, dotCy, dotR + 3.5f, whitePaint)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = activityColor }
        canvas.drawCircle(dotCx, dotCy, dotR, dotPaint)

        return bmp
    }

    /** Exact 1:1 Bezier geometry of the Sanka app logo pin (r=242, tip span=370 -> 1.52x). */
    private fun makeIconPinPath(cx: Float, cy: Float, r: Float, tipY: Float): Path {
        val k = 0.55228475f * r
        val topY = cy - r
        val spanY = tipY - cy
        val tipHalfW = max(3.6f, r * 0.055f)
        val tipShoulderY = tipY - max(2.8f, r * 0.045f)

        return Path().apply {
            moveTo(cx, topY)
            cubicTo(cx - k, topY, cx - r, cy - k, cx - r, cy)
            cubicTo(cx - r, cy + spanY * 0.41f, cx - r * 0.39f, cy + spanY * 0.82f, cx - tipHalfW, tipShoulderY)
            quadTo(cx, tipY + 1.5f, cx + tipHalfW, tipShoulderY)
            cubicTo(cx + r * 0.39f, cy + spanY * 0.82f, cx + r, cy + spanY * 0.41f, cx + r, cy)
            cubicTo(cx + r, cy - k, cx + k, topY, cx, topY)
            close()
        }
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int {
        return try {
            Color.parseColor(hex)
        } catch (_: Throwable) {
            fallback
        }
    }
}
