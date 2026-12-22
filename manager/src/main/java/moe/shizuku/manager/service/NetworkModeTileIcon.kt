package moe.shizuku.manager.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import java.util.concurrent.ConcurrentHashMap

/**
 * A simple text icon for the network mode tile.
 *
 * The tile shows a short mode tag ("4G", "5G", "P5G") so the shade says the mode even when the
 * label is cut short. The target SIM is in the tile subtitle rather than in the icon. The idea of
 * a text icon comes from NetToggle by Dhangofa (https://github.com/Dhangofa/NetToggle); this
 * drawing code is a separate implementation for Shizuku Next.
 */
object NetworkModeTileIcon {

    private val cache = ConcurrentHashMap<String, Icon>()
    private const val CANVAS_SIZE = 192
    private const val MAX_TEXT_WIDTH = 156f
    private const val START_TEXT_SIZE = 104f

    fun get(text: String): Icon = cache.getOrPut(text) { create(text) }

    private fun create(text: String): Icon {
        val bitmap = Bitmap.createBitmap(CANVAS_SIZE, CANVAS_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            textSize = START_TEXT_SIZE
        }
        val measured = paint.measureText(text)
        if (measured > MAX_TEXT_WIDTH) {
            paint.textSize = START_TEXT_SIZE * (MAX_TEXT_WIDTH / measured)
        }
        val metrics = paint.fontMetrics
        val baseline = CANVAS_SIZE / 2f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(text, CANVAS_SIZE / 2f, baseline, paint)

        val underline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 10f
            strokeCap = Paint.Cap.ROUND
        }
        val halfBar = 34f
        val barY = CANVAS_SIZE * 0.84f
        canvas.drawLine(
            CANVAS_SIZE / 2f - halfBar,
            barY,
            CANVAS_SIZE / 2f + halfBar,
            barY,
            underline
        )
        return Icon.createWithBitmap(bitmap)
    }
}
