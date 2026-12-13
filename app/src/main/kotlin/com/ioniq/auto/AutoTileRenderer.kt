package com.ioniq.auto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.car.app.model.CarIcon
import androidx.core.graphics.drawable.IconCompat
import com.ioniq.auto.AutoDashboardModel.AccentTone
import com.ioniq.auto.AutoDashboardModel.DashboardTile
import com.ioniq.auto.AutoDashboardModel.GaugeVisual

/**
 * Renders dark Cyan Kinetic Material 3 Expressive gauge & card bitmaps for
 * Android Auto `GridTemplate` tiles and `PaneTemplate` hero panels.
 */
internal object AutoTileRenderer {

    private const val COLOR_CARD_BG = 0xFF10171D.toInt()
    private const val COLOR_CARD_ELEV = 0xFF17212A.toInt()
    private const val COLOR_TRACK = 0xFF22303D.toInt()
    private const val COLOR_TEXT_PRIMARY = 0xFFEAF4F8.toInt()
    private const val COLOR_TEXT_MUTED = 0xFF8CA1B0.toInt()

    private const val COLOR_CYAN = 0xFF6FECFE.toInt()
    private const val COLOR_GOOD = 0xFF6CF3B1.toInt()
    private const val COLOR_WARN = 0xFFFFB74D.toInt()
    private const val COLOR_BAD = 0xFFFF5A67.toInt()
    private const val COLOR_NEUTRAL = 0xFF7B8E9C.toInt()

    fun renderTileIcon(tile: DashboardTile, width: Int = 360, height: Int = 360): CarIcon {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val accent = colorFor(tile.tone)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = COLOR_CARD_BG
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = withAlpha(accent, 0x7A)
        }

