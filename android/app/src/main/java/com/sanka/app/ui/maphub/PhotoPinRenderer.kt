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

    /** Bitmap pixels per design unit of the PhotoPin (the design is 200 x 212). */
    const val PIN_RENDER_SCALE = 2

    /** Design height of every PhotoPin; it is shown 112 dp tall. */
    const val PIN_DESIGN_HEIGHT = 212f

    /** Center of the activity badge relative to the pin's anchor (bottom center), in design units. */
    const val BADGE_DX = 54f * 0.70f
    const val BADGE_DY = 114f + 54f * 0.58f - PIN_DESIGN_HEIGHT
    /** Badge disc radius plus its white ring, in design units. */
    private const val BADGE_R = 16f
    private const val BADGE_RING = 3.5f

    /**
     * A single PhotoPin. With [speedKmh] (the person is moving) the pin gets a "42 km/h" chip next
     * to the badge and leaves the badge itself out: the map draws it on its own animated layer.
     * Without [showBadge] there is neither (the replay pin draws its own).
     */
    fun drawPhotoPinBitmap(
        avatar: Bitmap?,
        displayName: String,
        avatarColorHex: String,
        activityColorHex: String,
        isSelf: Boolean = false,
        activityType: String = "stationary",
        speedKmh: Int? = null,
        showBadge: Boolean = true
    ): Bitmap {
        // Moving pins are wider (same anchor and head position) to make room for the speed chip.
        val width = if (speedKmh != null) 300 else 200
        val height = 212
        // Drawn at 2x so the larger on-map pin stays sharp on high-density screens.
        val bmp = Bitmap.createBitmap(width * PIN_RENDER_SCALE, height * PIN_RENDER_SCALE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(PIN_RENDER_SCALE.toFloat(), PIN_RENDER_SCALE.toFloat())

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
        val pillW = max(72f, min(188f, textW + 28f))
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

        // 6. Activity badge (walk / run / drive / stop glyph) on the bottom-right rim of the pin head,
        //    or, while moving, a speed chip that the separately drawn animated badge sits on.
        val bx = cx + BADGE_DX
        val by = height + BADGE_DY
        if (speedKmh != null) {
            drawSpeedChip(canvas, bx, by, speedKmh)
        } else if (showBadge) {
            drawActivityBadge(canvas, bx, by, BADGE_R, activityType, activityColor)
        }

        return bmp
    }

    /** Dark "42 km/h" capsule starting under the badge at ([bx], [by]) and running to the right. */
    private fun drawSpeedChip(canvas: Canvas, bx: Float, by: Float, speedKmh: Int) {
        val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val unit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            textSize = 14.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val numText = speedKmh.toString()
        val unitText = " km/h"
        val textLeft = bx + BADGE_R + BADGE_RING + 4f
        val textW = number.measureText(numText) + unit.measureText(unitText)
        val chip = RectF(bx, by - 14.5f, textLeft + textW + 10f, by + 14.5f)
        canvas.drawRoundRect(
            RectF(chip.left, chip.top + 2.5f, chip.right, chip.bottom + 2.5f), 14.5f, 14.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 15, 19, 26); maskFilter = BlurMaskFilter(5f, BlurMaskFilter.Blur.NORMAL) }
        )
        canvas.drawRoundRect(chip, 14.5f, 14.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF021252B.toInt() })
        canvas.drawRoundRect(chip, 14.5f, 14.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1.8f
        })
        val fm = number.fontMetrics
        val baseline = by - (fm.ascent + fm.descent) / 2f
        canvas.drawText(numText, textLeft, baseline, number)
        canvas.drawText(unitText, textLeft + number.measureText(numText), baseline, unit)
    }

    /**
     * Just the activity badge, drawn on its own map layer so it can bob and pulse while the person
     * moves. Same scale as the PhotoPin, so it lines up with the pin at the same icon size.
     */
    fun drawActivityBadgeBitmap(activityType: String): Bitmap {
        val half = BADGE_R + BADGE_RING + 1f
        val side = (half * 2 * PIN_RENDER_SCALE).toInt()
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(PIN_RENDER_SCALE.toFloat(), PIN_RENDER_SCALE.toFloat())
        drawActivityBadge(canvas, half, half, BADGE_R, activityType, activityColorFor(activityType))
        return bmp
    }

    /** One person in a "together" pin. */
    data class TogetherMember(
        val avatar: Bitmap?,
        val label: String,
        val displayName: String,
        val avatarColorHex: String,
        val activityType: String
    )

    /**
     * Pin for people who are together: the first two photos overlap inside one wide coral pin,
     * each with its activity badge, and "+N" counts anyone else at the same spot.
     */
    fun drawTogetherPinBitmap(members: List<TogetherMember>, containsSelf: Boolean, speedKmh: Int? = null): Bitmap {
        val width = 280
        val height = 212
        val bmp = Bitmap.createBitmap(width * PIN_RENDER_SCALE, height * PIN_RENDER_SCALE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(PIN_RENDER_SCALE.toFloat(), PIN_RENDER_SCALE.toFloat())

        val cx = width / 2f
        val cy = 114f
        val headR = 50f
        val ringR = 42f
        val photoR = 37f
        val spread = 33f
        val tipY = cy + headR * 1.52f
        val shown = members.take(2)
        val extra = members.size - shown.size

        // Name label: "Ana & Ben", "You & Ana +2", or "You & Ana · 42 km/h" while they travel together
        val names = shown.map { it.label }
        val speedText = speedKmh?.let { " · $it km/h" } ?: ""
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 23f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        var namePart = names.joinToString(" & ") + if (extra > 0) " +$extra" else ""
        while (labelPaint.measureText(namePart + speedText) > width - 40f && namePart.length > 4) namePart = namePart.dropLast(2) + "…"
        val label = namePart + speedText
        val pillW = max(90f, labelPaint.measureText(label) + 30f)
        val pillRect = RectF(cx - pillW / 2f, 8f, cx + pillW / 2f, 44f)
        canvas.drawRoundRect(
            RectF(pillRect.left, pillRect.top + 3f, pillRect.right, pillRect.bottom + 3f), 16f, 16f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(80, 15, 19, 26); maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL) }
        )
        canvas.drawRoundRect(pillRect, 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (containsSelf) 0xF2EA4335.toInt() else 0xF021252B.toInt() })
        canvas.drawRoundRect(pillRect, 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2.2f
        })
        val lfm = labelPaint.fontMetrics
        canvas.drawText(label, cx, pillRect.centerY() - (lfm.ascent + lfm.descent) / 2f, labelPaint)

        // Soft glow so the pair reads as one group, then the ground shadow
        val capsule = RectF(cx - spread - headR, cy - headR, cx + spread + headR, cy + headR)
        canvas.drawRoundRect(
            RectF(capsule.left - 6f, capsule.top - 6f, capsule.right + 6f, capsule.bottom + 6f), headR + 6f, headR + 6f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 234, 67, 53); maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL) }
        )
        canvas.drawOval(RectF(cx - 26f, tipY - 5f, cx + 26f, tipY + 8f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 234, 67, 53); maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL)
        })

        // Coral body: a capsule around both heads with the logo-style tip under the middle
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PIN_CORAL_RED }
        canvas.drawRoundRect(capsule, headR, headR, body)
        canvas.drawPath(makeIconPinPath(cx, cy, headR * 0.92f, tipY), body)

        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        // Right person first so the left one overlaps it, like two people side by side.
        shown.withIndex().reversed().forEach { (i, m) ->
            val px = if (shown.size == 1) cx else if (i == 0) cx - spread else cx + spread
            canvas.drawCircle(px, cy, ringR, white)
            drawAvatarCircle(canvas, m.avatar, m.displayName, parseColorSafe(m.avatarColorHex, 0xFF448AFF.toInt()), px, cy, photoR)
        }
        shown.forEachIndexed { i, m ->
            val px = if (i == 0) cx - spread - ringR * 0.62f else cx + spread + ringR * 0.62f
            drawActivityBadge(canvas, px, cy + ringR * 0.72f, 13f, m.activityType, activityColorFor(m.activityType))
        }

        if (extra > 0) {
            val bx = capsule.right - 6f
            val by = capsule.top + 6f
            canvas.drawCircle(bx, by, 20f, white)
            canvas.drawCircle(bx, by, 16.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF21252B.toInt() })
            val plus = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = if (extra > 9) 15f else 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val pfm = plus.fontMetrics
            canvas.drawText("+$extra", bx, by - (pfm.ascent + pfm.descent) / 2f, plus)
        }
        return bmp
    }

    private fun drawAvatarCircle(canvas: Canvas, avatar: Bitmap?, displayName: String, avatarColor: Int, x: Float, y: Float, r: Float) {
        val save = canvas.save()
        canvas.clipPath(Path().apply { addCircle(x, y, r, Path.Direction.CW) })
        if (avatar != null && !avatar.isRecycled) {
            val side = min(avatar.width, avatar.height)
            val srcX = (avatar.width - side) / 2
            val srcY = (avatar.height - side) / 2
            canvas.drawBitmap(avatar, Rect(srcX, srcY, srcX + side, srcY + side), RectF(x - r, y - r, x + r, y + r), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            canvas.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = avatarColor })
            val initials = displayName.trim().split(" ").filter { it.isNotBlank() }.take(2)
                .joinToString("") { it.first().uppercase() }.ifBlank { "?" }
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = r * 0.8f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = tp.fontMetrics
            canvas.drawText(initials, x, y - (fm.ascent + fm.descent) / 2f, tp)
        }
        canvas.restoreToCount(save)
    }

    // Material symbol outlines (24 x 24 viewport) for the four activities.
    private val glyphWalk = "M13.5,5.5c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM9.8,8.9L7,23h2.1l1.8,-8 2.1,2v6h2v-7.5l-2.1,-2 0.6,-3C14.8,12 16.8,13 19,13v-2c-1.9,0 -3.5,-1 -4.3,-2.4l-1,-1.6c-0.4,-0.6 -1,-1 -1.7,-1 -0.3,0 -0.5,0.1 -0.8,0.1L6,8.3V13h2V9.6l1.8,-0.7"
    private val glyphRun = "M13.49,5.48c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM9.89,19.38l1,-4.4 2.1,2v6h2v-7.5l-2.1,-2 0.6,-3c1.3,1.5 3.3,2.5 5.5,2.5v-2c-1.9,0 -3.5,-1 -4.3,-2.4l-1,-1.6c-0.4,-0.6 -1,-1 -1.7,-1 -0.3,0 -0.5,0.1 -0.8,0.1l-5.2,2.2v4.7h2v-3.4l1.8,-0.7 -1.6,8.1 -4.9,-1 -0.4,2 7,1.4z"
    private val glyphDrive = "M18.92,6.01C18.72,5.42 18.16,5 17.5,5h-11c-0.66,0 -1.21,0.42 -1.42,1.01L3,12v8c0,0.55 0.45,1 1,1h1c0.55,0 1,-0.45 1,-1v-1h12v1c0,0.55 0.45,1 1,1h1c0.55,0 1,-0.45 1,-1v-8l-2.08,-5.99zM6.5,16c-0.83,0 -1.5,-0.67 -1.5,-1.5S5.67,13 6.5,13s1.5,0.67 1.5,1.5S7.33,16 6.5,16zM17.5,16c-0.83,0 -1.5,-0.67 -1.5,-1.5s0.67,-1.5 1.5,-1.5 1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5zM5,11l1.5,-4.5h11L19,11L5,11z"
    private val glyphStop = "M7,5h3.5v14H7zM13.5,5H17v14h-3.5z"
    private val glyphCache = HashMap<String, Path>()

    private fun glyphFor(activityType: String): Path {
        val data = when (bucket(activityType)) {
            "walking" -> glyphWalk
            "running" -> glyphRun
            "driving" -> glyphDrive
            else -> glyphStop
        }
        return glyphCache.getOrPut(data) { androidx.core.graphics.PathParser.createPathFromPathData(data) }
    }

    private fun bucket(activityType: String): String = when (activityType.lowercase()) {
        "walking", "on_foot" -> "walking"
        "running" -> "running"
        "driving", "cycling", "transit", "in_vehicle", "automotive" -> "driving"
        else -> "stationary"
    }

    private fun activityColorFor(activityType: String): Int = when (bucket(activityType)) {
        "walking" -> 0xFF10B981.toInt()
        "running" -> 0xFFF59E0B.toInt()
        "driving" -> 0xFF6366F1.toInt()
        else -> 0xFF7F848E.toInt()
    }

    /** White-ringed activity-colored disc with the activity's glyph, readable without color.
     * Unknown activity omits the badge rather than showing a confusing bare "?". */
    private fun drawActivityBadge(canvas: Canvas, x: Float, y: Float, r: Float, activityType: String, color: Int) {
        if (activityType.equals("unknown", ignoreCase = true)) return
        canvas.drawCircle(x, y, r + 3.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE })
        canvas.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val glyph = Path(glyphFor(activityType))
        val size = r * 1.28f
        val m = Matrix().apply {
            setScale(size / 24f, size / 24f)
            postTranslate(x - size / 2f, y - size / 2f)
        }
        glyph.transform(m)
        canvas.drawPath(glyph, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; style = Paint.Style.FILL })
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

    /**
     * Renders a crisp Bubble Map Space center badge with the bubble's icon (Home, Work, School,
     * Cafe, Gym, Pin) and a compact name pill underneath — zero MapLibre glyph dependency.
     */
    fun drawBubbleBadgeBitmap(
        iconName: String,
        name: String,
        colorHex: String
    ): Bitmap {
        val width = 180
        val height = 114
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val cx = width / 2f
        val cy = 38f
        val r = 28f
        val fillColor = parseColorSafe(colorHex, 0xFF448AFF.toInt())

        // Soft shadow
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(68, 15, 19, 26)
            maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawCircle(cx, cy + 4f, r, shadow)

        // Colored circular badge + crisp white rim
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        canvas.drawCircle(cx, cy, r, bgPaint)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
        }
        canvas.drawCircle(cx, cy, r - 1f, rimPaint)

        // Crisp white vector glyph inside badge
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 4.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val iconFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        when (iconName.lowercase()) {
            "home" -> {
                val roof = Path().apply {
                    moveTo(cx - 13f, cy - 1f)
                    lineTo(cx, cy - 13f)
                    lineTo(cx + 13f, cy - 1f)
                }
                canvas.drawPath(roof, iconPaint)
                canvas.drawRect(cx - 9f, cy - 1f, cx + 9f, cy + 12f, iconFill)
            }
            "work" -> {
                canvas.drawRoundRect(RectF(cx - 12f, cy - 5f, cx + 12f, cy + 11f), 3f, 3f, iconFill)
                canvas.drawRoundRect(RectF(cx - 5f, cy - 11f, cx + 5f, cy - 4f), 2f, 2f, iconPaint)
            }
            "school" -> {
                val cap = Path().apply {
                    moveTo(cx, cy - 11f)
                    lineTo(cx + 15f, cy - 3f)
                    lineTo(cx, cy + 5f)
                    lineTo(cx - 15f, cy - 3f)
                    close()
                }
                canvas.drawPath(cap, iconFill)
                canvas.drawLine(cx - 8f, cy + 5f, cx - 8f, cy + 11f, iconPaint)
                canvas.drawLine(cx + 8f, cy + 5f, cx + 8f, cy + 11f, iconPaint)
                canvas.drawLine(cx - 8f, cy + 11f, cx + 8f, cy + 11f, iconPaint)
            }
            "cafe" -> {
                canvas.drawRoundRect(RectF(cx - 10f, cy - 6f, cx + 6f, cy + 10f), 3f, 3f, iconFill)
                canvas.drawArc(RectF(cx + 3f, cy - 4f, cx + 13f, cy + 6f), -90f, 180f, false, iconPaint)
                canvas.drawLine(cx - 12f, cy + 13f, cx + 10f, cy + 13f, iconPaint)
            }
            "gym" -> {
                canvas.drawLine(cx - 11f, cy, cx + 11f, cy, iconPaint)
                canvas.drawRoundRect(RectF(cx - 14f, cy - 8f, cx - 8f, cy + 8f), 2f, 2f, iconFill)
                canvas.drawRoundRect(RectF(cx + 8f, cy - 8f, cx + 14f, cy + 8f), 2f, 2f, iconFill)
            }
            else -> { // pin / radar
                val p = makeIconPinPath(cx, cy - 3f, 9.5f, cy + 13f)
                canvas.drawPath(p, iconFill)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
                canvas.drawCircle(cx, cy - 3f, 3.6f, dot)
            }
        }

        // Compact frosted name pill below badge
        val shortName = name.trim().let { if (it.length > 13) it.take(12) + "…" else it }.ifBlank { "Bubble" }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val tw = textPaint.measureText(shortName)
        val pw = max(62f, min(width - 10f, tw + 22f))
        val pillRect = RectF(cx - pw / 2f, 74f, cx + pw / 2f, 104f)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE621252B.toInt() }
        canvas.drawRoundRect(pillRect, 12f, 12f, pillBg)
        val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        canvas.drawRoundRect(pillRect, 12f, 12f, pillStroke)
        val fm = textPaint.fontMetrics
        canvas.drawText(shortName, cx, pillRect.centerY() - (fm.ascent + fm.descent) / 2f, textPaint)

        return bmp
    }
}
