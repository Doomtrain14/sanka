package com.sanka.app.ui.maphub

import android.graphics.*
import kotlin.math.max
import kotlin.math.min

/**
 * Renders crisp high-DPI teardrop PhotoPin markers for MapLibre's icon-only SymbolLayer.
 * Includes a floating name pill above the circular avatar, an activity-colored outer ring,
 * a white inner frame, and a bottom pointer tip anchored pixel-perfectly to the GPS coordinate.
 */
object PhotoPinRenderer {

    fun drawPhotoPinBitmap(
        avatar: Bitmap?,
        displayName: String,
        avatarColorHex: String,
        activityColorHex: String,
        isSelf: Boolean = false
    ): Bitmap {
        val width = 200
        val height = 228
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val cx = width / 2f
        val cy = 116f
        val haloR = 64f
        val outerR = 54f
        val innerWhiteR = 47f
        val photoR = 41f
        val tipY = 216f

        val activityColor = parseColorSafe(activityColorHex, 0xFF0D9488.toInt())
        val avatarColor = parseColorSafe(avatarColorHex, 0xFF0D9488.toInt())

        // 1. Sleek floating name pill above the PhotoPin (zero external MapLibre font dependency)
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
        val pillTop = 10f
        val pillRect = RectF(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillTop + pillH)

        val pillShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(85, 11, 17, 32)
            maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRoundRect(
            RectF(pillRect.left, pillRect.top + 3f, pillRect.right, pillRect.bottom + 3f),
            18f, 18f, pillShadowPaint
        )

        val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isSelf) 0xEE0D9488.toInt() else 0xEE0F172A.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(pillRect, 18f, 18f, pillBgPaint)

        val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isSelf) Color.argb(180, 153, 246, 228) else Color.argb(110, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        canvas.drawRoundRect(pillRect, 18f, 18f, pillBorderPaint)

        val lfm = labelPaint.fontMetrics
        val labelBaseline = pillRect.centerY() - (lfm.ascent + lfm.descent) / 2f
        canvas.drawText(shortLabel, cx, labelBaseline, labelPaint)

        // 2. Soft activity-colored ambient halo behind the head
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(64, Color.red(activityColor), Color.green(activityColor), Color.blue(activityColor))
            maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawCircle(cx, cy, haloR, haloPaint)

        // 3. Soft ground anchor shadow under pin tip
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(75, 11, 17, 32)
            maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawOval(RectF(cx - 24f, tipY - 6f, cx + 24f, tipY + 8f), shadowPaint)

        // 4. Teardrop pin body (activity-colored outer rim + pointer tail)
        val pinPath = Path().apply {
            addCircle(cx, cy, outerR, Path.Direction.CW)
            moveTo(cx - 29f, cy + outerR - 14f)
            quadTo(cx - 10f, tipY - 22f, cx, tipY)
            quadTo(cx + 10f, tipY - 22f, cx + 29f, cy + outerR - 14f)
            close()
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = activityColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(pinPath, bodyPaint)

        // 5. Crisp white inner shell + subtle tail highlight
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

        // 6. Circular-clipped profile photo OR bold initials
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
                textSize = 33f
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