        val cardRect = RectF(6f, 6f, width - 6f, height - 6f)
        val cornerRadius = 56f
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, bgPaint)
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, borderPaint)

        // Top status pill
        drawHeaderPill(canvas, tile.badgeLabel, accent)

        when (tile.visual) {
            GaugeVisual.RING -> drawRingVisual(canvas, tile, accent, width, height)
            GaugeVisual.FOUR_CORNER_TIRES -> drawFourCornerTires(canvas, tile, width, height)
            GaugeVisual.CELL_SPREAD -> drawCellSpreadVisual(canvas, tile, accent, width, height)
            GaugeVisual.BAR -> drawBarVisual(canvas, tile, accent, width, height)
        }

        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }

    fun renderRowBadgeIcon(tone: AccentTone): CarIcon {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val accent = colorFor(tone)

        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(accent, 0x2E)
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
            color = withAlpha(accent, 0xAA)
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = accent
        }
        val rect = RectF(6f, 6f, size - 6f, size - 6f)
        canvas.drawRoundRect(rect, 20f, 20f, halo)
        canvas.drawRoundRect(rect, 20f, 20f, stroke)
        canvas.drawCircle(size / 2f, size / 2f, 10f, dot)

        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }

    fun renderTabIcon(tabId: String): CarIcon {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            strokeCap = Paint.Cap.ROUND
            color = COLOR_CYAN
        }
        when (tabId) {
            AutoDashboardModel.TAB_OVERVIEW -> {
                val arcRect = RectF(10f, 10f, 54f, 54f)
                canvas.drawArc(arcRect, 140f, 260f, false, paint)
                canvas.drawLine(32f, 32f, 44f, 20f, paint)
            }
            AutoDashboardModel.TAB_PACK -> {
                val rect = RectF(12f, 18f, 48f, 46f)
                canvas.drawRoundRect(rect, 8f, 8f, paint)
                val tip = Paint(paint).apply { style = Paint.Style.FILL }
                canvas.drawRoundRect(RectF(48f, 26f, 54f, 38f), 3f, 3f, tip)
                canvas.drawLine(22f, 26f, 22f, 38f, paint)
                canvas.drawLine(30f, 26f, 30f, 38f, paint)
                canvas.drawLine(38f, 26f, 38f, 38f, paint)
            }
            else -> {
                // 4-wheel chassis icon
                canvas.drawRoundRect(RectF(20f, 12f, 44f, 52f), 8f, 8f, paint)
                val wheel = Paint(paint).apply { style = Paint.Style.FILL }
                canvas.drawRoundRect(RectF(11f, 16f, 17f, 27f), 3f, 3f, wheel)
                canvas.drawRoundRect(RectF(47f, 16f, 53f, 27f), 3f, 3f, wheel)
                canvas.drawRoundRect(RectF(11f, 37f, 17f, 48f), 3f, 3f, wheel)
                canvas.drawRoundRect(RectF(47f, 37f, 53f, 48f), 3f, 3f, wheel)
            }
        }
        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }

    private fun drawHeaderPill(canvas: Canvas, label: String, accent: Int) {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val textWidth = textPaint.measureText(label)
        val pillLeft = 28f
        val pillTop = 26f
        val pillRight = pillLeft + textWidth + 36f
        val pillBottom = pillTop + 40f

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(accent, 0x24)
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = withAlpha(accent, 0x66)
        }
        val rect = RectF(pillLeft, pillTop, pillRight, pillBottom)
        canvas.drawRoundRect(rect, 20f, 20f, fill)
        canvas.drawRoundRect(rect, 20f, 20f, stroke)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = accent
        }
        canvas.drawCircle(pillLeft + 15f, pillTop + 20f, 4.5f, dotPaint)
        canvas.drawText(label, pillLeft + 26f, pillTop + 27.5f, textPaint)
    }

    private fun drawRingVisual(
        canvas: Canvas,
        tile: DashboardTile,
        accent: Int,
        width: Int,
        height: Int
    ) {
        val cx = width / 2f
        val cy = height / 2f + 16f
        val radius = minOf(width, height) * 0.29f
        val arcRect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 22f
            strokeCap = Paint.Cap.ROUND
            color = COLOR_TRACK
        }
        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 22f
            strokeCap = Paint.Cap.ROUND
            color = accent
        }

        canvas.drawArc(arcRect, 135f, 270f, false, trackPaint)
        val sweep = (270f * tile.fraction.coerceIn(0f, 1f))
        if (sweep > 1f) {
            canvas.drawArc(arcRect, 135f, sweep, false, arcPaint)
        }

        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = if (tile.heroValue.length >= 4) 56f else 68f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(tile.heroValue, cx, cy + 16f, valuePaint)

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 24f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(tile.heroUnit, cx, cy + 48f, unitPaint)

        drawFooterCaption(canvas, tile.footerText, width, height)
    }

    private fun drawBarVisual(
        canvas: Canvas,
        tile: DashboardTile,
        accent: Int,
        width: Int,
        height: Int
    ) {
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = when {
                tile.heroValue.length >= 7 -> 56f
                tile.heroValue.length >= 5 -> 68f
                else -> 80f
            }
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val valueY = height * 0.54f
        canvas.drawText(tile.heroValue, 32f, valueY, valuePaint)

        val valWidth = valuePaint.measureText(tile.heroValue)
        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(tile.heroUnit, (38f + valWidth).coerceAtMost(width - 80f), valueY, unitPaint)

        // Expressive segmented progress bar
        val barLeft = 32f
        val barRight = width - 32f
        val barTop = height * 0.67f
        val barBottom = barTop + 20f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = COLOR_TRACK
        }
        canvas.drawRoundRect(RectF(barLeft, barTop, barRight, barBottom), 10f, 10f, trackPaint)

        val fillRight = barLeft + (barRight - barLeft) * tile.fraction.coerceIn(0.04f, 1f)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = accent
        }
        canvas.drawRoundRect(RectF(barLeft, barTop, fillRight, barBottom), 10f, 10f, fillPaint)

        drawFooterCaption(canvas, tile.footerText, width, height, alignCenter = false)
    }

    private fun drawCellSpreadVisual(
        canvas: Canvas,
        tile: DashboardTile,
        accent: Int,
        width: Int,
        height: Int
    ) {
        drawBarVisual(canvas, tile, accent, width, height)
        val minMv = tile.minMv ?: return
        val maxMv = tile.maxMv ?: return
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText("MIN $minMv", 32f, height * 0.64f, subPaint)
        val maxLabel = "MAX $maxMv"
        val maxW = subPaint.measureText(maxLabel)
        canvas.drawText(maxLabel, width - 32f - maxW, height * 0.64f, subPaint)
    }

    private fun drawFourCornerTires(
        canvas: Canvas,
        tile: DashboardTile,
        width: Int,
        height: Int
    ) {
        // Center vehicle silhouette capsule
        val carPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = COLOR_CARD_ELEV
        }
        val carStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = withAlpha(COLOR_CYAN, 0x55)
        }
        val cx = width / 2f
        val carRect = RectF(cx - 42f, 104f, cx + 42f, height - 58f)
        canvas.drawRoundRect(carRect, 26f, 26f, carPaint)
        canvas.drawRoundRect(carRect, 26f, 26f, carStroke)

        val positions = listOf(
            RectF(24f, 100f, cx - 54f, 196f),                  // FL
            RectF(cx + 54f, 100f, width - 24f, 196f),          // FR
            RectF(24f, 212f, cx - 54f, 308f),                  // RL
            RectF(cx + 54f, 212f, width - 24f, 308f)           // RR
        )

        val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 20f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val psiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 30f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        tile.corners.take(4).forEachIndexed { idx, corner ->
            val box = positions[idx]
            val cAccent = colorFor(corner.tone)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = withAlpha(cAccent, 0x1E)
            }
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = withAlpha(cAccent, 0x88)
            }
            canvas.drawRoundRect(box, 20f, 20f, fill)
            canvas.drawRoundRect(box, 20f, 20f, border)

            codePaint.color = cAccent
            val tempTag = corner.tempC?.let { " %.0f°".format(it) } ?: ""
            canvas.drawText("${corner.code}$tempTag", box.left + 14f, box.top + 30f, codePaint)

            val psiStr = corner.psi?.let { "%.1f".format(it) } ?: "—"
            canvas.drawText(psiStr, box.left + 14f, box.top + 72f, psiPaint)
        }
    }

    private fun drawFooterCaption(
        canvas: Canvas,
        text: String,
        width: Int,
        height: Int,
        alignCenter: Boolean = true
    ) {
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 24f
            textAlign = if (alignCenter) Paint.Align.CENTER else Paint.Align.LEFT
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val x = if (alignCenter) width / 2f else 32f
        canvas.drawText(text, x, height - 30f, footerPaint)
    }

    private fun colorFor(tone: AccentTone): Int = when (tone) {
        AccentTone.CYAN -> COLOR_CYAN
        AccentTone.GOOD -> COLOR_GOOD
        AccentTone.WARN -> COLOR_WARN
        AccentTone.BAD -> COLOR_BAD
        AccentTone.NEUTRAL -> COLOR_NEUTRAL
    }

    private fun withAlpha(rgb: Int, alpha: Int): Int =
        (rgb and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)
}
